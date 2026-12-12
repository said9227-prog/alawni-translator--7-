package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.TranslationCoordinator
import com.example.data.local.AlawniDatabase
import com.example.data.local.AppSettings
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.offline.ArgosModelRepository
import com.example.data.offline.ArgosNativeBackend
import com.example.data.offline.ArgosOfflineTranslationEngine
import com.example.data.offline.HybridLanguageDetector
import com.example.data.offline.IndonesianArabicLinguistics
import com.example.data.online.LibreTranslateClient
import com.example.data.online.NetworkMonitor
import com.example.data.online.OnlineProviderConfig
import com.example.data.online.OnlineTranslationProvider
import com.example.domain.model.AppLanguage
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IndonesianArabicAccuracyTest {

  private lateinit var context: Context
  private lateinit var db: AlawniDatabase
  private lateinit var historyRepo: HistoryRepository
  private lateinit var keyVault: SecureKeyVault
  private val detector = HybridLanguageDetector(enableMlKit = false)

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, AlawniDatabase::class.java).allowMainThreadQueries().build()
    historyRepo = HistoryRepository(db.translationDao())
    keyVault = SecureKeyVault(context).apply { clearAllKeys() }
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `Indonesian normalizer expands WhatsApp slang and reduplications while keeping URLs and mentions intact`() {
    val input = "Yg blm makan skrg, hati2 di jalan ya! Aku gak bisa ikut krn lagi dgn @budi https://example.com/a?x=1"
    val normalized = IndonesianArabicLinguistics.normalizeIndonesianForTranslation(input)

    assertEquals(
      "Yang belum makan sekarang, hati-hati di jalan ya! Aku tidak bisa ikut karena lagi dengan @budi https://example.com/a?x=1",
      normalized,
    )

    val chat2 = "Makasih bgt ya! Gpp kok klo km udh pulang."
    val normalized2 = IndonesianArabicLinguistics.normalizeIndonesianForTranslation(chat2)
    assertEquals("Terima kasih banyak ya! Tidak apa-apa kok kalau kamu sudah pulang.", normalized2)
  }

  @Test
  fun `HybridLanguageDetector reliably identifies informal Indonesian and Malay tags without misclassifying as English`() =
    runBlocking {
      val samples =
        listOf(
          "Lagi dmn skrg? Aku udh di depan rumah",
          "Makasih bgt ya udah bantu aku kemarin",
          "Belum makan dari pagi nih",
          "Hati2 di jalan ya teman2",
          "Saya tidak mengerti apa yang kamu katakan",
        )
      for (sample in samples) {
        val detected = detector.detect(sample)
        assertEquals("Failed to detect Indonesian for: $sample", AppLanguage.INDONESIAN, detected.language)
      }

      assertEquals(AppLanguage.INDONESIAN, HybridLanguageDetector.mapMlKitTagToAppLanguage("ms"))
      assertEquals(AppLanguage.INDONESIAN, HybridLanguageDetector.mapMlKitTagToAppLanguage("in"))
      assertEquals(AppLanguage.INDONESIAN, HybridLanguageDetector.mapMlKitTagToAppLanguage("id-ID"))
    }

  @Test
  fun `intermediate English pivot cleanup and Arabic output post-processing polish punctuation and stutters`() {
    val messyEnglish = "i 'm not sure , where are you going going ? <unk> thank you !"
    val cleanEnglish = IndonesianArabicLinguistics.prepareIntermediateEnglishForArabicPivot(messyEnglish)
    assertEquals("I'm not sure, where are you going? Thank you!", cleanEnglish)

    val messyArabic = "مرحبا , كيف حالك حالك ؟ أنا أنا بخير ; شكرا لك ? @@ <unk>"
    val cleanArabic = IndonesianArabicLinguistics.postProcessArabicOutput(messyArabic)
    assertEquals("مرحبا، كيف حالك؟ أنا بخير؛ شكرا لك؟", cleanArabic)
  }

  @Test
  fun `ArgosOfflineTranslationEngine runs normalized id to en to ar pivot with higher accuracy decoding`() =
    runBlocking {
      val repo = ArgosModelRepository(context)
      installDummyArgosArchive(context, "argos-id_en")
      installDummyArgosArchive(context, "argos-en_ar")
      repo.refreshLocalFileStates()

      val spyBackend = RecordingArgosNativeBackend()
      val engine =
        ArgosOfflineTranslationEngine(
          argosRepo = repo,
          libreClient = LibreTranslateClient(),
          nativeBackend = spyBackend,
        )

      val rawIndonesian = "Aku blm makan krn udh malam, gmn kbr km?"
      val result =
        engine.translate(
          text = rawIndonesian,
          source = AppLanguage.INDONESIAN,
          target = AppLanguage.ARABIC,
          style = TranslationStyle.NATURAL,
          enableTwoStepPivot = true,
          releaseMemoryAfter = true,
        )

      assertEquals(rawIndonesian, result.sourceText)
      assertTrue(result.isPivotTranslation)
      assertEquals("id → en → ar", result.pivotRouteLabel)
      // Step 1 received normalized Indonesian, NOT raw abbreviations
      assertTrue(spyBackend.encodedInputs[0].contains("belum"))
      assertTrue(spyBackend.encodedInputs[0].contains("sudah"))
      assertTrue(spyBackend.encodedInputs[0].contains("bagaimana"))
      // Step 2 received clean capitalized English
      assertEquals("I have not eaten yet, how are you?", result.intermediateEnglishText)
      // Final Arabic has clean Arabic punctuation & no duplicated words
      assertEquals("لم آكل بعد، كيف حالك؟", result.translatedText)
      // Adaptive speed/battery-optimized beam sizing (2 for short/intermediate steps, up to 4 for long passages)
      assertTrue(spyBackend.beamSizes.isNotEmpty() && spyBackend.beamSizes.all { it in 2..4 })

      repo.deleteModel("argos-id_en")
      repo.deleteModel("argos-en_ar")
    }

  @Test
  fun `TranslationCoordinator normalizes Indonesian before online LibreTranslate and polishes Arabic output`() =
    runBlocking {
      val spyOnline = RecordingOnlineProvider("مرحبا , أنا أنا بخير ?")
      val coordinator =
        TranslationCoordinator(
          languageDetector = detector,
          offlineEngine =
            ArgosOfflineTranslationEngine(ArgosModelRepository(context), LibreTranslateClient()),
          onlineProvider = spyOnline,
          networkMonitor = FixedNet(true),
          historyRepository = historyRepo,
          secureKeyVault = keyVault,
        )

      val raw = "Halo, aku blm tidur skrg"
      val outcome =
        coordinator.translate(
          request =
            TranslationRequest(
              text = raw,
              sourceLanguage = null, // Auto-detect must pick INDONESIAN
              targetLanguage = AppLanguage.ARABIC,
              mode = TranslationMode.ONLINE,
              style = TranslationStyle.NATURAL,
              allowOnlineTransmission = true,
            ),
          settings = AppSettings(enableOnlineCache = false),
          saveToHistory = false,
        )

      assertTrue(outcome is TranslationOutcome.Success)
      val res = (outcome as TranslationOutcome.Success).result
      assertEquals(AppLanguage.INDONESIAN, res.effectiveSourceLanguage)
      assertEquals(raw, res.sourceText)
      assertEquals("Halo, aku belum tidur sekarang", spyOnline.lastSentText)
      assertFalse(res.translatedText.contains("أنا أنا"))
      assertEquals("مرحبا، أنا بخير؟", res.translatedText)
    }

  @Test
  fun `Indonesian compound slang normalizes accurately and idiomatic phrases translate with instant precision`() =
    runBlocking {
      val rawSlang = "Aku gabisa dtg, gamau telat, gatau jg dmn tempatnya. Makasii bgt ya, sipp!"
      val normalized = IndonesianArabicLinguistics.normalizeIndonesianForTranslation(rawSlang)
      assertTrue("Normalized negation gabisa -> tidak bisa", normalized.contains("tidak bisa", ignoreCase = true))
      assertTrue("Normalized gamau -> tidak mau", normalized.contains("tidak mau", ignoreCase = true))
      assertTrue("Normalized gatau -> tidak tahu", normalized.contains("tidak tahu", ignoreCase = true))
      assertTrue("Normalized makasii -> terima kasih", normalized.contains("terima kasih", ignoreCase = true))
      assertTrue("Normalized bgt -> sangat", normalized.contains("sangat", ignoreCase = true))
      assertTrue("Normalized sipp -> baik", normalized.contains("baik", ignoreCase = true))

      assertEquals(
        "كيف حالك؟",
        IndonesianArabicLinguistics.lookupIdiomaticChatPhrase("Apa kabar?", AppLanguage.INDONESIAN, AppLanguage.ARABIC),
      )
      assertEquals(
        "شكراً جزيلاً",
        IndonesianArabicLinguistics.lookupIdiomaticChatPhrase("makasih bgt", AppLanguage.INDONESIAN, AppLanguage.ARABIC),
      )
      assertEquals(
        "عفواً",
        IndonesianArabicLinguistics.lookupIdiomaticChatPhrase("sama-sama", AppLanguage.INDONESIAN, AppLanguage.ARABIC),
      )
      assertEquals(
        "Terima kasih banyak",
        IndonesianArabicLinguistics.lookupIdiomaticChatPhrase("شكراً جزيلاً", AppLanguage.ARABIC, AppLanguage.INDONESIAN),
      )
      assertEquals(
        "Selamat pagi",
        IndonesianArabicLinguistics.lookupIdiomaticChatPhrase("صباح الخير", AppLanguage.ARABIC, AppLanguage.INDONESIAN),
      )

      val coordinator =
        TranslationCoordinator(
          languageDetector = detector,
          offlineEngine = ArgosOfflineTranslationEngine(ArgosModelRepository(context), LibreTranslateClient()),
          onlineProvider = RecordingOnlineProvider("fallback"),
          networkMonitor = FixedNet(false),
          historyRepository = historyRepo,
          secureKeyVault = keyVault,
        )

      val outcome =
        coordinator.translate(
          request =
            TranslationRequest(
              text = "Makasih bgt!",
              sourceLanguage = AppLanguage.INDONESIAN,
              targetLanguage = AppLanguage.ARABIC,
              mode = TranslationMode.OFFLINE,
              style = TranslationStyle.NATURAL,
              allowOnlineTransmission = false,
            ),
          settings = AppSettings(enableOnlineCache = true),
          saveToHistory = false,
        )
      assertTrue(outcome is TranslationOutcome.Success)
      val res = (outcome as TranslationOutcome.Success).result
      assertEquals("شكراً جزيلاً", res.translatedText)
      assertEquals(0L, res.latencyMs)
      assertEquals("Alawni Idiomatic Translation", res.engineLabel)
    }

  private fun installDummyArgosArchive(ctx: Context, packId: String) {
    val modelsDir = File(ctx.filesDir, "argos_models").apply { mkdirs() }
    val outFile = File(modelsDir, "$packId.argosmodel")
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zos ->
      zos.putNextEntry(ZipEntry("pkg/metadata.json"))
      zos.write("""{"package_version":"1.0"}""".toByteArray())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("pkg/model/model.bin"))
      zos.write(byteArrayOf(1, 2, 3, 4))
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("pkg/sentencepiece.model"))
      zos.write(byteArrayOf(5, 6, 7, 8))
      zos.closeEntry()
    }
    outFile.writeBytes(bytes.toByteArray())
  }

  private class RecordingArgosNativeBackend : ArgosNativeBackend {
    override val isAvailable: Boolean = true
    override val loadErrorMessage: String? = null
    val encodedInputs = mutableListOf<String>()
    val beamSizes = mutableListOf<Int>()

    override fun encodeSentencePiece(spmModelPath: String, sentences: List<String>): List<List<String>> {
      encodedInputs.addAll(sentences)
      return sentences.map { s -> s.split(' ') }
    }

    override fun decodeSentencePiece(spmModelPath: String, tokenBatches: List<List<String>>): List<String> =
      tokenBatches.map { it.joinToString(" ") }

    override fun translateBatch(
      modelDirPath: String,
      tokenBatches: List<List<String>>,
      targetPrefix: String,
      beamSize: Int,
      lengthPenalty: Float,
      releaseAfter: Boolean,
    ): List<List<String>> {
      beamSizes.add(beamSize)
      return if (modelDirPath.contains("argos-id_en")) {
        listOf(listOf("i", "have", "not", "eaten", "yet", ",", "how", "are", "you", "?"))
      } else {
        listOf(listOf("لم", "آكل", "بعد", ",", "كيف", "حالك", "?"))
      }
    }

    override fun unloadAll() {}
  }

  private class RecordingOnlineProvider(private val responseText: String) : OnlineTranslationProvider {
    var lastSentText: String = ""

    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      config: OnlineProviderConfig,
    ): TranslationResult {
      lastSentText = text
      return TranslationResult(
        sourceText = text,
        translatedText = responseText,
        effectiveSourceLanguage = source,
        targetLanguage = target,
        modeUsed = TranslationMode.ONLINE,
        engineLabel = "LibreTranslate Test",
      )
    }
  }

  private class FixedNet(private val online: Boolean) : NetworkMonitor {
    override fun isOnline(): Boolean = online

    override fun observeIsOnline(): Flow<Boolean> = flowOf(online)
  }
}
