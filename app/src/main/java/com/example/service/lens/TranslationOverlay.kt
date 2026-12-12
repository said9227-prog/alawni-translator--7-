package com.example.service.lens

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensOverlayPlacement
import com.example.domain.model.PixelRect
import com.example.service.AlawniTtsManager
import com.example.service.WhatsAppShareHelper

/**
 * Renders non-intrusive visual overlays above external apps (e.g. WhatsApp) via WindowManager:
 * - Live hover highlight box around the message currently under the circular lens pointer
 * - Bottom-center circular ✕ close drop zone shown ONLY while dragging the circular lens
 * - REPLACE MODE: places fitted RTL Arabic text boxes with matching bubble colors directly over
 *   source bounding boxes using FLAG_NOT_TOUCHABLE so scrolling works naturally
 * - POPUP MODE: highlights detected regions and opens an interactive Arabic popup card
 */
class TranslationOverlay(
  private val context: Context,
  private val windowManager: WindowManager,
  private val ttsManager: AlawniTtsManager? = null,
) {
  private var overlayRoot: FrameLayout? = null
  private var rootParams: WindowManager.LayoutParams? = null
  private var popupView: View? = null
  private var popupParams: WindowManager.LayoutParams? = null

  private var hoverView: View? = null
  private var hoverParams: WindowManager.LayoutParams? = null

  private var closeZoneRoot: FrameLayout? = null
  private var closeZoneCircle: TextView? = null
  private var closeZoneDrawable: GradientDrawable? = null
  private var closeZoneHighlighted: Boolean = false

  private val cairoTypeface: Typeface? by lazy {
    runCatching { ResourcesCompat.getFont(context, R.font.cairo) }.getOrNull()
  }

  private val overlayWindowType: Int
    get() =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
      }

  fun hasActiveTranslations(): Boolean = overlayRoot != null || popupView != null

  /**
   * Highlights the exact target text node beneath the circular lens while dragging (reuses view to prevent flicker).
   */
  fun showHoverHighlight(rect: PixelRect?) {
    if (rect == null || rect.width < 12 || rect.height < 12) {
      clearHoverHighlight()
      return
    }
    val density = context.resources.displayMetrics.density
    val pad = (4 * density).toInt()
    val x = (rect.left - pad).coerceAtLeast(0)
    val y = (rect.top - pad).coerceAtLeast(0)
    val w = rect.width + pad * 2
    val h = rect.height + pad * 2

    val existing = hoverView
    val existingLp = hoverParams
    if (existing != null && existingLp != null) {
      if (existingLp.x != x || existingLp.y != y || existingLp.width != w || existingLp.height != h) {
        existingLp.x = x
        existingLp.y = y
        existingLp.width = w
        existingLp.height = h
        runCatching { windowManager.updateViewLayout(existing, existingLp) }
      }
      return
    }

    val box =
      View(context).apply {
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10 * density
            setColor(Color.argb(30, 0x10, 0xB9, 0x81))
            setStroke((2 * density).toInt().coerceAtLeast(2), Color.rgb(0x10, 0xB9, 0x81))
          }
      }
    val params =
      WindowManager.LayoutParams(
        w,
        h,
        overlayWindowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x
        this.y = y
      }

    runCatching {
      windowManager.addView(box, params)
      hoverView = box
      hoverParams = params
    }
  }

  fun clearHoverHighlight() {
    hoverView?.let { view -> runCatching { windowManager.removeView(view) } }
    hoverView = null
    hoverParams = null
  }

  /**
   * Displays a clean bottom-center ✕ drop target ONLY while the user drags the circular lens.
   */
  fun showCloseDropZone(
    visible: Boolean,
    highlighted: Boolean,
    screenWidthPx: Int,
    screenHeightPx: Int,
  ) {
    if (!visible) {
      closeZoneRoot?.let { view -> runCatching { windowManager.removeView(view) } }
      closeZoneRoot = null
      closeZoneCircle = null
      closeZoneDrawable = null
      closeZoneHighlighted = false
      return
    }

    val density = context.resources.displayMetrics.density
    val sizePx = ((if (highlighted) 64 else 52) * density).toInt()
    val existing = closeZoneRoot
    val circle = closeZoneCircle
    val drawable = closeZoneDrawable

    if (existing != null && circle != null && drawable != null) {
      if (closeZoneHighlighted != highlighted) {
        closeZoneHighlighted = highlighted
        drawable.setColor(
          if (highlighted) Color.argb(242, 0xDC, 0x26, 0x26)
          else Color.argb(215, 0x1F, 0x29, 0x37)
        )
        drawable.setStroke(
          (2 * density).toInt().coerceAtLeast(2),
          if (highlighted) Color.rgb(0xFC, 0xA5, 0xA5) else Color.rgb(0x9C, 0xA3, 0xAF),
        )
        circle.animate().scaleX(if (highlighted) 1.18f else 1f).scaleY(if (highlighted) 1.18f else 1f)
          .setDuration(110)
          .start()
      }
      return
    }

    val bg =
      GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(
          if (highlighted) Color.argb(242, 0xDC, 0x26, 0x26)
          else Color.argb(215, 0x1F, 0x29, 0x37)
        )
        setStroke(
          (2 * density).toInt().coerceAtLeast(2),
          if (highlighted) Color.rgb(0xFC, 0xA5, 0xA5) else Color.rgb(0x9C, 0xA3, 0xAF),
        )
      }
    val badge =
      TextView(context).apply {
        text = "✕"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        gravity = Gravity.CENTER
        background = bg
        elevation = 10 * density
      }

    val container =
      FrameLayout(context).apply {
        addView(
          badge,
          FrameLayout.LayoutParams(sizePx, sizePx).apply {
            gravity = Gravity.CENTER
          },
        )
      }

    val boxW = (84 * density).toInt()
    val boxH = (84 * density).toInt()
    val params =
      WindowManager.LayoutParams(
        boxW,
        boxH,
        overlayWindowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = ((screenWidthPx - boxW) / 2).coerceAtLeast(0)
        y = (screenHeightPx - (116 * density).toInt()).coerceAtLeast(0)
      }

    runCatching {
      windowManager.addView(container, params)
      closeZoneRoot = container
      closeZoneCircle = badge
      closeZoneDrawable = bg
      closeZoneHighlighted = highlighted
    }
  }

  fun showPlacements(
    placements: List<LensOverlayPlacement>,
    displayMode: LensDisplayMode,
    safeViewport: PixelRect,
    onPopupDismissed: () -> Unit = {},
  ) {
    clearTranslations()
    if (placements.isEmpty() || displayMode == LensDisplayMode.LENS_PREVIEW) return

    when (displayMode) {
      LensDisplayMode.REPLACE -> renderReplaceOverlay(placements)
      LensDisplayMode.POPUP -> {
        renderHighlightFramesOnly(placements)
        renderPopupCard(placements, safeViewport, onPopupDismissed)
      }
      LensDisplayMode.LENS_PREVIEW -> Unit
    }
  }

  fun clearTranslations() {
    overlayRoot?.let { view -> runCatching { windowManager.removeView(view) } }
    overlayRoot = null
    rootParams = null

    popupView?.let { view -> runCatching { windowManager.removeView(view) } }
    popupView = null
    popupParams = null
  }

  fun clearAll() {
    clearTranslations()
    clearHoverHighlight()
    showCloseDropZone(visible = false, highlighted = false, screenWidthPx = 0, screenHeightPx = 0)
  }

  private fun renderReplaceOverlay(placements: List<LensOverlayPlacement>) {
    val density = context.resources.displayMetrics.density
    val container =
      FrameLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
      }

    for (item in placements) {
      val box = item.renderBounds
      if (box.width < 12 || box.height < 12) continue

      val padH = (7 * density).toInt()
      val padV = (4 * density).toInt()

      val tv =
        TextView(context).apply {
          text = item.translatedText
          setTextColor(item.textColorArgb)
          setTextSize(TypedValue.COMPLEX_UNIT_SP, item.fontSizeSp)
          maxLines = item.maxLines
          ellipsize = TextUtils.TruncateAt.END
          typeface = cairoTypeface ?: Typeface.DEFAULT
          textDirection =
            if (item.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
          gravity =
            if (item.isRtl) (Gravity.END or Gravity.CENTER_VERTICAL)
            else (Gravity.START or Gravity.CENTER_VERTICAL)
          setPadding(padH, padV, padH, padV)
          setLineSpacing(0f, 1.08f)
          background =
            GradientDrawable().apply {
              shape = GradientDrawable.RECTANGLE
              cornerRadius = item.cornerRadiusDp * density
              setColor(item.backgroundColorArgb)
              setStroke((1 * density).toInt().coerceAtLeast(1), item.borderColorArgb)
            }
          contentDescription = item.translatedText
        }

      val lp =
        FrameLayout.LayoutParams(box.width, box.height).apply {
          leftMargin = box.left
          topMargin = box.top
        }
      container.addView(tv, lp)
    }

    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        overlayWindowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
      }

    runCatching {
      windowManager.addView(container, params)
      overlayRoot = container
      rootParams = params
    }
  }

  private fun renderHighlightFramesOnly(placements: List<LensOverlayPlacement>) {
    val density = context.resources.displayMetrics.density
    val container =
      FrameLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
      }

    for (item in placements) {
      val box = item.originalBounds
      if (box.width < 12 || box.height < 12) continue

      val frame =
        View(context).apply {
          background =
            GradientDrawable().apply {
              shape = GradientDrawable.RECTANGLE
              cornerRadius = 8 * density
              setColor(Color.argb(36, 0x10, 0xB9, 0x81))
              setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.rgb(0x10, 0xB9, 0x81))
            }
        }
      val lp =
        FrameLayout.LayoutParams(box.width, box.height).apply {
          leftMargin = box.left
          topMargin = box.top
        }
      container.addView(frame, lp)
    }

    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        overlayWindowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
          WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
      }

    runCatching {
      windowManager.addView(container, params)
      overlayRoot = container
      rootParams = params
    }
  }

  private fun renderPopupCard(
    placements: List<LensOverlayPlacement>,
    safeViewport: PixelRect,
    onDismiss: () -> Unit,
  ) {
    val density = context.resources.displayMetrics.density
    val anchor = placements.first().originalBounds
    val combinedOriginal = placements.joinToString("\n") { it.originalText }
    val combinedTranslation = placements.joinToString("\n") { it.translatedText }
    val targetLang = placements.first().targetLanguage
    val engineLabel = placements.first().engineLabel

    val cardWidth =
      (safeViewport.width - (32 * density).toInt()).coerceIn((240 * density).toInt(), (360 * density).toInt())

    val card =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding((14 * density).toInt(), (12 * density).toInt(), (14 * density).toInt(), (12 * density).toInt())
        elevation = 12 * density
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16 * density
            setColor(Color.rgb(0x0C, 0x1C, 0x17))
            setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.rgb(0x10, 0xB9, 0x81))
          }
      }

    val header =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
      }
    val badge =
      TextView(context).apply {
        text = "عدسة العوني • $engineLabel"
        setTextColor(Color.rgb(0x6E, 0xE7, 0xB7))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
      }
    val closeBtn =
      TextView(context).apply {
        text = "✕ إغلاق"
        setTextColor(Color.rgb(0x94, 0xB5, 0xA9))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding((10 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        typeface = cairoTypeface ?: Typeface.DEFAULT
        setOnClickListener {
          clearTranslations()
          onDismiss()
        }
      }
    header.addView(badge)
    header.addView(closeBtn)
    card.addView(header)

    val translatedTv =
      TextView(context).apply {
        text = combinedTranslation
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
        typeface = cairoTypeface ?: Typeface.DEFAULT
        textDirection =
          if (targetLang.isRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
        maxLines = 8
        ellipsize = TextUtils.TruncateAt.END
      }
    card.addView(translatedTv)

    val originalTv =
      TextView(context).apply {
        text = combinedOriginal
        setTextColor(Color.rgb(0x94, 0xB5, 0xA9))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
      }
    card.addView(originalTv)

    val actionsRow =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, (8 * density).toInt(), 0, 0)
      }
    val copyBtn =
      TextView(context).apply {
        text = "نسخ الترجمة"
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
        setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10 * density
            setColor(Color.rgb(0x04, 0x78, 0x57))
          }
        setOnClickListener {
          WhatsAppShareHelper.copyToClipboard(context, "Alawni Lens", combinedTranslation)
          text = "تم النسخ ✓"
        }
      }
    actionsRow.addView(copyBtn)

    if (ttsManager != null) {
      val speakBtn =
        TextView(context).apply {
          text = "نطق"
          setTextColor(Color.rgb(0xD1, 0xFA, 0xE5))
          setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
          typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
          setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
          val lp =
            LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.WRAP_CONTENT,
              LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
              marginEnd = (8 * density).toInt()
            }
          layoutParams = lp
          background =
            GradientDrawable().apply {
              shape = GradientDrawable.RECTANGLE
              cornerRadius = 10 * density
              setColor(Color.rgb(0x13, 0x29, 0x22))
              setStroke((1 * density).toInt(), Color.rgb(0x10, 0xB9, 0x81))
            }
          setOnClickListener {
            ttsManager.speak(combinedTranslation, targetLang, 1.0f, tag = "lens_popup")
          }
        }
      actionsRow.addView(speakBtn)
    }

    card.addView(actionsRow)

    val estimatedPopupHeight = (190 * density).toInt()
    val preferredBelow = anchor.bottom + (12 * density).toInt()
    val popupY =
      if (preferredBelow + estimatedPopupHeight <= safeViewport.bottom) {
        preferredBelow
      } else {
        (anchor.top - estimatedPopupHeight - (12 * density).toInt())
          .coerceAtLeast(safeViewport.top + (8 * density).toInt())
      }
    val popupX =
      ((safeViewport.width - cardWidth) / 2).coerceAtLeast(safeViewport.left + (8 * density).toInt())

    val params =
      WindowManager.LayoutParams(
        cardWidth,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayWindowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = popupX
        y = popupY
      }

    runCatching {
      windowManager.addView(card, params)
      popupView = card
      popupParams = params
    }
  }
}
