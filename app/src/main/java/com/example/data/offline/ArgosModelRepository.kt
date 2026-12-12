package com.example.data.offline

import android.content.Context
import com.example.domain.model.AppLanguage
import com.example.domain.model.CorruptedModelException
import com.example.domain.model.ModelDownloadStatus
import com.example.domain.model.OfflineBackendType
import com.example.domain.model.OfflineModelPack
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

data class ExtractedArgosPackage(
  val packId: String,
  val modelDir: File,
  val sentencePieceFile: File?,
  val bpeModelFile: File?,
  val targetPrefix: String = "",
)

object ArgosRuntimeInspector {
  val isNativeCTranslate2Bundled: Boolean
    get() = ArgosNativeBridge.isAvailable

  fun runtimeSummary(): String =
    if (isNativeCTranslate2Bundled) {
      "Embedded CTranslate2 + SentencePiece/BPE engine active on-device (100% offline)."
    } else {
      val detail = ArgosNativeBridge.loadErrorMessage?.let { " ($it)" }.orEmpty()
      "Embedded CTranslate2 native library unavailable$detail. Local LibreTranslate (127.0.0.1:5000) fallback active."
    }
}

/**
 * Manages Argos Translate (.argosmodel) package discovery from argosopentech/argospm-index,
 * resumable HTTP Range downloads with live download rate (bytes/s), percentage, ETA,
 * ZIP/SHA-256 integrity verification, and language-pack deletion.
 */
