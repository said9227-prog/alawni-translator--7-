package com.example

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.TranslationCoordinator
import com.example.data.local.AlawniDatabase
import com.example.data.local.AppSettings
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.local.SettingsRepository
import com.example.data.offline.HybridLanguageDetector
import com.example.data.offline.OfflineTranslationEngine
import com.example.data.online.NetworkMonitor
import com.example.data.online.OnlineProviderConfig
import com.example.data.online.OnlineTranslationProvider
import com.example.domain.model.AppLanguage
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensErrorAction
import com.example.domain.model.LensRuntimeStatus
import com.example.domain.model.MissingOfflineModelException
import com.example.domain.model.OcrTextBlock
import com.example.domain.model.OcrTextLine
import com.example.domain.model.PixelRect
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import com.example.service.AlawniAccessibilityService
import com.example.service.FloatingLensService
import com.example.service.TtsState
import com.example.service.lens.AccessibilityNodeExtractor
import com.example.service.lens.LensControllerState
import com.example.service.lens.LensTranslationBatchOutcome
import com.example.service.lens.OCRProcessor
import com.example.service.lens.TranslationCache
import com.example.service.lens.TranslationEngine
import com.example.service.lens.VisualReplacementPlanner
import com.example.ui.TranslatorScreenState
import com.example.ui.TranslatorViewModel
import com.example.ui.lens.LensSettingsActivity
import com.example.ui.lens.LensSettingsScreen
import com.example.ui.screens.TranslateScreen
import com.example.ui.theme.AlawniTheme
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FloatingLensTest {

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var context: Context
  private lateinit var db: AlawniDatabase
  private lateinit var historyRepo: HistoryRepository
  private lateinit var keyVault: SecureKeyVault
  private val detector = HybridLanguageDetector(enableMlKit = false)

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, AlawniDatabase::class.java).allowMainThreadQueries().build()
    historyRepo = HistoryRepository(db.translationDao())
    keyVault = SecureKeyVault(context).apply { clearAllKeys() }
    LensControllerState.setRunning(false)
    LensControllerState.updateStatus(LensRuntimeStatus.Inactive)
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `manifest declares AccessibilityService without MediaProjection permission`() {
    val pm = context.packageManager
    val pkgInfo =
      pm.getPackageInfo(
        context.packageName,
        PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_ACTIVITIES,
      )
    val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
    assertTrue(android.Manifest.permission.SYSTEM_ALERT_WINDOW in perms)
    assertTrue(android.Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE in perms)
    assertFalse(
      "MediaProjection permission must NOT be requested in Accessibility lens mode",
      android.Manifest.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION in perms,
    )

    val a11yInfo =
      pm.getServiceInfo(ComponentName(context, AlawniAccessibilityService::class.java), 0)
    assertNotNull(a11yInfo)
    assertEquals(android.Manifest.permission.BIND_ACCESSIBILITY_SERVICE, a11yInfo.permission)
    assertNotNull(pm.getServiceInfo(ComponentName(context, FloatingLensService::class.java), 0))
    assertNotNull(pm.getActivityInfo(ComponentName(context, LensSettingsActivity::class.java), 0))
  }

  @Test
  fun `AccessibilityNodeExtractor selects exact leaf text at circular lens pointer and deduplicates visible nodes`() {
    val parentContainer =
      AccessibilityNodeExtractor.NodeSnapshot(
        text = "Hello, how are you today? 10:42 PM",
        bounds = PixelRect(40, 200, 540, 320),
        packageName = "com.whatsapp",
      )
    val timestampNode =
      AccessibilityNodeExtractor.NodeSnapshot(
        text = "10:42 PM",
        bounds = PixelRect(440, 280, 520, 308),
        packageName = "com.whatsapp",
      )
    val messageLeaf =
      AccessibilityNodeExtractor.NodeSnapshot(
        text = "Hello, how are you today?",
        bounds = PixelRect(52, 210, 420, 270),
        packageName = "com.whatsapp",
      )
    val outgoingMsg =
      AccessibilityNodeExtractor.NodeSnapshot(
        text = "I will arrive in 10 minutes",
        bounds = PixelRect(220, 360, 660, 420),
        packageName = "com.whatsapp",
      )
    val inputBox =
      AccessibilityNodeExtractor.NodeSnapshot(
        text = "Type a message",
        bounds = PixelRect(60, 1340, 600, 1410),
        packageName = "com.whatsapp",
        isEditable = true,
      )

    val nodes = listOf(parentContainer, timestampNode, messageLeaf, outgoingMsg, inputBox)

    // Pointer inside messageLeaf selects smallest meaningful leaf over container and ignores timestamp
    val hit = AccessibilityNodeExtractor.selectBestNodeAtPoint(nodes, screenX = 200, screenY = 240, tolerancePx = 48)
    assertNotNull(hit)
    assertEquals("Hello, how are you today?", hit?.text)

    // Pointer inside tolerance radius (16px below outgoingMsg) snaps cleanly
    val nearHit = AccessibilityNodeExtractor.selectBestNodeAtPoint(nodes, screenX = 400, screenY = 436, tolerancePx = 48)
    assertNotNull(nearHit)
    assertEquals("I will arrive in 10 minutes", nearHit?.text)

    // Pointer in blank area far from any node returns null
    val miss = AccessibilityNodeExtractor.selectBestNodeAtPoint(nodes, screenX = 100, screenY = 900, tolerancePx = 48)
    assertNull(miss)

    // Pointer inside editable input box selects the editable node when user has typed text
    val editHit = AccessibilityNodeExtractor.selectBestNodeAtPoint(nodes, screenX = 300, screenY = 1375, tolerancePx = 48)
    assertNotNull(editHit)
    assertTrue(editHit?.isEditable == true)

    // Full-screen selection skips editable input boxes & overlapping parent wrapper
    val visible =
      AccessibilityNodeExtractor.selectAllVisibleNodes(
        nodes = nodes,
        safeViewport = PixelRect(0, 50, 720, 1440),
      )
    assertEquals(2, visible.size)
    assertEquals("Hello, how are you today?", visible[0].text)
    assertEquals("I will arrive in 10 minutes", visible[1].text)
  }

  @Test
  fun `AccessibilityNodeExtractor ignores EditText hint and contentDescription placeholders`() {
    // Empty WhatsApp EditText showing "Type a message" hint must return empty string
    val hintOnly =
      AccessibilityNodeExtractor.resolveNodeText(
        rawText = "اكتب رسالة",
        isEditable = true,
        isShowingHint = true,
        contentDescription = "Type a message",
        childCount = 0,
        className = "android.widget.EditText",
      )
    assertEquals("", hintOnly)

    // Empty EditText with only contentDescription must return empty string
    val descOnly =
      AccessibilityNodeExtractor.resolveNodeText(
        rawText = null,
        isEditable = true,
        isShowingHint = false,
        contentDescription = "مربع كتابة الرسالة",
        childCount = 0,
        className = "android.widget.EditText",
      )
    assertEquals("", descOnly)

    // Actual Arabic text typed by the user inside EditText must be preserved
    val typedArabic =
      AccessibilityNodeExtractor.resolveNodeText(
        rawText = "السلام عليكم، كيف حالك اليوم؟",
        isEditable = true,
        isShowingHint = false,
        contentDescription = "مربع كتابة الرسالة",
        childCount = 0,
        className = "android.widget.EditText",
      )
    assertEquals("السلام عليكم، كيف حالك اليوم؟", typedArabic)
  }

  @Test
  fun `FloatingLensService resolveEditableTargetLanguage converts Arabic messages to Indonesian by default`() {
    val defaultSettings = AppSettings()
    assertEquals(AppLanguage.INDONESIAN, defaultSettings.lensInputTargetLanguage)
    assertTrue(defaultSettings.lensAutoTranslateOnHover)

    // Arabic text typed in WhatsApp input -> Indonesian
    assertEquals(
      AppLanguage.INDONESIAN,
      FloatingLensService.resolveEditableTargetLanguage(AppLanguage.ARABIC, defaultSettings),
    )

    // Indonesian text in input -> reverts to Arabic
    assertEquals(
      AppLanguage.ARABIC,
      FloatingLensService.resolveEditableTargetLanguage(AppLanguage.INDONESIAN, defaultSettings),
    )

    // Custom input target language = English -> Arabic converts to English
    val englishInputSettings = defaultSettings.copy(lensInputTargetLanguage = AppLanguage.ENGLISH)
    assertEquals(
      AppLanguage.ENGLISH,
      FloatingLensService.resolveEditableTargetLanguage(AppLanguage.ARABIC, englishInputSettings),
    )
  }

  @Test
  fun `VisualReplacementPlanner infers light and dark WhatsApp bubble colors accurately`() {
    val incomingBounds = PixelRect(48, 300, 420, 360)
    val outgoingBounds = PixelRect(280, 420, 672, 480)

    val lightIn = VisualReplacementPlanner.inferBubblePalette(isDarkTheme = false, incomingBounds, 720)
    assertFalse(lightIn.isDarkBackground)
    assertEquals(Color.WHITE, lightIn.backgroundColorArgb)

    val lightOut = VisualReplacementPlanner.inferBubblePalette(isDarkTheme = false, outgoingBounds, 720)
    assertFalse(lightOut.isDarkBackground)
    assertEquals(Color.rgb(0xE7, 0xFF, 0xDB), lightOut.backgroundColorArgb)

    val darkIn = VisualReplacementPlanner.inferBubblePalette(isDarkTheme = true, incomingBounds, 720)
    assertTrue(darkIn.isDarkBackground)
    assertEquals(Color.rgb(0x20, 0x2C, 0x33), darkIn.backgroundColorArgb)

    val darkOut = VisualReplacementPlanner.inferBubblePalette(isDarkTheme = true, outgoingBounds, 720)
    assertTrue(darkOut.isDarkBackground)
    assertEquals(Color.rgb(0x00, 0x5C, 0x4B), darkOut.backgroundColorArgb)
  }

  @Test
  fun `VisualReplacementPlanner expands cautiously without overlapping sibling WhatsApp messages`() {
    val msg1Block =
      OcrTextBlock(
        text = "Hello, how are you?",
        bounds = PixelRect(80, 220, 340, 268),
        lines = listOf(OcrTextLine("Hello, how are you?", PixelRect(80, 220, 340, 268))),
      )
    val msg2Block =
      OcrTextBlock(
        text = "Are we still meeting at five o'clock tonight near the station?",
        bounds = PixelRect(80, 286, 460, 350),
        lines =
          listOf(
            OcrTextLine("Are we still meeting at five o'clock", PixelRect(80, 286, 460, 316)),
            OcrTextLine("tonight near the station?", PixelRect(80, 320, 340, 350)),
          ),
      )

    val items =
      listOf(
        com.example.service.lens.LensBlockTranslation(
          block = msg1Block,
          result =
            TranslationResult(
              sourceText = msg1Block.text,
              translatedText = "مرحباً، كيف حالك اليوم؟",
              effectiveSourceLanguage = AppLanguage.ENGLISH,
              targetLanguage = AppLanguage.ARABIC,
              modeUsed = TranslationMode.OFFLINE,
              engineLabel = "Argos CTranslate2",
            ),
        ),
        com.example.service.lens.LensBlockTranslation(
          block = msg2Block,
          result =
            TranslationResult(
              sourceText = msg2Block.text,
              translatedText = "هل ما زلنا سنلتقي في الساعة الخامسة مساءً اليوم بالقرب من المحطة الرئيسية؟",
              effectiveSourceLanguage = AppLanguage.ENGLISH,
              targetLanguage = AppLanguage.ARABIC,
              modeUsed = TranslationMode.OFFLINE,
              engineLabel = "Argos CTranslate2",
            ),
        ),
      )

    val palettes =
      listOf(
        com.example.service.lens.SampledBubblePalette(Color.WHITE, Color.BLACK, Color.GRAY, false),
        com.example.service.lens.SampledBubblePalette(Color.WHITE, Color.BLACK, Color.GRAY, false),
      )

    val safeViewport = PixelRect(12, 56, 708, 1416)
    val placements =
      VisualReplacementPlanner.planPlacements(
        items = items,
        palettes = palettes,
        safeViewport = safeViewport,
        density = 2.0f,
        fontScale = 1.0f,
        overlayAlpha = 0.96f,
      )

    assertEquals(2, placements.size)
    val first = placements[0]
    val second = placements[1]
    assertTrue("Target Arabic placement must be RTL", first.isRtl)
    assertFalse(
      "Sibling overlays must not collide vertically",
      first.renderBounds.intersects(second.renderBounds),
    )
    assertTrue("Placements must stay inside safe viewport", first.renderBounds.left >= safeViewport.left)
    assertTrue("Second placement must stay inside safe viewport", second.renderBounds.bottom <= safeViewport.bottom)
    assertTrue("Readable font size minimum enforced", second.fontSizeSp >= 10.0f)
  }

  @Test
  fun `OCRProcessor timestamp filtering accurately skips clock labels`() {
    assertFalse(OCRProcessor.isMeaningfulOcrBlock("10:42 PM"))
    assertFalse(OCRProcessor.isMeaningfulOcrBlock("4:15 م"))
    assertFalse(OCRProcessor.isMeaningfulOcrBlock("?"))
    assertTrue(OCRProcessor.isMeaningfulOcrBlock("Hello, how are you?"))
    assertTrue(OCRProcessor.isMeaningfulOcrBlock("Selamat pagi semua"))
    assertTrue(OCRProcessor.isMeaningfulOcrBlock("مرحبا بكم"))
  }

  @Test
  fun `TranslationEngine translates English and Indonesian offline, reuses cache, and reports Arabic errors`() =
    runBlocking {
      val fakeOffline = StubOfflineEngine(installed = AppLanguage.entries.toSet())
      val spyOnline = StubOnlineProvider()
      val coordinator =
        TranslationCoordinator(
          languageDetector = detector,
          offlineEngine = fakeOffline,
          onlineProvider = spyOnline,
          networkMonitor = FixedNetworkMonitor(false),
          historyRepository = historyRepo,
          secureKeyVault = keyVault,
        )
      val cache = TranslationCache(historyRepository = historyRepo, maxMemoryEntries = 64)
      val engine = TranslationEngine(coordinator, detector, cache)

      val settingsOffline =
        AppSettings(
          lensTranslationMode = TranslationMode.OFFLINE,
          lensTargetLanguage = AppLanguage.ARABIC,
          lensAutoDetectSource = true,
        )

      val enBlocks =
        listOf(OcrTextBlock("Hello, how are you today?", PixelRect(50, 200, 350, 240)))
      val firstOutcome = engine.translateBlocks(enBlocks, settingsOffline)
      assertTrue(firstOutcome is LensTranslationBatchOutcome.Success)
      val firstRes = (firstOutcome as LensTranslationBatchOutcome.Success).items.first().result
      assertEquals(AppLanguage.ENGLISH, firstRes.effectiveSourceLanguage)
      assertEquals(AppLanguage.ARABIC, firstRes.targetLanguage)
      assertEquals(1, fakeOffline.callCount)

      val secondOutcome = engine.translateBlocks(enBlocks, settingsOffline)
      assertTrue(secondOutcome is LensTranslationBatchOutcome.Success)
      assertTrue((secondOutcome as LensTranslationBatchOutcome.Success).items.first().result.fromCache)
      assertEquals(1, fakeOffline.callCount)

      val idBlocks =
        listOf(OcrTextBlock("Terima kasih banyak, apa kabar kamu hari ini?", PixelRect(50, 280, 420, 330)))
      val idOutcome = engine.translateBlocks(idBlocks, settingsOffline)
      assertTrue(idOutcome is LensTranslationBatchOutcome.Success)
      val idRes = (idOutcome as LensTranslationBatchOutcome.Success).items.first().result
      assertEquals(AppLanguage.INDONESIAN, idRes.effectiveSourceLanguage)
      assertTrue(idRes.isPivotTranslation)
      assertEquals("id → en → ar", idRes.pivotRouteLabel)

      val onlineSettings = settingsOffline.copy(lensTranslationMode = TranslationMode.ONLINE)
      val onlineNoNet =
        engine.translateBlocks(
          listOf(OcrTextBlock("Good evening friend", PixelRect(40, 400, 300, 440))),
          onlineSettings,
        )
      assertTrue(onlineNoNet is LensTranslationBatchOutcome.Failure)
      assertTrue((onlineNoNet as LensTranslationBatchOutcome.Failure).messageArabic.contains("لا يوجد اتصال"))

      val missingCoord =
        TranslationCoordinator(
          languageDetector = detector,
          offlineEngine = StubOfflineEngine(installed = setOf(AppLanguage.ENGLISH)),
          onlineProvider = spyOnline,
          networkMonitor = FixedNetworkMonitor(false),
          historyRepository = historyRepo,
          secureKeyVault = keyVault,
        )
      val missingEngine = TranslationEngine(missingCoord, detector, TranslationCache(null))
      val missingOutcome =
        missingEngine.translateBlocks(
          listOf(OcrTextBlock("Please send the location", PixelRect(40, 400, 300, 440))),
          settingsOffline,
        )
      assertTrue(missingOutcome is LensTranslationBatchOutcome.Failure)
      val missingFail = missingOutcome as LensTranslationBatchOutcome.Failure
      assertTrue(missingFail.isMissingModel)
      assertTrue(missingFail.messageArabic.contains("Argos"))
    }

  @Test
  fun `SettingsRepository persists and resets Circular Lens diameter, position, and display modes`() =
    runBlocking {
      val settingsRepo = SettingsRepository(context)
      settingsRepo.setLensDisplayMode(LensDisplayMode.POPUP)
      settingsRepo.setLensDiameterDp(66f)
      settingsRepo.setLensOverlayAlpha(0.82f)
      settingsRepo.setLensFontScale(1.25f)
      settingsRepo.setLensInputTargetLanguage(AppLanguage.ENGLISH)
      settingsRepo.setLensAutoTranslateOnHover(false)
      settingsRepo.saveLensPosition(120, 480)

      val saved = settingsRepo.settingsFlow.first()
      assertEquals(LensDisplayMode.POPUP, saved.lensDisplayMode)
      assertEquals(66f, saved.lensDiameterDp, 0.1f)
      assertEquals(0.82f, saved.lensOverlayAlpha, 0.01f)
      assertEquals(1.25f, saved.lensFontScale, 0.01f)
      assertEquals(AppLanguage.ENGLISH, saved.lensInputTargetLanguage)
      assertFalse(saved.lensAutoTranslateOnHover)
      assertEquals(120, saved.lensPosX)
      assertEquals(480, saved.lensPosY)

      settingsRepo.resetLensPositionAndSize()
      val reset = settingsRepo.settingsFlow.first()
      assertEquals(-1, reset.lensPosX)
      assertEquals(-1, reset.lensPosY)
      assertEquals(54f, reset.lensDiameterDp, 0.1f)
    }

  @Test
  fun `LensSettingsScreen and TranslateScreen render RTL Accessibility lens controls cleanly`() {
    val settingsRepo = SettingsRepository(context)
    val offline = StubOfflineEngine(AppLanguage.entries.toSet())
    val online = StubOnlineProvider()
    val coordinator =
      TranslationCoordinator(
        languageDetector = detector,
        offlineEngine = offline,
        onlineProvider = online,
        networkMonitor = FixedNetworkMonitor(false),
        historyRepository = historyRepo,
        secureKeyVault = keyVault,
      )
    val app = context.applicationContext as AlawniApplication
    val vm =
      TranslatorViewModel(
        coordinator = coordinator,
        offlineEngine = offline,
        argosRepo = app.argosModelRepository,
        libreClient = app.libreTranslateClient,
        historyRepository = historyRepo,
        settingsRepository = settingsRepo,
        secureKeyVault = keyVault,
        networkMonitor = FixedNetworkMonitor(false),
        ttsManager = app.ttsManager,
      )

    LensControllerState.reportPermissionError(
      titleAr = "فعّل خدمة تسهيل الوصول",
      messageAr = "يلزم تفعيل خدمة «عدسة العوني للترجمة» لقراءة النصوص عند سحب العدسة.",
      action = LensErrorAction.REQUEST_ACCESSIBILITY_PERMISSION,
    )

    composeTestRule.setContent {
      AlawniTheme {
        LensSettingsScreen(
          settings = AppSettings(),
          viewModel = vm,
          onOpenOfflineModels = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("lens_start_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_accessibility_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_error_banner").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_display_mode_replace").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_display_mode_popup").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_display_mode_lens_preview").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_input_target_id").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_input_target_en").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_auto_hover_switch").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_hover_delay_slider").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("lens_diameter_slider").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("reset_lens_position_button").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithText("فعّل خدمة تسهيل الوصول").assertExists()
  }

  @Test
  fun `TranslateScreen includes Floating Translation Lens quick entry card`() {
    composeTestRule.setContent {
      AlawniTheme {
        TranslateScreen(
          uiState = TranslatorScreenState(),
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
          onOpenLensSettings = {},
          onShowSnackbar = {},
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("open_floating_lens_card").assertIsDisplayed()
  }

  @Test
  fun `Accessibility XML avoids TYPE_WINDOW_CONTENT_CHANGED flood and detector skips MLKit on clear chat phrases`() =
    runBlocking {
      val parser = context.resources.getXml(R.xml.alawni_accessibility_config)
      var eventTypesAttr = ""
      var eventType = parser.eventType
      while (eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
        if (eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "accessibility-service") {
          for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i) == "accessibilityEventTypes") {
              eventTypesAttr = parser.getAttributeValue(i)
            }
          }
        }
        eventType = parser.next()
      }
      assertFalse(
        "Accessibility XML must NOT subscribe to typeWindowContentChanged to avoid battery drain",
        eventTypesAttr.contains("typeWindowContentChanged", ignoreCase = true),
      )

      val enFast = HybridLanguageDetector.detectIndonesianOrEnglishHeuristic("Wait here, call me now")
      assertEquals(AppLanguage.ENGLISH, enFast.language)
      assertTrue("Expected fast-path confidence >= 0.78f, got ${enFast.confidence}", enFast.confidence >= 0.78f)

      val idFast = HybridLanguageDetector.detectIndonesianOrEnglishHeuristic("Terima kasih banyak")
      assertEquals(AppLanguage.INDONESIAN, idFast.language)
      assertTrue("Expected fast-path confidence >= 0.78f, got ${idFast.confidence}", idFast.confidence >= 0.78f)
    }

  @Test
  fun `TranslationCoordinator AUTO backoff skips repeated network timeouts until cleared`() =
    runBlocking {
      var networkCallCount = 0
      val countingFailingOnline =
        object : OnlineTranslationProvider {
          override suspend fun translate(
            text: String,
            source: AppLanguage,
            target: AppLanguage,
            style: TranslationStyle,
            config: OnlineProviderConfig,
          ): TranslationResult {
            networkCallCount++
            throw IOException("Simulated timeout")
          }
        }
      val coordinator =
        TranslationCoordinator(
          languageDetector = detector,
          offlineEngine = StubOfflineEngine(AppLanguage.entries.toSet()),
          onlineProvider = countingFailingOnline,
          networkMonitor = FixedNetworkMonitor(true),
          historyRepository = historyRepo,
          secureKeyVault = keyVault,
        )
      val settings = AppSettings(enableOnlineCache = false)
      val req1 =
        com.example.domain.model.TranslationRequest(
          text = "Good morning friend",
          sourceLanguage = AppLanguage.ENGLISH,
          targetLanguage = AppLanguage.ARABIC,
          mode = TranslationMode.AUTO,
          style = TranslationStyle.NATURAL,
          allowOnlineTransmission = true,
        )
      val req2 = req1.copy(text = "See you tomorrow")

      coordinator.translate(req1, settings)
      assertEquals(1, networkCallCount)

      // Second request should immediately use offline fallback without waiting on timed-out server
      val secondOutcome = coordinator.translate(req2, settings)
      assertTrue(secondOutcome is com.example.domain.model.TranslationOutcome.Success)
      assertEquals(1, networkCallCount)

      // Clearing backoff allows trying the online server again
      coordinator.clearOnlineBackoff()
      coordinator.translate(req2, settings)
      assertEquals(2, networkCallCount)
    }

  private class FixedNetworkMonitor(private val online: Boolean) : NetworkMonitor {
    override fun isOnline(): Boolean = online

    override fun observeIsOnline(): Flow<Boolean> = flowOf(online)
  }

  private class StubOnlineProvider : OnlineTranslationProvider {
    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      config: OnlineProviderConfig,
    ): TranslationResult = throw IOException("Network unavailable")
  }

  private class StubOfflineEngine(private val installed: Set<AppLanguage>) : OfflineTranslationEngine {
    override val engineName: String = "Argos CTranslate2 On-Device"
    var callCount = 0

    override suspend fun getInstalledLanguages(): Set<AppLanguage> = installed

    override suspend fun downloadLanguageModel(language: AppLanguage, requireWifi: Boolean) {}

    override suspend fun deleteLanguageModel(language: AppLanguage) {}

    override suspend fun translate(
      text: String,
      source: AppLanguage,
      target: AppLanguage,
      style: TranslationStyle,
      enableTwoStepPivot: Boolean,
      releaseMemoryAfter: Boolean,
    ): TranslationResult {
      callCount++
      val needsPivot =
        enableTwoStepPivot &&
          ((source == AppLanguage.ARABIC && target == AppLanguage.INDONESIAN) ||
            (source == AppLanguage.INDONESIAN && target == AppLanguage.ARABIC))
      val required = if (needsPivot) listOf(source, AppLanguage.ENGLISH, target) else listOf(source, target)
      val missing = required.filter { it !in installed }
      if (missing.isNotEmpty()) {
        throw MissingOfflineModelException(missing, "Missing models for $missing")
      }
      return TranslationResult(
        sourceText = text,
        translatedText = if (target == AppLanguage.ARABIC) "مرحباً، كيف حالك اليوم؟" else "[$target] $text",
        effectiveSourceLanguage = source,
        targetLanguage = target,
        modeUsed = TranslationMode.OFFLINE,
        engineLabel = if (needsPivot) "$engineName (2-Step Pivot)" else engineName,
        isPivotTranslation = needsPivot,
        intermediateEnglishText = if (needsPivot) "[en] $text" else null,
        pivotRouteLabel = if (needsPivot) "${source.code} → en → ${target.code}" else null,
        styleApplied = style,
      )
    }

    override fun releaseMemory() {}
  }
}
