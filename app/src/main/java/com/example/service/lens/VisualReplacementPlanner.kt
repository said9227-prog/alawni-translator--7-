package com.example.service.lens

import android.graphics.Bitmap
import android.graphics.Color
import com.example.domain.model.AppLanguage
import com.example.domain.model.LensOverlayPlacement
import com.example.domain.model.PixelRect
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SampledBubblePalette(
  val backgroundColorArgb: Int,
  val textColorArgb: Int,
  val borderColorArgb: Int,
  val isDarkBackground: Boolean,
)

/**
 * Pure layout & color-matching planner that converts OCR bounding boxes + translations into
 * visually cohesive Arabic RTL replacement boxes without covering adjacent UI or screen edges.
 */
object VisualReplacementPlanner {

  fun planPlacements(
    items: List<LensBlockTranslation>,
    palettes: List<SampledBubblePalette>,
    safeViewport: PixelRect,
    density: Float,
    fontScale: Float,
    overlayAlpha: Float,
  ): List<LensOverlayPlacement> {
    if (items.isEmpty()) return emptyList()
    val safeDensity = density.coerceAtLeast(1f)
    val safeFontScale = fontScale.coerceIn(0.75f, 1.50f)
    val clampedAlpha = (overlayAlpha.coerceIn(0.60f, 1.0f) * 255f).roundToInt().coerceIn(140, 255)
    val padX = (6f * safeDensity).roundToInt()
    val padY = (4f * safeDensity).roundToInt()
    val siblingGap = (4f * safeDensity).roundToInt()

    return items.mapIndexed { index, item ->
      val orig = item.block.bounds
      val palette = palettes.getOrElse(index) { defaultLightPalette() }

      val siblingTopLimit =
        items
          .asSequence()
          .filterIndexed { i, _ -> i != index }
          .map { it.block.bounds }
          .filter { it.bottom <= orig.top + siblingGap && horizontallyOverlaps(it, orig) }
          .maxOfOrNull { it.bottom + siblingGap }
          ?: safeViewport.top

      val siblingBottomLimit =
        items
          .asSequence()
          .filterIndexed { i, _ -> i != index }
          .map { it.block.bounds }
          .filter { it.top >= orig.bottom - siblingGap && horizontallyOverlaps(it, orig) }
          .minOfOrNull { it.top - siblingGap }
          ?: safeViewport.bottom

      val siblingLeftLimit =
        items
          .asSequence()
          .filterIndexed { i, _ -> i != index }
          .map { it.block.bounds }
          .filter { it.right <= orig.left + siblingGap && verticallyOverlaps(it, orig) }
          .maxOfOrNull { it.right + siblingGap }
          ?: safeViewport.left

      val siblingRightLimit =
        items
          .asSequence()
          .filterIndexed { i, _ -> i != index }
          .map { it.block.bounds }
          .filter { it.left >= orig.right - siblingGap && verticallyOverlaps(it, orig) }
          .minOfOrNull { it.left - siblingGap }
          ?: safeViewport.right

      val maxAllowedLeft = max(safeViewport.left, siblingLeftLimit)
      val maxAllowedRight = min(safeViewport.right, siblingRightLimit)
      val maxAllowedTop = max(safeViewport.top, siblingTopLimit)
      val maxAllowedBottom = min(safeViewport.bottom, siblingBottomLimit)

      // Base padded box covers the exact foreign text lines cleanly
      var left = (orig.left - padX).coerceAtLeast(maxAllowedLeft)
      var right = (orig.right + padX).coerceAtMost(maxAllowedRight)
      var top = (orig.top - padY).coerceAtLeast(maxAllowedTop)
      var bottom = (orig.bottom + padY).coerceAtMost(maxAllowedBottom)

      val lineCountEstimate = max(1, item.block.lines.size)
      val estimatedLineHeightPx =
        (orig.height.toFloat() / lineCountEstimate.toFloat()).coerceIn(14f * safeDensity, 30f * safeDensity)
      var fontSizeSp =
        ((estimatedLineHeightPx / safeDensity) * 0.72f * safeFontScale).coerceIn(11.5f, 20f)

      val translated = item.result.translatedText.trim()
      val avgCharWidthPx = (fontSizeSp * 0.52f * safeDensity).coerceAtLeast(6f)
      var availWidthPx = (right - left - padX * 2).coerceAtLeast((36f * safeDensity).roundToInt())

      // Check if Arabic translation needs cautious horizontal or vertical expansion
      var charsPerLine = max(4, (availWidthPx / avgCharWidthPx).toInt())
      var neededLines = estimateWrappedLines(translated, charsPerLine)
      val lineHeightPx = fontSizeSp * 1.38f * safeDensity
      var neededHeightPx = ceil(neededLines * lineHeightPx + padY * 2).toInt()

      if (neededHeightPx > (bottom - top)) {
        // First expand gently horizontally (especially leftwards for RTL bubbles) up to 48dp if safe
        val extraHorizontalBudget = (48f * safeDensity).roundToInt()
        val roomLeft = (left - maxAllowedLeft).coerceAtLeast(0)
        val roomRight = (maxAllowedRight - right).coerceAtLeast(0)
        val takeLeft = min(roomLeft, extraHorizontalBudget)
        val takeRight = min(roomRight, extraHorizontalBudget / 2)
        left -= takeLeft
        right += takeRight

        availWidthPx = (right - left - padX * 2).coerceAtLeast((36f * safeDensity).roundToInt())
        charsPerLine = max(4, (availWidthPx / avgCharWidthPx).toInt())
        neededLines = estimateWrappedLines(translated, charsPerLine)
        neededHeightPx = ceil(neededLines * lineHeightPx + padY * 2).toInt()
      }

      if (neededHeightPx > (bottom - top)) {
        // Next expand carefully vertically without colliding with sibling messages/avatars
        val deficit = neededHeightPx - (bottom - top)
        val roomBelow = (maxAllowedBottom - bottom).coerceAtLeast(0)
        val takeBelow = min(roomBelow, deficit)
        bottom += takeBelow
        val remaining = deficit - takeBelow
        if (remaining > 0) {
          val roomAbove = (top - maxAllowedTop).coerceAtLeast(0)
          top -= min(roomAbove, remaining)
        }
      }

      // If still taller than available non-colliding vertical space, gracefully shrink font size
      val finalHeight = (bottom - top).coerceAtLeast(orig.height)
      while (fontSizeSp > 10.0f) {
        val testLineH = fontSizeSp * 1.35f * safeDensity
        val testCharW = fontSizeSp * 0.52f * safeDensity
        val testCharsPerLine = max(4, (availWidthPx / testCharW).toInt())
        val testLines = estimateWrappedLines(translated, testCharsPerLine)
        val testReqH = ceil(testLines * testLineH + padY * 2).toInt()
        if (testReqH <= finalHeight + (2f * safeDensity).roundToInt()) break
        fontSizeSp -= 0.75f
      }

      val maxRenderLines =
        max(1, ((finalHeight - padY * 2) / (fontSizeSp * 1.28f * safeDensity)).toInt())

      val bgWithAlpha =
        Color.argb(
          clampedAlpha,
          Color.red(palette.backgroundColorArgb),
          Color.green(palette.backgroundColorArgb),
          Color.blue(palette.backgroundColorArgb),
        )

      LensOverlayPlacement(
        originalText = item.block.text,
        translatedText = translated,
        detectedLanguage = item.result.detectedLanguage ?: item.result.effectiveSourceLanguage,
        targetLanguage = item.result.targetLanguage,
        originalBounds = orig,
        renderBounds = PixelRect(left, top, right.coerceAtLeast(left + 24), bottom.coerceAtLeast(top + 20)),
        backgroundColorArgb = bgWithAlpha,
        textColorArgb = palette.textColorArgb,
        borderColorArgb = palette.borderColorArgb,
        fontSizeSp = fontSizeSp,
        maxLines = maxRenderLines,
        isRtl = item.result.targetLanguage.isRtl,
        cornerRadiusDp = 10f,
        engineLabel = item.result.engineLabel,
        fromCache = item.result.fromCache,
      )
    }
  }

