package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.service.FloatingLensService
import com.example.service.WhatsAppShareHelper
import com.example.ui.TranslatorViewModel
import com.example.ui.lens.LensSettingsScreen
import com.example.ui.navigation.AboutRoute
import com.example.ui.navigation.FavoritesRoute
import com.example.ui.navigation.HistoryRoute
import com.example.ui.navigation.LensSettingsRoute
import com.example.ui.navigation.OfflineModelsRoute
import com.example.ui.navigation.OnlineSettingsRoute
import com.example.ui.navigation.TranslateRoute
import com.example.ui.navigation.TranslationSettingsRoute
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.FavoritesScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.OfflineModelsScreen
import com.example.ui.screens.OnlineSettingsScreen
import com.example.ui.screens.TranslateScreen
import com.example.ui.screens.TranslationSettingsScreen
import com.example.ui.theme.AlawniTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

  private val viewModel: TranslatorViewModel by viewModels {
    TranslatorViewModel.Factory(application as AlawniApplication)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    WhatsAppShareHelper.extractIncomingText(intent)?.let { shared ->
      viewModel.importExternalText(shared, autoTranslate = true)
    }

    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val openModelsInitially =
        remember(intent) { intent?.getBooleanExtra(FloatingLensService.EXTRA_OPEN_MODELS, false) == true }
      AlawniTheme(themePreference = settings.themePreference) {
        AlawniAppShell(viewModel = viewModel, openModelsInitially = openModelsInitially)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    WhatsAppShareHelper.extractIncomingText(intent)?.let { shared ->
      viewModel.importExternalText(shared, autoTranslate = true)
    }
  }
}

