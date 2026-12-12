package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLanguage
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensScanMode
import com.example.domain.model.OcrScriptMode
import com.example.domain.model.OnlineProviderType
import com.example.domain.model.ThemePreference
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "alawni_settings")

data class AppSettings(
  val sourceLanguage: AppLanguage = AppLanguage.ARABIC,
  val targetLanguage: AppLanguage = AppLanguage.ENGLISH,
  val autoDetectSource: Boolean = true,
  val translationMode: TranslationMode = TranslationMode.AUTO,
  val translationStyle: TranslationStyle = TranslationStyle.NATURAL,
  val enableTwoStepPivot: Boolean = true,
  val releaseMemoryAfterTranslation: Boolean = false,
  val requireExplicitOnlineAction: Boolean = true,
  val wifiOnlyModelDownloads: Boolean = false,
  val speechSpeed: Float = 1.0f,
  val themePreference: ThemePreference = ThemePreference.SYSTEM,
  val floatingBubbleEnabled: Boolean = false,
  val onlineProviderType: OnlineProviderType = OnlineProviderType.LIBRE_TRANSLATE,
  val onlineEndpointUrl: String = OnlineProviderType.LIBRE_TRANSLATE.defaultEndpoint,
  val onlineTimeoutSeconds: Int = 12,
  val onlineModelName: String = "gpt-4o-mini",
  val enableOnlineCache: Boolean = true,
  // Floating Translation Lens settings
  val lensEnabled: Boolean = false,
  val lensScanMode: LensScanMode = LensScanMode.LENS,
  val lensDisplayMode: LensDisplayMode = LensDisplayMode.REPLACE,
  val lensTargetLanguage: AppLanguage = AppLanguage.ARABIC,
  val lensInputTargetLanguage: AppLanguage = AppLanguage.INDONESIAN,
  val lensAutoDetectSource: Boolean = true,
  val lensSourceLanguage: AppLanguage = AppLanguage.ENGLISH,
  val lensTranslationMode: TranslationMode = TranslationMode.AUTO,
  val lensOcrScriptMode: OcrScriptMode = OcrScriptMode.AUTO_LATIN_FIRST,
  val lensDiameterDp: Float = 54f,
  val lensOverlayAlpha: Float = 0.96f,
  val lensFontScale: Float = 1.0f,
  val lensDebounceMs: Int = 200,
  val lensAutoTranslateOnHover: Boolean = true,
  val lensPosX: Int = -1,
  val lensPosY: Int = -1,
)

class SettingsRepository(private val context: Context) {