class ArgosModelRepository(
  context: Context,
  private val httpClient: OkHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build(),
) {
  private val modelsDir = File(context.filesDir, "argos_models").apply { mkdirs() }
  private val extractedDir = File(context.filesDir, "argos_extracted").apply { mkdirs() }
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeDownloadIds = ConcurrentHashMap.newKeySet<String>()
  private val pausedFlags = ConcurrentHashMap<String, Boolean>()
  private val syncMutex = Mutex()
  private val extractMutex = Mutex()
  private val extractedCache = ConcurrentHashMap<String, ExtractedArgosPackage>()

  private val _packs = MutableStateFlow(createCuratedCatalog())
  val packs: StateFlow<List<OfflineModelPack>> = _packs.asStateFlow()

  private val json = Json { ignoreUnknownKeys = true }
  @Volatile private var hasSyncedRemoteIndex = false

  init {
    refreshLocalFileStates()
  }

  fun refreshLocalFileStates() {
    _packs.update { current ->
      current.map { pack ->
        if (
          pack.id in activeDownloadIds ||
            pack.status == ModelDownloadStatus.DOWNLOADING ||
            pack.status == ModelDownloadStatus.VERIFYING
        ) {
          return@map pack
        }
        val file = modelFileFor(pack.id)
        val partFile = partialFileFor(pack.id)
        when {
          file.exists() && file.length() > 0L -> {
            val zipOk = validateArgosArchive(file)
            val hashOk =
              pack.sha256Expected.isBlank() ||
                Sha256Verifier.verifyFile(file, pack.sha256Expected)
            val verified = zipOk && hashOk
            pack.copy(
              downloadedBytes = file.length(),
              estimatedSizeBytes = maxOf(pack.estimatedSizeBytes, file.length()),
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = 0L,
              archiveVerified = zipOk,
              status = if (verified) ModelDownloadStatus.INSTALLED else ModelDownloadStatus.CORRUPTED,
              isHealthy = verified,
              healthStatusLabel =
                if (verified) "Installed & Verified" else "Corrupted (.argosmodel check failed)",
              sha256Actual = runCatching { Sha256Verifier.computeSha256(file) }.getOrNull(),
            )
          }
          partFile.exists() && partFile.length() > 0L -> {
            val partLen = partFile.length()
            val est = maxOf(pack.estimatedSizeBytes, partLen)
            val pct = if (est > 0L) ((partLen * 100L) / est).toInt().coerceIn(0, 100) else 0
            pack.copy(
              downloadedBytes = partLen,
              estimatedSizeBytes = est,
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = null,
              status = ModelDownloadStatus.PAUSED,
              isHealthy = true,
              healthStatusLabel = "Paused ($pct%)",
            )
          }
          pack.status == ModelDownloadStatus.ERROR || pack.status == ModelDownloadStatus.CORRUPTED ->
            pack
          else ->
            pack.copy(
              downloadedBytes = 0L,
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = null,
              archiveVerified = false,
              status = ModelDownloadStatus.NOT_INSTALLED,
              isHealthy = true,
              healthStatusLabel = "Not installed",
              sha256Actual = null,
            )
        }
      }
    }
  }

  fun getInstalledLanguages(): Set<AppLanguage> {
    val installedPacks =
      _packs.value.filter { it.status == ModelDownloadStatus.INSTALLED }.map { it.sourceCode to it.targetCode }.toSet()
    val result = mutableSetOf<AppLanguage>()
    if (("ar" to "en") in installedPacks && ("en" to "ar") in installedPacks) {
      result += AppLanguage.ARABIC
      result += AppLanguage.ENGLISH
    }
    if (("id" to "en") in installedPacks && ("en" to "id") in installedPacks) {
      result += AppLanguage.INDONESIAN
      result += AppLanguage.ENGLISH
    }
    return result
  }

  fun getInstalledPairCodes(): Set<Pair<String, String>> =
    _packs.value
      .filter { it.status == ModelDownloadStatus.INSTALLED }
      .map { it.sourceCode to it.targetCode }
      .toSet()

  fun requiredPacksForLanguage(language: AppLanguage): List<String> =
    when (language) {
      AppLanguage.ARABIC -> listOf("argos-ar_en", "argos-en_ar")
      AppLanguage.INDONESIAN -> listOf("argos-id_en", "argos-en_id")
      AppLanguage.ENGLISH -> listOf("argos-ar_en", "argos-en_ar", "argos-id_en", "argos-en_id")
    }

  /**
   * Syncs package URLs & versions directly from official Argos Translate index (`argospm-index/main/index.json`).
   */
  suspend fun syncWithArgosIndex(): Result<Int> =
    withContext(Dispatchers.IO) {
      syncMutex.withLock {
        runCatching {
          val request =
            Request.Builder()
              .url(ARGOS_INDEX_URL)
              .header("User-Agent", USER_AGENT)
              .get()
              .build()
          val bodyText =
            httpClient.newCall(request).execute().use { response ->
              if (!response.isSuccessful) {
                error("Argos index returned HTTP ${response.code}")
              }
              response.body?.string().orEmpty()
            }
          val parsed = parseArgosIndexJson(bodyText)
          if (parsed.isNotEmpty()) {
            hasSyncedRemoteIndex = true
            _packs.update { existing ->
              existing.map { pack ->
                val updated = parsed[pack.id]
                if (updated != null) {
                  pack.copy(
                    packageCode = updated.packageCode,
                    title = updated.title,
                    subtitle = updated.subtitle,
                    packageVersion = updated.packageVersion,
                    argosVersion = updated.argosVersion,
                    downloadUrl = updated.downloadUrl,
                    downloadUrls = updated.downloadUrls,
                    compatibilityNote = updated.compatibilityNote,
                  )
                } else pack
              }
            }
            refreshLocalFileStates()
          }
          parsed.size
        }
      }
    }

  internal fun parseArgosIndexJson(rawJson: String): Map<String, OfflineModelPack> {
    if (rawJson.isBlank()) return emptyMap()
    val array = json.parseToJsonElement(rawJson).jsonArray
    val targetPairs = setOf("ar_en", "en_ar", "id_en", "en_id")
    val updates = mutableMapOf<String, OfflineModelPack>()

    for (item in array) {
      val obj = item.jsonObject
      val fromCode = obj["from_code"]?.jsonPrimitive?.content ?: continue
      val toCode = obj["to_code"]?.jsonPrimitive?.content ?: continue
      val pairKey = "${fromCode}_$toCode"
      if (pairKey !in targetPairs) continue

      val rawLinks = obj["links"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
      val mirrors = expandAndPrioritizeMirrors(rawLinks)
      val primaryUrl = mirrors.firstOrNull() ?: continue
      val pkgVersion = obj["package_version"]?.jsonPrimitive?.content ?: "1.0"
      val argosVersion = obj["argos_version"]?.jsonPrimitive?.content ?: "1.0"
      val code = obj["code"]?.jsonPrimitive?.content ?: "translate-$pairKey"
      val packId = "argos-$pairKey"

      val existing = updates[packId]
      if (existing != null && compareVersions(existing.packageVersion, pkgVersion) >= 0) {
        continue
      }

      updates[packId] =
        OfflineModelPack(
          id = packId,
          packageCode = code,
          title = "Argos ${fromCode.uppercase()} → ${toCode.uppercase()}",
          subtitle = "Argos Translate v$pkgVersion (LibreTranslate OpenNMT/CTranslate2)",
          engineType = OfflineBackendType.ARGOS_TRANSLATE,
          sourceCode = fromCode,
          targetCode = toCode,
          packageVersion = pkgVersion,
          argosVersion = argosVersion,
          estimatedSizeBytes = DEFAULT_SIZES[packId] ?: 92_000_000L,
          downloadUrl = primaryUrl,
          downloadUrls = mirrors,
          compatibilityNote = "argospm-index v$pkgVersion • LibreTranslate compatible",
        )
    }
    return updates
  }

  /**
   * Downloads or resumes an `.argosmodel` package using HTTP Range headers,
   * automatically syncing `argospm-index` if needed and failing over across healthy mirrors.
   */
  suspend fun downloadOrResume(packId: String): Result<OfflineModelPack> =
    withContext(Dispatchers.IO) {
      if (!activeDownloadIds.add(packId)) {
        return@withContext Result.success(
          _packs.value.firstOrNull { it.id == packId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown Argos model: $packId"))
        )
      }
      try {
        var pack =
          _packs.value.firstOrNull { it.id == packId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown Argos model: $packId"))
        val initialMirrors = pack.effectiveDownloadUrls()
        if (initialMirrors.isEmpty()) {
          return@withContext Result.failure(IllegalStateException("Missing Argos package URL."))
        }

        val isLocalTestMirror =
          initialMirrors.any { it.contains("127.0.0.1") || it.contains("localhost") }
        if (!isLocalTestMirror && !hasSyncedRemoteIndex) {
          updatePack(packId) {
            it.copy(
              status = ModelDownloadStatus.DOWNLOADING,
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = null,
              isHealthy = true,
              healthStatusLabel = "Syncing Argos index...",
              errorMessage = null,
            )
          }
          syncWithArgosIndex()
          pack = _packs.value.firstOrNull { it.id == packId } ?: pack
        }

        val mirrors = expandAndPrioritizeMirrors(pack.effectiveDownloadUrls())
        if (mirrors.isEmpty()) {
          return@withContext Result.failure(IllegalStateException("No valid HTTP mirror found for $packId."))
        }

        pausedFlags[packId] = false
        val partFile = partialFileFor(packId)
        val finalFile = modelFileFor(packId)
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        updatePack(packId) {
          it.copy(
            status = ModelDownloadStatus.DOWNLOADING,
            downloadedBytes = existingBytes,
            downloadSpeedBytesPerSec = 0L,
            etaSeconds = null,
            isHealthy = true,
            healthStatusLabel = "Connecting to Argos mirror...",
            errorMessage = null,
          )
        }

        runCatching {
          var lastMirrorError: Throwable? = null
          var downloadSucceeded = false

          for ((mirrorIndex, mirrorUrl) in mirrors.withIndex()) {
            if (mirrorIndex > 0) {
              // Avoid splicing partial bytes across different mirror hosts
              if (partFile.exists()) partFile.delete()
              updatePack(packId) {
                it.copy(
                  status = ModelDownloadStatus.DOWNLOADING,
                  downloadedBytes = 0L,
                  isHealthy = true,
                  healthStatusLabel = "Switching to mirror ${mirrorIndex + 1}/${mirrors.size}...",
                )
              }
            }
            try {
              var retryCleanWithoutRange = false
              for (attempt in 0..1) {
                val resumeOffset =
                  if (!retryCleanWithoutRange && partFile.exists()) partFile.length() else 0L
                val reqBuilder =
                  Request.Builder()
                    .url(mirrorUrl)
                    .header("User-Agent", USER_AGENT)
                    .get()
                if (resumeOffset > 0L) {
                  reqBuilder.addHeader("Range", "bytes=$resumeOffset-")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                  if (response.code == 416 && resumeOffset > 0L && attempt == 0) {
                    if (partFile.exists()) partFile.delete()
                    retryCleanWithoutRange = true
                    return@use
                  }
                  if (!response.isSuccessful && response.code != 206) {
                    error("HTTP ${response.code}: ${response.message.ifBlank { "Server rejected download" }}")
                  }
                  val isAppend = response.code == 206 && resumeOffset > 0L
                  val body = response.body ?: error("Empty response body from server")
                  val totalSize =
                    if (isAppend) resumeOffset + body.contentLength().coerceAtLeast(0L)
                    else body.contentLength().takeIf { it > 0L } ?: pack.estimatedSizeBytes

                  if (!isAppend && partFile.exists()) {
                    partFile.delete()
                  }

                  RandomAccessFile(partFile, "rw").use { raf ->
                    if (isAppend) raf.seek(resumeOffset)
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = if (isAppend) resumeOffset else 0L
                    var windowStartNs = System.nanoTime()
                    var windowBytes = 0L
                    var smoothedSpeed = 0L

                    body.byteStream().use { input ->
                      while (true) {
                        if (pausedFlags[packId] == true) {
                          updatePack(packId) {
                            val est = maxOf(it.estimatedSizeBytes, downloaded)
                            val pct = if (est > 0L) ((downloaded * 100L) / est).toInt().coerceIn(0, 100) else 0
                            it.copy(
                              status = ModelDownloadStatus.PAUSED,
                              downloadedBytes = downloaded,
                              estimatedSizeBytes = est,
                              downloadSpeedBytesPerSec = 0L,
                              etaSeconds = null,
                              isHealthy = true,
                              healthStatusLabel = "Paused ($pct%)",
                            )
                          }
                          return@runCatching _packs.value.first { p -> p.id == packId }
                        }

                        val read = input.read(buffer)
                        if (read <= 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        windowBytes += read

                        val nowNs = System.nanoTime()
                        val elapsedNs = (nowNs - windowStartNs).coerceAtLeast(1L)
                        val elapsedMs = elapsedNs / 1_000_000L
                        if (elapsedMs >= 300L || downloaded >= totalSize) {
                          val instantSpeed = (windowBytes * 1_000_000_000L) / elapsedNs
                          smoothedSpeed =
                            if (smoothedSpeed == 0L) instantSpeed
                            else ((smoothedSpeed * 7L) + (instantSpeed * 3L)) / 10L
                          val remainingBytes = (totalSize - downloaded).coerceAtLeast(0L)
                          val etaSec =
                            if (smoothedSpeed > 0L) remainingBytes / smoothedSpeed else null

                          updatePack(packId) {
                            val est = maxOf(it.estimatedSizeBytes, totalSize)
                            val pct = if (est > 0L) ((downloaded * 100L) / est).toInt().coerceIn(0, 100) else 0
                            it.copy(
                              status = ModelDownloadStatus.DOWNLOADING,
                              downloadedBytes = downloaded,
                              estimatedSizeBytes = est,
                              downloadSpeedBytesPerSec = smoothedSpeed,
                              etaSeconds = etaSec,
                              isHealthy = true,
                              healthStatusLabel = "Working • $pct%",
                            )
                          }
                          windowStartNs = nowNs
                          windowBytes = 0L
                        }
                      }
                    }
                  }
                  downloadSucceeded = true
                }
                if (downloadSucceeded || !retryCleanWithoutRange) break
              }
              if (downloadSucceeded) break
            } catch (err: Exception) {
              lastMirrorError = err
            }
          }

          if (!downloadSucceeded) {
            throw (lastMirrorError ?: IllegalStateException("All Argos mirrors failed for $packId"))
          }

        // Verify ZIP archive structure + SHA-256 integrity
        updatePack(packId) {
          it.copy(
            status = ModelDownloadStatus.VERIFYING,
            downloadSpeedBytesPerSec = 0L,
            etaSeconds = 0L,
            isHealthy = true,
            healthStatusLabel = "Verifying .argosmodel ZIP & SHA-256...",
          )
        }

        val zipValid = validateArgosArchive(partFile)
        val actualHash = Sha256Verifier.computeSha256(partFile)
        val hashValid =
          pack.sha256Expected.isBlank() ||
            actualHash.equals(pack.sha256Expected, ignoreCase = true)

        if (!zipValid || !hashValid) {
          partFile.delete()
          val reason =
            when {
              !hashValid ->
                "SHA-256 mismatch: expected ${pack.sha256Expected.take(12)}…, got ${actualHash.take(12)}…"
              else -> "Invalid .argosmodel ZIP archive (missing model weights/metadata)"
            }
          updatePack(packId) {
            it.copy(
              status = ModelDownloadStatus.CORRUPTED,
              sha256Actual = actualHash,
              downloadedBytes = 0L,
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = null,
              archiveVerified = false,
              isHealthy = false,
              healthStatusLabel = "Failed: Corrupted package",
              errorMessage = reason,
            )
          }
          throw CorruptedModelException(modelId = packId, message = reason)
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
          partFile.copyTo(finalFile, overwrite = true)
          partFile.delete()
        }

        // Pre-unpack .argosmodel weights & tokenizer so offline translation is immediate
        runCatching { extractArchiveToDir(packId, finalFile) }

        val completed =
          pack.copy(
            status = ModelDownloadStatus.INSTALLED,
            downloadedBytes = finalFile.length(),
            estimatedSizeBytes = finalFile.length(),
            downloadSpeedBytesPerSec = 0L,
            etaSeconds = 0L,
            sha256Actual = actualHash,
            archiveVerified = true,
            isHealthy = true,
            healthStatusLabel = "Installed & Verified",
            errorMessage = null,
          )
        updatePack(packId) { completed }
        completed
      }.onFailure { err ->
        if (err !is CorruptedModelException) {
          updatePack(packId) {
            it.copy(
              status = ModelDownloadStatus.ERROR,
              downloadSpeedBytesPerSec = 0L,
              etaSeconds = null,
              isHealthy = false,
              healthStatusLabel = "Download Failed",
              errorMessage = err.message ?: "Network or I/O error during download",
            )
          }
        }
        }
      } finally {
        activeDownloadIds.remove(packId)
      }
    }

  fun pauseDownload(packId: String) {
    pausedFlags[packId] = true
    updatePack(packId) {
      if (it.status == ModelDownloadStatus.DOWNLOADING) {
        it.copy(
          status = ModelDownloadStatus.PAUSED,
          downloadSpeedBytesPerSec = 0L,
          etaSeconds = null,
          isHealthy = true,
          healthStatusLabel = "Paused (${it.progressPercent}%)",
        )
      } else it
    }
  }

  fun deleteModel(packId: String) {
    pausedFlags[packId] = true
    activeJobs.remove(packId)?.cancel()
    extractedCache.remove(packId)
    ArgosNativeBridge.unloadAll()
    modelFileFor(packId).delete()
    partialFileFor(packId).delete()
    extractedDirFor(packId).deleteRecursively()
    updatePack(packId) {
      it.copy(
        status = ModelDownloadStatus.NOT_INSTALLED,
        downloadedBytes = 0L,
        downloadSpeedBytesPerSec = 0L,
        etaSeconds = null,
        sha256Actual = null,
        archiveVerified = false,
        isHealthy = true,
        healthStatusLabel = "Not installed",
        errorMessage = null,
      )
    }
  }

  /**
   * Ensures a downloaded `.argosmodel` archive is extracted on disk and returns paths to
   * its CTranslate2 `model/` directory and `sentencepiece.model` / `bpe.model` tokenizer.
   * Works transparently even for packages downloaded in prior app versions.
   */
  suspend fun ensureModelExtracted(packId: String): ExtractedArgosPackage {
    extractedCache[packId]?.let { cached ->
      if (cached.modelDir.exists()) return cached
      extractedCache.remove(packId)
    }
    return withContext(Dispatchers.IO) {
      extractMutex.withLock {
        extractedCache[packId]?.let { cached ->
          if (cached.modelDir.exists()) return@withLock cached
        }
        val archive = modelFileFor(packId)
        require(archive.exists() && archive.length() > 0L) {
          "Missing downloaded archive for $packId"
        }
        extractArchiveToDir(packId, archive).also { extractedCache[packId] = it }
      }
    }
  }

  internal fun extractArchiveToDir(packId: String, archiveFile: File): ExtractedArgosPackage {
    val targetRoot = extractedDirFor(packId)
    val stamp = "${archiveFile.length()}:${archiveFile.lastModified()}"
    val stampFile = File(targetRoot, ".extracted_stamp")

    if (stampFile.exists() && stampFile.readText().trim() == stamp) {
      locateExtractedPackage(packId, targetRoot)?.let {
        extractedCache[packId] = it
        return it
      }
    }

    val staging = File(extractedDir, "${packId}_staging_${System.currentTimeMillis()}")
    if (staging.exists()) staging.deleteRecursively()
    staging.mkdirs()

    try {
      val canonicalStaging = staging.canonicalPath + File.separator
      ZipInputStream(archiveFile.inputStream().buffered()).use { zis ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
          val entry = zis.nextEntry ?: break
          val normalizedName = entry.name.replace('\\', '/')
          // Skip heavy Python PyTorch stanza/minisbd folders not needed by Android CTranslate2
          if (normalizedName.contains("/stanza/") || normalizedName.startsWith("stanza/")) {
            zis.closeEntry()
            continue
          }
          val outFile = File(staging, normalizedName).canonicalFile
          if (!outFile.path.startsWith(canonicalStaging) && outFile.path != staging.canonicalPath) {
            throw SecurityException("Blocked unsafe ZIP entry path: ${entry.name}")
          }
          if (entry.isDirectory) {
            outFile.mkdirs()
          } else {
            outFile.parentFile?.mkdirs()
            outFile.outputStream().buffered().use { out ->
              while (true) {
                val read = zis.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
              }
            }
          }
          zis.closeEntry()
        }
      }

      val resolved =
        locateExtractedPackage(packId, staging)
          ?: throw IllegalStateException("Extracted archive $packId is missing model.bin or tokenizer")

      if (targetRoot.exists()) targetRoot.deleteRecursively()
      if (!staging.renameTo(targetRoot)) {
        staging.copyRecursively(targetRoot, overwrite = true)
        staging.deleteRecursively()
      }
      File(targetRoot, ".extracted_stamp").writeText(stamp)
      return locateExtractedPackage(packId, targetRoot) ?: resolved
    } catch (t: Throwable) {
      staging.deleteRecursively()
      throw t
    }
  }

  private fun locateExtractedPackage(packId: String, rootDir: File): ExtractedArgosPackage? {
    if (!rootDir.exists()) return null
    val allFiles = rootDir.walkTopDown().filter { it.isFile }.toList()
    val modelBin = allFiles.firstOrNull { it.name == "model.bin" } ?: return null
    val modelDir = modelBin.parentFile ?: return null
    val spmFile = allFiles.firstOrNull { it.name == "sentencepiece.model" }
    val bpeFile = allFiles.firstOrNull { it.name == "bpe.model" }
    if (spmFile == null && bpeFile == null) return null

    var targetPrefix = ""
    val metaFile = allFiles.firstOrNull { it.name == "metadata.json" }
    if (metaFile != null) {
      runCatching {
        val obj = json.parseToJsonElement(metaFile.readText()).jsonObject
        targetPrefix = obj["target_prefix"]?.jsonPrimitive?.content.orEmpty()
      }
    }
    return ExtractedArgosPackage(
      packId = packId,
      modelDir = modelDir,
      sentencePieceFile = spmFile,
      bpeModelFile = bpeFile,
      targetPrefix = targetPrefix,
    )
  }

  fun verifyInstalledModel(packId: String): Boolean {
    val pack = _packs.value.firstOrNull { it.id == packId } ?: return false
    val file = modelFileFor(packId)
    val zipOk = validateArgosArchive(file)
    val hashOk =
      pack.sha256Expected.isBlank() || Sha256Verifier.verifyFile(file, pack.sha256Expected)
    val ok = file.exists() && zipOk && hashOk
    updatePack(packId) {
      it.copy(
        status = if (ok) ModelDownloadStatus.INSTALLED else ModelDownloadStatus.CORRUPTED,
        archiveVerified = zipOk,
        isHealthy = ok,
        healthStatusLabel = if (ok) "Installed & Verified" else "Verification Failed",
        sha256Actual = if (file.exists()) runCatching { Sha256Verifier.computeSha256(file) }.getOrNull() else null,
      )
    }
    return ok
  }

  /**
   * Validates that a file is a valid `.argosmodel` ZIP archive containing Argos metadata or model files.
   */
  internal fun validateArgosArchive(file: File): Boolean {
    if (!file.exists() || !file.isFile || file.length() < 4L) return false
    return runCatching {
      ZipInputStream(file.inputStream().buffered()).use { zis ->
        var hasEntries = false
        var hasArgosPayload = false
        while (true) {
          val entry = zis.nextEntry ?: break
          hasEntries = true
          val name = entry.name.lowercase()
          if (
            name.endsWith("metadata.json") ||
              name.endsWith("model.bin") ||
              name.endsWith("sentencepiece.model") ||
              name.contains("model/")
          ) {
            hasArgosPayload = true
            break
          }
        }
        hasEntries && hasArgosPayload
      }
    }.getOrDefault(false)
  }

  @androidx.annotation.VisibleForTesting
  internal fun registerPackForTest(pack: OfflineModelPack) {
    _packs.update { list ->
      val filtered = list.filterNot { it.id == pack.id }
      filtered + pack
    }
    refreshLocalFileStates()
  }

  private fun modelFileFor(packId: String): File = File(modelsDir, "$packId.argosmodel")

  private fun partialFileFor(packId: String): File = File(modelsDir, "$packId.argosmodel.part")

  private fun extractedDirFor(packId: String): File = File(extractedDir, packId)

  private fun updatePack(packId: String, transform: (OfflineModelPack) -> OfflineModelPack) {
    _packs.update { list -> list.map { if (it.id == packId) transform(it) else it } }
  }

  companion object {
    const val ARGOS_INDEX_URL =
      "https://raw.githubusercontent.com/argosopentech/argospm-index/main/index.json"

    private const val USER_AGENT = "AlawniTranslator/1.0 (Android)"
    private const val PRIMARY_MIRROR_BASE = "https://data.argosopentech.com/argospm/v1/"
    private const val SECONDARY_R2_MIRROR_BASE =
      "https://pub-dbae765fb25a4114aac1c88b90e94178.r2.dev/v1/"

    private val DEFAULT_SIZES =
      mapOf(
        "argos-ar_en" to 88_000_000L,
        "argos-en_ar" to 91_000_000L,
        "argos-id_en" to 84_000_000L,
        "argos-en_id" to 86_000_000L,
      )

    /**
     * Converts index links into prioritized HTTP(S) mirrors.
     * Legacy `argos-net.com` URLs fail DNS resolution, so any `.argosmodel` link
     * is automatically backed by `data.argosopentech.com/argospm/v1/` and
     * `pub-dbae765fb25a4114aac1c88b90e94178.r2.dev/v1/` in failover order.
     */
    internal fun expandAndPrioritizeMirrors(rawLinks: List<String>): List<String> {
      val httpLinks =
        rawLinks.map { it.trim() }.filter { it.startsWith("https://") || it.startsWith("http://") }
      val expanded = mutableListOf<String>()
      val deprioritized = mutableListOf<String>()

      for (link in httpLinks) {
        val lower = link.lowercase()
        val fileName = link.substringAfterLast("/")
        val isRemoteArgosFile =
          fileName.endsWith(".argosmodel") &&
            !lower.contains("127.0.0.1") &&
            !lower.contains("localhost") &&
            !lower.contains(".localhost")

        if (lower.contains("argos-net.com")) {
          if (isRemoteArgosFile) {
            expanded += "$PRIMARY_MIRROR_BASE$fileName"
            expanded += "$SECONDARY_R2_MIRROR_BASE$fileName"
          }
          deprioritized += link
        } else {
          expanded += link
          if (isRemoteArgosFile) {
            expanded += "$PRIMARY_MIRROR_BASE$fileName"
            expanded += "$SECONDARY_R2_MIRROR_BASE$fileName"
          }
        }
      }
      return (expanded + deprioritized).distinct()
    }

    internal fun compareVersions(a: String, b: String): Int {
      val partsA = a.split(".").map { it.toIntOrNull() ?: 0 }
      val partsB = b.split(".").map { it.toIntOrNull() ?: 0 }
      val maxLen = maxOf(partsA.size, partsB.size)
      for (i in 0 until maxLen) {
        val va = partsA.getOrElse(i) { 0 }
        val vb = partsB.getOrElse(i) { 0 }
        if (va != vb) return va.compareTo(vb)
      }
      return 0
    }

    private fun curatedMirrorsFor(fileName: String): List<String> =
      listOf("$PRIMARY_MIRROR_BASE$fileName", "$SECONDARY_R2_MIRROR_BASE$fileName")

    fun createCuratedCatalog(): List<OfflineModelPack> =
      listOf(
        OfflineModelPack(
          id = "argos-ar_en",
          packageCode = "translate-ar_en",
          title = "Argos AR → EN (العربية ← الإنجليزية)",
          subtitle = "Argos Translate v1.0 • LibreTranslate Engine",
          sourceCode = "ar",
          targetCode = "en",
          packageVersion = "1.0",
          argosVersion = "1.0",
          estimatedSizeBytes = 88_000_000L,
          downloadUrl = "${PRIMARY_MIRROR_BASE}translate-ar_en-1_0.argosmodel",
          downloadUrls = curatedMirrorsFor("translate-ar_en-1_0.argosmodel"),
        ),
        OfflineModelPack(
          id = "argos-en_ar",
          packageCode = "translate-en_ar",
          title = "Argos EN → AR (الإنجليزية ← العربية)",
          subtitle = "Argos Translate v1.0 • LibreTranslate Engine",
          sourceCode = "en",
          targetCode = "ar",
          packageVersion = "1.0",
          argosVersion = "1.0",
          estimatedSizeBytes = 91_000_000L,
          downloadUrl = "${PRIMARY_MIRROR_BASE}translate-en_ar-1_0.argosmodel",
          downloadUrls = curatedMirrorsFor("translate-en_ar-1_0.argosmodel"),
        ),
        OfflineModelPack(
          id = "argos-id_en",
          packageCode = "translate-id_en",
          title = "Argos ID → EN (الإندونيسية ← الإنجليزية)",
          subtitle = "Argos Translate v1.9 • LibreTranslate Engine",
          sourceCode = "id",
          targetCode = "en",
          packageVersion = "1.9",
          argosVersion = "1.9",
          estimatedSizeBytes = 84_000_000L,
          downloadUrl = "${PRIMARY_MIRROR_BASE}translate-id_en-1_9.argosmodel",
          downloadUrls = curatedMirrorsFor("translate-id_en-1_9.argosmodel"),
        ),
        OfflineModelPack(
          id = "argos-en_id",
          packageCode = "translate-en_id",
          title = "Argos EN → ID (الإنجليزية ← الإندونيسية)",
          subtitle = "Argos Translate v1.9 • LibreTranslate Engine",
          sourceCode = "en",
          targetCode = "id",
          packageVersion = "1.9",
          argosVersion = "1.9",
          estimatedSizeBytes = 86_000_000L,
          downloadUrl = "${PRIMARY_MIRROR_BASE}translate-en_id-1_9.argosmodel",
          downloadUrls = curatedMirrorsFor("translate-en_id-1_9.argosmodel"),
        ),
      )
  }
}
