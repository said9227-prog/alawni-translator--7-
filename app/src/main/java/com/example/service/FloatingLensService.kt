package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.AlawniApplication
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppSettings
import com.example.domain.model.AppLanguage
import com.example.domain.model.ExtractedScreenText
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensErrorAction
import com.example.domain.model.LensRuntimeStatus
import com.example.domain.model.OcrTextBlock
import com.example.domain.model.PixelRect
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.service.lens.FloatingLensView
import com.example.service.lens.LensControllerState
import com.example.service.lens.LensTranslationBatchOutcome
import com.example.service.lens.TranslationCache
import com.example.service.lens.TranslationEngine
import com.example.service.lens.TranslationOverlay
import com.example.service.lens.VisualReplacementPlanner
import com.example.ui.lens.LensSettingsActivity
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground Service powering the ALAWNI TRANSLATOR Circular Floating Lens (Hi Translate UX):
 * - No MediaProjection or screen-capture permission needed
 * - Queries AlawniAccessibilityService for exact text & coordinates beneath the 54dp circular lens
 * - Automatically translates a hovered message on dwell and cancels/clears when the lens moves away
 * - Automatically converts Arabic text inside editable chat input boxes (e.g. WhatsApp) into Indonesian in-place
 * - Translates offline via Argos CTranslate2 or online via LibreTranslate with L1/L2 caching
 */