  val settingsFlow: Flow<AppSettings> =
    context.settingsDataStore.data.map { prefs ->
      val provider =
        prefs[KEY_ONLINE_PROVIDER]?.let { raw ->
          runCatching { OnlineProviderType.valueOf(raw) }.getOrNull()
        } ?: OnlineProviderType.LIBRE_TRANSLATE

      AppSettings(
        sourceLanguage = AppLanguage.fromCode(prefs[KEY_SOURCE_LANG]) ?: AppLanguage.ARABIC,
        targetLanguage = AppLanguage.fromCode(prefs[KEY_TARGET_LANG]) ?: AppLanguage.ENGLISH,
        autoDetectSource = prefs[KEY_AUTO_DETECT] ?: true,
        translationMode =
          prefs[KEY_MODE]?.let { runCatching { TranslationMode.valueOf(it) }.getOrNull() }
            ?: TranslationMode.AUTO,
        translationStyle =
          prefs[KEY_STYLE]?.let { runCatching { TranslationStyle.valueOf(it) }.getOrNull() }
            ?: TranslationStyle.NATURAL,
        enableTwoStepPivot = prefs[KEY_TWO_STEP_PIVOT] ?: true,
        releaseMemoryAfterTranslation = prefs[KEY_RELEASE_MEMORY] ?: false,
        requireExplicitOnlineAction = prefs[KEY_EXPLICIT_ONLINE] ?: true,
        wifiOnlyModelDownloads = prefs[KEY_WIFI_ONLY] ?: false,
        speechSpeed = (prefs[KEY_SPEECH_SPEED] ?: 1.0f).coerceIn(0.5f, 1.75f),
        themePreference =
          prefs[KEY_THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }
            ?: ThemePreference.SYSTEM,
        floatingBubbleEnabled = prefs[KEY_FLOATING_BUBBLE] ?: false,
        onlineProviderType = provider,
        onlineEndpointUrl = prefs[KEY_ONLINE_ENDPOINT] ?: provider.defaultEndpoint,
        onlineTimeoutSeconds = (prefs[KEY_ONLINE_TIMEOUT] ?: 12).coerceIn(4, 45),
        onlineModelName = prefs[KEY_ONLINE_MODEL] ?: "gpt-4o-mini",
        enableOnlineCache = prefs[KEY_ONLINE_CACHE] ?: true,
        lensEnabled = prefs[KEY_LENS_ENABLED] ?: false,
        lensScanMode =
          prefs[KEY_LENS_SCAN_MODE]?.let { runCatching { LensScanMode.valueOf(it) }.getOrNull() }
            ?: LensScanMode.LENS,
        lensDisplayMode =
          prefs[KEY_LENS_DISPLAY_MODE]?.let {
            runCatching { LensDisplayMode.valueOf(it) }.getOrNull()
          } ?: LensDisplayMode.REPLACE,
        lensTargetLanguage =
          AppLanguage.fromCode(prefs[KEY_LENS_TARGET_LANG]) ?: AppLanguage.ARABIC,
        lensInputTargetLanguage =
          AppLanguage.fromCode(prefs[KEY_LENS_INPUT_TARGET_LANG]) ?: AppLanguage.INDONESIAN,
        lensAutoDetectSource = prefs[KEY_LENS_AUTO_DETECT] ?: true,
        lensSourceLanguage =
          AppLanguage.fromCode(prefs[KEY_LENS_SOURCE_LANG]) ?: AppLanguage.ENGLISH,
        lensTranslationMode =
          prefs[KEY_LENS_TRANS_MODE]?.let { runCatching { TranslationMode.valueOf(it) }.getOrNull() }
            ?: TranslationMode.AUTO,
        lensOcrScriptMode =
          prefs[KEY_LENS_OCR_SCRIPT]?.let { runCatching { OcrScriptMode.valueOf(it) }.getOrNull() }
            ?: OcrScriptMode.AUTO_LATIN_FIRST,
        lensDiameterDp = (prefs[KEY_LENS_DIAMETER_DP] ?: 54f).coerceIn(44f, 76f),
        lensOverlayAlpha = (prefs[KEY_LENS_ALPHA] ?: 0.96f).coerceIn(0.60f, 1.0f),
        lensFontScale = (prefs[KEY_LENS_FONT_SCALE] ?: 1.0f).coerceIn(0.75f, 1.50f),
        lensDebounceMs = (prefs[KEY_LENS_DEBOUNCE_MS] ?: 200).coerceIn(100, 1000),
        lensAutoTranslateOnHover = prefs[KEY_LENS_AUTO_HOVER] ?: true,
        lensPosX = prefs[KEY_LENS_POS_X] ?: -1,
        lensPosY = prefs[KEY_LENS_POS_Y] ?: -1,
      )
    }

