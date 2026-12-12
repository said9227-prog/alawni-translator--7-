package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.domain.model.ExtractedScreenText
import com.example.domain.model.PixelRect
import com.example.service.lens.AccessibilityNodeExtractor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Accessibility Service powering ALAWNI TRANSLATOR's Hi-Translate-style circular lens.
 * Reads ONLY the visible UI text node directly beneath the floating circular lens pointer
 * (or visible text blocks during an explicit full-screen scan), never capturing screenshots
 * or storing chat history. Also supports in-place text replacement on editable message inputs.
 */
class AlawniAccessibilityService : AccessibilityService() {

  override fun onServiceConnected() {
    super.onServiceConnected()
    instance = this
    _isConnectedFlow.value = true
    setLensActiveEventsEnabled(screenChangeListener != null)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    val listener = screenChangeListener ?: return
    if (event == null) return
    val pkg = event.packageName?.toString().orEmpty()
    if (pkg.isEmpty() || pkg == packageName) return

    when (event.eventType) {
      AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
        listener.invoke(pkg, true)
      }
      AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
        // Clear stale overlays when user switches apps or navigates between chats
        if (pkg != "com.android.systemui") {
          listener.invoke(pkg, false)
        }
      }
    }
  }

  /**
   * Power-saving control: delivers scroll/window events ONLY while the Floating Lens is active.
   * When the lens is closed, eventTypes = 0 ensures zero background battery wakeups.
   */
  fun setLensActiveEventsEnabled(active: Boolean) {
    runCatching {
      val info = serviceInfo ?: return
      val targetEvents =
        if (active) {
          AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        } else {
          0
        }
      if (info.eventTypes != targetEvents) {
        info.eventTypes = targetEvents
        serviceInfo = info
      }
    }
  }

  override fun onInterrupt() {
    // No persistent speech or queued state to interrupt
  }

  override fun onUnbind(intent: android.content.Intent?): Boolean {
    if (instance === this) {
      instance = null
    }
    _isConnectedFlow.value = false
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    if (instance === this) {
      instance = null
    }
    _isConnectedFlow.value = false
    super.onDestroy()
  }

  fun findTextAtPoint(screenX: Int, screenY: Int, density: Float): ExtractedScreenText? =
    AccessibilityNodeExtractor.extractAtPoint(
      service = this,
      screenX = screenX,
      screenY = screenY,
      density = density,
    )

  fun extractAllVisibleTexts(safeViewport: PixelRect): List<ExtractedScreenText> =
    AccessibilityNodeExtractor.extractVisibleScreen(
      service = this,
      safeViewport = safeViewport,
    )

  /**
   * Replaces the full text inside an editable input node (such as WhatsApp's "Type a message" EditText)
   * with [replacementText] in-place. Tries [AccessibilityNodeInfo.ACTION_SET_TEXT] first, then falls back
   * to focus + select-all + clipboard paste if the app uses a custom editor.
   */
  @Suppress("DEPRECATION")
  fun replaceEditableText(
    bounds: PixelRect,
    expectedSourceText: String,
    replacementText: String,
  ): Boolean {
    if (replacementText.isBlank()) return false
    val node =
      AccessibilityNodeExtractor.findLiveEditableNode(
        service = this,
        targetBounds = bounds,
        expectedText = expectedSourceText,
      ) ?: return false

    return try {
      val setArgs =
        Bundle().apply {
          putCharSequence(
            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
            replacementText,
          )
        }
      if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
        return true
      }

      // Fallback path for custom rich editors: focus -> select all -> clipboard paste
      node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
      val currentLen =
        node.text?.length?.takeIf { it > 0 } ?: expectedSourceText.length.coerceAtLeast(0)
      val selectionArgs =
        Bundle().apply {
          putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
          putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, currentLen)
        }
      node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selectionArgs)

      val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      val pasteOk =
        if (clipboard != null) {
          clipboard.setPrimaryClip(ClipData.newPlainText("Alawni Input Translation", replacementText))
          node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } else {
          false
        }
      pasteOk
    } catch (_: Exception) {
      false
    } finally {
      runCatching { node.recycle() }
    }
  }

  companion object {
    @Volatile
    var instance: AlawniAccessibilityService? = null
      private set

    private val _isConnectedFlow = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    @Volatile
    private var screenChangeListener: ((packageName: String, isScroll: Boolean) -> Unit)? = null

    fun registerScreenChangeListener(listener: ((packageName: String, isScroll: Boolean) -> Unit)?) {
      screenChangeListener = listener
    }

    fun isServiceEnabled(context: Context): Boolean {
      if (instance != null) return true
      val enabledServices =
        runCatching {
          Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          )
        }.getOrNull().orEmpty()
      if (enabledServices.isBlank()) return false

      val expectedFull = ComponentName(context, AlawniAccessibilityService::class.java).flattenToString()
      val expectedShort = ComponentName(context, AlawniAccessibilityService::class.java).flattenToShortString()
      val splitter = TextUtils.SimpleStringSplitter(':')
      splitter.setString(enabledServices)
      while (splitter.hasNext()) {
        val component = splitter.next()
        if (component.equals(expectedFull, ignoreCase = true) ||
          component.equals(expectedShort, ignoreCase = true)
        ) {
          return true
        }
      }
      return false
    }
  }
}
