package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AppSettings
import com.example.data.offline.HybridLanguageDetector
import com.example.domain.model.AppLanguage
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationStyle
import com.example.service.TtsState
import com.example.service.WhatsAppShareHelper
import com.example.ui.TranslatorScreenState
import com.example.ui.theme.CairoFontFamily
import com.example.ui.theme.Emerald700
import com.example.ui.theme.Emerald900

@Composable
fun TranslateScreen(
  uiState: TranslatorScreenState,
  settings: AppSettings,
  ttsState: TtsState,
  onSourceTextChanged: (String) -> Unit,
  onSelectSourceLanguage: (AppLanguage?) -> Unit,
  onSelectTargetLanguage: (AppLanguage) -> Unit,
  onSwapLanguages: () -> Unit,
  onSelectMode: (TranslationMode) -> Unit,
  onSelectStyle: (TranslationStyle) -> Unit,
  onTranslate: () -> Unit,
  onClear: () -> Unit,
  onToggleFavorite: () -> Unit,
  onSpeakSource: () -> Unit,
  onSpeakTarget: () -> Unit,
  onStopSpeaking: () -> Unit,
  onNavigateToModels: () -> Unit,
  onOpenLensSettings: () -> Unit = {},
  onShowSnackbar: (String) -> Unit,
) {
  val context = LocalContext.current

  Column(
    modifier =
      Modifier.fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Emerald Hero Brand & Active Mode Card
      EmeraldHeaderBanner(
        mode = settings.translationMode,
        isOnline = uiState.isOnline,
        installedModelCount = uiState.installedArgosLanguages.size,
        onSelectMode = onSelectMode,
      )

      // Quick Floating Translation Lens Bar (WhatsApp & Other Apps)
      Surface(
        onClick = onOpenLensSettings,
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("open_floating_lens_card"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              Icons.Default.CenterFocusStrong,
              contentDescription = "عدسة الترجمة العائمة",
              tint = MaterialTheme.colorScheme.primary,
            )
            Column {
              Text(
                text = "عدسة الترجمة العائمة (واتساب والتطبيقات)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
              )
              Text(
                text = "اسحب العدسة فوق أي رسالة لاستبدالها بالعربية مباشرة",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          Icon(
            Icons.AutoMirrored.Filled.Send,
            contentDescription = "فتح عدسة الترجمة",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      // Source & Target Language Selector Bar
      LanguagePairSelectorCard(
        autoDetect = settings.autoDetectSource,
        sourceLanguage = settings.sourceLanguage,
        targetLanguage = settings.targetLanguage,
        detectedLanguage = uiState.latestResult?.detectedLanguage,
        onSelectSource = onSelectSourceLanguage,
        onSelectTarget = onSelectTargetLanguage,
        onSwap = onSwapLanguages,
      )

      // Quick Direction Presets (highlights Indonesian -> Arabic high-accuracy pipeline)
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val isIdToAr =
          !settings.autoDetectSource &&
            settings.sourceLanguage == AppLanguage.INDONESIAN &&
            settings.targetLanguage == AppLanguage.ARABIC
        val isEnToAr =
          !settings.autoDetectSource &&
            settings.sourceLanguage == AppLanguage.ENGLISH &&
            settings.targetLanguage == AppLanguage.ARABIC
        val isArToId =
          !settings.autoDetectSource &&
            settings.sourceLanguage == AppLanguage.ARABIC &&
            settings.targetLanguage == AppLanguage.INDONESIAN

        FilterChip(
          selected = isIdToAr,
          onClick = {
            onSelectSourceLanguage(AppLanguage.INDONESIAN)
            onSelectTargetLanguage(AppLanguage.ARABIC)
          },
          label = { Text("من الإندونيسية إلى العربية (ID → AR)") },
          modifier = Modifier.testTag("preset_id_to_ar"),
        )
        FilterChip(
          selected = isEnToAr,
          onClick = {
            onSelectSourceLanguage(AppLanguage.ENGLISH)
            onSelectTargetLanguage(AppLanguage.ARABIC)
          },
          label = { Text("EN → AR") },
          modifier = Modifier.testTag("preset_en_to_ar"),
        )
        FilterChip(
          selected = isArToId,
          onClick = {
            onSelectSourceLanguage(AppLanguage.ARABIC)
            onSelectTargetLanguage(AppLanguage.INDONESIAN)
          },
          label = { Text("AR → ID") },
          modifier = Modifier.testTag("preset_ar_to_id"),
        )
      }

      // Translation Style Selector
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Style:",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(end = 2.dp),
        )
        TranslationStyle.entries.forEach { style ->
          FilterChip(
            selected = settings.translationStyle == style,
            onClick = { onSelectStyle(style) },
            label = { Text(style.label) },
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
              ),
            modifier = Modifier.testTag("style_chip_${style.name.lowercase()}"),
          )
        }
      }

      // Source Input Card (with automatic Arabic RTL alignment when Arabic is selected or typed)
      val inputIsRtl =
        (!settings.autoDetectSource && settings.sourceLanguage.isRtl) ||
          HybridLanguageDetector.containsSignificantArabicScript(uiState.sourceText)

      ElevatedCard(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            val sourceLabel =
              if (settings.autoDetectSource) {
                val detected = uiState.latestResult?.detectedLanguage
                if (detected != null) "Auto (${detected.englishName})" else "Auto-Detect (AR / EN / ID)"
              } else {
                "${settings.sourceLanguage.englishName} • ${settings.sourceLanguage.nativeName}"
              }
            Text(
              text = sourceLabel,
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
              IconButton(
                onClick = {
                  val clip = WhatsAppShareHelper.readClipboardText(context)
                  if (!clip.isNullOrBlank()) {
                    onSourceTextChanged(clip)
                  } else {
                    onShowSnackbar("Clipboard is empty")
                  }
                },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("paste_button"),
              ) {
                Icon(Icons.Default.ContentPaste, contentDescription = "Paste from clipboard")
              }
              IconButton(
                onClick = {
                  if (ttsState.isSpeaking && ttsState.activeTag == "source") {
                    onStopSpeaking()
                  } else {
                    onSpeakSource()
                  }
                },
                enabled = uiState.sourceText.isNotBlank(),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("speak_source_button"),
              ) {
                Icon(
                  imageVector =
                    if (ttsState.isSpeaking && ttsState.activeTag == "source") Icons.Default.Stop
                    else Icons.AutoMirrored.Filled.VolumeUp,
                  contentDescription = stringResource(R.string.action_speak),
                )
              }
              IconButton(
                onClick = onClear,
                enabled = uiState.sourceText.isNotBlank() || uiState.latestResult != null,
                modifier = Modifier.minimumInteractiveComponentSize().testTag("clear_button"),
              ) {
                Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.action_clear))
              }
            }
          }

          CompositionLocalProvider(
            LocalLayoutDirection provides if (inputIsRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
          ) {
            OutlinedTextField(
              value = uiState.sourceText,
              onValueChange = onSourceTextChanged,
              placeholder = {
                Text(
                  text =
                    if (inputIsRtl) "اكتب أو الصق النص هنا للترجمة..."
                    else "Type or paste Arabic, English, or Indonesian text...",
                  color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
              },
              minLines = 4,
              maxLines = 9,
              shape = RoundedCornerShape(16.dp),
              colors =
                OutlinedTextFieldDefaults.colors(
                  focusedBorderColor = MaterialTheme.colorScheme.primary,
                  unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                ),
              modifier = Modifier.fillMaxWidth().testTag("source_text_input"),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "${uiState.sourceText.length} chars",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
              onClick = onTranslate,
              enabled = uiState.sourceText.isNotBlank() && !uiState.isTranslating,
              shape = RoundedCornerShape(14.dp),
              contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
              modifier = Modifier.minimumInteractiveComponentSize().testTag("translate_button"),
            ) {
              if (uiState.isTranslating) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text("Translating...")
              } else {
                Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_translate))
              }
            }
          }
        }
      }

      // Status / Fallback / Error Card
      AnimatedVisibility(
        visible = uiState.statusBanner != null || uiState.errorMessage != null,
        enter = fadeIn(),
        exit = fadeOut(),
      ) {
        if (uiState.errorMessage != null) {
          Card(
            colors =
              CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
              ),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().testTag("translation_error_card"),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = uiState.errorTitle ?: "Translation Error",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = uiState.errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              if (uiState.missingLanguages.isNotEmpty()) {
                FilledTonalButton(
                  onClick = onNavigateToModels,
                  modifier = Modifier.testTag("download_missing_models_cta"),
                ) {
                  Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(8.dp))
                  Text("Download Offline Models")
                }
              }
            }
          }
        } else if (uiState.statusBanner != null) {
          Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = uiState.statusBanner,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
          }
        }
      }

      // Translation Output Card
      uiState.latestResult?.let { res ->
        val outputRtl =
          res.targetLanguage.isRtl ||
            HybridLanguageDetector.containsSignificantArabicScript(res.translatedText)

        ElevatedCard(
          shape = RoundedCornerShape(22.dp),
          colors =
            CardDefaults.elevatedCardColors(
              containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
          elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp),
          modifier = Modifier.fillMaxWidth().testTag("translation_output_card"),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${res.targetLanguage.englishName} • ${res.targetLanguage.nativeName}",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text =
                    buildString {
                      append(res.engineLabel)
                      if (res.latencyMs > 0) append(" • ${res.latencyMs} ms")
                    },
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }

              IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.minimumInteractiveComponentSize().testTag("favorite_button"),
              ) {
                Icon(
                  imageVector =
                    if (uiState.isLatestFavorite) Icons.Default.Favorite
                    else Icons.Default.FavoriteBorder,
                  contentDescription = stringResource(R.string.action_favorite),
                  tint =
                    if (uiState.isLatestFavorite) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            CompositionLocalProvider(
              LocalLayoutDirection provides if (outputRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
              Text(
                text = res.translatedText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().testTag("translated_text_output"),
              )
            }

            // Explicit Two-Step Intermediate English Pivot Transparency Card
            if (res.isPivotTranslation && !res.intermediateEnglishText.isNullOrBlank()) {
              Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().testTag("pivot_intermediate_card"),
              ) {
                Column(
                  modifier = Modifier.padding(12.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Text(
                    text = "Two-Step Pivot Pipeline (${res.pivotRouteLabel ?: "via English"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                  )
                  Text(
                    text = "Intermediate English: ${res.intermediateEnglishText}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }

            // Action Toolbar: Copy, Speak, Share, Share to WhatsApp
            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              FilledTonalButton(
                onClick = {
                  WhatsAppShareHelper.copyToClipboard(
                    context,
                    "Alawni Translation",
                    res.translatedText,
                  )
                  onShowSnackbar("Translation copied")
                },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("copy_button"),
              ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_copy))
              }

              FilledTonalButton(
                onClick = {
                  if (ttsState.isSpeaking && ttsState.activeTag == "target") {
                    onStopSpeaking()
                  } else {
                    onSpeakTarget()
                  }
                },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("speak_target_button"),
              ) {
                Icon(
                  imageVector =
                    if (ttsState.isSpeaking && ttsState.activeTag == "target") Icons.Default.Stop
                    else Icons.AutoMirrored.Filled.VolumeUp,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                  if (ttsState.isSpeaking && ttsState.activeTag == "target") "Stop"
                  else stringResource(R.string.action_speak)
                )
              }

              OutlinedButton(
                onClick = { WhatsAppShareHelper.shareText(context, res.translatedText) },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("share_button"),
              ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_share))
              }

              Button(
                onClick = { WhatsAppShareHelper.shareToWhatsApp(context, res.translatedText) },
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = Emerald700,
                    contentColor = Color.White,
                  ),
                modifier = Modifier.minimumInteractiveComponentSize().testTag("share_whatsapp_button"),
              ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("WhatsApp")
              }
            }
          }
        }
      }

      Spacer(Modifier.height(12.dp))
    }
  }
}

