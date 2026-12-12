package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AlawniDatabase
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.offline.ArgosModelRepository
import com.example.data.offline.ArgosNativeBackend
import com.example.data.offline.ArgosOfflineTranslationEngine
import com.example.data.offline.Sha256Verifier
import com.example.data.offline.SubwordNmtBpeTokenizer
import com.example.data.online.LibreTranslateClient
import com.example.data.online.OnlineProviderConfig
import com.example.domain.model.AppLanguage
import com.example.domain.model.CorruptedModelException
import com.example.domain.model.DownloadTelemetryFormatter
import com.example.domain.model.MissingOfflineModelException
import com.example.domain.model.ModelDownloadStatus
import com.example.domain.model.OfflineBackendType
import com.example.domain.model.OfflineModelPack
import com.example.domain.model.OnlineProviderType
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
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
class ModelSecurityAndDatabaseTest {

  private lateinit var context: Context
  private lateinit var db: AlawniDatabase
  private lateinit var historyRepo: HistoryRepository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, AlawniDatabase::class.java).allowMainThreadQueries().build()
    historyRepo = HistoryRepository(db.translationDao())
  }

  @After
  fun tearDown() {
    db.close()
  }

  private fun createValidArgosZipBytes(payloadSize: Int = 4096): ByteArray {
    val baos = ByteArrayOutputStream()
    ZipOutputStream(baos).use { zos ->
      zos.putNextEntry(ZipEntry("translate-ar_en-1_0/metadata.json"))
      zos.write("""{"package_version":"1.0","from_code":"ar","to_code":"en"}""".toByteArray())
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("translate-ar_en-1_0/model/model.bin"))
      zos.write(ByteArray(payloadSize) { idx -> (idx % 251).toByte() })
      zos.closeEntry()
    }
    return baos.toByteArray()
  }

  @Test
  fun `SHA-256 verification detects valid and corrupted model files`() {
    val tempFile = File(context.cacheDir, "test_argos.argosmodel")
    val payload = createValidArgosZipBytes(512)
    tempFile.writeBytes(payload)

    val expectedHash =
      MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    assertTrue(Sha256Verifier.verifyFile(tempFile, expectedHash))
    assertFalse(Sha256Verifier.verifyFile(tempFile, "00000000000000000000000000000000"))

    payload[0] = (payload[0].toInt() xor 0xFF).toByte()
    tempFile.writeBytes(payload)
    assertFalse(Sha256Verifier.verifyFile(tempFile, expectedHash))
    tempFile.delete()
  }

  @Test
  fun `Argospm index json parser extracts ar_en, en_ar, id_en, en_id packs`() {
    val repo = ArgosModelRepository(context)
    val sampleJson =
      """
      [
        {
          "package_version": "1.0",
          "argos_version": "1.0",
          "from_code": "ar",
          "to_code": "en",
          "code": "translate-ar_en",
          "links": ["https://argos-net.com/v1/translate-ar_en-1_0.argosmodel"]
        },
        {
          "package_version": "1.0",
          "argos_version": "1.0",
          "from_code": "en",
          "to_code": "ar",
          "code": "translate-en_ar",
          "links": ["https://argos-net.com/v1/translate-en_ar-1_0.argosmodel"]
        },
        {
          "package_version": "1.9",
          "argos_version": "1.9",
          "from_code": "id",
          "to_code": "en",
          "code": "translate-id_en",
          "links": ["https://argos-net.com/v1/translate-id_en-1_9.argosmodel"]
        },
        {
          "package_version": "1.9",
          "argos_version": "1.9",
          "from_code": "en",
          "to_code": "id",
          "code": "translate-en_id",
          "links": ["https://argos-net.com/v1/translate-en_id-1_9.argosmodel"]
        },
        {
          "package_version": "1.0",
          "argos_version": "1.0",
          "from_code": "fr",
          "to_code": "es",
          "code": "translate-fr_es",
          "links": ["https://argos-net.com/v1/translate-fr_es-1_0.argosmodel"]
        }
      ]
      """.trimIndent()

    val parsed = repo.parseArgosIndexJson(sampleJson)
    assertEquals(4, parsed.size)
    assertEquals("translate-ar_en", parsed["argos-ar_en"]?.packageCode)
    assertEquals(
      "https://data.argosopentech.com/argospm/v1/translate-ar_en-1_0.argosmodel",
      parsed["argos-ar_en"]?.downloadUrl,
    )
    assertTrue(
      parsed["argos-ar_en"]?.downloadUrls?.contains("https://argos-net.com/v1/translate-ar_en-1_0.argosmodel") == true
    )
    assertEquals("1.9", parsed["argos-en_id"]?.packageVersion)
    assertTrue(repo.requiredPacksForLanguage(AppLanguage.ARABIC).containsAll(listOf("argos-ar_en", "argos-en_ar")))
    assertTrue(repo.requiredPacksForLanguage(AppLanguage.INDONESIAN).containsAll(listOf("argos-id_en", "argos-en_id")))
  }

  @Test
  fun `downloadOrResume fails over cleanly from broken host to healthy mirror`() = runBlocking {
    val fullBytes = createValidArgosZipBytes(4096)
    val expectedHash =
      MessageDigest.getInstance("SHA-256").digest(fullBytes).joinToString("") { "%02x".format(it) }

    val server = ServerSocket(0)
    val port = server.localPort
    val serverThread =
      Thread {
        runCatching {
          server.accept().use { s ->
            val reader = s.getInputStream().bufferedReader()
            while (true) {
              val line = reader.readLine() ?: break
              if (line.isEmpty()) break
            }
            val out = s.getOutputStream()
            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${fullBytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(fullBytes)
            out.flush()
          }
        }
      }
    serverThread.start()

    val repo = ArgosModelRepository(context)
    val packId = "test-failover-ar_en"
    repo.registerPackForTest(
      OfflineModelPack(
        id = packId,
        packageCode = "translate-ar_en",
        title = "Failover Test",
        subtitle = "Test",
        engineType = OfflineBackendType.ARGOS_TRANSLATE,
        sourceCode = "ar",
        targetCode = "en",
        estimatedSizeBytes = fullBytes.size.toLong(),
        sha256Expected = expectedHash,
        downloadUrl = "http://invalid-host.localhost/missing.argosmodel",
        downloadUrls =
          listOf(
            "http://invalid-host.localhost/missing.argosmodel",
            "http://127.0.0.1:$port/translate-ar_en.argosmodel",
          ),
      )
    )

    val result = repo.downloadOrResume(packId)
    assertTrue("Expected failover mirror to succeed", result.isSuccess)
    assertEquals(ModelDownloadStatus.INSTALLED, repo.packs.value.first { it.id == packId }.status)

    server.close()
    serverThread.join(1000)
  }

  @Test
  fun `DownloadTelemetryFormatter formats bytes, speed, and remaining ETA cleanly`() {
    assertEquals("512 KB/s", DownloadTelemetryFormatter.formatSpeed(512L * 1024L))
    assertEquals("2.50 MB/s", DownloadTelemetryFormatter.formatSpeed((2.5 * 1024 * 1024).toLong()))
    assertEquals("45s left", DownloadTelemetryFormatter.formatEta(45L))
    assertEquals("2m 5s left", DownloadTelemetryFormatter.formatEta(125L))
    assertEquals("Calculating...", DownloadTelemetryFormatter.formatEta(null))
  }

  @Test
  fun `resumable HTTP Range download completes with telemetry, verifies argosmodel ZIP & SHA-256, and detects failures`() =
    runBlocking {
      val fullBytes = createValidArgosZipBytes(8192)
      val expectedHash =
        MessageDigest.getInstance("SHA-256").digest(fullBytes).joinToString("") { "%02x".format(it) }

      val server = ServerSocket(0)
      val port = server.localPort
      val serverThread =
        Thread {
          // Request 1: partial resume 206; Request 2: full download for wrong hash; Request 3: HTTP 500 failure
          for (attempt in 1..3) {
            runCatching {
              val socket = server.accept()
              socket.use { s ->
                val reader = s.getInputStream().bufferedReader()
                var rangeStart = 0
                while (true) {
                  val line = reader.readLine() ?: break
                  if (line.isEmpty()) break
                  if (line.lowercase().startsWith("range: bytes=")) {
                    rangeStart = line.substringAfter("bytes=").substringBefore("-").toIntOrNull() ?: 0
                  }
                }
                val out = s.getOutputStream()
                if (attempt == 3) {
                  val errBody = "Server error".toByteArray()
                  out.write(
                    "HTTP/1.1 500 Internal Server Error\r\nContent-Length: ${errBody.size}\r\nConnection: close\r\n\r\n".toByteArray()
                  )
                  out.write(errBody)
                } else {
                  val slice = fullBytes.copyOfRange(rangeStart, fullBytes.size)
                  val status = if (rangeStart > 0) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
                  out.write(
                    "$status\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n".toByteArray()
                  )
                  out.write(slice)
                }
                out.flush()
              }
            }
          }
        }
      serverThread.start()

      val repo = ArgosModelRepository(context)
      val testPackId = "test-argos-ar_en"
      val partFile =
        File(context.filesDir, "argos_models/$testPackId.argosmodel.part").apply {
          parentFile?.mkdirs()
          writeBytes(fullBytes.copyOfRange(0, 400))
        }

      // 1. Paused state accurately computes partial percentage
      repo.registerPackForTest(
        OfflineModelPack(
          id = testPackId,
          packageCode = "translate-ar_en",
          title = "Test Argos AR -> EN",
          subtitle = "Test",
          engineType = OfflineBackendType.ARGOS_TRANSLATE,
          sourceCode = "ar",
          targetCode = "en",
          estimatedSizeBytes = fullBytes.size.toLong(),
          sha256Expected = expectedHash,
          downloadUrl = "http://127.0.0.1:$port/translate-ar_en.argosmodel",
        )
      )
      val pausedPack = repo.packs.value.first { it.id == testPackId }
      assertEquals(ModelDownloadStatus.PAUSED, pausedPack.status)
      assertTrue(pausedPack.healthStatusLabel.contains("%"))

      val resumeResult = repo.downloadOrResume(testPackId)
      assertTrue("Resumed Argos download should succeed", resumeResult.isSuccess)
      val installedPack = repo.packs.value.first { it.id == testPackId }
      assertEquals(ModelDownloadStatus.INSTALLED, installedPack.status)
      assertEquals(100, installedPack.progressPercent)
      assertTrue(installedPack.archiveVerified)
      assertTrue(installedPack.isHealthy)
      assertFalse(partFile.exists())

      // 2. Delete and verify corrupted SHA-256 rejection marks CORRUPTED + unhealthy
      repo.deleteModel(testPackId)
      assertEquals(
        ModelDownloadStatus.NOT_INSTALLED,
        repo.packs.value.first { it.id == testPackId }.status,
      )

      repo.registerPackForTest(
        OfflineModelPack(
          id = testPackId,
          packageCode = "translate-ar_en",
          title = "Test Corrupted",
          subtitle = "Test",
          engineType = OfflineBackendType.ARGOS_TRANSLATE,
          sourceCode = "ar",
          targetCode = "en",
          estimatedSizeBytes = fullBytes.size.toLong(),
          sha256Expected = "deadbeef00000000000000000000000000000000000000000000000000000000",
          downloadUrl = "http://127.0.0.1:$port/translate-ar_en.argosmodel",
        )
      )
      val corruptedResult = repo.downloadOrResume(testPackId)
      assertTrue(corruptedResult.isFailure)
      assertTrue(corruptedResult.exceptionOrNull() is CorruptedModelException)
      val corruptedPack = repo.packs.value.first { it.id == testPackId }
      assertEquals(ModelDownloadStatus.CORRUPTED, corruptedPack.status)
      assertFalse(corruptedPack.isHealthy)

      // 3. HTTP 500 server failure marks ERROR + Download Failed
      val errorResult = repo.downloadOrResume(testPackId)
      assertTrue(errorResult.isFailure)
      val failedPack = repo.packs.value.first { it.id == testPackId }
      assertEquals(ModelDownloadStatus.ERROR, failedPack.status)
      assertFalse(failedPack.isHealthy)
      assertEquals("Download Failed", failedPack.healthStatusLabel)

      server.close()
      serverThread.join(1000)
    }

  @Test
  fun `LibreTranslateClient handles endpoints, languages health check, and two-step pivot fallback`() =
    runBlocking {
      assertFalse(LibreTranslateClient.isEndpointSecureOrPrivate("http://example.com/translate"))
      assertTrue(LibreTranslateClient.isEndpointSecureOrPrivate("https://libretranslate.com/translate"))
      assertTrue(LibreTranslateClient.isEndpointSecureOrPrivate("http://127.0.0.1:5000/translate"))
      assertTrue(LibreTranslateClient.isEndpointSecureOrPrivate("http://192.168.1.50:5000/translate"))
      assertEquals(
        "http://127.0.0.1:5000/translate",
        LibreTranslateClient.normalizeTranslateEndpoint("http://127.0.0.1:5000/"),
      )

      val server = ServerSocket(0)
      val port = server.localPort
      val serverThread =
        Thread {
          // 1: GET /languages
          // 2: POST /translate ar->id -> HTTP 400 (triggers 2-step pivot)
          // 3: POST /translate ar->en -> "Hello friend"
          // 4: POST /translate en->id -> "Halo teman"
          for (step in 1..4) {
            runCatching {
              val socket = server.accept()
              socket.use { s ->
                val reader = s.getInputStream().bufferedReader()
                var contentLength = 0
                while (true) {
                  val line = reader.readLine() ?: break
                  if (line.isEmpty()) break
                  if (line.lowercase().startsWith("content-length:")) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                  }
                }
                if (contentLength > 0) {
                  val chars = CharArray(contentLength)
                  reader.read(chars, 0, contentLength)
                }
                val (status, jsonBody) =
                  when (step) {
                    1 -> "200 OK" to """[{"code":"ar","name":"Arabic"},{"code":"en","name":"English"},{"code":"id","name":"Indonesian"}]"""
                    2 -> "400 Bad Request" to """{"error":"ar to id is not supported"}"""
                    3 -> "200 OK" to """{"translatedText":"Hello friend"}"""
                    else -> "200 OK" to """{"translatedText":"Halo teman"}"""
                  }
                val bytes = jsonBody.toByteArray()
                val out = s.getOutputStream()
                out.write("HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
                out.flush()
              }
            }
          }
        }
      serverThread.start()

      val client = LibreTranslateClient()
      val config =
        OnlineProviderConfig(
          endpointUrl = "http://127.0.0.1:$port",
          apiKey = "user-test-key",
          timeoutSeconds = 5,
        )

      val health = client.checkHealth(config)
      assertTrue("Health check should succeed", health.isSuccess)
      assertEquals(listOf("ar", "en", "id"), health.getOrNull())

      val result =
        client.translate(
          text = "مرحبا يا صديقي",
          source = AppLanguage.ARABIC,
          target = AppLanguage.INDONESIAN,
          style = TranslationStyle.NATURAL,
          config = config,
        )
      assertTrue("Should use 2-step pivot on 400", result.isPivotTranslation)
      assertEquals("Hello friend", result.intermediateEnglishText)
      assertEquals("Halo teman", result.translatedText)
      assertEquals("ar → en → id", result.pivotRouteLabel)

      server.close()
      serverThread.join(1000)
    }

  @Test
  fun `SQLite Room history persists Arabic RTL, search, favorites, delete, and cache`() = runBlocking {
    val result =
      TranslationResult(
        sourceText = "صباح الخير يا صديقي",
        translatedText = "Good morning my friend",
        effectiveSourceLanguage = AppLanguage.ARABIC,
        targetLanguage = AppLanguage.ENGLISH,
        modeUsed = TranslationMode.ONLINE,
        engineLabel = "LibreTranslate (Argos Engine)",
        styleApplied = TranslationStyle.CONVERSATIONAL,
      )

    val id = historyRepo.saveTranslation(result)
    val all = historyRepo.allHistory.first()
    assertEquals(1, all.size)
    assertEquals("صباح الخير يا صديقي", all.first().sourceText)

    val searchHit = historyRepo.searchHistory("صديقي").first()
    assertEquals(1, searchHit.size)

    historyRepo.setFavorite(id, true)
    assertEquals(1, historyRepo.favorites.first().size)

    historyRepo.saveCache(
      sourceText = "Hello",
      translatedText = "مرحبا",
      sourceCode = "en",
      targetCode = "ar",
      styleName = TranslationStyle.NATURAL.name,
      providerName = "LibreTranslate (Argos Engine)",
    )
    val cached =
      historyRepo.lookupCache("Hello", "en", "ar", TranslationStyle.NATURAL.name)
    assertEquals("مرحبا", cached?.translatedText)

    historyRepo.deleteEntry(id)
    assertTrue(historyRepo.allHistory.first().isEmpty())
    historyRepo.clearCache()
    assertEquals(null, historyRepo.lookupCache("Hello", "en", "ar", TranslationStyle.NATURAL.name))
  }

  @Test
  fun `SecureKeyVault saves, retrieves, and clears LibreTranslate API key`() {
    val vault = SecureKeyVault(context)
    vault.clearAllKeys()
    assertFalse(vault.hasApiKey(OnlineProviderType.LIBRE_TRANSLATE))

    vault.saveApiKey(OnlineProviderType.LIBRE_TRANSLATE, "test-libretranslate-key-999")
    assertTrue(vault.hasApiKey(OnlineProviderType.LIBRE_TRANSLATE))
    assertEquals("test-libretranslate-key-999", vault.getApiKey(OnlineProviderType.LIBRE_TRANSLATE))

    vault.clearApiKey(OnlineProviderType.LIBRE_TRANSLATE)
    assertFalse(vault.hasApiKey(OnlineProviderType.LIBRE_TRANSLATE))
  }

  @Test
  fun `downloadOrResume recovers cleanly from HTTP 416 stale partial file`() = runBlocking {
    val fullBytes = createValidArgosZipBytes(2048)
    val expectedHash =
      MessageDigest.getInstance("SHA-256").digest(fullBytes).joinToString("") { "%02x".format(it) }

    val server = ServerSocket(0)
    val port = server.localPort
    val serverThread =
      Thread {
        for (reqNum in 1..2) {
          runCatching {
            server.accept().use { s ->
              val reader = s.getInputStream().bufferedReader()
              var hasRange = false
              while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("range:")) hasRange = true
              }
              val out = s.getOutputStream()
              if (hasRange) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
              } else {
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${fullBytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(fullBytes)
              }
              out.flush()
            }
          }
        }
      }
    serverThread.start()

    val repo = ArgosModelRepository(context)
    val packId = "test-416-ar_en"
    File(context.filesDir, "argos_models/$packId.argosmodel.part").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(9999))
    }
    repo.registerPackForTest(
      OfflineModelPack(
        id = packId,
        packageCode = "translate-ar_en",
        title = "416 Recovery Test",
        subtitle = "Test",
        engineType = OfflineBackendType.ARGOS_TRANSLATE,
        sourceCode = "ar",
        targetCode = "en",
        estimatedSizeBytes = fullBytes.size.toLong(),
        sha256Expected = expectedHash,
        downloadUrl = "http://127.0.0.1:$port/translate-ar_en.argosmodel",
      )
    )

    val result = repo.downloadOrResume(packId)
    assertTrue("Should recover from HTTP 416 by restarting clean download", result.isSuccess)
    assertEquals(ModelDownloadStatus.INSTALLED, repo.packs.value.first { it.id == packId }.status)

    server.close()
    serverThread.join(1000)
  }

  @Test
  fun `LibreTranslateClient does not trigger pivot on HTTP 400 API key error`() = runBlocking {
    val server = ServerSocket(0)
    val port = server.localPort
    var requestCount = 0
    val serverThread =
      Thread {
        runCatching {
          server.accept().use { s ->
            requestCount++
            val reader = s.getInputStream().bufferedReader()
            var contentLength = 0
            while (true) {
              val line = reader.readLine() ?: break
              if (line.isEmpty()) break
              if (line.lowercase().startsWith("content-length:")) {
                contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
              }
            }
            if (contentLength > 0) reader.read(CharArray(contentLength), 0, contentLength)
            val errJson = """{"error":"Get an API key at portal.libretranslate.com"}""".toByteArray()
            val out = s.getOutputStream()
            out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: ${errJson.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(errJson)
            out.flush()
          }
        }
      }
    serverThread.start()

    val client = LibreTranslateClient()
    val ex =
      runCatching {
        client.translate(
          text = "مرحبا",
          source = AppLanguage.ARABIC,
          target = AppLanguage.INDONESIAN,
          style = TranslationStyle.NATURAL,
          config = OnlineProviderConfig(endpointUrl = "http://127.0.0.1:$port", timeoutSeconds = 5),
        )
      }.exceptionOrNull()

    assertNotNull(ex)
    assertTrue(ex?.message?.contains("Get an API key") == true)
    assertEquals(1, requestCount)

    server.close()
    serverThread.join(1000)
  }

  @Test
  fun `SubwordNmtBpeTokenizer handles v0_2 merges, Moses contractions, hyphens, and detokenization`() {
    val bpeFile = File(context.cacheDir, "test_bpe.model").apply {
      writeText(
        """
        #version: 0.2
        h e
        he l
        hel l
        hell o</w>
        w o
        wo r
        l d</w>
        wor ld</w>
        t e
        te st</w>
        """.trimIndent()
      )
    }

    val tokenizer = SubwordNmtBpeTokenizer(bpeFile)
    val encoded = tokenizer.encode("hello world, don't test \"e-commerce\"!")
    assertTrue("Expected BPE merged hello token", "hello" in encoded)
    assertTrue("Expected BPE merged world token", "world" in encoded)
    assertTrue("Expected Moses escaped contraction", encoded.any { it.contains("&apos;t") })
    assertTrue("Expected Moses escaped quote", "&quot;" in encoded)
    assertTrue("Expected Moses inline hyphen marker", "@-@" in encoded)

    val decoded = tokenizer.decode(listOf("hello", "world", ",", "don", "&apos;t", "test", "&quot;", "e", "@-@", "commerce", "&quot;", "!"))
    assertTrue(decoded.contains("hello world,"))
    assertTrue(decoded.contains("don't"))
    assertTrue(decoded.contains("e-commerce"))
    bpeFile.delete()
  }

  @Test
  fun `ArgosModelRepository extracts model weights, skips stanza, blocks Zip Slip, and deletes extracted dirs`() = runBlocking {
    val repo = ArgosModelRepository(context)
    val packId = "argos-ar_en"
    val modelFile = File(context.filesDir, "argos_models/$packId.argosmodel").apply {
      parentFile?.mkdirs()
    }

    ZipOutputStream(modelFile.outputStream()).use { zos ->
      zos.putNextEntry(ZipEntry("ar_en/metadata.json"))
      zos.write("""{"package_version":"1.0","from_code":"ar","to_code":"en"}""".toByteArray())
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("ar_en/sentencepiece.model"))
      zos.write(byteArrayOf(1, 2, 3, 4))
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("ar_en/model/model.bin"))
      zos.write(byteArrayOf(5, 6, 7, 8))
      zos.closeEntry()

      zos.putNextEntry(ZipEntry("ar_en/stanza/ar/tokenize/padt.pt"))
      zos.write(byteArrayOf(9, 10, 11))
      zos.closeEntry()
    }

    val extracted = repo.ensureModelExtracted(packId)
    assertTrue(File(extracted.modelDir, "model.bin").exists())
    assertNotNull(extracted.sentencePieceFile)
    assertTrue(extracted.sentencePieceFile!!.exists())
    val stanzaDir = File(context.filesDir, "argos_extracted/$packId/ar_en/stanza")
    assertFalse("Stanza PyTorch weights should be skipped on extraction", stanzaDir.exists())

    // Verify Zip Slip archive is rejected
    val evilZip = File(context.cacheDir, "evil.argosmodel")
    ZipOutputStream(evilZip.outputStream()).use { zos ->
      zos.putNextEntry(ZipEntry("../../outside.txt"))
      zos.write("pwn".toByteArray())
      zos.closeEntry()
    }
    val zipSlipBlocked = runCatching { repo.extractArchiveToDir("evil-pack", evilZip) }.isFailure
    assertTrue("Zip Slip traversal must be blocked", zipSlipBlocked)
    evilZip.delete()

    repo.deleteModel(packId)
    assertFalse(modelFile.exists())
    assertFalse(File(context.filesDir, "argos_extracted/$packId").exists())
  }

  @Test
  fun `ArgosOfflineTranslationEngine runs direct SentencePiece and 2-step BPE pivot via native backend`() = runBlocking {
    val repo = ArgosModelRepository(context)

    val arEnZip = File(context.filesDir, "argos_models/argos-ar_en.argosmodel").apply {
      parentFile?.mkdirs()
    }
    ZipOutputStream(arEnZip.outputStream()).use { zos ->
      zos.putNextEntry(ZipEntry("ar_en/metadata.json"))
      zos.write("""{"package_version":"1.0","from_code":"ar","to_code":"en"}""".toByteArray())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("ar_en/sentencepiece.model"))
      zos.write(byteArrayOf(1, 2, 3))
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("ar_en/model/model.bin"))
      zos.write(byteArrayOf(4, 5, 6))
      zos.closeEntry()
    }

    val enIdZip = File(context.filesDir, "argos_models/argos-en_id.argosmodel")
    ZipOutputStream(enIdZip.outputStream()).use { zos ->
      zos.putNextEntry(ZipEntry("translate-en_id-1_9/metadata.json"))
      zos.write("""{"package_version":"1.9","from_code":"en","to_code":"id"}""".toByteArray())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("translate-en_id-1_9/bpe.model"))
      zos.write("#version: 0.2\nh e\nhe l\nhel l\nhell o</w>\n".toByteArray())
      zos.closeEntry()
      zos.putNextEntry(ZipEntry("translate-en_id-1_9/model/model.bin"))
      zos.write(byteArrayOf(7, 8, 9))
      zos.closeEntry()
    }

    repo.refreshLocalFileStates()

    val releaseFlags = mutableListOf<Boolean>()
    val loadedModels = mutableListOf<String>()
    val fakeBackend =
      object : ArgosNativeBackend {
        override val isAvailable: Boolean = true
        override val loadErrorMessage: String? = null
        var unloadCount = 0

        override fun encodeSentencePiece(spmModelPath: String, sentences: List<String>): List<List<String>> =
          sentences.map { listOf("▁مرحبا") }

        override fun decodeSentencePiece(spmModelPath: String, tokenBatches: List<List<String>>): List<String> =
          tokenBatches.map { it.joinToString("").replace("▁", " ").trim() }

        override fun translateBatch(
          modelDirPath: String,
          tokenBatches: List<List<String>>,
          targetPrefix: String,
          beamSize: Int,
          lengthPenalty: Float,
          releaseAfter: Boolean,
        ): List<List<String>> {
          loadedModels += modelDirPath
          releaseFlags += releaseAfter
          return if (modelDirPath.contains("argos-ar_en")) {
            tokenBatches.map { listOf("▁hello") }
          } else {
            tokenBatches.map { listOf("halo") }
          }
        }

        override fun unloadAll() {
          unloadCount++
        }
      }

    val engine =
      ArgosOfflineTranslationEngine(
        argosRepo = repo,
        libreClient = LibreTranslateClient(),
        nativeBackend = fakeBackend,
      )

    // 1. Direct ar -> en via SentencePiece
    val direct =
      engine.translate(
        text = "مرحبا",
        source = AppLanguage.ARABIC,
        target = AppLanguage.ENGLISH,
        style = TranslationStyle.NATURAL,
        enableTwoStepPivot = true,
        releaseMemoryAfter = false,
      )
    assertEquals("hello", direct.translatedText)
    assertFalse(direct.isPivotTranslation)
    assertEquals(TranslationMode.OFFLINE, direct.modeUsed)

    // 2. Two-step pivot ar -> en -> id (SentencePiece then BPE)
    val pivot =
      engine.translate(
        text = "مرحبا",
        source = AppLanguage.ARABIC,
        target = AppLanguage.INDONESIAN,
        style = TranslationStyle.NATURAL,
        enableTwoStepPivot = true,
        releaseMemoryAfter = true,
      )
    assertTrue(pivot.isPivotTranslation)
    assertEquals("hello", pivot.intermediateEnglishText)
    assertEquals("halo", pivot.translatedText)
    assertEquals("ar → en → id", pivot.pivotRouteLabel)
    assertTrue("Step 1 must unload weights before Step 2", releaseFlags[1])
    assertTrue("Step 2 must honor releaseMemoryAfter", releaseFlags[2])

    // 3. Missing pair throws MissingOfflineModelException cleanly
    val missingEx =
      runCatching {
        engine.translate(
          text = "Halo",
          source = AppLanguage.INDONESIAN,
          target = AppLanguage.ENGLISH,
          style = TranslationStyle.NATURAL,
          enableTwoStepPivot = true,
          releaseMemoryAfter = false,
        )
      }.exceptionOrNull()
    assertTrue(missingEx is MissingOfflineModelException)

    repo.deleteModel("argos-ar_en")
    repo.deleteModel("argos-en_id")
  }

  @Test
  fun `ArgosOfflineTranslationEngine uses adaptive beam sizing and L1 cache for instant repeats`() =
    runBlocking {
      val repo = ArgosModelRepository(context)
      val arEnZip =
        File(context.filesDir, "argos_models/argos-ar_en.argosmodel").apply {
          parentFile?.mkdirs()
        }
      ZipOutputStream(arEnZip.outputStream()).use { zos ->
        zos.putNextEntry(ZipEntry("ar_en/metadata.json"))
        zos.write("""{"package_version":"1.0","from_code":"ar","to_code":"en"}""".toByteArray())
        zos.closeEntry()
        zos.putNextEntry(ZipEntry("ar_en/sentencepiece.model"))
        zos.write(byteArrayOf(1, 2, 3))
        zos.closeEntry()
        zos.putNextEntry(ZipEntry("ar_en/model/model.bin"))
        zos.write(byteArrayOf(4, 5, 6))
        zos.closeEntry()
      }
      repo.refreshLocalFileStates()

      val recordedBeams = mutableListOf<Int>()
      val fakeBackend =
        object : ArgosNativeBackend {
          override val isAvailable: Boolean = true
          override val loadErrorMessage: String? = null

          override fun encodeSentencePiece(spmModelPath: String, sentences: List<String>) =
            sentences.map { listOf("▁مرحبا") }

          override fun decodeSentencePiece(spmModelPath: String, tokenBatches: List<List<String>>) =
            tokenBatches.map { "hello there" }

          override fun translateBatch(
            modelDirPath: String,
            tokenBatches: List<List<String>>,
            targetPrefix: String,
            beamSize: Int,
            lengthPenalty: Float,
            releaseAfter: Boolean,
          ): List<List<String>> {
            recordedBeams += beamSize
            return tokenBatches.map { listOf("▁hello") }
          }

          override fun unloadAll() {}
        }

      assertEquals(2, ArgosOfflineTranslationEngine.selectOptimalBeamSize(25, isIntermediatePivot = false))
      assertEquals(2, ArgosOfflineTranslationEngine.selectOptimalBeamSize(500, isIntermediatePivot = true))
      assertEquals(3, ArgosOfflineTranslationEngine.selectOptimalBeamSize(260, isIntermediatePivot = false))
      assertEquals(4, ArgosOfflineTranslationEngine.selectOptimalBeamSize(650, isIntermediatePivot = false))

      val engine =
        ArgosOfflineTranslationEngine(
          argosRepo = repo,
          libreClient = LibreTranslateClient(),
          nativeBackend = fakeBackend,
        )

      val first =
        engine.translate(
          text = "مرحبا بك",
          source = AppLanguage.ARABIC,
          target = AppLanguage.ENGLISH,
          style = TranslationStyle.NATURAL,
          enableTwoStepPivot = true,
          releaseMemoryAfter = false,
        )
      assertFalse(first.fromCache)
      assertEquals(1, recordedBeams.size)
      assertEquals(2, recordedBeams[0])

      // Repeated phrase must hit L1 cache without calling native translateBatch a second time
      val second =
        engine.translate(
          text = "مرحبا بك",
          source = AppLanguage.ARABIC,
          target = AppLanguage.ENGLISH,
          style = TranslationStyle.NATURAL,
          enableTwoStepPivot = true,
          releaseMemoryAfter = false,
        )
      assertTrue(second.fromCache)
      assertEquals("hello there", second.translatedText)
      assertEquals(1, recordedBeams.size)

      repo.deleteModel("argos-ar_en")
    }
}
