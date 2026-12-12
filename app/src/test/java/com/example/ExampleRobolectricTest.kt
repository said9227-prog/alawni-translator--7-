package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppSettings
import com.example.domain.model.AppLanguage
import com.example.domain.model.ModelDownloadStatus
import com.example.domain.model.OfflineModelPack
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import com.example.service.TtsState
import com.example.service.WhatsAppShareHelper
import com.example.ui.TranslatorScreenState
import com.example.ui.screens.OfflineModelsScreen
import com.example.ui.screens.TranslateScreen
import com.example.ui.theme.AlawniTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `app name matches Alawni Translator`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Alawni Translator", appName)
  }

  @Test
  fun `WhatsApp ACTION_SEND and PROCESS_TEXT intent extraction works`() {
    val sendIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "السلام عليكم ورحمة الله")
      }
    assertEquals("السلام عليكم ورحمة الله", WhatsAppShareHelper.extractIncomingText(sendIntent))

    val processIntent =
      Intent(Intent.ACTION_PROCESS_TEXT).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_PROCESS_TEXT, "Terima kasih banyak")
      }
    assertEquals("Terima kasih banyak", WhatsAppShareHelper.extractIncomingText(processIntent))

    val emptyIntent = Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_TEXT, "   ") }
    assertNull(WhatsAppShareHelper.extractIncomingText(emptyIntent))
  }

  @Test
  fun `TranslateScreen renders Arabic RTL output and transparent pivot card`() {
    val arabicSample = "مرحباً بك في تطبيق العوني للترجمة"
    val uiState =
      TranslatorScreenState(
        sourceText = "Selamat datang di Alawni",
        installedArgosLanguages = setOf(AppLanguage.ARABIC, AppLanguage.ENGLISH, AppLanguage.INDONESIAN),
        latestResult =
          TranslationResult(
            sourceText = "Selamat datang di Alawni",
            translatedText = arabicSample,
            effectiveSourceLanguage = AppLanguage.INDONESIAN,
            targetLanguage = AppLanguage.ARABIC,
            modeUsed = TranslationMode.ONLINE,
            engineLabel = "LibreTranslate (Argos 2-Step Pivot)",
            isPivotTranslation = true,
            intermediateEnglishText = "Welcome to Alawni",
            pivotRouteLabel = "id → en → ar",
            styleApplied = TranslationStyle.NATURAL,
          ),
      )

    composeTestRule.setContent {
      AlawniTheme {
        TranslateScreen(
          uiState = uiState,
          settings = AppSettings(),
          ttsState = TtsState(),
          onSourceTextChanged = {},
          onSelectSourceLanguage = {},
          onSelectTargetLanguage = {},
          onSwapLanguages = {},
          onSelectMode = {},
          onSelectStyle = {},
          onTranslate = {},
          onClear = {},
          onToggleFavorite = {},
          onSpeakSource = {},
          onSpeakTarget = {},
          onStopSpeaking = {},
          onNavigateToModels = {},
          onShowSnackbar = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("ALAWNI TRANSLATOR").assertIsDisplayed()
    composeTestRule.onNodeWithText("العوني للترجمة").assertIsDisplayed()
    composeTestRule.onNodeWithTag("translated_text_output").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("pivot_intermediate_card").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("translation_output_card").performScrollTo()
    composeTestRule.onNodeWithTag("share_whatsapp_button").performScrollTo().assertExists()
  }

  @Test
  fun `OfflineModelsScreen displays speed, percentage, ETA, and healthy vs failed download status`() {
    val packs =
      listOf(
        OfflineModelPack(
          id = "argos-ar_en",
          packageCode = "translate-ar_en",
          title = "Argos AR → EN",
          subtitle = "Argos Translate v1.0",
          sourceCode = "ar",
          targetCode = "en",
          estimatedSizeBytes = 100L * 1024L * 1024L,
          downloadedBytes = 42L * 1024L * 1024L,
          downloadSpeedBytesPerSec = 2L * 1024L * 1024L,
          etaSeconds = 29L,
          status = ModelDownloadStatus.DOWNLOADING,
          isHealthy = true,
          healthStatusLabel = "Working • 42%",
        ),
        OfflineModelPack(
          id = "argos-id_en",
          packageCode = "translate-id_en",
          title = "Argos ID → EN",
          subtitle = "Argos Translate v1.9",
          sourceCode = "id",
          targetCode = "en",
          estimatedSizeBytes = 84L * 1024L * 1024L,
          downloadedBytes = 0L,
          status = ModelDownloadStatus.ERROR,
          isHealthy = false,
          healthStatusLabel = "Download Failed",
          errorMessage = "HTTP 503 Service Unavailable",
        ),
      )

    composeTestRule.setContent {
      AlawniTheme {
        OfflineModelsScreen(
          installedArgosLanguages = emptySet(),
          argosPacks = packs,
          isSyncingRegistry = false,
          statusMessage = null,
          onDownloadLanguageGroup = {},
          onDeleteLanguageGroup = {},
          onSyncRegistry = {},
          onDownloadOrResumeArgos = {},
          onPauseArgos = {},
          onVerifyArgos = {},
          onDeleteArgos = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("global_download_monitor").assertIsDisplayed()
    composeTestRule.onNodeWithTag("telemetry_percent_argos-ar_en").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("telemetry_speed_eta_argos-ar_en").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("status_badge_argos-id_en").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("Download Failed", substring = true).performScrollTo().assertExists()
  }
}