@Composable
private fun EmeraldHeaderBanner(
  mode: TranslationMode,
  isOnline: Boolean,
  installedModelCount: Int,
  onSelectMode: (TranslationMode) -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(24.dp))
        .background(
          Brush.linearGradient(
            colors = listOf(Emerald900, Emerald700)
          )
        )
        .padding(18.dp)
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "ALAWNI TRANSLATOR",
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "العوني للترجمة",
            fontFamily = CairoFontFamily,
            style = MaterialTheme.typography.titleMedium,
            color = Color(0xFFA7F3D0),
            fontWeight = FontWeight.SemiBold,
          )
        }

        Surface(
          color = Color.White.copy(alpha = 0.16f),
          shape = RoundedCornerShape(999.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector =
                when {
                  mode == TranslationMode.OFFLINE -> Icons.Default.WifiOff
                  isOnline -> Icons.Default.CloudDone
                  else -> Icons.Default.CloudOff
                },
              contentDescription = null,
              tint = Color(0xFFA7F3D0),
              modifier = Modifier.size(16.dp),
            )
            Text(
              text =
                when {
                  mode == TranslationMode.OFFLINE -> "Offline"
                  isOnline -> "Online Ready"
                  else -> "Offline Fallback"
                },
              style = MaterialTheme.typography.labelSmall,
              color = Color.White,
            )
          }
        }
      }

      // 3-Mode Selector Pills: AUTO / OFFLINE / ONLINE
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TranslationMode.entries.forEach { entry ->
          val selected = mode == entry
          Surface(
            onClick = { onSelectMode(entry) },
            color = if (selected) Color.White else Color.White.copy(alpha = 0.14f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("mode_tab_${entry.name.lowercase()}"),
          ) {
            Box(
              modifier = Modifier.padding(vertical = 10.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "${entry.label} • ${entry.arabicLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) Emerald900 else Color.White,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      Text(
        text = "Argos languages ready: $installedModelCount / 3 (AR • EN • ID)",
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFFD1FAE5),
      )
    }
  }
}

