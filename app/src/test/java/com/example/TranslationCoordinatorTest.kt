package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.TranslationCoordinator
import com.example.data.local.AlawniDatabase
import com.example.data.local.AppSettings
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.offline.HybridLanguageDetector
import com.example.data.offline.OfflineTranslationEngine
import com.example.data.online.NetworkMonitor
import com.example.data.online.OnlineProviderConfig
import com.example.data.online.OnlineTranslationProvider
import com.example.domain.model.AppLanguage
import com.example.domain.model.MissingOfflineModelException
import com.example.domain.model.OnlineProviderType
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TranslationCoordinatorTest {

  private lateinit var db: AlawniDatabase
  private lateinit var historyRepo: HistoryRepository
  private lateinit var keyVault: SecureKeyVault
  private val detector = HybridLanguageDetector()

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, AlawniDatabase::class.java).allowMainThreadQueries().build()
    historyRepo = HistoryRepository(db.translationDao())
    keyVault = SecureKeyVault(context).apply { clearAllKeys() }
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `language detector identifies Arabic, English, Indonesian, emojis, and empty text`() = runBlocking {
    assertEquals(null, detector.detect("   ").language)
    assertEquals(AppLanguage.ARABIC, detector.detect("السلام عليكم، كيف حالك اليوم؟ 😊").language)
    assertEquals(AppLanguage.INDONESIAN, detector.detect("Terima kasih banyak, apa kabar kamu hari ini?").language)
    assertEquals(AppLanguage.ENGLISH, detector.detect("Good morning, how are you doing today?").language)
  }

  @Test
  fun `all six directions and two-step ar-id pivot pipeline execute accurately`() = runBlocking {
    val offlineEngine = FakeOfflineEngine(installed = AppLanguage.entries.toSet())
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = offlineEngine,
        onlineProvider = FailingOnlineProvider(),
        networkMonitor = StaticNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val directions =
      listOf(
        Triple(AppLanguage.ARABIC, AppLanguage.ENGLISH, "السلام عليكم"),
        Triple(AppLanguage.ENGLISH, AppLanguage.ARABIC, "Even when we are miles apart, my heart stays close to yours."),
        Triple(AppLanguage.ARABIC, AppLanguage.INDONESIAN, "طمني عليك أول ما توصل البيت"),
        Triple(AppLanguage.INDONESIAN, AppLanguage.ARABIC, "Terima kasih banyak atas kerja sama Anda."),
        Triple(AppLanguage.ENGLISH, AppLanguage.INDONESIAN, "Let's not jump to conclusions."),
        Triple(AppLanguage.INDONESIAN, AppLanguage.ENGLISH, "Maaf baru balas, tadi lagi di jalan."),
      )

    for ((src, tgt, sample) in directions) {
      val outcome =
        coordinator.translate(
          request =
            TranslationRequest(
              text = sample,
              sourceLanguage = src,
              targetLanguage = tgt,
              mode = TranslationMode.OFFLINE,
              style = TranslationStyle.CONVERSATIONAL,
              allowOnlineTransmission = false,
              enableTwoStepPivot = true,
            ),
          settings = AppSettings(releaseMemoryAfterTranslation = true),
        )
      assertTrue("Expected success for $src -> $tgt", outcome is TranslationOutcome.Success)
      val res = (outcome as TranslationOutcome.Success).result
      assertEquals(src, res.effectiveSourceLanguage)
      assertEquals(tgt, res.targetLanguage)

      val expectsPivot =
        (src == AppLanguage.ARABIC && tgt == AppLanguage.INDONESIAN) ||
          (src == AppLanguage.INDONESIAN && tgt == AppLanguage.ARABIC)
      assertEquals(expectsPivot, res.isPivotTranslation)
      if (expectsPivot) {
        assertNotNull(res.intermediateEnglishText)
        assertEquals("${src.code} → en → ${tgt.code}", res.pivotRouteLabel)
      }
    }
    assertTrue("Memory release should be called", offlineEngine.releaseCount > 0)
  }

  @Test
  fun `empty text returns failure cleanly`() = runBlocking {
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = FakeOfflineEngine(AppLanguage.entries.toSet()),
        onlineProvider = FailingOnlineProvider(),
        networkMonitor = StaticNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val outcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = "   ",
            sourceLanguage = AppLanguage.ENGLISH,
            targetLanguage = AppLanguage.ARABIC,
            mode = TranslationMode.OFFLINE,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = false,
          ),
        settings = AppSettings(),
      )
    assertTrue(outcome is TranslationOutcome.Failure)
  }

  @Test
  fun `long multi-paragraph text and punctuation are preserved`() = runBlocking {
    val longParagraph =
      "Hello my friend!\n\nHow are you doing today? Please let me know when you arrive home safely."
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = FakeOfflineEngine(AppLanguage.entries.toSet()),
        onlineProvider = FailingOnlineProvider(),
        networkMonitor = StaticNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val outcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = longParagraph,
            sourceLanguage = AppLanguage.ENGLISH,
            targetLanguage = AppLanguage.ARABIC,
            mode = TranslationMode.OFFLINE,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = false,
          ),
        settings = AppSettings(),
      )
    assertTrue(outcome is TranslationOutcome.Success)
    val translated = (outcome as TranslationOutcome.Success).result.translatedText
    assertTrue("Paragraph boundary preserved", translated.contains("\n\n"))
    assertTrue("Punctuation preserved", translated.contains("!") && translated.contains("?"))
  }

  @Test
  fun `missing offline model produces actionable error`() = runBlocking {
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = FakeOfflineEngine(installed = setOf(AppLanguage.ENGLISH)),
        onlineProvider = FailingOnlineProvider(),
        networkMonitor = StaticNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val outcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = "مرحبا",
            sourceLanguage = AppLanguage.ARABIC,
            targetLanguage = AppLanguage.ENGLISH,
            mode = TranslationMode.OFFLINE,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = false,
          ),
        settings = AppSettings(),
      )
    assertTrue(outcome is TranslationOutcome.Failure)
    val failure = outcome as TranslationOutcome.Failure
    assertTrue(failure.isMissingModel)
    assertTrue(AppLanguage.ARABIC in failure.missingLanguages)
  }

  @Test
  fun `AUTO mode falls back to offline when LibreTranslate fails`() = runBlocking {
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = FakeOfflineEngine(AppLanguage.entries.toSet()),
        onlineProvider = FailingOnlineProvider(),
        networkMonitor = StaticNetworkMonitor(true),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val outcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = "Good morning",
            sourceLanguage = AppLanguage.ENGLISH,
            targetLanguage = AppLanguage.ARABIC,
            mode = TranslationMode.AUTO,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = true,
          ),
        settings =
          AppSettings(
            onlineProviderType = OnlineProviderType.LIBRE_TRANSLATE,
            onlineEndpointUrl = "https://libretranslate.com/translate",
            enableOnlineCache = false,
          ),
      )
    assertTrue(outcome is TranslationOutcome.Success)
    val result = (outcome as TranslationOutcome.Success).result
    assertEquals(TranslationMode.OFFLINE, result.modeUsed)
    assertNotNull(result.fallbackNotice)
  }

  @Test
  fun `ONLINE mode fails cleanly without internet and never transmits when explicit flag is false`() = runBlocking {
    val spyOnline = SpyOnlineProvider()
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = FakeOfflineEngine(AppLanguage.entries.toSet()),
        onlineProvider = spyOnline,
        networkMonitor = StaticNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )

    val noNetOutcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = "Hello",
            sourceLanguage = AppLanguage.ENGLISH,
            targetLanguage = AppLanguage.ARABIC,
            mode = TranslationMode.ONLINE,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = true,
          ),
        settings = AppSettings(enableOnlineCache = false),
      )
    assertTrue(noNetOutcome is TranslationOutcome.Failure)
    assertFalse(spyOnline.wasCalled)

    val noConsentOutcome =
      coordinator.translate(
        request =
          TranslationRequest(
            text = "Hello",
            sourceLanguage = AppLanguage.ENGLISH,
            targetLanguage = AppLanguage.ARABIC,
            mode = TranslationMode.ONLINE,
            style = TranslationStyle.NATURAL,
            allowOnlineTransmission = false,
          ),
        settings = AppSettings(enableOnlineCache = false),
      )
    assertTrue(noConsentOutcome is TranslationOutcome.Failure)
    assertFalse(spyOnline.wasCalled)
  }

  private class StaticNetworkMonitor(private val online: Boolean) : NetworkMonitor {
    override fun isOnline(): Boolean = online

    override fun observeIsOnline(): Flow<Boolean> = flowOf(online)
  }

  private class FailingOnlineProvider : OnlineTranslationProvider {
    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      config: OnlineProviderConfig,
    ): TranslationResult = throw IOException("Simulated LibreTranslate timeout")
  }

  private class SpyOnlineProvider : OnlineTranslationProvider {
    var wasCalled = false

    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      config: OnlineProviderConfig,
    ): TranslationResult {
      wasCalled = true
      return TranslationResult(
        sourceText = text,
        translatedText = "[$target] $text",
        effectiveSourceLanguage = source,
        targetLanguage = target,
        modeUsed = TranslationMode.ONLINE,
        engineLabel = "LibreTranslate (Argos Engine)",
      )
    }
  }

  private class FakeOfflineEngine(private val installed: Set<AppLanguage>) : OfflineTranslationEngine {
    override val engineName: String = "Argos Translate + Local LibreTranslate"
    var releaseCount = 0

    override suspend fun getInstalledLanguages(): Set<AppLanguage> = installed

    override suspend fun downloadLanguageModel(language: AppLanguage, requireWifi: Boolean) {}

    override suspend fun deleteLanguageModel(language: AppLanguage) {}

    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      enableTwoStepPivot: Boolean,
      releaseMemoryAfter: Boolean,
    ): TranslationResult {
      val needsPivot =
        enableTwoStepPivot &&
          ((source == AppLanguage.ARABIC && target == AppLanguage.INDONESIAN) ||
            (source == AppLanguage.INDONESIAN && target == AppLanguage.ARABIC))
      val required = if (needsPivot) listOf(source, AppLanguage.ENGLISH, target) else listOf(source, target)
      val missing = required.filter { it !in installed }
      if (missing.isNotEmpty()) {
        throw MissingOfflineModelException(missing, "Missing $missing")
      }
      if (releaseMemoryAfter) releaseMemory()
      return if (needsPivot) {
        val mid = "[en] $text"
        TranslationResult(
          sourceText = text,
          translatedText = "[${target.code}] $mid",
          effectiveSourceLanguage = source,
          targetLanguage = target,
          modeUsed = TranslationMode.OFFLINE,
          engineLabel = "$engineName (2-Step Pivot)",
          isPivotTranslation = true,
          intermediateEnglishText = mid,
          pivotRouteLabel = "${source.code} → en → ${target.code}",
          styleApplied = style,
        )
      } else {
        TranslationResult(
          sourceText = text,
          translatedText = "[${target.code}] $text",
          effectiveSourceLanguage = source,
          targetLanguage = target,
          modeUsed = TranslationMode.OFFLINE,
          engineLabel = engineName,
          isPivotTranslation = false,
          styleApplied = style,
        )
      }
    }

    override fun releaseMemory() {
      releaseCount++
    }
  }
}
