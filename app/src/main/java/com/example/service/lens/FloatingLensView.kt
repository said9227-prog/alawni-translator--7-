package com.example.service.lens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.local.AppSettings
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensErrorAction
import com.example.domain.model.LensOverlayPlacement
import com.example.domain.model.LensRuntimeStatus
import com.example.domain.model.PixelRect
import com.example.service.WhatsAppShareHelper
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact Hi-Translate-style Circular Floating Translation Lens:
 * - Renders ONLY a sleek ~54dp circular Alawni emblem lens (no giant box or permanent toolbar)
 * - Dragging moves smoothly across WhatsApp/any app, illuminating the target text bubble underneath
 * - Releasing finger (`ACTION_UP`) translates the hovered message in-place immediately
 * - Dragging into the bottom-center `✕` drop zone closes the lens cleanly
 * - Single tap toggles an auto-collapsing mini action pill (`ترجمة الشاشة` | `مسح` | `الإعدادات` | `✕`)
 */
@SuppressLint("ViewConstructor")
class FloatingLensView(
  context: Context,
  private val windowManager: WindowManager,
  private val onDragStarted: () -> Unit,
  private val onDragMoved: (circleCenterX: Int, circleCenterY: Int, rawX: Int, rawY: Int) -> Unit,
  private val onDragReleased: (circleCenterX: Int, circleCenterY: Int, rawX: Int, rawY: Int) -> Unit,
  private val onPositionSaved: (x: Int, y: Int) -> Unit,
  private val onScanFullScreenRequested: () -> Unit,
  private val onClearTranslationsRequested: () -> Unit,
  private val onOpenSettings: () -> Unit,
  private val onOpenAccessibilitySettings: () -> Unit,
  private val onOpenModels: () -> Unit,
  private val onCloseLens: () -> Unit,
) : FrameLayout(context) {

  private val density = context.resources.displayMetrics.density
  private val mainHandler = Handler(Looper.getMainLooper())
  private val cairoTypeface: Typeface? by lazy {
    runCatching { ResourcesCompat.getFont(context, R.font.cairo) }.getOrNull()
  }

  private val rootLayout: LinearLayout
  private val topRow: LinearLayout
  private val circleContainer: FrameLayout
  private val circleRingDrawable: GradientDrawable
  private val logoImage: ImageView
  private val crosshairDot: View
  private val loadingSpinner: ProgressBar

  private val miniMenuPill: LinearLayout
  private val screenScanChip: TextView
  private val clearChip: TextView
  private val settingsChip: TextView
  private val closeChip: TextView

  private val statusBadge: TextView

  private val previewCard: LinearLayout
  private val previewTranslatedTv: TextView
  private val previewOriginalTv: TextView
  private val previewCopyBtn: TextView
  private val previewCloseBtn: TextView

  private var windowParams: WindowManager.LayoutParams? = null
  private var currentSettings: AppSettings = AppSettings()
  private var isAttached = false
  private var isMenuExpanded = false
  private var currentStatus: LensRuntimeStatus = LensRuntimeStatus.Ready
  private var screenWidthPx = 720
  private var screenHeightPx = 1504

  private val autoHideMenuRunnable = Runnable {
    setMenuExpanded(false)
  }
  private val autoHideBadgeRunnable = Runnable {
    statusBadge.visibility = View.GONE
  }

  init {
    layoutDirection = View.LAYOUT_DIRECTION_LTR
    clipChildren = false
    clipToPadding = false
    alpha = 0.92f

    rootLayout =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
        clipChildren = false
        clipToPadding = false
      }

    topRow =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
      }

    val initialSizePx = (54 * density).roundToInt()
    circleRingDrawable =
      GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.rgb(0x06, 0x2E, 0x24))
        setStroke((2.2f * density).toInt().coerceAtLeast(2), Color.rgb(0x10, 0xB9, 0x81))
      }

    circleContainer =
      FrameLayout(context).apply {
        background = circleRingDrawable
        elevation = 10 * density
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        contentDescription = "عدسة العوني للترجمة"
      }

    logoImage =
      ImageView(context).apply {
        setImageResource(R.drawable.alawni_translator_icon_1796913281942)
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
          }
      }
    val innerMargin = (3 * density).toInt().coerceAtLeast(2)
    circleContainer.addView(
      logoImage,
      LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        setMargins(innerMargin, innerMargin, innerMargin, innerMargin)
      },
    )

    crosshairDot =
      View(context).apply {
        visibility = View.GONE
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(230, 0x6E, 0xE7, 0xB7))
            setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.rgb(0x02, 0x2C, 0x22))
          }
      }
    val dotSize = (10 * density).toInt()
    circleContainer.addView(
      crosshairDot,
      LayoutParams(dotSize, dotSize).apply {
        gravity = Gravity.CENTER
      },
    )

    loadingSpinner =
      ProgressBar(context, null, android.R.attr.progressBarStyle).apply {
        visibility = View.GONE
        indeterminateDrawable?.setTint(Color.rgb(0x6E, 0xE7, 0xB7))
      }
    circleContainer.addView(
      loadingSpinner,
      LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
        setMargins(innerMargin, innerMargin, innerMargin, innerMargin)
      },
    )

    topRow.addView(circleContainer, LinearLayout.LayoutParams(initialSizePx, initialSizePx))

    // Auto-collapsing mini pill (hidden by default so the floating lens stays a small circle)
    miniMenuPill =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        elevation = 8 * density
        setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20 * density
            setColor(Color.argb(242, 0x06, 0x18, 0x13))
            setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.rgb(0x10, 0xB9, 0x81))
          }
      }

    screenScanChip = makeMiniChip("الشاشة") {
      setMenuExpanded(false)
      onScanFullScreenRequested()
    }
    clearChip = makeMiniChip("مسح") {
      setMenuExpanded(false)
      onClearTranslationsRequested()
    }
    settingsChip = makeMiniChip("⚙") {
      setMenuExpanded(false)
      onOpenSettings()
    }
    closeChip = makeMiniChip("✕", textColor = Color.rgb(0xFC, 0xA5, 0xA5)) {
      setMenuExpanded(false)
      onCloseLens()
    }

    miniMenuPill.addView(screenScanChip)
    miniMenuPill.addView(clearChip)
    miniMenuPill.addView(settingsChip)
    miniMenuPill.addView(closeChip)

    topRow.addView(
      miniMenuPill,
      LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
      ).apply {
        marginStart = (6 * density).toInt()
      },
    )

    rootLayout.addView(
      topRow,
      LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
      ),
    )

    // Transient Arabic feedback/action badge (auto-hides after 3s unless actionable error)
    statusBadge =
      TextView(context).apply {
        visibility = View.GONE
        setTextColor(Color.rgb(0xEC, 0xFD, 0xF5))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
        elevation = 8 * density
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12 * density
            setColor(Color.argb(240, 0x06, 0x18, 0x13))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.rgb(0x10, 0xB9, 0x81))
          }
        setOnClickListener { handleBadgeTap() }
      }
    rootLayout.addView(
      statusBadge,
      LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
      ).apply {
        topMargin = (4 * density).toInt()
      },
    )

    // Compact preview card strictly when user chooses LENS_PREVIEW mode in Settings
    previewCard =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        visibility = View.GONE
        elevation = 10 * density
        setPadding((12 * density).toInt(), (9 * density).toInt(), (12 * density).toInt(), (9 * density).toInt())
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14 * density
            setColor(Color.argb(242, 0x0C, 0x1C, 0x17))
            setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.rgb(0x34, 0xD3, 0x99))
          }
      }

    previewTranslatedTv =
      TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = cairoTypeface ?: Typeface.DEFAULT
        textDirection = View.TEXT_DIRECTION_RTL
        maxLines = 5
        ellipsize = TextUtils.TruncateAt.END
      }
    previewOriginalTv =
      TextView(context).apply {
        setTextColor(Color.rgb(0x94, 0xB5, 0xA9))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, (4 * density).toInt(), 0, (6 * density).toInt())
      }
    val previewFooter =
      LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
      }
    previewCopyBtn =
      TextView(context).apply {
        text = "نسخ الترجمة"
        setTextColor(Color.rgb(0x6E, 0xE7, 0xB7))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
      }
    previewCloseBtn =
      TextView(context).apply {
        text = "إغلاق"
        setTextColor(Color.rgb(0x94, 0xB5, 0xA9))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = cairoTypeface ?: Typeface.DEFAULT
        setOnClickListener { previewCard.visibility = View.GONE }
      }
    previewFooter.addView(previewCopyBtn)
    previewFooter.addView(previewCloseBtn)
    previewCard.addView(previewTranslatedTv)
    previewCard.addView(previewOriginalTv)
    previewCard.addView(previewFooter)

    rootLayout.addView(
      previewCard,
      LinearLayout.LayoutParams(
        (256 * density).toInt(),
        LinearLayout.LayoutParams.WRAP_CONTENT,
      ).apply {
        topMargin = (4 * density).toInt()
      },
    )

    addView(rootLayout, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    installCircleTouchHandler()
  }

  private fun makeMiniChip(
    label: String,
    textColor: Int = Color.rgb(0xD1, 0xFA, 0xE5),
    onClick: () -> Unit,
  ): TextView =
    TextView(context).apply {
      text = label
      setTextColor(textColor)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
      typeface = cairoTypeface ?: Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
      minWidth = (30 * density).toInt()
      minHeight = (30 * density).toInt()
      setPadding((7 * density).toInt(), (4 * density).toInt(), (7 * density).toInt(), (4 * density).toInt())
      val lp =
        LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.WRAP_CONTENT,
          LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
          marginStart = (3 * density).toInt()
        }
      layoutParams = lp
      background =
        GradientDrawable().apply {
          shape = GradientDrawable.RECTANGLE
          cornerRadius = 11 * density
          setColor(Color.argb(175, 0x13, 0x29, 0x22))
        }
      setOnClickListener { onClick() }
    }

  @SuppressLint("ClickableViewAccessibility")
  private fun installCircleTouchHandler() {
    var dragStartX = 0
    var dragStartY = 0
    var touchStartX = 0f
    var touchStartY = 0f
    var isDragging = false

    circleContainer.setOnTouchListener { _, event ->
      val lp = windowParams ?: return@setOnTouchListener false
      when (event.action) {
        MotionEvent.ACTION_DOWN -> {
          dragStartX = lp.x
          dragStartY = lp.y
          touchStartX = event.rawX
          touchStartY = event.rawY
          isDragging = false
          alpha = 1.0f
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = event.rawX - touchStartX
          val dy = event.rawY - touchStartY
          if (!isDragging && (abs(dx) > 10 || abs(dy) > 10)) {
            isDragging = true
            setMenuExpanded(false)
            previewCard.visibility = View.GONE
            statusBadge.visibility = View.GONE
            crosshairDot.visibility = View.VISIBLE
            onDragStarted()
          }
          if (isDragging) {
            val circlePx = getCircleSizePx()
            val maxX = (screenWidthPx - circlePx).coerceAtLeast(0)
            val maxY = (screenHeightPx - circlePx).coerceAtLeast(0)
            lp.x = (dragStartX + dx.toInt()).coerceIn(0, maxX)
            lp.y = (dragStartY + dy.toInt()).coerceIn(0, maxY)
            runCatching { windowManager.updateViewLayout(this, lp) }

            val (cx, cy) = getCircleCenterOnScreen()
            onDragMoved(cx, cy, event.rawX.roundToInt(), event.rawY.roundToInt())
          }
          true
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          crosshairDot.visibility = View.GONE
          alpha = if (isMenuExpanded) 1.0f else 0.92f
          if (isDragging) {
            isDragging = false
            val (cx, cy) = getCircleCenterOnScreen()
            onPositionSaved(lp.x, lp.y)
            onDragReleased(cx, cy, event.rawX.roundToInt(), event.rawY.roundToInt())
          } else {
            // Single tap toggles compact mini-pill (or handles active error badge)
            val err = currentStatus as? LensRuntimeStatus.Error
            if (err != null && err.action == LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION) {
              onOpenAccessibilitySettings()
            } else {
              setMenuExpanded(!isMenuExpanded)
            }
          }
          true
        }
        else -> false
      }
    }
  }

  private fun setMenuExpanded(expanded: Boolean) {
    mainHandler.removeCallbacks(autoHideMenuRunnable)
    isMenuExpanded = expanded
    miniMenuPill.visibility = if (expanded) View.VISIBLE else View.GONE
    alpha = if (expanded) 1.0f else 0.92f
    if (expanded) {
      mainHandler.postDelayed(autoHideMenuRunnable, 4500L)
    }
  }

  private fun getCircleSizePx(): Int =
    (currentSettings.lensDiameterDp * density).roundToInt().coerceAtLeast((44 * density).roundToInt())

  fun getCircleCenterOnScreen(): Pair<Int, Int> {
    val loc = IntArray(2)
    circleContainer.getLocationOnScreen(loc)
    val w = circleContainer.width.takeIf { it > 0 } ?: getCircleSizePx()
    val h = circleContainer.height.takeIf { it > 0 } ?: getCircleSizePx()
    return (loc[0] + w / 2) to (loc[1] + h / 2)
  }

  fun nudgeAwayFromBounds(
    targetBounds: PixelRect,
    isBottomInput: Boolean = false,
  ) {
    val lp = windowParams ?: return
    val sizePx = getCircleSizePx()
    val circleRect = PixelRect(lp.x, lp.y, lp.x + sizePx, lp.y + sizePx)
    if (!circleRect.intersects(targetBounds)) return

    val pad = (10 * density).toInt()
    val maxX = (screenWidthPx - sizePx).coerceAtLeast(0)
    val maxY = (screenHeightPx - sizePx).coerceAtLeast(0)

    if (isBottomInput) {
      val aboveY = (targetBounds.top - sizePx - pad).coerceIn(48, maxY)
      if (aboveY != lp.y) {
        lp.y = aboveY
        runCatching { windowManager.updateViewLayout(this, lp) }
        onPositionSaved(lp.x, lp.y)
      }
      return
    }

    // Gently shift the small circle just outside the right/left margin of the translated bubble so text stays 100% readable
    val spaceLeft = targetBounds.left - sizePx - pad
    val spaceRight = screenWidthPx - (targetBounds.right + pad + sizePx)
    if (spaceRight >= 0 || spaceLeft >= 0) {
      val newX =
        (if (spaceRight >= 0) targetBounds.right + pad else spaceLeft).coerceIn(0, maxX)
      if (newX != lp.x) {
        lp.x = newX
        runCatching { windowManager.updateViewLayout(this, lp) }
        onPositionSaved(lp.x, lp.y)
      }
      return
    }

    // Wide bubble fallback: park cleanly just above or below it
    val aboveY = targetBounds.top - sizePx - pad
    val newY =
      if (aboveY >= 48) aboveY
      else (targetBounds.bottom + pad).coerceIn(0, maxY)
    if (newY != lp.y) {
      lp.y = newY
      runCatching { windowManager.updateViewLayout(this, lp) }
      onPositionSaved(lp.x, lp.y)
    }
  }

  fun attach(screenWidth: Int, screenHeight: Int, settings: AppSettings) {
    screenWidthPx = screenWidth
    screenHeightPx = screenHeight
    currentSettings = settings
    if (isAttached) return

    val overlayType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
      }

    val sizePx = (settings.lensDiameterDp * density).roundToInt()
    val defaultX = (screenWidth - sizePx - (14 * density).toInt()).coerceAtLeast(8)
    val defaultY = (screenHeight * 0.36f).roundToInt().coerceAtLeast(64)

    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = if (settings.lensPosX >= 0) settings.lensPosX.coerceIn(0, (screenWidth - sizePx).coerceAtLeast(0)) else defaultX
        y = if (settings.lensPosY >= 0) settings.lensPosY.coerceIn(0, (screenHeight - sizePx).coerceAtLeast(0)) else defaultY
      }

    applySettings(settings)
    runCatching {
      windowManager.addView(this, params)
      windowParams = params
      isAttached = true
    }
  }

  fun updateScreenDimensions(screenWidth: Int, screenHeight: Int) {
    screenWidthPx = screenWidth
    screenHeightPx = screenHeight
    val lp = windowParams ?: return
    val sizePx = getCircleSizePx()
    lp.x = lp.x.coerceIn(0, (screenWidth - sizePx).coerceAtLeast(0))
    lp.y = lp.y.coerceIn(0, (screenHeight - sizePx).coerceAtLeast(0))
    if (isAttached) {
      runCatching { windowManager.updateViewLayout(this, lp) }
    }
  }

  fun applySettings(settings: AppSettings) {
    currentSettings = settings
    val sizePx = (settings.lensDiameterDp * density).roundToInt().coerceAtLeast((44 * density).roundToInt())
    val lp = circleContainer.layoutParams as? LinearLayout.LayoutParams
    if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
      lp.width = sizePx
      lp.height = sizePx
      circleContainer.layoutParams = lp
    }
    if (settings.lensDisplayMode != LensDisplayMode.LENS_PREVIEW) {
      previewCard.visibility = View.GONE
    }
    val winLp = windowParams
    if (isAttached && winLp != null && settings.lensPosX == -1 && settings.lensPosY == -1) {
      winLp.x = (screenWidthPx - sizePx - (14 * density).toInt()).coerceAtLeast(8)
      winLp.y = (screenHeightPx * 0.36f).roundToInt().coerceAtLeast(64)
      runCatching { windowManager.updateViewLayout(this, winLp) }
    }
  }

  fun setHoverTargetActive(active: Boolean) {
    val strokeColor =
      if (active) Color.rgb(0x6E, 0xE7, 0xB7) else Color.rgb(0x10, 0xB9, 0x81)
    circleRingDrawable.setStroke((if (active) 3f else 2.2f * density).toInt().coerceAtLeast(2), strokeColor)
  }

  fun updateStatus(status: LensRuntimeStatus) {
    currentStatus = status
    mainHandler.removeCallbacks(autoHideBadgeRunnable)
    when (status) {
      LensRuntimeStatus.Inactive,
      LensRuntimeStatus.Ready,
      LensRuntimeStatus.Paused -> {
        loadingSpinner.visibility = View.GONE
        statusBadge.visibility = View.GONE
        setHoverTargetActive(false)
      }
      LensRuntimeStatus.Scanning -> {
        loadingSpinner.visibility = View.VISIBLE
        statusBadge.visibility = View.GONE
      }
      is LensRuntimeStatus.Translated -> {
        loadingSpinner.visibility = View.GONE
        statusBadge.visibility = View.GONE
        pulseSuccess()
      }
      is LensRuntimeStatus.Error -> {
        loadingSpinner.visibility = View.GONE
        setHoverTargetActive(false)
        statusBadge.text =
          when (status.action) {
            LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION -> "فعّل خدمة قراءة النص (اضغط هنا)"
            LensErrorAction.OPEN_OFFLINE_MODELS -> "${status.titleArabic} — اضغط للتحميل"
            else -> status.titleArabic
          }
        statusBadge.visibility = View.VISIBLE
        if (status.action != LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION) {
          mainHandler.postDelayed(autoHideBadgeRunnable, 2800L)
        }
      }
    }
  }

  fun showTransientSuccess(messageArabic: String) {
    mainHandler.removeCallbacks(autoHideBadgeRunnable)
    statusBadge.text = messageArabic
    statusBadge.visibility = View.VISIBLE
    mainHandler.postDelayed(autoHideBadgeRunnable, 2100L)
  }

  fun showPreviewPlacements(placements: List<LensOverlayPlacement>) {
    if (currentSettings.lensDisplayMode != LensDisplayMode.LENS_PREVIEW || placements.isEmpty()) {
      previewCard.visibility = View.GONE
      return
    }
    val translated = placements.joinToString("\n") { it.translatedText }
    val original = placements.joinToString(" • ") { it.originalText }
    previewTranslatedTv.text = translated
    previewOriginalTv.text = original
    previewCopyBtn.text = "نسخ الترجمة"
    previewCopyBtn.setOnClickListener {
      WhatsAppShareHelper.copyToClipboard(context, "Alawni Lens", translated)
      previewCopyBtn.text = "تم النسخ ✓"
    }
    previewCard.visibility = View.VISIBLE
  }

  fun detach() {
    mainHandler.removeCallbacks(autoHideMenuRunnable)
    mainHandler.removeCallbacks(autoHideBadgeRunnable)
    if (!isAttached) return
    runCatching { windowManager.removeView(this) }
    isAttached = false
    windowParams = null
  }

  private fun pulseSuccess() {
    circleRingDrawable.setStroke((2.8f * density).toInt().coerceAtLeast(2), Color.rgb(0x34, 0xD3, 0x99))
    circleContainer.animate().scaleX(1.10f).scaleY(1.10f).setDuration(110).withEndAction {
      circleContainer.animate().scaleX(1f).scaleY(1f).setDuration(140).withEndAction {
        circleRingDrawable.setStroke((2.2f * density).toInt().coerceAtLeast(2), Color.rgb(0x10, 0xB9, 0x81))
      }.start()
    }.start()
  }

  private fun handleBadgeTap() {
    val err = currentStatus as? LensRuntimeStatus.Error ?: return
    statusBadge.visibility = View.GONE
    when (err.action) {
      LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION -> onOpenAccessibilitySettings()
      LensErrorAction.OPEN_OFFLINE_MODELS -> onOpenModels()
      LensErrorAction.OPEN_LENS_SETTINGS -> onOpenSettings()
      else -> Unit
    }
  }
}
