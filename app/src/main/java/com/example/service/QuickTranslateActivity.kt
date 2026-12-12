package com.example.service

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AlawniApplication
import com.example.MainActivity
import com.example.R
import com.example.data.local.AppSettings
import com.example.domain.model.AppLanguage
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import com.example.ui.theme.AlawniTheme
import kotlinx.coroutines.launch

/**
 * Translucent quick-translate overlay launched via ACTION_PROCESS_TEXT (WhatsApp text selection)
 * or by tapping the optional floating bubble.
 */
class QuickTranslateActivity : ComponentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val app = application as AlawniApplication
    val initialText =
      WhatsAppShareHelper.extractIncomingText(intent)
        ?: intent?.getStringExtra(EXTRA_INITIAL_TEXT).orEmpty()

    setContent {
      val settings by app.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
        initialValue = AppSettings()
      )
      AlawniTheme(themePreference = settings.themePreference) {
        QuickTranslateCardOverlay(
          initialText = initialText,
          settings = settings,
          app = app,
          onOpenFullApp = { text ->
            val mainIntent =
              Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
              }
            startActivity(mainIntent)
            finish()
          },
          onDismiss = { finish() },
        )
      }
    }
  }

  companion object {
    const val EXTRA_INITIAL_TEXT = "extra_initial_text"
  }
}

@Composable
private fun QuickTranslateCardOverlay(
  initialText: String,
  settings: AppSettings,
  app: AlawniApplication,
  onOpenFullApp: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var inputText by remember { mutableStateOf(initialText) }
  var targetLanguage by remember { mutableStateOf(settings.targetLanguage) }
  var isLoading by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<TranslationResult?>(null) }
  var errorMsg by remember { mutableStateOf<String?>(null) }
  var copiedToast by remember { mutableStateOf(false) }

  fun runQuickTranslate() {
    if (inputText.isBlank()) return
    scope.launch {
      isLoading = true
      errorMsg = null
      when (
        val outcome =
          app.translationCoordinator.translate(
            request =
              TranslationRequest(
                text = inputText,
                sourceLanguage = null,
                targetLanguage = targetLanguage,
                mode = settings.translationMode,
                style = settings.translationStyle,
                allowOnlineTransmission = true,
                enableTwoStepPivot = settings.enableTwoStepPivot,
              ),
            settings = settings,
            saveToHistory = true,
          )
      ) {
        is TranslationOutcome.Success -> result = outcome.result
        is TranslationOutcome.Failure -> errorMsg = outcome.message
      }
      isLoading = false
    }
  }

  LaunchedEffect(initialText) {
    if (initialText.isNotBlank()) {
      runQuickTranslate()
    }
  }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = 0.45f))
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onDismiss,
        )
        .navigationBarsPadding()
        .padding(16.dp),
    contentAlignment = Alignment.BottomCenter,
  ) {
    Card(
      modifier =
        Modifier.widthIn(max = 560.dp)
          .fillMaxWidth()
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
          ),
      shape = RoundedCornerShape(28.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
    ) {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
              imageVector = Icons.Default.Translate,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column {
              Text(
                text = stringResource(R.string.quick_translate_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Mode: ${settings.translationMode.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Row {
            IconButton(
              onClick = { onOpenFullApp(inputText) },
              modifier = Modifier.testTag("quick_open_full_button"),
            ) {
              Icon(Icons.Default.OpenInNew, contentDescription = "Open full app")
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.testTag("quick_close_button"),
            ) {
              Icon(Icons.Default.Close, contentDescription = "Close quick translate")
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          AppLanguage.entries.forEach { lang ->
            FilterChip(
              selected = targetLanguage == lang,
              onClick = {
                targetLanguage = lang
                if (inputText.isNotBlank()) runQuickTranslate()
              },
              label = { Text(lang.englishName) },
            )
          }
        }

        OutlinedTextField(
          value = inputText,
          onValueChange = { inputText = it },
          modifier = Modifier.fillMaxWidth().testTag("quick_source_input"),
          label = { Text("Selected / Copied Text") },
          maxLines = 4,
          trailingIcon = {
            IconButton(
              onClick = {
                WhatsAppShareHelper.readClipboardText(context)?.let { clip ->
                  inputText = clip
                  runQuickTranslate()
                }
              }
            ) {
              Icon(Icons.Default.ContentPaste, contentDescription = "Paste clipboard")
            }
          },
        )

        Button(
          onClick = { runQuickTranslate() },
          enabled = inputText.isNotBlank() && !isLoading,
          modifier = Modifier.fillMaxWidth().testTag("quick_translate_button"),
        ) {
          if (isLoading) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.size(8.dp))
          }
          Text(stringResource(R.string.action_translate))
        }

        if (errorMsg != null) {
          Surface(
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
            shape = RoundedCornerShape(14.dp),
          ) {
            Text(
              text = errorMsg.orEmpty(),
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(12.dp),
            )
          }
        }

        result?.let { res ->
          Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              val rtlDir =
                if (res.targetLanguage.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
              CompositionLocalProvider(LocalLayoutDirection provides rtlDir) {
                Text(
                  text = res.translatedText,
                  style = MaterialTheme.typography.bodyLarge,
                  modifier = Modifier.fillMaxWidth().testTag("quick_translated_output"),
                )
              }
              if (res.isPivotTranslation && !res.intermediateEnglishText.isNullOrBlank()) {
                Text(
                  text = "2-Step Pivot (${res.pivotRouteLabel}): ${res.intermediateEnglishText}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedButton(
                  onClick = {
                    WhatsAppShareHelper.copyToClipboard(context, "Alawni Translation", res.translatedText)
                    copiedToast = true
                  },
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.size(6.dp))
                  Text(if (copiedToast) "Copied" else stringResource(R.string.action_copy))
                }
                IconButton(
                  onClick = {
                    app.ttsManager.speak(
                      res.translatedText,
                      res.targetLanguage,
                      settings.speechSpeed,
                      "quick",
                    )
                  }
                ) {
                  Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = stringResource(R.string.action_speak))
                }
                Button(
                  onClick = { WhatsAppShareHelper.shareToWhatsApp(context, res.translatedText) },
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.size(6.dp))
                  Text("WhatsApp")
                }
              }
            }
          }
        }
        Spacer(Modifier.height(4.dp))
      }
    }
  }
}