  fun sampleRegionColors(
    bitmap: Bitmap,
    cropOrigin: PixelRect,
    screenBlockBounds: PixelRect,
  ): SampledBubblePalette {
    if (bitmap.isRecycled || bitmap.width < 8 || bitmap.height < 8) {
      return defaultLightPalette()
    }

    val localLeft = (screenBlockBounds.left - cropOrigin.left).coerceIn(0, bitmap.width - 1)
    val localTop = (screenBlockBounds.top - cropOrigin.top).coerceIn(0, bitmap.height - 1)
    val localRight = (screenBlockBounds.right - cropOrigin.left).coerceIn(localLeft + 1, bitmap.width)
    val localBottom = (screenBlockBounds.bottom - cropOrigin.top).coerceIn(localTop + 1, bitmap.height)

    // Sample perimeter ring just outside/at edge of the text block to isolate bubble background
    val ring = 3
    val sampleL = (localLeft - ring).coerceIn(0, bitmap.width - 1)
    val sampleT = (localTop - ring).coerceIn(0, bitmap.height - 1)
    val sampleR = (localRight + ring).coerceIn(sampleL + 1, bitmap.width - 1)
    val sampleB = (localBottom + ring).coerceIn(sampleT + 1, bitmap.height - 1)

    val pixels = ArrayList<Int>(48)
    val stepX = max(1, (sampleR - sampleL) / 10)
    val stepY = max(1, (sampleB - sampleT) / 6)

    var x = sampleL
    while (x <= sampleR) {
      pixels.add(bitmap.getPixel(x, sampleT))
      pixels.add(bitmap.getPixel(x, sampleB))
      x += stepX
    }
    var y = sampleT
    while (y <= sampleB) {
      pixels.add(bitmap.getPixel(sampleL, y))
      pixels.add(bitmap.getPixel(sampleR, y))
      y += stepY
    }

    if (pixels.isEmpty()) return defaultLightPalette()

    // Take median luminance cluster (robust against dark glyph pixels accidentally touching edge)
    val sortedByLuma = pixels.sortedBy { luminance(it) }
    val upperHalf = sortedByLuma.subList(sortedByLuma.size / 3, (sortedByLuma.size * 5 / 6).coerceAtLeast(1))
    val bucket = if (upperHalf.isNotEmpty()) upperHalf else sortedByLuma
    val bgColor = bucket[bucket.size / 2]

    val luma = luminance(bgColor)
    val isDark = luma < 128.0
    val textColor =
      if (isDark) Color.rgb(0xE9, 0xED, 0xEF) // Crisp light gray/white for dark WhatsApp bubbles
      else Color.rgb(0x11, 0x1B, 0x21) // Deep ink charcoal for light WhatsApp/web bubbles

    val borderColor =
      if (isDark) Color.argb(90, 0x34, 0xD3, 0x99)
      else Color.argb(65, 0x05, 0x96, 0x69)

    return SampledBubblePalette(
      backgroundColorArgb = bgColor,
      textColorArgb = textColor,
      borderColorArgb = borderColor,
      isDarkBackground = isDark,
    )
  }

