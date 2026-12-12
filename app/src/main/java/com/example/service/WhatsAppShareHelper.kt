package com.example.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

object WhatsAppShareHelper {

  private const val WHATSAPP_PACKAGE = "com.whatsapp"
  private const val WHATSAPP_BUSINESS_PACKAGE = "com.whatsapp.w4b"

  fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
  }

  fun readClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
  }

  fun shareText(context: Context, text: String, chooserTitle: String = "Share translation") {
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    val chooser =
      Intent.createChooser(intent, chooserTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    context.startActivity(chooser)
  }

  fun shareToWhatsApp(context: Context, text: String): Boolean {
    val targetPackage = findInstalledWhatsAppPackage(context)
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        if (targetPackage != null) {
          setPackage(targetPackage)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }

    return runCatching {
      if (targetPackage != null) {
        context.startActivity(intent)
      } else {
        shareText(context, text, "Share via messaging app")
      }
      true
    }.getOrElse {
      shareText(context, text, "Share via messaging app")
      false
    }
  }

  fun findInstalledWhatsAppPackage(context: Context): String? {
    val pm = context.packageManager
    return listOf(WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE).firstOrNull { pkg ->
      isPackageInstalled(pm, pkg)
    }
  }

  private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean =
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0)
      }
      true
    }.getOrDefault(false)

  fun extractIncomingText(intent: Intent?): String? {
    if (intent == null) return null
    return when (intent.action) {
      Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
      Intent.ACTION_PROCESS_TEXT ->
        intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()?.takeIf {
          it.isNotEmpty()
        }
      else -> null
    }
  }
}