  suspend fun updateSourceLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[KEY_SOURCE_LANG] = language.code }
  }

  suspend fun updateTargetLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[KEY_TARGET_LANG] = language.code }
  }

  suspend fun setAutoDetectSource(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_AUTO_DETECT] = enabled }
  }

  suspend fun setTranslationMode(mode: TranslationMode) {
    context.settingsDataStore.edit { it[KEY_MODE] = mode.name }
  }

  suspend fun setTranslationStyle(style: TranslationStyle) {
    context.settingsDataStore.edit { it[KEY_STYLE] = style.name }
  }

  suspend fun setEnableTwoStepPivot(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_TWO_STEP_PIVOT] = enabled }
  }

  suspend fun setReleaseMemoryAfterTranslation(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_RELEASE_MEMORY] = enabled }
  }

  suspend fun setRequireExplicitOnlineAction(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_EXPLICIT_ONLINE] = enabled }
  }

  suspend fun setWifiOnlyModelDownloads(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_WIFI_ONLY] = enabled }
  }

  suspend fun setSpeechSpeed(speed: Float) {
    context.settingsDataStore.edit { it[KEY_SPEECH_SPEED] = speed.coerceIn(0.5f, 1.75f) }
  }

  suspend fun setThemePreference(theme: ThemePreference) {
    context.settingsDataStore.edit { it[KEY_THEME] = theme.name }
  }

  suspend fun setFloatingBubbleEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_FLOATING_BUBBLE] = enabled }
  }

  suspend fun setOnlineProvider(provider: OnlineProviderType, endpointUrl: String? = null) {
    context.settingsDataStore.edit {
      it[KEY_ONLINE_PROVIDER] = provider.name
      it[KEY_ONLINE_ENDPOINT] = endpointUrl ?: provider.defaultEndpoint
    }
  }

  suspend fun setOnlineEndpointUrl(url: String) {
    context.settingsDataStore.edit { it[KEY_ONLINE_ENDPOINT] = url.trim() }
  }

  suspend fun setOnlineTimeoutSeconds(seconds: Int) {
    context.settingsDataStore.edit { it[KEY_ONLINE_TIMEOUT] = seconds.coerceIn(4, 45) }
  }

  suspend fun setOnlineModelName(model: String) {
    context.settingsDataStore.edit { it[KEY_ONLINE_MODEL] = model.trim() }
  }

  suspend fun setEnableOnlineCache(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_ONLINE_CACHE] = enabled }
  }

  // Floating Translation Lens setters
  suspend fun setLensEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_LENS_ENABLED] = enabled }
  }

  suspend fun setLensScanMode(mode: LensScanMode) {
    context.settingsDataStore.edit { it[KEY_LENS_SCAN_MODE] = mode.name }
  }

  suspend fun setLensDisplayMode(mode: LensDisplayMode) {
    context.settingsDataStore.edit { it[KEY_LENS_DISPLAY_MODE] = mode.name }
  }

  suspend fun setLensTargetLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[KEY_LENS_TARGET_LANG] = language.code }
  }

  suspend fun setLensInputTargetLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[KEY_LENS_INPUT_TARGET_LANG] = language.code }
  }

  suspend fun setLensAutoTranslateOnHover(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_LENS_AUTO_HOVER] = enabled }
  }

  suspend fun setLensAutoDetectSource(enabled: Boolean) {
    context.settingsDataStore.edit { it[KEY_LENS_AUTO_DETECT] = enabled }
  }

  suspend fun setLensSourceLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[KEY_LENS_SOURCE_LANG] = language.code }
  }

  suspend fun setLensTranslationMode(mode: TranslationMode) {
    context.settingsDataStore.edit { it[KEY_LENS_TRANS_MODE] = mode.name }
  }

  suspend fun setLensOcrScriptMode(mode: OcrScriptMode) {
    context.settingsDataStore.edit { it[KEY_LENS_OCR_SCRIPT] = mode.name }
  }

  suspend fun setLensDiameterDp(diameterDp: Float) {
    context.settingsDataStore.edit {
      it[KEY_LENS_DIAMETER_DP] = diameterDp.coerceIn(44f, 76f)
    }
  }

  suspend fun setLensOverlayAlpha(alpha: Float) {
    context.settingsDataStore.edit { it[KEY_LENS_ALPHA] = alpha.coerceIn(0.60f, 1.0f) }
  }

  suspend fun setLensFontScale(scale: Float) {
    context.settingsDataStore.edit { it[KEY_LENS_FONT_SCALE] = scale.coerceIn(0.75f, 1.50f) }
  }

  suspend fun setLensDebounceMs(ms: Int) {
    context.settingsDataStore.edit { it[KEY_LENS_DEBOUNCE_MS] = ms.coerceIn(100, 1000) }
  }

  suspend fun saveLensPosition(x: Int, y: Int) {
    context.settingsDataStore.edit {
      it[KEY_LENS_POS_X] = x
      it[KEY_LENS_POS_Y] = y
    }
  }

  suspend fun resetLensPositionAndSize() {
    context.settingsDataStore.edit {
      it[KEY_LENS_POS_X] = -1
      it[KEY_LENS_POS_Y] = -1
      it[KEY_LENS_DIAMETER_DP] = 54f
    }
  }

  companion object {
    private val KEY_SOURCE_LANG = stringPreferencesKey("source_lang")
    private val KEY_TARGET_LANG = stringPreferencesKey("target_lang")
    private val KEY_AUTO_DETECT = booleanPreferencesKey("auto_detect_source")
    private val KEY_MODE = stringPreferencesKey("translation_mode")
    private val KEY_STYLE = stringPreferencesKey("translation_style")
    private val KEY_TWO_STEP_PIVOT = booleanPreferencesKey("two_step_pivot")
    private val KEY_RELEASE_MEMORY = booleanPreferencesKey("release_memory_after")
    private val KEY_EXPLICIT_ONLINE = booleanPreferencesKey("explicit_online_action")
    private val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only_downloads")
    private val KEY_SPEECH_SPEED = floatPreferencesKey("speech_speed")
    private val KEY_THEME = stringPreferencesKey("theme_preference")
    private val KEY_FLOATING_BUBBLE = booleanPreferencesKey("floating_bubble_enabled")
    private val KEY_ONLINE_PROVIDER = stringPreferencesKey("online_provider")
    private val KEY_ONLINE_ENDPOINT = stringPreferencesKey("online_endpoint")
    private val KEY_ONLINE_TIMEOUT = intPreferencesKey("online_timeout_seconds")
    private val KEY_ONLINE_MODEL = stringPreferencesKey("online_model_name")
    private val KEY_ONLINE_CACHE = booleanPreferencesKey("online_cache")

    private val KEY_LENS_ENABLED = booleanPreferencesKey("lens_enabled")
    private val KEY_LENS_SCAN_MODE = stringPreferencesKey("lens_scan_mode")
    private val KEY_LENS_DISPLAY_MODE = stringPreferencesKey("lens_display_mode")
    private val KEY_LENS_TARGET_LANG = stringPreferencesKey("lens_target_lang")
    private val KEY_LENS_INPUT_TARGET_LANG = stringPreferencesKey("lens_input_target_lang")
    private val KEY_LENS_AUTO_DETECT = booleanPreferencesKey("lens_auto_detect_source")
    private val KEY_LENS_SOURCE_LANG = stringPreferencesKey("lens_source_lang")
    private val KEY_LENS_TRANS_MODE = stringPreferencesKey("lens_translation_mode")
    private val KEY_LENS_OCR_SCRIPT = stringPreferencesKey("lens_ocr_script_mode")
    private val KEY_LENS_DIAMETER_DP = floatPreferencesKey("lens_diameter_dp")
    private val KEY_LENS_ALPHA = floatPreferencesKey("lens_overlay_alpha")
    private val KEY_LENS_FONT_SCALE = floatPreferencesKey("lens_font_scale")
    private val KEY_LENS_DEBOUNCE_MS = intPreferencesKey("lens_debounce_ms")
    private val KEY_LENS_AUTO_HOVER = booleanPreferencesKey("lens_auto_hover")
    private val KEY_LENS_POS_X = intPreferencesKey("lens_pos_x")
    private val KEY_LENS_POS_Y = intPreferencesKey("lens_pos_y")
  }
}
