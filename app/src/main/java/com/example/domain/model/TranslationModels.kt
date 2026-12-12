package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppLanguage(
  val code: String,
  val nativeName: String,
  val englishName: String,
  val arabicName: String,
  val indonesianName: String,
  val isRtl: Boolean,
  val shortTag: String,
) {
  ARABIC(
    code = "ar",
    nativeName = "العربية",
    englishName = "Arabic",
    arabicName = "العربية",
    indonesianName = "Arab",
    isRtl = true,
    shortTag = "AR",
  ),
  ENGLISH(
    code = "en",
    nativeName = "English",
    englishName = "English",
    arabicName = "الإنجليزية",
    indonesianName = "Inggris",
    isRtl = false,
    shortTag = "EN",
  ),
  INDONESIAN(
    code = "id",
    nativeName = "Bahasa Indonesia",
    englishName = "Indonesian",
    arabicName = "الإندونيسية",
    indonesianName = "Indonesia",
    isRtl = false,
    shortTag = "ID",
  );

  companion object {
    fun fromCode(code: String?): AppLanguage? =
      entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }
  }
}

enum class TranslationMode(val label: String, val arabicLabel: String) {
  AUTO("Auto", "تلقائي"),
  OFFLINE("Offline", "دون إنترنت"),
  ONLINE("Online", "عبر الإنترنت"),
}

enum class TranslationStyle(
  val label: String,
  val arabicLabel: String,
  val description: String,
) {
  NATURAL("Natural", "طبيعي", "Fluency, idioms, and conversational meaning"),
  LITERAL("Literal", "حرفي", "Close word-for-word structural fidelity"),
  FORMAL("Formal", "رسمي", "Polished, respectful, and professional tone"),
  CONVERSATIONAL("Conversational", "ودي / محادثة", "Warm everyday messaging & WhatsApp tone"),
}

enum class OnlineProviderType(
  val displayName: String,
  val defaultEndpoint: String,
  val requiresApiKeyByDefault: Boolean,
) {
  LIBRE_TRANSLATE(
    displayName = "LibreTranslate (Open Source / Argos Engine)",
    defaultEndpoint = "https://libretranslate.com/translate",
    requiresApiKeyByDefault = false,
  ),
}

enum class ThemePreference(val label: String) {
  SYSTEM("System"),
  LIGHT("Emerald Light"),
  DARK("Emerald Dark"),
}

enum class OfflineBackendType(val label: String) {
  ARGOS_TRANSLATE("Argos Translate (.argosmodel)"),
}

enum class ModelDownloadStatus {
  NOT_INSTALLED,
  DOWNLOADING,
  PAUSED,
  VERIFYING,
  INSTALLED,
  CORRUPTED,
  ERROR,
}

data class OfflineModelPack(
  val id: String,
  val packageCode: String,
  val title: String,
  val subtitle: String,
  val engineType: OfflineBackendType = OfflineBackendType.ARGOS_TRANSLATE,
  val sourceCode: String,
  val targetCode: String,
  val packageVersion: String = "1.0",
  val argosVersion: String = "1.0",
  val estimatedSizeBytes: Long,
  val downloadedBytes: Long = 0L,
  val downloadSpeedBytesPerSec: Long = 0L,
  val etaSeconds: Long? = null,
  val sha256Expected: String = "",
  val sha256Actual: String? = null,
  val archiveVerified: Boolean = false,
  val status: ModelDownloadStatus = ModelDownloadStatus.NOT_INSTALLED,
  val isHealthy: Boolean = true,
  val healthStatusLabel: String = "Not installed",
  val downloadUrl: String? = null,
  val downloadUrls: List<String> = emptyList(),
  val compatibilityNote: String = "Argos Translate CTranslate2 package (.argosmodel)",
  val errorMessage: String? = null,
) {
  fun effectiveDownloadUrls(): List<String> =
    (downloadUrls + listOfNotNull(downloadUrl)).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

  val progressFraction: Float
    get() =
      if (estimatedSizeBytes <= 0L) 0f
      else (downloadedBytes.toFloat() / estimatedSizeBytes.toFloat()).coerceIn(0f, 1f)

  val progressPercent: Int
    get() = (progressFraction * 100f).toInt().coerceIn(0, 100)
}

object DownloadTelemetryFormatter {
  fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.0f".format(kb)} KB"
    val mb = kb / 1024.0
    return "${"%.1f".format(mb)} MB"
  }

  fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    val kb = bytesPerSec / 1024.0
    if (kb < 1024.0) return "${"%.0f".format(kb)} KB/s"
    return "${"%.2f".format(kb / 1024.0)} MB/s"
  }

  fun formatEta(etaSeconds: Long?): String {
    if (etaSeconds == null || etaSeconds < 0L) return "Calculating..."
    if (etaSeconds < 60L) return "${etaSeconds}s left"
    val mins = etaSeconds / 60L
    val secs = etaSeconds % 60L
    return "${mins}m ${secs}s left"
  }
}

data class LanguageDetectionResult(
  val language: AppLanguage?,
  val rawTag: String,
  val confidence: Float,
  val method: String,
)

data class TranslationRequest(
  val text: String,
  val sourceLanguage: AppLanguage?, // null means Auto-Detect
  val targetLanguage: AppLanguage,
  val mode: TranslationMode,
  val style: TranslationStyle,
  val allowOnlineTransmission: Boolean,
  val enableTwoStepPivot: Boolean = true,
)

data class TranslationResult(
  val sourceText: String,
  val translatedText: String,
  val effectiveSourceLanguage: AppLanguage,
  val targetLanguage: AppLanguage,
  val detectedLanguage: AppLanguage? = null,
  val modeUsed: TranslationMode,
  val engineLabel: String,
  val isPivotTranslation: Boolean = false,
  val intermediateEnglishText: String? = null,
  val pivotRouteLabel: String? = null,
  val styleApplied: TranslationStyle = TranslationStyle.NATURAL,
  val fromCache: Boolean = false,
  val fallbackNotice: String? = null,
  val latencyMs: Long = 0L,
)

sealed class TranslationOutcome {
  data class Success(val result: TranslationResult) : TranslationOutcome()

  data class Failure(
    val title: String,
    val message: String,
    val isMissingModel: Boolean = false,
    val missingLanguages: List<AppLanguage> = emptyList(),
  ) : TranslationOutcome()
}

class MissingOfflineModelException(
  val missingLanguages: List<AppLanguage>,
  message: String,
) : IllegalStateException(message)

class CorruptedModelException(
  val modelId: String,
  message: String,
) : IllegalStateException(message)
