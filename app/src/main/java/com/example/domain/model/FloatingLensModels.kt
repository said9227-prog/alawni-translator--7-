package com.example.domain.model

import android.graphics.Rect

enum class LensScanMode(val arabicTitle: String, val englishTitle: String) {
  LENS("عدسة مركّزة", "Lens Mode"),
  SMART_SCREEN("مسح الشاشة الذكي", "Smart Screen Mode"),
}

enum class LensDisplayMode(val arabicTitle: String, val englishTitle: String) {
  REPLACE("استبدال بصري", "Replace Mode"),
  POPUP("نافذة منبثقة", "Popup Mode"),
  LENS_PREVIEW("معاينة داخل العدسة", "Lens Preview Mode"),
}

enum class OcrScriptMode(val arabicTitle: String, val englishTitle: String) {
  AUTO_LATIN_FIRST("تلقائي (لاتيني + عربي)", "Auto (Latin + Arabic)"),
  LATIN_FAST("إنجليزي / إندونيسي سريع (ML Kit)", "Latin Fast (ML Kit)"),
  ARABIC_TESSERACT("عربي (Tesseract المحلي)", "Arabic (Local Tesseract)"),
}

data class PixelRect(
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
) {
  val width: Int
    get() = (right - left).coerceAtLeast(0)

  val height: Int
    get() = (bottom - top).coerceAtLeast(0)

  val centerX: Int
    get() = left + width / 2

  val centerY: Int
    get() = top + height / 2

  fun isEmpty(): Boolean = width <= 0 || height <= 0

  fun intersects(other: PixelRect): Boolean =
    left < other.right && other.left < right && top < other.bottom && other.top < bottom

  fun offset(dx: Int, dy: Int): PixelRect =
    PixelRect(left + dx, top + dy, right + dx, bottom + dy)

  fun clampTo(bounds: PixelRect): PixelRect {
    val l = left.coerceIn(bounds.left, bounds.right)
    val t = top.coerceIn(bounds.top, bounds.bottom)
    val r = right.coerceIn(l, bounds.right)
    val b = bottom.coerceIn(t, bounds.bottom)
    return PixelRect(l, t, r, b)
  }

  fun toAndroidRect(): Rect = Rect(left, top, right, bottom)
}

fun Rect.toPixelRect(): PixelRect = PixelRect(left, top, right, bottom)

data class OcrTextLine(
  val text: String,
  val bounds: PixelRect,
)

data class OcrTextBlock(
  val text: String,
  val bounds: PixelRect,
  val lines: List<OcrTextLine> = emptyList(),
  val confidence: Float = 0.9f,
  val scriptHint: String = "latin",
)

data class OcrScanResult(
  val blocks: List<OcrTextBlock>,
  val engineUsed: String,
  val elapsedMs: Long,
  val isProtectedScreen: Boolean = false,
)

data class LensOverlayPlacement(
  val originalText: String,
  val translatedText: String,
  val detectedLanguage: AppLanguage?,
  val targetLanguage: AppLanguage,
  val originalBounds: PixelRect,
  val renderBounds: PixelRect,
  val backgroundColorArgb: Int,
  val textColorArgb: Int,
  val borderColorArgb: Int,
  val fontSizeSp: Float,
  val maxLines: Int,
  val isRtl: Boolean,
  val cornerRadiusDp: Float,
  val engineLabel: String,
  val fromCache: Boolean,
)

data class ExtractedScreenText(
  val text: String,
  val bounds: PixelRect,
  val packageName: String = "",
  val isEditable: Boolean = false,
)

enum class LensErrorAction {
  NONE,
  REQUEST_OVERLAY_PERMISSION,
  REQUEST_ACCESSIBILITY_PERMISSION,
  OPEN_OFFLINE_MODELS,
  OPEN_LENS_SETTINGS,
  RETRY_SCAN,
}

sealed class LensRuntimeStatus {
  data object Inactive : LensRuntimeStatus()

  data object Ready : LensRuntimeStatus()

  data object Scanning : LensRuntimeStatus()

  data class Translated(
    val blockCount: Int,
    val detectedSummary: String,
    val engineLabel: String,
    val elapsedMs: Long,
  ) : LensRuntimeStatus()

  data object Paused : LensRuntimeStatus()

  data class Error(
    val titleArabic: String,
    val messageArabic: String,
    val action: LensErrorAction = LensErrorAction.NONE,
  ) : LensRuntimeStatus()
}
