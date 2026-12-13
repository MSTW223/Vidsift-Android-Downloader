package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.R
import com.example.ads.BannerAdBar
import com.example.data.DownloadCategory
import com.example.data.MediaType
import com.example.platforms.PlatformDetector
import com.example.ui.navigation.AppRoute
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.ConnectedAccountsScreen
import com.example.ui.screens.DownloadManagerScreen
import com.example.ui.screens.DownloaderScreen
import com.example.ui.screens.FileManagerScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MusicPlayerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SocialPlatformsScreen
import com.example.ui.screens.VideoPlayerScreen

private data class PrimaryNavItem(
  val labelRes: Int,
  val icon: ImageVector,
  val route: AppRoute,
  val tag: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamVaultApp(
  viewModel: MainViewModel,
  widthSizeClass: WindowWidthSizeClass,
  sharedIncomingUrl: String?,
  onConsumeSharedUrl: () -> Unit,
) {
  val context = LocalContext.current
  val activity = context as? Activity
  val navController = rememberNavController()
  val snackbarHostState = remember { SnackbarHostState() }

  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val downloads by viewModel.downloads.collectAsStateWithLifecycle()
  val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
  val localFiles by viewModel.localFiles.collectAsStateWithLifecycle()
  val probeState by viewModel.probeState.collectAsStateWithLifecycle()
  val duplicatePrompt by viewModel.duplicatePrompt.collectAsStateWithLifecycle()
  val fileSortField by viewModel.fileSortField.collectAsStateWithLifecycle()
  val fileSortAsc by viewModel.fileSortAsc.collectAsStateWithLifecycle()
  val snackMessage by viewModel.snackMessage.collectAsStateWithLifecycle()
  val adUiState by viewModel.adUiState.collectAsStateWithLifecycle()
  val canRequestAds = adUiState.canRequestAds
  val isPrivacyOptionsRequired = adUiState.isPrivacyOptionsRequired
  val platformAccounts by viewModel.platformAccounts.collectAsStateWithLifecycle()

  var isVideoFullscreen by rememberSaveable { mutableStateOf(false) }

  // Request POST_NOTIFICATIONS cleanly once on Android 13+
  val notifPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  LaunchedEffect(
    canRequestAds,
    adUiState.isPremiumAdFree,
    settings.interstitialAdUnitId,
    settings.rewardedAdUnitId,
  ) {
    if (canRequestAds) {
      viewModel.adManager.preloadAds(
        interstitialUnitId = settings.interstitialAdUnitId,
        rewardedUnitId = settings.rewardedAdUnitId,
      )
    }
  }

  LaunchedEffect(sharedIncomingUrl) {
    if (!sharedIncomingUrl.isNullOrBlank()) {
      if (PlatformDetector.detectByUrl(sharedIncomingUrl) != null) {
        navController.navigate(AppRoute.SocialPlatforms(initialUrl = sharedIncomingUrl))
      } else {
        navController.navigate(AppRoute.VideoDownloader(initialUrl = sharedIncomingUrl))
      }
      onConsumeSharedUrl()
    }
  }

  LaunchedEffect(snackMessage) {
    val msg = snackMessage ?: return@LaunchedEffect
    snackbarHostState.showSnackbar(msg)
    viewModel.clearSnack()
  }

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = navBackStackEntry?.destination

  val primaryNavItems =
    listOf(
      PrimaryNavItem(R.string.nav_home, Icons.Filled.Home, AppRoute.Home, "nav_home"),
      PrimaryNavItem(R.string.nav_browser, Icons.Filled.Language, AppRoute.Browser(), "nav_browser"),
      PrimaryNavItem(R.string.nav_video_dl, Icons.Filled.VideoFile, AppRoute.VideoDownloader(), "nav_video_dl"),
      PrimaryNavItem(R.string.nav_downloads, Icons.Filled.Download, AppRoute.DownloadManager, "nav_downloads"),
      PrimaryNavItem(R.string.nav_files, Icons.Filled.Folder, AppRoute.FileManager, "nav_files"),
    )

  val activeCount = downloads.count { it.category == DownloadCategory.DOWNLOADING }
  val isTopLevel =
    currentDestination?.hasRoute<AppRoute.Home>() == true ||
      currentDestination?.hasRoute<AppRoute.Browser>() == true ||
      currentDestination?.hasRoute<AppRoute.VideoDownloader>() == true ||
      currentDestination?.hasRoute<AppRoute.DownloadManager>() == true ||
      currentDestination?.hasRoute<AppRoute.FileManager>() == true

  val useRail = widthSizeClass != WindowWidthSizeClass.Compact

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets.navigationBars,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      if (!isTopLevel && !isVideoFullscreen) {
        TopAppBar(
          title = {
            val titleRes =
              when {
                currentDestination?.hasRoute<AppRoute.SocialPlatforms>() == true -> R.string.nav_social_platforms
                currentDestination?.hasRoute<AppRoute.ConnectedAccounts>() == true -> R.string.nav_connected_accounts
                currentDestination?.hasRoute<AppRoute.MusicDownloader>() == true -> R.string.nav_music_dl
                currentDestination?.hasRoute<AppRoute.DownloadHistory>() == true -> R.string.nav_history
                currentDestination?.hasRoute<AppRoute.VideoPlayer>() == true -> R.string.nav_video_player
                currentDestination?.hasRoute<AppRoute.MusicPlayer>() == true -> R.string.nav_music_player
                currentDestination?.hasRoute<AppRoute.Settings>() == true -> R.string.nav_settings
                else -> R.string.app_name
              }
            Text(stringResource(titleRes))
          },
          navigationIcon = {
            IconButton(
              onClick = {
                val exitAction = { navController.popBackStack(); Unit }
                if (currentDestination?.hasRoute<AppRoute.VideoPlayer>() == true && activity != null) {
                  viewModel.adManager.showInterstitialAtTransition(
                    activity = activity,
                    interstitialUnitId = settings.interstitialAdUnitId,
                    isDownloading = activeCount > 0,
                    isPlayingMedia = false,
                    isSensitiveOperation = false,
                    onCompleted = exitAction,
                  )
                } else {
                  exitAction()
                }
              },
              modifier = Modifier.testTag("top_back_btn"),
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
            }
          },
          actions = {
            if (currentDestination?.hasRoute<AppRoute.Settings>() != true) {
              IconButton(onClick = { navController.navigate(AppRoute.Settings) }) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.nav_settings))
              }
            }
          },
        )
      }
    },
    bottomBar = {
      val hideBannerOnPlayer = isVideoFullscreen || currentDestination?.hasRoute<AppRoute.VideoPlayer>() == true
      if (!useRail && !hideBannerOnPlayer) {
        Column {
          BannerAdBar(
            adUnitId = settings.bannerAdUnitId,
            shouldShowBanner = adUiState.shouldShowBanner,
          )
          NavigationBar {
            primaryNavItems.forEach { item ->
              val selected =
                when (item.route) {
                  is AppRoute.Home -> currentDestination?.hasRoute<AppRoute.Home>() == true
                  is AppRoute.Browser -> currentDestination?.hasRoute<AppRoute.Browser>() == true
                  is AppRoute.VideoDownloader -> currentDestination?.hasRoute<AppRoute.VideoDownloader>() == true
                  is AppRoute.DownloadManager -> currentDestination?.hasRoute<AppRoute.DownloadManager>() == true
                  is AppRoute.FileManager -> currentDestination?.hasRoute<AppRoute.FileManager>() == true
                  else -> false
                }
              NavigationBarItem(
                selected = selected,
                onClick = {
                  isVideoFullscreen = false
                  navController.navigate(item.route) {
                    launchSingleTop = true
                  }
                },
                icon = {
                  if (item.route is AppRoute.DownloadManager && activeCount > 0) {
                    BadgedBox(badge = { Badge { Text("$activeCount") } }) {
                      Icon(item.icon, contentDescription = stringResource(item.labelRes))
                    }
                  } else {
                    Icon(item.icon, contentDescription = stringResource(item.labelRes))
                  }
                },
                label = { Text(stringResource(item.labelRes)) },
                modifier = Modifier.testTag(item.tag),
              )
            }
          }
        }
      }
    },
  ) { innerPadding ->
    Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      if (useRail && !isVideoFullscreen) {
        NavigationRail {
          primaryNavItems.forEach { item ->
            val selected =
              when (item.route) {
                is AppRoute.Home -> currentDestination?.hasRoute<AppRoute.Home>() == true
                is AppRoute.Browser -> currentDestination?.hasRoute<AppRoute.Browser>() == true
                is AppRoute.VideoDownloader -> currentDestination?.hasRoute<AppRoute.VideoDownloader>() == true
                is AppRoute.DownloadManager -> currentDestination?.hasRoute<AppRoute.DownloadManager>() == true
                is AppRoute.FileManager -> currentDestination?.hasRoute<AppRoute.FileManager>() == true
                else -> false
              }
            NavigationRailItem(
              selected = selected,
              onClick = {
                isVideoFullscreen = false
                navController.navigate(item.route) { launchSingleTop = true }
              },
              icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
              label = { Text(stringResource(item.labelRes)) },
            )
          }
          NavigationRailItem(
            selected = currentDestination?.hasRoute<AppRoute.SocialPlatforms>() == true,
            onClick = { navController.navigate(AppRoute.SocialPlatforms()) },
            icon = { Icon(Icons.Filled.Public, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_social_platforms)) },
          )
          NavigationRailItem(
            selected = currentDestination?.hasRoute<AppRoute.ConnectedAccounts>() == true,
            onClick = { navController.navigate(AppRoute.ConnectedAccounts) },
            icon = { Icon(Icons.Filled.AccountCircle, contentDescription = null) },
            label = { Text(stringResource(R.string.social_manage_accounts)) },
          )
          NavigationRailItem(
            selected = currentDestination?.hasRoute<AppRoute.VideoPlayer>() == true,
            onClick = { navController.navigate(AppRoute.VideoPlayer()) },
            icon = { Icon(Icons.Filled.PlayCircle, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_video_player)) },
          )
          NavigationRailItem(
            selected = currentDestination?.hasRoute<AppRoute.MusicPlayer>() == true,
            onClick = { navController.navigate(AppRoute.MusicPlayer()) },
            icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_music_player)) },
          )
          NavigationRailItem(
            selected = currentDestination?.hasRoute<AppRoute.Settings>() == true,
            onClick = { navController.navigate(AppRoute.Settings) },
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            label = { Text(stringResource(R.string.nav_settings)) },
          )
        }
      }

      val hideBannerOnPlayer = isVideoFullscreen || currentDestination?.hasRoute<AppRoute.VideoPlayer>() == true
      Column(modifier = Modifier.weight(1f).fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
          NavHost(
            navController = navController,
            startDestination = AppRoute.Home,
            modifier =
              if (isVideoFullscreen) Modifier.fillMaxSize()
              else Modifier.fillMaxSize().widthIn(max = 900.dp),
          ) {
          composable<AppRoute.Home> {
            HomeScreen(
              downloads = downloads,
              settings = settings,
              canRequestAds = adUiState.shouldShowNativeAds,
              onInspectVideoUrl = { url ->
                navController.navigate(AppRoute.VideoDownloader(initialUrl = url))
              },
              onInspectMusicUrl = { url ->
                navController.navigate(AppRoute.MusicDownloader(initialUrl = url))
              },
              onOpenSocialPlatforms = { navController.navigate(AppRoute.SocialPlatforms()) },
              onOpenConnectedAccounts = { navController.navigate(AppRoute.ConnectedAccounts) },
              onOpenBrowser = { navController.navigate(AppRoute.Browser()) },
              onOpenDownloads = { navController.navigate(AppRoute.DownloadManager) },
              onOpenHistory = { navController.navigate(AppRoute.DownloadHistory) },
              onOpenFiles = { navController.navigate(AppRoute.FileManager) },
              onOpenVideoPlayer = { navController.navigate(AppRoute.VideoPlayer()) },
              onOpenMusicPlayer = { navController.navigate(AppRoute.MusicPlayer()) },
              onOpenSettings = { navController.navigate(AppRoute.Settings) },
            )
          }

          composable<AppRoute.SocialPlatforms> { entry ->
            val route = entry.toRoute<AppRoute.SocialPlatforms>()
            SocialPlatformsScreen(
              initialUrl = route.initialUrl,
              probeState = probeState,
              duplicatePrompt = duplicatePrompt,
              platformAccounts = platformAccounts,
              downloads = downloads,
              onProbeUrl = viewModel::probeUrl,
              onStartDownload = { probe, format, filename ->
                viewModel.startDownload(probe, format, filename) {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onConfirmDuplicate = {
                viewModel.confirmDuplicateDownload {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onDismissDuplicate = viewModel::dismissDuplicatePrompt,
              onNavigateToDownloads = { navController.navigate(AppRoute.DownloadManager) },
              onOpenInBrowser = { targetUrl ->
                navController.navigate(AppRoute.Browser(initialUrl = targetUrl))
              },
              onOpenConnectedAccounts = { navController.navigate(AppRoute.ConnectedAccounts) },
              onOpenHistory = { navController.navigate(AppRoute.DownloadHistory) },
              onOpenMedia = { item ->
                val uri = item.outputUri
                if (!uri.isNullOrBlank()) {
                  if (item.mediaType == MediaType.AUDIO) {
                    navController.navigate(AppRoute.MusicPlayer(uriString = uri))
                  } else {
                    navController.navigate(AppRoute.VideoPlayer(uriString = uri))
                  }
                } else {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
            )
          }

          composable<AppRoute.ConnectedAccounts> {
            LaunchedEffect(Unit) {
              viewModel.refreshPlatformAccounts()
            }
            ConnectedAccountsScreen(
              platformAccounts = platformAccounts,
              onStartLogin = viewModel::startPlatformLogin,
              onSaveClientId = viewModel::setPlatformClientId,
              onDisconnect = viewModel::disconnectPlatform,
              onOpenInBrowser = { url ->
                navController.navigate(AppRoute.Browser(initialUrl = url))
              },
              onShowMessage = viewModel::showMessage,
            )
          }

          composable<AppRoute.Browser> { entry ->
            val route = entry.toRoute<AppRoute.Browser>()
            BrowserScreen(
              initialUrl = route.initialUrl,
              autoDetectMedia = settings.browserAutoDetectMedia,
              bookmarks = bookmarks,
              onAddBookmark = viewModel::addBookmark,
              onRemoveBookmark = viewModel::removeBookmark,
              onDownloadMediaUrl = { url, isAudio ->
                if (isAudio) {
                  navController.navigate(AppRoute.MusicDownloader(initialUrl = url))
                } else {
                  navController.navigate(AppRoute.VideoDownloader(initialUrl = url))
                }
              },
              onShowMessage = viewModel::showMessage,
            )
          }

          composable<AppRoute.VideoDownloader> { entry ->
            val route = entry.toRoute<AppRoute.VideoDownloader>()
            DownloaderScreen(
              audioFocusMode = false,
              initialUrl = route.initialUrl,
              probeState = probeState,
              duplicatePrompt = duplicatePrompt,
              onProbeUrl = viewModel::probeUrl,
              onStartDownload = { probe, format, filename ->
                viewModel.startDownload(probe, format, filename) {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onConfirmDuplicate = {
                viewModel.confirmDuplicateDownload {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onDismissDuplicate = viewModel::dismissDuplicatePrompt,
              onNavigateToDownloads = { navController.navigate(AppRoute.DownloadManager) },
              onOpenInBrowser = { targetUrl ->
                navController.navigate(AppRoute.Browser(initialUrl = targetUrl))
              },
            )
          }

          composable<AppRoute.MusicDownloader> { entry ->
            val route = entry.toRoute<AppRoute.MusicDownloader>()
            DownloaderScreen(
              audioFocusMode = true,
              initialUrl = route.initialUrl,
              probeState = probeState,
              duplicatePrompt = duplicatePrompt,
              onProbeUrl = viewModel::probeUrl,
              onStartDownload = { probe, format, filename ->
                viewModel.startDownload(probe, format, filename) {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onConfirmDuplicate = {
                viewModel.confirmDuplicateDownload {
                  navController.navigate(AppRoute.DownloadManager)
                }
              },
              onDismissDuplicate = viewModel::dismissDuplicatePrompt,
              onNavigateToDownloads = { navController.navigate(AppRoute.DownloadManager) },
              onOpenInBrowser = { targetUrl ->
                navController.navigate(AppRoute.Browser(initialUrl = targetUrl))
              },
            )
          }

          composable<AppRoute.DownloadManager> {
            DownloadManagerScreen(
              downloads = downloads,
              onPause = viewModel::pauseDownload,
              onResume = viewModel::resumeDownload,
              onCancel = viewModel::cancelDownload,
              onRetry = viewModel::retryDownload,
              onDelete = { id -> viewModel.deleteDownloadRecord(id, deleteOutputFile = false) },
              onOpen = { item ->
                val uri = item.outputUri
                if (!uri.isNullOrBlank()) {
                  if (item.mediaType == MediaType.AUDIO) {
                    navController.navigate(AppRoute.MusicPlayer(uriString = uri))
                  } else {
                    navController.navigate(AppRoute.VideoPlayer(uriString = uri))
                  }
                } else {
                  navController.navigate(AppRoute.FileManager)
                }
              },
              rewardState = adUiState.rewardState,
              canRequestAds = adUiState.canRequestAds,
              isPremiumAdFree = adUiState.isPremiumAdFree,
              onRequestReward = { rewardType ->
                if (activity != null) {
                  viewModel.showRewardedBoost(activity, rewardType)
                }
              },
            )
          }

          composable<AppRoute.DownloadHistory> {
            HistoryScreen(
              downloads = downloads,
              onOpen = { item ->
                val uri = item.outputUri
                if (!uri.isNullOrBlank()) {
                  if (item.mediaType == MediaType.AUDIO) {
                    navController.navigate(AppRoute.MusicPlayer(uriString = uri))
                  } else {
                    navController.navigate(AppRoute.VideoPlayer(uriString = uri))
                  }
                }
              },
              onRedownload = { item ->
                if (item.mediaType == MediaType.AUDIO) {
                  navController.navigate(AppRoute.MusicDownloader(initialUrl = item.sourceUrl))
                } else {
                  navController.navigate(AppRoute.VideoDownloader(initialUrl = item.sourceUrl))
                }
              },
              onDeleteRecord = { id -> viewModel.deleteDownloadRecord(id) },
              onClearHistory = viewModel::clearHistory,
            )
          }

          composable<AppRoute.FileManager> {
            FileManagerScreen(
              files = localFiles,
              settings = settings,
              sortField = fileSortField,
              sortAscending = fileSortAsc,
              onRefresh = viewModel::refreshLocalFiles,
              onSafFolderPicked = viewModel::setSafFolder,
              onPlayInternal = { file ->
                if (file.isAudio) {
                  navController.navigate(AppRoute.MusicPlayer(uriString = file.uriString))
                } else {
                  navController.navigate(AppRoute.VideoPlayer(uriString = file.uriString))
                }
              },
              onOpenExternal = { file ->
                runCatching {
                  context.startActivity(viewModel.openExternalIntent(file.uriString, file.mimeType))
                }.onFailure {
                  viewModel.showMessage("No compatible external app found")
                }
              },
              onShare = { file ->
                runCatching {
                  context.startActivity(viewModel.shareMediaIntent(file.uriString, file.mimeType, file.name))
                }
              },
              onDelete = viewModel::deleteLocalFile,
            )
          }

          composable<AppRoute.VideoPlayer> { entry ->
            val route = entry.toRoute<AppRoute.VideoPlayer>()
            val videos = localFiles.filter { it.isVideo }
            VideoPlayerScreen(
              videoFiles = videos,
              initialUri = route.uriString,
              isFullscreen = isVideoFullscreen,
              onToggleFullscreen = { isVideoFullscreen = it },
            )
          }

          composable<AppRoute.MusicPlayer> { entry ->
            val route = entry.toRoute<AppRoute.MusicPlayer>()
            val audios = localFiles.filter { it.isAudio }
            MusicPlayerScreen(
              audioFiles = audios,
              initialUri = route.uriString,
            )
          }

          composable<AppRoute.Settings> {
            SettingsScreen(
              settings = settings,
              isPrivacyOptionsRequired = isPrivacyOptionsRequired,
              onSetThemeMode = viewModel::setThemeMode,
              onSetLanguage = viewModel::setLanguage,
              onSetMaxSimultaneous = viewModel::setMaxSimultaneousDownloads,
              onSetWifiOnly = viewModel::setWifiOnlyDownloads,
              onSetUseSystemDm = viewModel::setUseSystemDownloadManager,
              onSetBrowserAutoDetect = viewModel::setBrowserAutoDetectMedia,
              onSetSafFolder = viewModel::setSafFolder,
              onSetCustomAdUnits = viewModel::setCustomAdUnits,
              onOpenPrivacyOptions = { act ->
                viewModel.adConsentManager.showPrivacyOptionsForm(act)
              },
              onOpenConnectedAccounts = { navController.navigate(AppRoute.ConnectedAccounts) },
              adUiState = adUiState,
              onRequestReward = { rewardType ->
                if (activity != null) {
                  viewModel.showRewardedBoost(activity, rewardType)
                }
              },
            )
          }
        }
        }
        if (useRail && !hideBannerOnPlayer) {
          BannerAdBar(
            adUnitId = settings.bannerAdUnitId,
            shouldShowBanner = adUiState.shouldShowBanner,
          )
        }
      }
    }
  }
}