@Composable
private fun LanguagePairSelectorCard(
  autoDetect: Boolean,
  sourceLanguage: AppLanguage,
  targetLanguage: AppLanguage,
  detectedLanguage: AppLanguage?,
  onSelectSource: (AppLanguage?) -> Unit,
  onSelectTarget: (AppLanguage) -> Unit,
  onSwap: () -> Unit,
) {
  var showSourceMenu by remember { mutableStateOf(false) }
  var showTargetMenu by remember { mutableStateOf(false) }

  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(20.dp),
    tonalElevation = 2.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      // Source Selector
      Box(modifier = Modifier.weight(1f)) {
        AssistChip(
          onClick = { showSourceMenu = true },
          leadingIcon = {
            if (autoDetect) {
              Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            }
          },
          label = {
            val label =
              if (autoDetect) {
                detectedLanguage?.let { "Auto (${it.shortTag})" } ?: "Auto Detect"
              } else {
                sourceLanguage.nativeName
              }
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
          },
          modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("source_language_selector"),
        )
        DropdownMenu(expanded = showSourceMenu, onDismissRequest = { showSourceMenu = false }) {
          DropdownMenuItem(
            text = { Text("Auto-Detect (AR / EN / ID)") },
            onClick = {
              onSelectSource(null)
              showSourceMenu = false
            },
          )
          AppLanguage.entries.forEach { lang ->
            DropdownMenuItem(
              text = { Text("${lang.englishName} (${lang.nativeName})") },
              onClick = {
                onSelectSource(lang)
                showSourceMenu = false
              },
            )
          }
        }
      }

      // Swap Button
      IconButton(
        onClick = onSwap,
        modifier =
          Modifier.padding(horizontal = 6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .minimumInteractiveComponentSize()
            .testTag("swap_languages_button"),
      ) {
        Icon(
          imageVector = Icons.Default.SwapHoriz,
          contentDescription = stringResource(R.string.action_swap_languages),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }

      // Target Selector
      Box(modifier = Modifier.weight(1f)) {
        AssistChip(
          onClick = { showTargetMenu = true },
          label = {
            Text(targetLanguage.nativeName, maxLines = 1, overflow = TextOverflow.Ellipsis)
          },
          modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("target_language_selector"),
        )
        DropdownMenu(expanded = showTargetMenu, onDismissRequest = { showTargetMenu = false }) {
          AppLanguage.entries.forEach { lang ->
            DropdownMenuItem(
              text = { Text("${lang.englishName} (${lang.nativeName})") },
              onClick = {
                onSelectTarget(lang)
                showTargetMenu = false
              },
            )
          }
        }
      }
    }
  }
}
