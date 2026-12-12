package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlin.math.abs

/**
 * Optional user-enabled floating translation bubble overlay.
 * Requires explicit SYSTEM_ALERT_WINDOW grant from the user and never scrapes other apps.
 * Tapping the bubble opens QuickTranslateActivity so the user can translate copied/pasted text.
 */
class FloatingBubbleService : Service() {

  private var windowManager: WindowManager? = null
  private var bubbleView: View? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }

    if (!Settings.canDrawOverlays(this)) {
      stopSelf()
      return START_NOT_STICKY
    }

    startForegroundCompat()
    showBubbleIfNeeded()
    return START_STICKY
  }

  private fun startForegroundCompat() {
    val channelId = "alawni_floating_bubble"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      val channel =
        NotificationChannel(
          channelId,
          getString(R.string.bubble_notification_channel),
          NotificationManager.IMPORTANCE_LOW,
        )
      manager.createNotificationChannel(channel)
    }

    val openAppIntent =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
      )
    val stopIntent =
      PendingIntent.getService(
        this,
        1,
        Intent(this, FloatingBubbleService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_IMMUTABLE,
      )

    val notification: Notification =
      NotificationCompat.Builder(this, channelId)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.bubble_notification_title))
        .setContentText(getString(R.string.bubble_notification_body))
        .setContentIntent(openAppIntent)
        .addAction(0, "Close Bubble", stopIntent)
        .setOngoing(true)
        .build()

    startForeground(NOTIFICATION_ID, notification)
  }

  @SuppressLint("ClickableViewAccessibility")
  private fun showBubbleIfNeeded() {
    if (bubbleView != null) return
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    windowManager = wm

    val density = resources.displayMetrics.density
    val sizePx = (54 * density).toInt()
    val pill =
      TextView(this).apply {
        text = "ع↔A"
        textSize = 14f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        width = sizePx
        height = sizePx
        elevation = 10 * density
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#047857"))
            setStroke((2 * density).toInt(), Color.parseColor("#6EE7B7"))
          }
        contentDescription = getString(R.string.quick_translate_title)
      }

    val overlayType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
      }

    val params =
      WindowManager.LayoutParams(
        sizePx,
        sizePx,
        overlayType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = (16 * density).toInt()
        y = (220 * density).toInt()
      }

    var startX = 0
    var startY = 0
    var touchX = 0f
    var touchY = 0f

    pill.setOnTouchListener { _, event ->
      when (event.action) {
        MotionEvent.ACTION_DOWN -> {
          startX = params.x
          startY = params.y
          touchX = event.rawX
          touchY = event.rawY
          true
        }
        MotionEvent.ACTION_MOVE -> {
          params.x = startX + (event.rawX - touchX).toInt()
          params.y = startY + (event.rawY - touchY).toInt()
          runCatching { wm.updateViewLayout(pill, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          val moved = abs(event.rawX - touchX) > 12 || abs(event.rawY - touchY) > 12
          if (!moved) {
            val clipboardText = WhatsAppShareHelper.readClipboardText(this)
            val quickIntent =
              Intent(this, QuickTranslateActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!clipboardText.isNullOrBlank()) {
                  putExtra(QuickTranslateActivity.EXTRA_INITIAL_TEXT, clipboardText)
                }
              }
            startActivity(quickIntent)
          }
          true
        }
        else -> false
      }
    }

    runCatching {
      wm.addView(pill, params)
      bubbleView = pill
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    bubbleView?.let { view -> runCatching { windowManager?.removeView(view) } }
    bubbleView = null
  }

  companion object {
    const val ACTION_STOP = "com.example.action.STOP_BUBBLE"
    private const val NOTIFICATION_ID = 4091

    fun start(context: Context) {
      val intent = Intent(context, FloatingBubbleService::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, FloatingBubbleService::class.java))
    }
  }
}