private data class TopNavItem(
  val route: Any,
  val labelRes: Int,
  val icon: ImageVector,
  val tag: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlawniAppShell(
  viewModel: TranslatorViewModel,
  openModelsInitially: Boolean = false,
) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentDest = backStackEntry?.destination
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val historyItems by viewModel.historyItems.collectAsStateWithLifecycle()
  val favoriteItems by viewModel.favoriteItems.collectAsStateWithLifecycle()
  val argosPacks by viewModel.argosPacks.collectAsStateWithLifecycle()
  val ttsState by viewModel.ttsState.collectAsStateWithLifecycle()

  val topItems =
    listOf(
      TopNavItem(TranslateRoute, R.string.nav_translate, Icons.Default.Translate, "nav_translate"),
      TopNavItem(HistoryRoute, R.string.nav_history, Icons.Default.History, "nav_history"),
      TopNavItem(FavoritesRoute, R.string.nav_favorites, Icons.Default.Favorite, "nav_favorites"),
      TopNavItem(OfflineModelsRoute, R.string.nav_models, Icons.Default.Download, "nav_models"),
      TopNavItem(
        TranslationSettingsRoute,
        R.string.nav_settings,
        Icons.Default.Settings,
        "nav_settings",
      ),
    )

  val isSubDestination =
    currentDest?.hasRoute<OnlineSettingsRoute>() == true ||
      currentDest?.hasRoute<LensSettingsRoute>() == true ||
      currentDest?.hasRoute<AboutRoute>() == true

  fun showToast(message: String) {
    scope.launch { snackbarHostState.showSnackbar(message) }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 680.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        if (isSubDestination) {
          TopAppBar(
            title = {
              Text(
                when {
                  currentDest?.hasRoute<OnlineSettingsRoute>() == true -> "LibreTranslate Server"
                  currentDest?.hasRoute<LensSettingsRoute>() == true -> "عدسة الترجمة العائمة"
                  else -> "About Alawni Translator"
                }
              )
            },
            navigationIcon = {
              IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
              }
            },
          )
        }
      },
      bottomBar = {
        if (!useRail && !isSubDestination) {
          NavigationBar(modifier = Modifier.navigationBarsPadding()) {
            topItems.forEach { item ->
              val selected =
                when (item.route) {
                  is TranslateRoute -> currentDest?.hasRoute<TranslateRoute>() == true
                  is HistoryRoute -> currentDest?.hasRoute<HistoryRoute>() == true
                  is FavoritesRoute -> currentDest?.hasRoute<FavoritesRoute>() == true
                  is OfflineModelsRoute -> currentDest?.hasRoute<OfflineModelsRoute>() == true
                  is TranslationSettingsRoute ->
                    currentDest?.hasRoute<TranslationSettingsRoute>() == true
                  else -> false
                }
              NavigationBarItem(
                selected = selected,
                onClick = {
                  navController.navigate(item.route) {
                    popUpTo(TranslateRoute) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                label = { Text(stringResource(item.labelRes)) },
                modifier = Modifier.testTag(item.tag),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useRail && !isSubDestination) {
          NavigationRail {
            topItems.forEach { item ->
              val selected =
                when (item.route) {
                  is TranslateRoute -> currentDest?.hasRoute<TranslateRoute>() == true
                  is HistoryRoute -> currentDest?.hasRoute<HistoryRoute>() == true
                  is FavoritesRoute -> currentDest?.hasRoute<FavoritesRoute>() == true
                  is OfflineModelsRoute -> currentDest?.hasRoute<OfflineModelsRoute>() == true
                  is TranslationSettingsRoute ->
                    currentDest?.hasRoute<TranslationSettingsRoute>() == true
                  else -> false
                }
              NavigationRailItem(
                selected = selected,
                onClick = {
                  navController.navigate(item.route) {
                    popUpTo(TranslateRoute) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                label = { Text(stringResource(item.labelRes)) },
                modifier = Modifier.testTag(item.tag),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          NavHost(
            navController = navController,
            startDestination = if (openModelsInitially) OfflineModelsRoute else TranslateRoute,
          ) {
            composable<TranslateRoute> {
              TranslateScreen(
                uiState = uiState,
                settings = settings,
                ttsState = ttsState,
                onSourceTextChanged = viewModel::onSourceTextChanged,
                onSelectSourceLanguage = viewModel::selectSourceLanguage,
                onSelectTargetLanguage = viewModel::selectTargetLanguage,
                onSwapLanguages = viewModel::swapLanguages,
                onSelectMode = viewModel::setTranslationMode,
                onSelectStyle = viewModel::setTranslationStyle,
                onTranslate = viewModel::translate,
                onClear = viewModel::clearTranslator,
                onToggleFavorite = viewModel::toggleFavoriteLatest,
                onSpeakSource = viewModel::speakSourceText,
                onSpeakTarget = viewModel::speakTranslatedText,
                onStopSpeaking = viewModel::stopSpeaking,
                onNavigateToModels = { navController.navigate(OfflineModelsRoute) },
                onOpenLensSettings = { navController.navigate(LensSettingsRoute) },
                onShowSnackbar = ::showToast,
              )
            }

            composable<HistoryRoute> {
              HistoryScreen(
                items = historyItems,
                searchQuery = uiState.historySearchQuery,
                onSearchQueryChanged = viewModel::updateHistorySearch,
                onToggleFavorite = viewModel::toggleHistoryFavorite,
                onDeleteEntry = viewModel::deleteHistoryEntry,
                onClearAll = viewModel::clearAllHistory,
                onOpenInTranslator = { entry ->
                  viewModel.loadHistoryItemIntoTranslator(entry)
                  navController.navigate(TranslateRoute) {
                    popUpTo(TranslateRoute) { inclusive = true }
                  }
                },
                onShowSnackbar = ::showToast,
              )
            }

            composable<FavoritesRoute> {
              FavoritesScreen(
                favorites = favoriteItems,
                onToggleFavorite = viewModel::toggleHistoryFavorite,
                onDeleteEntry = viewModel::deleteHistoryEntry,
                onOpenInTranslator = { entry ->
                  viewModel.loadHistoryItemIntoTranslator(entry)
                  navController.navigate(TranslateRoute) {
                    popUpTo(TranslateRoute) { inclusive = true }
                  }
                },
                onShowSnackbar = ::showToast,
              )
            }

            composable<OfflineModelsRoute> {
              OfflineModelsScreen(
                installedArgosLanguages = uiState.installedArgosLanguages,
                argosPacks = argosPacks,
                isSyncingRegistry = uiState.isSyncingRegistry,
                statusMessage = uiState.modelActionMessage,
                onDownloadLanguageGroup = viewModel::downloadLanguagePackGroup,
                onDeleteLanguageGroup = viewModel::deleteLanguagePackGroup,
                onSyncRegistry = viewModel::syncArgosIndex,
                onDownloadOrResumeArgos = viewModel::downloadOrResumeArgosPack,
                onPauseArgos = viewModel::pauseArgosPack,
                onVerifyArgos = viewModel::verifyArgosPack,
                onDeleteArgos = viewModel::deleteArgosPack,
              )
            }

            composable<TranslationSettingsRoute> {
              TranslationSettingsScreen(
                settings = settings,
                ttsState = ttsState,
                onSetAutoDetect = viewModel::setAutoDetect,
                onSetStyle = viewModel::setTranslationStyle,
                onSetTwoStepPivot = viewModel::setTwoStepPivot,
                onSetReleaseMemory = viewModel::setReleaseMemoryAfter,
                onSetWifiOnly = viewModel::setWifiOnlyDownloads,
                onSetSpeechSpeed = viewModel::setSpeechSpeed,
                onSetTheme = viewModel::setThemePreference,
                onSetFloatingBubble = viewModel::setFloatingBubbleEnabled,
                onNavigateOnlineSettings = { navController.navigate(OnlineSettingsRoute) },
                onNavigateLensSettings = { navController.navigate(LensSettingsRoute) },
                onNavigateAbout = { navController.navigate(AboutRoute) },
                onWipeAllData = viewModel::wipeAllUserData,
              )
            }

            composable<LensSettingsRoute> {
              LensSettingsScreen(
                settings = settings,
                viewModel = viewModel,
                onOpenOfflineModels = { navController.navigate(OfflineModelsRoute) },
              )
            }

            composable<OnlineSettingsRoute> {
              OnlineSettingsScreen(
                settings = settings,
                isTestingServer = uiState.isTestingServer,
                serverTestMessage = uiState.serverTestMessage,
                serverTestSuccess = uiState.serverTestSuccess,
                hasStoredApiKey = viewModel::hasStoredApiKey,
                onTestConnection = viewModel::testLibreTranslateConnection,
                onSaveConfig = viewModel::saveLibreTranslateConfiguration,
                onClearKey = viewModel::clearProviderApiKey,
                onClearCache = viewModel::clearOnlineCache,
              )
            }

            composable<AboutRoute> { AboutScreen() }
          }
        }
      }
    }
  }
}
