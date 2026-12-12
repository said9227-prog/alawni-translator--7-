package com.example.ui.lens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AlawniApplication
import com.example.MainActivity
import com.example.data.local.AppSettings
import com.example.domain.model.AppLanguage
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensErrorAction
import com.example.domain.model.LensRuntimeStatus
import com.example.domain.model.TranslationMode
import com.example.service.AlawniAccessibilityService
import com.example.service.FloatingLensService
import com.example.service.lens.LensControllerState
import com.example.ui.TranslatorViewModel
import com.example.ui.theme.AlawniTheme
import kotlin.math.roundToInt

/**
 * Dedicated RTL Arabic settings & launch screen for ALAWNI TRANSLATOR Circular Floating Lens.
 * Uses AccessibilityService + Overlay (Hi Translate workflow) without any MediaProjection prompt.
 */
class LensSettingsActivity : ComponentActivity() {

  private val viewModel: TranslatorViewModel by viewModels {
    TranslatorViewModel.Factory(application as AlawniApplication)
  }

  @OptIn(ExperimentalMaterial3Api::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      AlawniTheme(themePreference = settings.themePreference) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
          Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
              TopAppBar(
                title = { Text("عدسة الترجمة الدائرية", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                  IconButton(onClick = { finish() }) {
                    Icon(
                      Icons.AutoMirrored.Filled.ArrowBack,
                      contentDescription = "رجوع",
                    )
                  }
                },
              )
            },
          ) { innerPadding ->
            LensSettingsScreen(
              settings = settings,
              viewModel = viewModel,
              onOpenOfflineModels = {
                startActivity(
                  Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(FloatingLensService.EXTRA_OPEN_MODELS, true)
                  }
                )
              },
              modifier = Modifier.padding(innerPadding),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LensSettingsScreen(
  settings: AppSettings,
  viewModel: TranslatorViewModel,
  onOpenOfflineModels: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val isRunning by LensControllerState.isServiceRunning.collectAsStateWithLifecycle()
  val isAccessibilityConnected by AlawniAccessibilityService.isConnectedFlow.collectAsStateWithLifecycle()
  val lensStatus by LensControllerState.status.collectAsStateWithLifecycle()
  val captureInfo by LensControllerState.lastCaptureInfo.collectAsStateWithLifecycle()

  var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
  var isAccessibilityEnabled by remember {
    mutableStateOf(
      isAccessibilityConnected || AlawniAccessibilityService.isServiceEnabled(context)
    )
  }

  DisposableEffect(lifecycleOwner, isAccessibilityConnected) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        canDrawOverlays = Settings.canDrawOverlays(context)
        isAccessibilityEnabled =
          AlawniAccessibilityService.instance != null ||
            AlawniAccessibilityService.isServiceEnabled(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    isAccessibilityEnabled =
      isAccessibilityConnected || AlawniAccessibilityService.isServiceEnabled(context)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val notificationLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      FloatingLensService.start(context)
    }

  fun openOverlaySettings() {
    val permIntent =
      Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
      )
    context.startActivity(permIntent)
  }

  fun openAccessibilitySettings() {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
  }

  fun startCircularLens() {
    canDrawOverlays = Settings.canDrawOverlays(context)
    isAccessibilityEnabled =
      AlawniAccessibilityService.instance != null ||
        AlawniAccessibilityService.isServiceEnabled(context)

    if (!canDrawOverlays) {
      openOverlaySettings()
      return
    }
    if (!isAccessibilityEnabled) {
      openAccessibilitySettings()
      return
    }
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      FloatingLensService.start(context)
    }
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier =
        modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Column(
        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        // Hero Launch / Stop Card (Hi Translate Circular Lens)
        ElevatedCard(
          shape = RoundedCornerShape(22.dp),
          colors =
            CardDefaults.elevatedCardColors(
              containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                Icons.Default.CenterFocusStrong,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "عدسة العوني الدائرية فوق التطبيقات",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                  text =
                    "ضع العدسة فوق أي رسالة في واتساب لترجمتها للعربية تلقائياً وتُزال الترجمة فور تحريكها، واسحبها إلى حقل الكتابة لتحويل رسالتك العربية إلى الإندونيسية فوراً.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
              }
            }

            if (captureInfo.isNotBlank()) {
              Text(
                text = "آخر ترجمة: $captureInfo",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              if (!isRunning) {
                Button(
                  onClick = { startCircularLens() },
                  modifier = Modifier.weight(1f).testTag("lens_start_button"),
                ) {
                  Icon(Icons.Default.PlayArrow, contentDescription = null)
                  Spacer(Modifier.width(6.dp))
                  Text("تشغيل العدسة الدائرية")
                }
              } else {
                Button(
                  onClick = { FloatingLensService.stop(context) },
                  colors =
                    ButtonDefaults.buttonColors(
                      containerColor = MaterialTheme.colorScheme.error,
                      contentColor = MaterialTheme.colorScheme.onError,
                    ),
                  modifier = Modifier.weight(1f).testTag("lens_stop_button"),
                ) {
                  Icon(Icons.Default.Close, contentDescription = null)
                  Spacer(Modifier.width(6.dp))
                  Text("إيقاف العدسة")
                }
                OutlinedButton(
                  onClick = { FloatingLensService.requestRescan(context) },
                  modifier = Modifier.testTag("lens_rescan_button"),
                ) {
                  Text("ترجمة الشاشة")
                }
              }
            }
          }
        }

        // 2-Step Permissions Checklist (No MediaProjection!)
        ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.AccessibilityNew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text("خطوات التفعيل (مرة واحدة فقط)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            // Step 1: Draw Over Apps
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(
                  imageVector =
                    if (canDrawOverlays) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                  contentDescription = null,
                  tint =
                    if (canDrawOverlays) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text =
                    if (canDrawOverlays) "١. إذن الظهور فوق التطبيقات مفعّل ✓"
                    else "١. إذن الظهور فوق التطبيقات",
                  style = MaterialTheme.typography.bodyMedium,
                )
              }
              if (!canDrawOverlays) {
                OutlinedButton(
                  onClick = { openOverlaySettings() },
                  modifier = Modifier.testTag("lens_overlay_permission_button"),
                ) {
                  Text("تفعيل")
                }
              }
            }