class FloatingLensService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private lateinit var app: AlawniApplication
  private lateinit var windowManager: WindowManager
  private lateinit var translationEngine: TranslationEngine
  private lateinit var translationOverlay: TranslationOverlay
  private var lensView: FloatingLensView? = null

  private var currentSettings: AppSettings = AppSettings()
  private var hoverJob: Job? = null
  private var hoverDwellJob: Job? = null
  private var activeTranslateJob: Job? = null
  private var dwellTargetNode: ExtractedScreenText? = null
  private var lastHoveredNode: ExtractedScreenText? = null
  private var lastPlacementTimestampMs: Long = 0L

  private var activeTranslatedBounds: PixelRect? = null
  private var lastTriggerCenter: Pair<Int, Int>? = null
  private var lastHandledBounds: PixelRect? = null
  private var lastHandledOriginalText: String? = null
  private var lastHandledOutputText: String? = null
  private var lastHandledEditable: Boolean = false
  private var lastHandledTimestampMs: Long = 0L
  private var lastHoverSampleCenter: Pair<Int, Int>? = null

  private var screenWidthPx: Int = 720
  private var screenHeightPx: Int = 1504

  override fun onCreate() {
    super.onCreate()
    app = application as AlawniApplication
    windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

    val lensCache = TranslationCache(historyRepository = app.historyRepository, maxMemoryEntries = 256)
    translationEngine =
      TranslationEngine(
        coordinator = app.translationCoordinator,
        languageDetector = app.languageDetector,
        cache = lensCache,
      )
    translationOverlay =
      TranslationOverlay(
        context = this,
        windowManager = windowManager,
        ttsManager = app.ttsManager,
      )

    val (w, h) = queryDisplayDimensions(this)
    screenWidthPx = w
    screenHeightPx = h

    AlawniAccessibilityService.registerScreenChangeListener { _, _ ->
      val elapsedSincePlace = System.currentTimeMillis() - lastPlacementTimestampMs
      if (elapsedSincePlace > 500L && translationOverlay.hasActiveTranslations()) {
        serviceScope.launch {
          clearActiveTranslations()
        }
      }
    }
    AlawniAccessibilityService.instance?.setLensActiveEventsEnabled(true)

    serviceScope.launch {
      app.settingsRepository.settingsFlow.collect { updated ->
        currentSettings = updated
        lensView?.applySettings(updated)
        if (updated.lensDisplayMode == LensDisplayMode.LENS_PREVIEW) {
          translationOverlay.clearTranslations()
        }
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        stopLensServiceCleanly()
        return START_NOT_STICKY
      }
      ACTION_RESCAN -> {
        translateVisibleScreen()
        return START_STICKY
      }
    }

    if (!Settings.canDrawOverlays(this)) {
      LensControllerState.reportPermissionError(
        titleAr = "مطلوب إذن العرض فوق التطبيقات",
        messageAr = "يرجى منح إذن الظهور فوق التطبيقات لإظهار العدسة الدائرية.",
        action = LensErrorAction.REQUEST_OVERLAY_PERMISSION,
      )
      stopSelf()
      return START_NOT_STICKY
    }

    startLensForegroundNotification()

    val (w, h) = queryDisplayDimensions(this)
    screenWidthPx = w
    screenHeightPx = h

    serviceScope.launch {
      currentSettings = app.settingsRepository.settingsFlow.first()
      app.settingsRepository.setLensEnabled(true)
      attachLensViewIfNeeded()
      LensControllerState.setRunning(true)
      LensControllerState.setPaused(false)
      if (AlawniAccessibilityService.instance == null && !AlawniAccessibilityService.isServiceEnabled(this@FloatingLensService)) {
        updateStatus(
          LensRuntimeStatus.Error(
            titleArabic = "فعّل خدمة تسهيل الوصول",
            messageArabic = "فعّل خدمة «عدسة العوني للترجمة» من إعدادات تسهيل الوصول لقراءة النصوص بسحب العدسة.",
            action = LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION,
          )
        )
      } else {
        updateStatus(LensRuntimeStatus.Ready)
      }
    }

    return START_STICKY
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    val (w, h) = queryDisplayDimensions(this)
    screenWidthPx = w
    screenHeightPx = h
    clearActiveTranslations()
    lensView?.updateScreenDimensions(w, h)
  }

  private fun startLensForegroundNotification() {
    val channelId = "alawni_floating_lens"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      val channel =
        NotificationChannel(
          channelId,
          getString(R.string.lens_notification_channel),
          NotificationManager.IMPORTANCE_LOW,
        )
      manager.createNotificationChannel(channel)
    }

    val openSettingsPending =
      PendingIntent.getActivity(
        this,
        101,
        Intent(this, LensSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
      )
    val stopPending =
      PendingIntent.getService(
        this,
        103,
        Intent(this, FloatingLensService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(this, channelId)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.lens_notification_title))
        .setContentText(getString(R.string.lens_notification_body))
        .setContentIntent(openSettingsPending)
        .addAction(0, "إغلاق العدسة", stopPending)
        .setOngoing(true)
        .build()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun attachLensViewIfNeeded() {
    if (lensView != null) return
    val view =
      FloatingLensView(
        context = this,
        windowManager = windowManager,
        onDragStarted = {
          hoverJob?.cancel()
          hoverDwellJob?.cancel()
          activeTranslateJob?.cancel()
          dwellTargetNode = null
          lastHoveredNode = null
          lastHoverSampleCenter = null
          activeTranslatedBounds = null
          lastTriggerCenter = null
          clearHandledSignature()
          clearActiveTranslations()
          translationOverlay.showCloseDropZone(
            visible = true,
            highlighted = false,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
          )
        },
        onDragMoved = { cx, cy, rawX, rawY ->
          handleLensDragMoved(cx, cy, rawX, rawY)
        },
        onDragReleased = { cx, cy, rawX, rawY ->
          handleLensDragReleased(cx, cy, rawX, rawY)
        },
        onPositionSaved = { x, y ->
          serviceScope.launch { app.settingsRepository.saveLensPosition(x, y) }
        },
        onScanFullScreenRequested = {
          translateVisibleScreen()
        },
        onClearTranslationsRequested = {
          clearActiveTranslations()
        },
        onOpenSettings = {
          startActivity(
            Intent(this, LensSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        },
        onOpenAccessibilitySettings = {
          openAccessibilitySettings()
        },
        onOpenModels = {
          startActivity(
            Intent(this, MainActivity::class.java).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
              putExtra(EXTRA_OPEN_MODELS, true)
            }
          )
        },
        onCloseLens = { stopLensServiceCleanly() },
      )
    view.attach(screenWidthPx, screenHeightPx, currentSettings)
    lensView = view
  }

  private fun isInCloseDropZone(cx: Int, cy: Int, rawX: Int, rawY: Int): Boolean {
    val density = resources.displayMetrics.density
    val zoneYThreshold = screenHeightPx - (122 * density).toInt()
    val halfWidth = (62 * density).toInt()
    val centerNear = abs(cx - screenWidthPx / 2) <= halfWidth && cy >= zoneYThreshold
    val fingerNear = abs(rawX - screenWidthPx / 2) <= halfWidth && rawY >= zoneYThreshold
    return centerNear || fingerNear
  }

  private fun handleLensDragMoved(cx: Int, cy: Int, rawX: Int, rawY: Int) {
    val density = resources.displayMetrics.density
    val inClose = isInCloseDropZone(cx, cy, rawX, rawY)
    translationOverlay.showCloseDropZone(
      visible = true,
      highlighted = inClose,
      screenWidthPx = screenWidthPx,
      screenHeightPx = screenHeightPx,
    )
    if (inClose) {
      hoverJob?.cancel()
      hoverDwellJob?.cancel()
      activeTranslateJob?.cancel()
      dwellTargetNode = null
      lastHoveredNode = null
      activeTranslatedBounds = null
      lastTriggerCenter = null
      translationOverlay.clearHoverHighlight()
      if (translationOverlay.hasActiveTranslations()) {
        clearActiveTranslations()
      }
      lensView?.setHoverTargetActive(false)
      return
    }

    // Auto-cancel active translation when user moves the lens away from the translated target
    if (translationOverlay.hasActiveTranslations() || activeTranslateJob?.isActive == true) {
      val pad = (16 * density).toInt()
      val movedOutsideTarget =
        activeTranslatedBounds?.let { b ->
          cx !in (b.left - pad)..(b.right + pad) || cy !in (b.top - pad)..(b.bottom + pad)
        } ?: true
      val movedDistance =
        lastTriggerCenter?.let { (tx, ty) -> hypot((cx - tx).toDouble(), (cy - ty).toDouble()) }
          ?: Double.MAX_VALUE
      if (movedOutsideTarget && movedDistance > 20f * density) {
        activeTranslateJob?.cancel()
        activeTranslatedBounds = null
        lastTriggerCenter = null
        clearHandledSignature()
        clearActiveTranslations()
      }
    }

    val accessibility = AlawniAccessibilityService.instance ?: return
    val prevSample = lastHoverSampleCenter
    if (
      prevSample != null &&
        hoverJob?.isActive != true &&
        hypot((cx - prevSample.first).toDouble(), (cy - prevSample.second).toDouble()) < 5f * density &&
        lastHoveredNode != null
    ) {
      return
    }

    hoverJob?.cancel()
    hoverJob =
      serviceScope.launch {
        delay(40L)
        lastHoverSampleCenter = cx to cy
        val hit =
          withContext(Dispatchers.Default) {
            accessibility.findTextAtPoint(cx, cy, density)
          }
        lastHoveredNode = hit
        translationOverlay.showHoverHighlight(hit?.bounds)
        lensView?.setHoverTargetActive(hit != null)

        if (!currentSettings.lensAutoTranslateOnHover || hit == null) {
          hoverDwellJob?.cancel()
          dwellTargetNode = null
          return@launch
        }

        if (isAlreadyHandledInGesture(hit)) {
          hoverDwellJob?.cancel()
          dwellTargetNode = null
          return@launch
        }

        val prevDwell = dwellTargetNode
        val sameDwellTarget =
          prevDwell != null &&
            prevDwell.bounds == hit.bounds &&
            prevDwell.text == hit.text &&
            hoverDwellJob?.isActive == true
        if (!sameDwellTarget) {
          hoverDwellJob?.cancel()
          dwellTargetNode = hit
          val triggerX = cx
          val triggerY = cy
          hoverDwellJob =
            serviceScope.launch {
              val dwellMs = currentSettings.lensDebounceMs.toLong().coerceIn(100L, 1000L)
              delay(dwellMs)
              translationOverlay.clearHoverHighlight()
              handleExtractedNode(
                accessibility = accessibility,
                extracted = hit,
                triggerCx = triggerX,
                triggerCy = triggerY,
                fromDwell = true,
              )
            }
        }
      }
  }

  private fun handleLensDragReleased(cx: Int, cy: Int, rawX: Int, rawY: Int) {
    hoverJob?.cancel()
    hoverDwellJob?.cancel()
    dwellTargetNode = null
    translationOverlay.clearHoverHighlight()
    translationOverlay.showCloseDropZone(
      visible = false,
      highlighted = false,
      screenWidthPx = screenWidthPx,
      screenHeightPx = screenHeightPx,
    )
    lensView?.setHoverTargetActive(false)

    if (isInCloseDropZone(cx, cy, rawX, rawY)) {
      stopLensServiceCleanly()
      return
    }

    val accessibility = AlawniAccessibilityService.instance
    if (accessibility == null) {
      val enabledInSettings = AlawniAccessibilityService.isServiceEnabled(this)
      updateStatus(
        LensRuntimeStatus.Error(
          titleArabic =
            if (enabledInSettings) "أعد تفعيل خدمة تسهيل الوصول"
            else "فعّل خدمة تسهيل الوصول",
          messageArabic = "يلزم تفعيل خدمة «عدسة العوني للترجمة» لقراءة النصوص عند سحب العدسة.",
          action = LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION,
        )
      )
      return
    }

    activeTranslateJob?.cancel()
    activeTranslateJob =
      serviceScope.launch {
        val density = resources.displayMetrics.density
        val extracted =
          withContext(Dispatchers.Default) {
            accessibility.findTextAtPoint(cx, cy, density) ?: lastHoveredNode
          }
        lastHoveredNode = null

        if (extracted == null) {
          if (!translationOverlay.hasActiveTranslations() && !isRecentlyHandledInput()) {
            lensView?.showPreviewPlacements(emptyList())
            updateStatus(
              LensRuntimeStatus.Error(
                titleArabic = "لم يُكتشف نص هنا",
                messageArabic = "اسحب العدسة مباشرة فوق رسالة أو حقل كتابة ثم ارفع إصبعك.",
                action = LensErrorAction.NONE,
              )
            )
          }
          return@launch
        }

        // If hover-dwell already translated this exact bubble or converted this input field,
        // avoid re-translating on finger lift and cleanly nudge the circle away so text is readable.
        if (isAlreadyHandledInGesture(extracted)) {
          lensView?.nudgeAwayFromBounds(
            targetBounds = activeTranslatedBounds ?: extracted.bounds,
            isBottomInput = extracted.isEditable,
          )
          return@launch
        }

        handleExtractedNode(
          accessibility = accessibility,
          extracted = extracted,
          triggerCx = cx,
          triggerCy = cy,
          fromDwell = false,
        )
      }
  }

  private fun handleExtractedNode(
    accessibility: AlawniAccessibilityService,
    extracted: ExtractedScreenText,
    triggerCx: Int,
    triggerCy: Int,
    fromDwell: Boolean,
  ) {
    activeTranslateJob?.cancel()
    activeTranslateJob =
      serviceScope.launch {
        val startMs = System.currentTimeMillis()
        updateStatus(LensRuntimeStatus.Scanning)

        if (extracted.isEditable) {
          translateAndReplaceEditableNode(
            accessibility = accessibility,
            extracted = extracted,
            startMs = startMs,
            triggerCx = triggerCx,
            triggerCy = triggerCy,
            fromDwell = fromDwell,
          )
        } else {
          translateAndRenderNodes(
            nodes = listOf(extracted),
            startMs = startMs,
            nudgeLensAway = !fromDwell,
            triggerCenter = triggerCx to triggerCy,
          )
        }
      }
  }

  private suspend fun translateAndReplaceEditableNode(
    accessibility: AlawniAccessibilityService,
    extracted: ExtractedScreenText,
    startMs: Long,
    triggerCx: Int,
    triggerCy: Int,
    fromDwell: Boolean,
  ) {
    val currentLens = lensView ?: return
    val detectedSource =
      withContext(Dispatchers.Default) {
        app.languageDetector.detect(extracted.text).language
      }
    val targetLang = resolveEditableTargetLanguage(detectedSource, currentSettings)
    // Keep CTranslate2 warm across active lens gestures; idle auto-unload frees RAM & battery after 45s
    val effectiveSettings =
      currentSettings.copy(
        lensTargetLanguage = targetLang,
        lensAutoDetectSource = true,
        releaseMemoryAfterTranslation = false,
      )

    try {
      when (val outcome = translationEngine.translateSingleText(extracted.text, effectiveSettings)) {
        is TranslationOutcome.Failure -> {
          val action =
            if (outcome.isMissingModel) LensErrorAction.OPEN_OFFLINE_MODELS
            else LensErrorAction.RETRY_SCAN
          updateStatus(
            LensRuntimeStatus.Error(
              titleArabic = outcome.title.ifBlank { "تعذّر تحويل الرسالة" },
              messageArabic = outcome.message,
              action = action,
            )
          )
        }
        is TranslationOutcome.Success -> {
          val translatedText = outcome.result.translatedText
          val replaced =
            accessibility.replaceEditableText(
              bounds = extracted.bounds,
              expectedSourceText = extracted.text,
              replacementText = translatedText,
            )

          recordHandledSignature(
            bounds = extracted.bounds,
            originalText = extracted.text,
            outputText = translatedText,
            isEditable = true,
          )
          lastPlacementTimestampMs = System.currentTimeMillis()
          activeTranslatedBounds = extracted.bounds
          lastTriggerCenter = triggerCx to triggerCy

          val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
          val detectedTag = outcome.result.effectiveSourceLanguage.shortTag
          val targetTag = targetLang.shortTag
          val engineName = outcome.result.engineLabel

          translationOverlay.clearTranslations()
          currentLens.showPreviewPlacements(emptyList())
          LensControllerState.updateLastCaptureInfo(
            "تحويل الحقل ($detectedTag → $targetTag) • $engineName • ${elapsed}ms"
          )
          updateStatus(
            LensRuntimeStatus.Translated(
              blockCount = 1,
              detectedSummary = "$detectedTag → $targetTag",
              engineLabel = engineName,
              elapsedMs = elapsed,
            )
          )

          if (replaced) {
            currentLens.showTransientSuccess("تم التحويل إلى ${targetLang.arabicName} ✓")
          } else {
            WhatsAppShareHelper.copyToClipboard(
              this@FloatingLensService,
              "Alawni Input Translation",
              translatedText,
            )
            currentLens.showTransientSuccess("تم نسخ التحويل إلى ${targetLang.arabicName} ✓")
          }

          if (!fromDwell) {
            currentLens.nudgeAwayFromBounds(extracted.bounds, isBottomInput = true)
          }
        }
      }
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (ex: Exception) {
      updateStatus(
        LensRuntimeStatus.Error(
          titleArabic = "تعذّر تحويل الرسالة",
          messageArabic = ex.message ?: "حدث خطأ غير متوقع أثناء تحويل حقل الكتابة.",
          action = LensErrorAction.RETRY_SCAN,
        )
      )
    }
  }

  private fun translateVisibleScreen() {
    val accessibility = AlawniAccessibilityService.instance
    if (accessibility == null) {
      updateStatus(
        LensRuntimeStatus.Error(
          titleArabic = "فعّل خدمة تسهيل الوصول",
          messageArabic = "يلزم تفعيل خدمة «عدسة العوني للترجمة» لترجمة نصوص الشاشة.",
          action = LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION,
        )
      )
      return
    }

    activeTranslateJob?.cancel()
    activeTranslateJob =
      serviceScope.launch {
        val startMs = System.currentTimeMillis()
        updateStatus(LensRuntimeStatus.Scanning)
        val density = resources.displayMetrics.density
        val safeViewport = computeSafeViewport(density)
        val extractedList =
          withContext(Dispatchers.Default) {
            accessibility.extractAllVisibleTexts(safeViewport)
          }

        if (extractedList.isEmpty()) {
          translationOverlay.clearTranslations()
          lensView?.showPreviewPlacements(emptyList())
          updateStatus(
            LensRuntimeStatus.Error(
              titleArabic = "لم يُكتشف نص على الشاشة",
              messageArabic = "افتح محادثة أو صفحة تحتوي على نص واضح ثم جرّب مرة أخرى.",
              action = LensErrorAction.NONE,
            )
          )
          return@launch
        }

        translateAndRenderNodes(extractedList, startMs, nudgeLensAway = false)
      }
  }

  private suspend fun translateAndRenderNodes(
    nodes: List<ExtractedScreenText>,
    startMs: Long,
    nudgeLensAway: Boolean,
    triggerCenter: Pair<Int, Int>? = null,
  ) {
    val currentLens = lensView ?: return
    val blocks =
      nodes.map { node ->
        OcrTextBlock(
          text = node.text,
          bounds = node.bounds,
          lines = emptyList(),
          confidence = 1.0f,
          scriptHint = "accessibility",
        )
      }

    try {
      // Keep model weights warm during active lens use (45s idle timer releases memory automatically)
      val warmLensSettings = currentSettings.copy(releaseMemoryAfterTranslation = false)
      when (val outcome = translationEngine.translateBlocks(blocks, warmLensSettings)) {
        is LensTranslationBatchOutcome.Failure -> {
          translationOverlay.clearTranslations()
          updateStatus(
            LensRuntimeStatus.Error(
              titleArabic = outcome.titleArabic,
              messageArabic = outcome.messageArabic,
              action =
                if (outcome.isMissingModel) LensErrorAction.OPEN_OFFLINE_MODELS
                else LensErrorAction.RETRY_SCAN,
            )
          )
        }
        is LensTranslationBatchOutcome.Success -> {
          val items = outcome.items
          val isDarkTheme =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
              Configuration.UI_MODE_NIGHT_YES
          val palettes =
            items.map { item ->
              VisualReplacementPlanner.inferBubblePalette(
                isDarkTheme = isDarkTheme,
                blockBounds = item.block.bounds,
                screenWidthPx = screenWidthPx,
              )
            }

          val density = resources.displayMetrics.density
          val safeViewport = computeSafeViewport(density)
          val placements =
            VisualReplacementPlanner.planPlacements(
              items = items,
              palettes = palettes,
              safeViewport = safeViewport,
              density = density,
              fontScale = currentSettings.lensFontScale,
              overlayAlpha = currentSettings.lensOverlayAlpha,
            )

          lastPlacementTimestampMs = System.currentTimeMillis()
          if (nodes.size == 1) {
            val single = nodes.first()
            activeTranslatedBounds = placements.firstOrNull()?.renderBounds ?: single.bounds
            lastTriggerCenter = triggerCenter
            recordHandledSignature(
              bounds = single.bounds,
              originalText = single.text,
              outputText = items.firstOrNull()?.result?.translatedText,
              isEditable = single.isEditable,
            )
          } else {
            activeTranslatedBounds = null
            lastTriggerCenter = null
          }

          if (currentSettings.lensDisplayMode == LensDisplayMode.LENS_PREVIEW) {
            translationOverlay.clearTranslations()
            currentLens.showPreviewPlacements(placements)
          } else {
            currentLens.showPreviewPlacements(emptyList())
            translationOverlay.showPlacements(
              placements = placements,
              displayMode = currentSettings.lensDisplayMode,
              safeViewport = safeViewport,
              onPopupDismissed = { updateStatus(LensRuntimeStatus.Ready) },
            )
            if (nudgeLensAway && placements.size == 1 && currentSettings.lensDisplayMode == LensDisplayMode.REPLACE) {
              currentLens.nudgeAwayFromBounds(placements.first().renderBounds)
            }
          }

          val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
          val detectedTag = items.firstOrNull()?.result?.effectiveSourceLanguage?.shortTag ?: "?"
          val targetTag = currentSettings.lensTargetLanguage.shortTag
          val engineName = items.firstOrNull()?.result?.engineLabel ?: "Alawni"
          LensControllerState.updateLastCaptureInfo(
            "قراءة فورية • $engineName • ${elapsed}ms"
          )
          updateStatus(
            LensRuntimeStatus.Translated(
              blockCount = placements.size,
              detectedSummary = "$detectedTag → $targetTag",
              engineLabel = engineName,
              elapsedMs = elapsed,
            )
          )
        }
      }
    } catch (cancel: CancellationException) {
      throw cancel
    } catch (ex: Exception) {
      updateStatus(
        LensRuntimeStatus.Error(
          titleArabic = "تعذّرت الترجمة",
          messageArabic = ex.message ?: "حدث خطأ غير متوقع أثناء الترجمة.",
          action = LensErrorAction.RETRY_SCAN,
        )
      )
    }
  }

  private fun recordHandledSignature(
    bounds: PixelRect,
    originalText: String,
    outputText: String?,
    isEditable: Boolean,
  ) {
    lastHandledBounds = bounds
    lastHandledOriginalText = originalText.trim()
    lastHandledOutputText = outputText?.trim()
    lastHandledEditable = isEditable
    lastHandledTimestampMs = System.currentTimeMillis()
  }

  private fun clearHandledSignature() {
    lastHandledBounds = null
    lastHandledOriginalText = null
    lastHandledOutputText = null
    lastHandledEditable = false
    lastHandledTimestampMs = 0L
  }

  private fun isRecentlyHandledInput(): Boolean =
    lastHandledEditable && (System.currentTimeMillis() - lastHandledTimestampMs) < 1800L

  private fun isAlreadyHandledInGesture(hit: ExtractedScreenText): Boolean {
    val prevBounds = lastHandledBounds ?: return false
    val clean = hit.text.trim()
    val matchesText = clean == lastHandledOriginalText || clean == lastHandledOutputText
    if (!matchesText) return false

    if (lastHandledEditable && hit.isEditable) {
      // EditText height may expand/shrink slightly after replacing Arabic with Indonesian
      return prevBounds.intersects(hit.bounds) ||
        (abs(prevBounds.left - hit.bounds.left) <= 36 && abs(prevBounds.top - hit.bounds.top) <= 36)
    }
    return abs(prevBounds.left - hit.bounds.left) <= 24 &&
      abs(prevBounds.top - hit.bounds.top) <= 24 &&
      abs(prevBounds.right - hit.bounds.right) <= 24 &&
      abs(prevBounds.bottom - hit.bounds.bottom) <= 24
  }

  private fun clearActiveTranslations() {
    translationOverlay.clearTranslations()
    lensView?.showPreviewPlacements(emptyList())
    updateStatus(LensRuntimeStatus.Ready)
  }

  private fun computeSafeViewport(density: Float): PixelRect {
    val topMargin = (28 * density).toInt()
    val sideMargin = (6 * density).toInt()
    val bottomMargin = (44 * density).toInt()
    return PixelRect(
      left = sideMargin,
      top = topMargin,
      right = (screenWidthPx - sideMargin).coerceAtLeast(sideMargin + 120),
      bottom = (screenHeightPx - bottomMargin).coerceAtLeast(topMargin + 180),
    )
  }

  private fun openAccessibilitySettings() {
    val intent =
      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    startActivity(intent)
  }

  private fun updateStatus(status: LensRuntimeStatus) {
    LensControllerState.updateStatus(status)
    lensView?.updateStatus(status)
  }

  private fun stopLensServiceCleanly() {
    hoverJob?.cancel()
    hoverDwellJob?.cancel()
    activeTranslateJob?.cancel()
    AlawniAccessibilityService.instance?.setLensActiveEventsEnabled(false)
    translationOverlay.clearAll()
    lensView?.detach()
    lensView = null
    app.offlineEngine.releaseMemory()
    serviceScope.launch { app.settingsRepository.setLensEnabled(false) }
    LensControllerState.setRunning(false)
    stopSelf()
  }

  override fun onDestroy() {
    super.onDestroy()
    AlawniAccessibilityService.registerScreenChangeListener(null)
    AlawniAccessibilityService.instance?.setLensActiveEventsEnabled(false)
    hoverJob?.cancel()
    hoverDwellJob?.cancel()
    activeTranslateJob?.cancel()
    translationOverlay.clearAll()
    lensView?.detach()
    lensView = null
    translationEngine.clearMemoryCache()
    app.offlineEngine.releaseMemory()
    LensControllerState.setRunning(false)
    serviceScope.cancel()
  }

  companion object {
    const val ACTION_START = "com.example.action.LENS_START"
    const val ACTION_STOP = "com.example.action.LENS_STOP"
    const val ACTION_RESCAN = "com.example.action.LENS_RESCAN"
    const val EXTRA_OPEN_MODELS = "extra_open_models"
    private const val NOTIFICATION_ID = 4092

    /**
     * Resolves the target language when the circular lens is placed on an editable input field
     * (e.g. WhatsApp's "Type a message" box). Arabic messages convert to [AppSettings.lensInputTargetLanguage]
     * (Indonesian by default), while text already in that language reverses back to Arabic.
     */
    fun resolveEditableTargetLanguage(
      detectedSource: AppLanguage?,
      settings: AppSettings,
    ): AppLanguage {
      val preferredInputTarget =
        if (settings.lensInputTargetLanguage == AppLanguage.ARABIC) AppLanguage.INDONESIAN
        else settings.lensInputTargetLanguage
      return when (detectedSource) {
        AppLanguage.ARABIC -> preferredInputTarget
        preferredInputTarget -> AppLanguage.ARABIC
        else -> preferredInputTarget
      }
    }

    fun start(context: Context) {
      val intent = Intent(context, FloatingLensService::class.java).setAction(ACTION_START)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      val intent = Intent(context, FloatingLensService::class.java).setAction(ACTION_STOP)
      runCatching { context.startService(intent) }
      context.stopService(Intent(context, FloatingLensService::class.java))
    }

    fun requestRescan(context: Context) {
      val intent = Intent(context, FloatingLensService::class.java).setAction(ACTION_RESCAN)
      runCatching { context.startService(intent) }
    }

    fun queryDisplayDimensions(context: Context): Pair<Int, Int> {
      val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = wm.currentWindowMetrics.bounds
        bounds.width().coerceAtLeast(320) to bounds.height().coerceAtLeast(480)
      } else {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        dm.widthPixels.coerceAtLeast(320) to dm.heightPixels.coerceAtLeast(480)
      }
    }
  }
}
