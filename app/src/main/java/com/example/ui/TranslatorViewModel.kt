package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AlawniApplication
import com.example.data.TranslationCoordinator
import com.example.data.local.AppSettings
import com.example.data.local.HistoryRepository
import com.example.data.local.SecureKeyVault
import com.example.data.local.SettingsRepository
import com.example.data.local.TranslationHistoryEntity
import com.example.data.offline.ArgosModelRepository
import com.example.data.offline.OfflineTranslationEngine
import com.example.data.online.LibreTranslateClient
import com.example.data.online.NetworkMonitor
import com.example.data.online.OnlineProviderConfig
import com.example.domain.model.AppLanguage
import com.example.domain.model.LensDisplayMode
import com.example.domain.model.LensScanMode
import com.example.domain.model.ModelDownloadStatus
import com.example.domain.model.OcrScriptMode
import com.example.domain.model.OfflineModelPack
import com.example.domain.model.OnlineProviderType
import com.example.domain.model.ThemePreference
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationOutcome
import com.example.domain.model.TranslationRequest
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import com.example.service.AlawniTtsManager
import com.example.service.TtsState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TranslatorScreenState(
  val sourceText: String = "",
  val isTranslating: Boolean = false,
  val latestResult: TranslationResult? = null,
  val latestHistoryId: Long? = null,
  val isLatestFavorite: Boolean = false,
  val errorTitle: String? = null,
  val errorMessage: String? = null,
  val missingLanguages: List<AppLanguage> = emptyList(),
  val installedArgosLanguages: Set<AppLanguage> = emptySet(),
  val modelActionMessage: String? = null,
  val isSyncingRegistry: Boolean = false,
  val isOnline: Boolean = false,
  val historySearchQuery: String = "",
  val statusBanner: String? = null,
  val isTestingServer: Boolean = false,
  val serverTestMessage: String? = null,
  val serverTestSuccess: Boolean? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TranslatorViewModel(
  private val coordinator: TranslationCoordinator,
  private val offlineEngine: OfflineTranslationEngine,
  private val argosRepo: ArgosModelRepository,
  private val libreClient: LibreTranslateClient,
  private val historyRepository: HistoryRepository,
  private val settingsRepository: SettingsRepository,
  private val secureKeyVault: SecureKeyVault,
  private val networkMonitor: NetworkMonitor,
  private val ttsManager: AlawniTtsManager,
) : ViewModel() {

  private val _uiState = MutableStateFlow(TranslatorScreenState(isOnline = networkMonitor.isOnline()))
  val uiState: StateFlow<TranslatorScreenState> = _uiState.asStateFlow()

  val settings: StateFlow<AppSettings> =
    settingsRepository.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = AppSettings(),
    )

  private val searchQuery = MutableStateFlow("")

  val historyItems: StateFlow<List<TranslationHistoryEntity>> =
    searchQuery
      .flatMapLatest { query -> historyRepository.searchHistory(query) }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList(),
      )

  val favoriteItems: StateFlow<List<TranslationHistoryEntity>> =
    historyRepository.favorites.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val argosPacks: StateFlow<List<OfflineModelPack>> = argosRepo.packs
  val ttsState: StateFlow<TtsState> = ttsManager.state

  init {
    viewModelScope.launch {
      networkMonitor.observeIsOnline().collect { online ->
        _uiState.update { it.copy(isOnline = online) }
      }
    }
    viewModelScope.launch {
      argosRepo.packs.collect {
        _uiState.update { it.copy(installedArgosLanguages = argosRepo.getInstalledLanguages()) }
      }
    }
    if (networkMonitor.isOnline()) {
      viewModelScope.launch {
        argosRepo.syncWithArgosIndex()
      }
    }
  }

  fun onSourceTextChanged(text: String) {
    _uiState.update { it.copy(sourceText = text, errorTitle = null, errorMessage = null) }
  }

  fun clearTranslator() {
    ttsManager.stop()
    _uiState.update {
      it.copy(
        sourceText = "",
        latestResult = null,
        latestHistoryId = null,
        isLatestFavorite = false,
        errorTitle = null,
        errorMessage = null,
        missingLanguages = emptyList(),
        statusBanner = null,
      )
    }
  }

  fun importExternalText(text: String, autoTranslate: Boolean = true) {
    val clean = text.trim()
    if (clean.isEmpty()) return
    _uiState.update {
      it.copy(
        sourceText = clean,
        errorTitle = null,
        errorMessage = null,
        statusBanner = "Imported shared text",
      )
    }
    if (autoTranslate) {
      translate()
    }
  }

  fun selectSourceLanguage(language: AppLanguage?) {
    viewModelScope.launch {
      if (language == null) {
        settingsRepository.setAutoDetectSource(true)
      } else {
        settingsRepository.setAutoDetectSource(false)
        settingsRepository.updateSourceLanguage(language)
        if (language == settings.value.targetLanguage) {
          val nextTarget =
            if (language == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
          settingsRepository.updateTargetLanguage(nextTarget)
        }
      }
    }
  }

  fun selectTargetLanguage(language: AppLanguage) {
    viewModelScope.launch {
      settingsRepository.updateTargetLanguage(language)
      if (!settings.value.autoDetectSource && language == settings.value.sourceLanguage) {
        val nextSource =
          if (language == AppLanguage.ENGLISH) AppLanguage.ARABIC else AppLanguage.ENGLISH
        settingsRepository.updateSourceLanguage(nextSource)
      }
    }
  }

  fun swapLanguages() {
    val currentSettings = settings.value
    val effectiveSource =
      _uiState.value.latestResult?.effectiveSourceLanguage ?: currentSettings.sourceLanguage
    val currentTarget = currentSettings.targetLanguage
    val swappedOutput = _uiState.value.latestResult?.translatedText

    viewModelScope.launch {
      settingsRepository.setAutoDetectSource(false)
      settingsRepository.updateSourceLanguage(currentTarget)
      settingsRepository.updateTargetLanguage(effectiveSource)
      if (!swappedOutput.isNullOrBlank()) {
        _uiState.update {
          it.copy(
            sourceText = swappedOutput,
            latestResult = null,
            latestHistoryId = null,
            isLatestFavorite = false,
          )
        }
      }
    }
  }

  fun setTranslationMode(mode: TranslationMode) {
    viewModelScope.launch { settingsRepository.setTranslationMode(mode) }
  }

  fun setTranslationStyle(style: TranslationStyle) {
    viewModelScope.launch { settingsRepository.setTranslationStyle(style) }
  }

  fun translate() {
    val currentText = _uiState.value.sourceText
    val currentSettings = settings.value
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          isTranslating = true,
          errorTitle = null,
          errorMessage = null,
          missingLanguages = emptyList(),
          statusBanner = null,
        )
      }

      val request =
        TranslationRequest(
          text = currentText,
          sourceLanguage =
            if (currentSettings.autoDetectSource) null else currentSettings.sourceLanguage,
          targetLanguage = currentSettings.targetLanguage,
          mode = currentSettings.translationMode,
          style = currentSettings.translationStyle,
          allowOnlineTransmission = true,
          enableTwoStepPivot = currentSettings.enableTwoStepPivot,
        )

      when (val outcome = coordinator.translate(request, currentSettings, saveToHistory = true)) {
        is TranslationOutcome.Success -> {
          _uiState.update {
            it.copy(
              isTranslating = false,
              latestResult = outcome.result,
              isLatestFavorite = false,
              statusBanner = outcome.result.fallbackNotice,
            )
          }
        }
        is TranslationOutcome.Failure -> {
          _uiState.update {
            it.copy(
              isTranslating = false,
              errorTitle = outcome.title,
              errorMessage = outcome.message,
              missingLanguages = outcome.missingLanguages,
            )
          }
        }
      }
    }
  }

  fun toggleFavoriteLatest() {
    val result = _uiState.value.latestResult ?: return
    val newFav = !_uiState.value.isLatestFavorite
    viewModelScope.launch {
      val latestEntry = historyItems.value.firstOrNull()
      if (latestEntry != null && latestEntry.translatedText == result.translatedText) {
        historyRepository.setFavorite(latestEntry.id, newFav)
      } else {
        historyRepository.saveTranslation(result, isFavorite = newFav)
      }
      _uiState.update { it.copy(isLatestFavorite = newFav) }
    }
  }

  fun updateHistorySearch(query: String) {
    searchQuery.value = query
    _uiState.update { it.copy(historySearchQuery = query) }
  }

  fun toggleHistoryFavorite(id: Long, currentlyFavorite: Boolean) {
    viewModelScope.launch { historyRepository.setFavorite(id, !currentlyFavorite) }
  }

  fun deleteHistoryEntry(id: Long) {
    viewModelScope.launch { historyRepository.deleteEntry(id) }
  }

  fun clearAllHistory() {
    viewModelScope.launch { historyRepository.clearHistory() }
  }

  fun loadHistoryItemIntoTranslator(entry: TranslationHistoryEntity) {
    val src = AppLanguage.fromCode(entry.sourceLanguageCode) ?: AppLanguage.ARABIC
    val tgt = AppLanguage.fromCode(entry.targetLanguageCode) ?: AppLanguage.ENGLISH
    viewModelScope.launch {
      settingsRepository.setAutoDetectSource(false)
      settingsRepository.updateSourceLanguage(src)
      settingsRepository.updateTargetLanguage(tgt)
    }
    _uiState.update {
      it.copy(
        sourceText = entry.sourceText,
        latestResult =
          TranslationResult(
            sourceText = entry.sourceText,
            translatedText = entry.translatedText,
            effectiveSourceLanguage = src,
            targetLanguage = tgt,
            modeUsed =
              runCatching { TranslationMode.valueOf(entry.modeUsed) }
                .getOrDefault(TranslationMode.OFFLINE),
            engineLabel = entry.engineLabel,
            isPivotTranslation = entry.isPivotTranslation,
            intermediateEnglishText = entry.intermediateText,
            pivotRouteLabel = if (entry.isPivotTranslation) "${src.code} → en → ${tgt.code}" else null,
            styleApplied =
              runCatching { TranslationStyle.valueOf(entry.styleUsed) }
                .getOrDefault(TranslationStyle.NATURAL),
          ),
        latestHistoryId = entry.id,
        isLatestFavorite = entry.isFavorite,
        errorTitle = null,
        errorMessage = null,
      )
    }
  }

  // Argos Translate Package Index & Language Pack Management
  fun syncArgosIndex() {
    viewModelScope.launch {
      _uiState.update { it.copy(isSyncingRegistry = true, modelActionMessage = null) }
      argosRepo
        .syncWithArgosIndex()
        .onSuccess { count ->
          _uiState.update {
            it.copy(
              isSyncingRegistry = false,
              modelActionMessage = "Synced $count Argos Translate packages from argospm-index.",
            )
          }
        }
        .onFailure { err ->
          _uiState.update {
            it.copy(
              isSyncingRegistry = false,
              modelActionMessage = "Index sync failed: ${err.message}",
            )
          }
        }
    }
  }

  fun downloadLanguagePackGroup(language: AppLanguage) {
    val packIds = argosRepo.requiredPacksForLanguage(language)
    packIds.forEach { packId ->
      val current = argosRepo.packs.value.firstOrNull { it.id == packId }
      if (current != null && current.status != ModelDownloadStatus.INSTALLED && current.status != ModelDownloadStatus.DOWNLOADING) {
        downloadOrResumeArgosPack(packId)
      }
    }
  }

  fun deleteLanguagePackGroup(language: AppLanguage) {
    argosRepo.requiredPacksForLanguage(language).forEach { packId ->
      argosRepo.deleteModel(packId)
    }
    _uiState.update {
      it.copy(modelActionMessage = "Deleted Argos models for ${language.englishName}.")
    }
  }

  fun downloadOrResumeArgosPack(packId: String) {
    viewModelScope.launch {
      argosRepo
        .downloadOrResume(packId)
        .onSuccess { pack ->
          if (pack.status == ModelDownloadStatus.INSTALLED) {
            _uiState.update {
              it.copy(modelActionMessage = "${pack.title} downloaded and verified successfully.")
            }
          }
        }
        .onFailure { err ->
          _uiState.update {
            it.copy(modelActionMessage = "Download failed for $packId: ${err.message}")
          }
        }
    }
  }

  fun pauseArgosPack(packId: String) {
    argosRepo.pauseDownload(packId)
  }

  fun verifyArgosPack(packId: String) {
    val ok = argosRepo.verifyInstalledModel(packId)
    _uiState.update {
      it.copy(
        modelActionMessage =
          if (ok) "ZIP & SHA-256 verification passed for $packId."
          else "Verification failed or archive corrupted for $packId."
      )
    }
  }

  fun deleteArgosPack(packId: String) {
    argosRepo.deleteModel(packId)
    _uiState.update { it.copy(modelActionMessage = "Deleted model pack $packId.") }
  }

  // LibreTranslate Settings & Connection Health Check
  fun getStoredApiKey(provider: OnlineProviderType): String = secureKeyVault.getApiKey(provider)

  fun hasStoredApiKey(provider: OnlineProviderType): Boolean = secureKeyVault.hasApiKey(provider)

  fun testLibreTranslateConnection(
    endpointUrl: String,
    apiKey: String,
    timeoutSeconds: Int,
  ) {
    viewModelScope.launch {
      coordinator.clearOnlineBackoff()
      _uiState.update {
        it.copy(isTestingServer = true, serverTestMessage = "Checking /languages endpoint...", serverTestSuccess = null)
      }
      val resolvedKey = apiKey.ifBlank { secureKeyVault.getApiKey(OnlineProviderType.LIBRE_TRANSLATE) }
      libreClient
        .checkHealth(
          OnlineProviderConfig(
            providerType = OnlineProviderType.LIBRE_TRANSLATE,
            endpointUrl = endpointUrl,
            apiKey = resolvedKey,
            timeoutSeconds = timeoutSeconds,
          )
        )
        .onSuccess { langs ->
          val supportsTargetSet = listOf("ar", "en", "id").filter { it in langs }
          _uiState.update {
            it.copy(
              isTestingServer = false,
              serverTestSuccess = true,
              serverTestMessage =
                "Connected (${langs.size} languages; supports: ${supportsTargetSet.joinToString(", ").uppercase().ifEmpty { "check server models" }}).",
            )
          }
        }
        .onFailure { err ->
          _uiState.update {
            it.copy(
              isTestingServer = false,
              serverTestSuccess = false,
              serverTestMessage = "Connection failed: ${err.message}",
            )
          }
        }
    }
  }

  fun saveLibreTranslateConfiguration(
    endpointUrl: String,
    apiKey: String,
    timeoutSeconds: Int,
    enableCache: Boolean,
  ) {
    viewModelScope.launch {
      coordinator.clearOnlineBackoff()
      settingsRepository.setOnlineProvider(OnlineProviderType.LIBRE_TRANSLATE, endpointUrl)
      settingsRepository.setOnlineTimeoutSeconds(timeoutSeconds)
      settingsRepository.setEnableOnlineCache(enableCache)
      if (apiKey.isNotBlank()) {
        secureKeyVault.saveApiKey(OnlineProviderType.LIBRE_TRANSLATE, apiKey)
      }
      _uiState.update { it.copy(statusBanner = "LibreTranslate server settings saved securely.") }
    }
  }

  fun clearProviderApiKey(provider: OnlineProviderType) {
    secureKeyVault.clearApiKey(provider)
    _uiState.update { it.copy(statusBanner = "Cleared stored LibreTranslate API key.") }
  }

  fun clearOnlineCache() {
    viewModelScope.launch {
      historyRepository.clearCache()
      _uiState.update { it.copy(statusBanner = "Translation cache cleared.") }
    }
  }

  // General & Speech Settings
  fun setAutoDetect(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setAutoDetectSource(enabled) }
  }

  fun setTwoStepPivot(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setEnableTwoStepPivot(enabled) }
  }

  fun setReleaseMemoryAfter(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setReleaseMemoryAfterTranslation(enabled) }
  }

  fun setWifiOnlyDownloads(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setWifiOnlyModelDownloads(enabled) }
  }

  fun setSpeechSpeed(speed: Float) {
    viewModelScope.launch { settingsRepository.setSpeechSpeed(speed) }
  }

  fun setThemePreference(theme: ThemePreference) {
    viewModelScope.launch { settingsRepository.setThemePreference(theme) }
  }

  fun setFloatingBubbleEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setFloatingBubbleEnabled(enabled) }
  }

  // Floating Translation Lens Settings
  fun setLensScanMode(mode: LensScanMode) {
    viewModelScope.launch { settingsRepository.setLensScanMode(mode) }
  }

  fun setLensDisplayMode(mode: LensDisplayMode) {
    viewModelScope.launch { settingsRepository.setLensDisplayMode(mode) }
  }

  fun setLensTargetLanguage(language: AppLanguage) {
    viewModelScope.launch { settingsRepository.setLensTargetLanguage(language) }
  }

  fun setLensInputTargetLanguage(language: AppLanguage) {
    viewModelScope.launch { settingsRepository.setLensInputTargetLanguage(language) }
  }

  fun setLensAutoTranslateOnHover(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setLensAutoTranslateOnHover(enabled) }
  }

  fun setLensAutoDetectSource(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.setLensAutoDetectSource(enabled) }
  }

  fun setLensSourceLanguage(language: AppLanguage) {
    viewModelScope.launch { settingsRepository.setLensSourceLanguage(language) }
  }

  fun setLensTranslationMode(mode: TranslationMode) {
    viewModelScope.launch { settingsRepository.setLensTranslationMode(mode) }
  }

  fun setLensOcrScriptMode(mode: OcrScriptMode) {
    viewModelScope.launch { settingsRepository.setLensOcrScriptMode(mode) }
  }

  fun setLensDiameterDp(diameterDp: Float) {
    viewModelScope.launch { settingsRepository.setLensDiameterDp(diameterDp) }
  }

  fun setLensOverlayAlpha(alpha: Float) {
    viewModelScope.launch { settingsRepository.setLensOverlayAlpha(alpha) }
  }

  fun setLensFontScale(scale: Float) {
    viewModelScope.launch { settingsRepository.setLensFontScale(scale) }
  }

  fun setLensDebounceMs(ms: Int) {
    viewModelScope.launch { settingsRepository.setLensDebounceMs(ms) }
  }

  fun resetLensPositionAndSize() {
    viewModelScope.launch { settingsRepository.resetLensPositionAndSize() }
  }

  fun releaseEngineMemoryNow() {
    offlineEngine.releaseMemory()
    _uiState.update { it.copy(statusBanner = "Released engine resources.") }
  }

  fun wipeAllUserData() {
    viewModelScope.launch {
      historyRepository.clearHistory()
      historyRepository.clearCache()
      secureKeyVault.clearAllKeys()
      clearTranslator()
      _uiState.update { it.copy(statusBanner = "All local history, cache, and API keys deleted.") }
    }
  }

  // Text-to-Speech
  fun speakSourceText() {
    val text = _uiState.value.sourceText
    if (text.isBlank()) return
    val lang = _uiState.value.latestResult?.effectiveSourceLanguage ?: settings.value.sourceLanguage
    ttsManager.speak(text, lang, settings.value.speechSpeed, tag = "source")
  }

  fun speakTranslatedText() {
    val res = _uiState.value.latestResult ?: return
    ttsManager.speak(res.translatedText, res.targetLanguage, settings.value.speechSpeed, tag = "target")
  }

  fun stopSpeaking() {
    ttsManager.stop()
  }

  class Factory(private val app: AlawniApplication) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return TranslatorViewModel(
        coordinator = app.translationCoordinator,
        offlineEngine = app.offlineEngine,
        argosRepo = app.argosModelRepository,
        libreClient = app.libreTranslateClient,
        historyRepository = app.historyRepository,
        settingsRepository = app.settingsRepository,
        secureKeyVault = app.secureKeyVault,
        networkMonitor = app.networkMonitor,
        ttsManager = app.ttsManager,
      ) as T
    }
  }
}