            HorizontalDivider()

            // Step 2: Accessibility Service
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(
                    imageVector =
                      if (isAccessibilityEnabled) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                    contentDescription = null,
                    tint =
                      if (isAccessibilityEnabled) MaterialTheme.colorScheme.primary
                      else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text =
                      if (isAccessibilityEnabled) "٢. خدمة قراءة النص (تسهيل الوصول) مفعّلة ✓"
                      else "٢. خدمة قراءة النص (تسهيل الوصول)",
                    style = MaterialTheme.typography.bodyMedium,
                  )
                }
                OutlinedButton(
                  onClick = { openAccessibilitySettings() },
                  modifier = Modifier.testTag("lens_accessibility_button"),
                ) {
                  Text(if (isAccessibilityEnabled) "الإعدادات" else "تفعيل")
                }
              }
              Text(
                text =
                  "إفصاح الخصوصية: تُستخدم خدمة تسهيل الوصول فقط لقراءة النص الموجود أسفل العدسة الدائرية عند سحبها، ولا تلتقط صوراً للشاشة ولا تحفظ المحادثات.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        // Current Lens Error / Action Banner
        val currentError = lensStatus as? LensRuntimeStatus.Error
        if (currentError != null) {
          Surface(
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().testTag("lens_error_banner"),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = currentError.titleArabic,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
              )
              Text(
                text = currentError.messageArabic,
                style = MaterialTheme.typography.bodySmall,
              )
              when (currentError.action) {
                LensErrorAction.OPEN_OFFLINE_MODELS -> {
                  OutlinedButton(onClick = onOpenOfflineModels) {
                    Text("فتح شاشة النماذج المحلية")
                  }
                }
                LensErrorAction.REQUEST_OVERLAY_PERMISSION -> {
                  OutlinedButton(onClick = { openOverlaySettings() }) {
                    Text("منح إذن الظهور فوق التطبيقات")
                  }
                }
                LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION -> {
                  OutlinedButton(onClick = { openAccessibilitySettings() }) {
                    Text("فتح إعدادات تسهيل الوصول")
                  }
                }
                LensErrorAction.RETRY_SCAN -> {
                  if (isRunning) {
                    OutlinedButton(onClick = { FloatingLensService.requestRescan(context) }) {
                      Text("إعادة المحاولة")
                    }
                  }
                }
                else -> Unit
              }
            }
          }
        }

        // Display Mode
        ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.Layers, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text("طريقة عرض الترجمة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              LensDisplayMode.entries.forEach { mode ->
                FilterChip(
                  selected = settings.lensDisplayMode == mode,
                  onClick = { viewModel.setLensDisplayMode(mode) },
                  label = { Text(mode.arabicTitle) },
                  modifier = Modifier.testTag("lens_display_mode_${mode.name.lowercase()}"),
                )
              }
            }
          }
        }

        // Languages & Translation Mode
        ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text("اللغات ومحرك الترجمة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            Text("اللغة المستهدفة لترجمة الرسائل الواردة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              AppLanguage.entries.forEach { lang ->
                FilterChip(
                  selected = settings.lensTargetLanguage == lang,
                  onClick = { viewModel.setLensTargetLanguage(lang) },
                  label = { Text(lang.arabicName) },
                  modifier = Modifier.testTag("lens_target_${lang.code}"),
                )
              }
            }

            HorizontalDivider()

            Text(
              "لغة تحويل رسائلك في حقل الكتابة (مثل واتساب)",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              "عند كتابة رسالة عربية في حقل الإرسال وسحب العدسة فوقها، يتم استبدالها مباشرة بهذه اللغة لتكون جاهزة للإرسال.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              AppLanguage.entries.filter { it != AppLanguage.ARABIC }.forEach { lang ->
                FilterChip(
                  selected = settings.lensInputTargetLanguage == lang,
                  onClick = { viewModel.setLensInputTargetLanguage(lang) },
                  label = { Text(lang.arabicName) },
                  modifier = Modifier.testTag("lens_input_target_${lang.code}"),
                )
              }
            }

            HorizontalDivider()

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("الترجمة التلقائية عند التوقف فوق النص", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                  "تترجم بمجرد تثبيت العدسة فوق الرسالة وتُلغى تلقائياً عند تحريكها.",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = settings.lensAutoTranslateOnHover,
                onCheckedChange = viewModel::setLensAutoTranslateOnHover,
                modifier = Modifier.testTag("lens_auto_hover_switch"),
              )
            }

            if (settings.lensAutoTranslateOnHover) {
              Text(
                "سرعة الاستجابة التلقائية: ${settings.lensDebounceMs} ملي ثانية",
                style = MaterialTheme.typography.bodySmall,
              )
              Slider(
                value = settings.lensDebounceMs.toFloat(),
                onValueChange = { viewModel.setLensDebounceMs(it.roundToInt()) },
                valueRange = 150f..800f,
                modifier = Modifier.testTag("lens_hover_delay_slider"),
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("اكتشاف لغة النص تلقائياً", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                  "يميز العربية والإنجليزية والإندونيسية تلقائياً.",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = settings.lensAutoDetectSource,
                onCheckedChange = viewModel::setLensAutoDetectSource,
                modifier = Modifier.testTag("lens_auto_detect_switch"),
              )
            }

            if (!settings.lensAutoDetectSource) {
              Text("لغة المصدر الثابتة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
              FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                AppLanguage.entries.forEach { lang ->
                  FilterChip(
                    selected = settings.lensSourceLanguage == lang,
                    onClick = { viewModel.setLensSourceLanguage(lang) },
                    label = { Text(lang.arabicName) },
                    modifier = Modifier.testTag("lens_source_${lang.code}"),
                  )
                }
              }
            }

            HorizontalDivider()

            Text("وضع الاتصال والترجمة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              TranslationMode.entries.forEach { mode ->
                FilterChip(
                  selected = settings.lensTranslationMode == mode,
                  onClick = { viewModel.setLensTranslationMode(mode) },
                  label = { Text(mode.arabicLabel) },
                  modifier = Modifier.testTag("lens_trans_mode_${mode.name.lowercase()}"),
                )
              }
            }
          }
        }

        // Circular Diameter, Overlay Alpha, Font Size & Reset
        ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Text("حجم العدسة الدائرية ومظهر الترجمة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Text("قطر العدسة الدائرية: ${settings.lensDiameterDp.roundToInt()} dp", style = MaterialTheme.typography.bodyMedium)
            Slider(
              value = settings.lensDiameterDp,
              onValueChange = viewModel::setLensDiameterDp,
              valueRange = 44f..76f,
              modifier = Modifier.testTag("lens_diameter_slider"),
            )

            Text("شفافية خلفية الترجمة: ${(settings.lensOverlayAlpha * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
              value = settings.lensOverlayAlpha,
              onValueChange = viewModel::setLensOverlayAlpha,
              valueRange = 0.60f..1.0f,
              modifier = Modifier.testTag("lens_alpha_slider"),
            )

            Text("حجم خط الترجمة: ${(settings.lensFontScale * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
              value = settings.lensFontScale,
              onValueChange = viewModel::setLensFontScale,
              valueRange = 0.75f..1.50f,
              modifier = Modifier.testTag("lens_font_slider"),
            )

            OutlinedButton(
              onClick = { viewModel.resetLensPositionAndSize() },
              modifier = Modifier.fillMaxWidth().testTag("reset_lens_position_button"),
            ) {
              Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("إعادة العدسة إلى الموقع والحجم الافتراضي")
            }
          }
        }

        // Privacy Card
        ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text("الخصوصية وأمان المحادثات", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
              text =
                "• تعمل العدسة دون تصوير أو تسجيل للشاشة (بدون إذن MediaProjection).\n" +
                  "• تقرأ فقط النص الواقع مباشرة تحت العدسة عند سحبها، ولا تخزن رسائل واتساب.\n" +
                  "• في وضع Offline تتم الترجمة بالكامل محلياً على جهازك عبر محرك Argos.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Spacer(Modifier.height(16.dp))
      }
    }
  }
}