  /**
   * Determines cohesive light/dark WhatsApp-style bubble colors directly from system theme and
   * horizontal alignment heuristic without requiring screen capture bitmaps.
   */
  fun inferBubblePalette(
    isDarkTheme: Boolean,
    blockBounds: PixelRect,
    screenWidthPx: Int,
  ): SampledBubblePalette {
    val safeWidth = screenWidthPx.coerceAtLeast(320)
    val isOutgoingRightBubble =
      blockBounds.centerX > (safeWidth * 0.54f) && blockBounds.left > (safeWidth * 0.22f)

    return if (isDarkTheme) {
      val bg =
        if (isOutgoingRightBubble) Color.rgb(0x00, 0x5C, 0x4B) // WhatsApp dark outgoing green
        else Color.rgb(0x20, 0x2C, 0x33) // WhatsApp dark incoming slate
      SampledBubblePalette(
        backgroundColorArgb = bg,
        textColorArgb = Color.rgb(0xE9, 0xED, 0xEF),
        borderColorArgb = Color.argb(115, 0x34, 0xD3, 0x99),
        isDarkBackground = true,
      )
    } else {
      val bg =
        if (isOutgoingRightBubble) Color.rgb(0xE7, 0xFF, 0xDB) // WhatsApp light outgoing mint
        else Color.WHITE // WhatsApp light incoming bubble / article card
      SampledBubblePalette(
        backgroundColorArgb = bg,
        textColorArgb = Color.rgb(0x11, 0x1B, 0x21),
        borderColorArgb = Color.argb(85, 0x05, 0x96, 0x69),
        isDarkBackground = false,
      )
    }
  }

  private fun luminance(color: Int): Double {
    val r = Color.red(color)
    val g = Color.green(color)
    val b = Color.blue(color)
    return 0.299 * r + 0.587 * g + 0.114 * b
  }

  private fun defaultLightPalette(): SampledBubblePalette =
    SampledBubblePalette(
      backgroundColorArgb = Color.WHITE,
      textColorArgb = Color.rgb(0x11, 0x1B, 0x21),
      borderColorArgb = Color.argb(65, 0x05, 0x96, 0x69),
      isDarkBackground = false,
    )

  private fun horizontallyOverlaps(a: PixelRect, b: PixelRect): Boolean =
    a.left < b.right && b.left < a.right

  private fun verticallyOverlaps(a: PixelRect, b: PixelRect): Boolean =
    a.top < b.bottom && b.top < a.bottom

  internal fun estimateWrappedLines(text: String, charsPerLine: Int): Int {
    if (text.isEmpty()) return 1
    val safeChars = charsPerLine.coerceAtLeast(4)
    return text.split('\n').sumOf { paragraph ->
      val len = paragraph.trim().length
      if (len == 0) 1 else ceil(len.toDouble() / safeChars.toDouble()).toInt().coerceAtLeast(1)
    }
  }
}
