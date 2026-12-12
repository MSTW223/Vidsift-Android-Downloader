package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
  @Serializable data object Home : AppRoute
  @Serializable data class SocialPlatforms(val initialUrl: String? = null) : AppRoute
  @Serializable data object ConnectedAccounts : AppRoute
  @Serializable data class Browser(val initialUrl: String? = null) : AppRoute
  @Serializable data class VideoDownloader(val initialUrl: String? = null) : AppRoute
  @Serializable data class MusicDownloader(val initialUrl: String? = null) : AppRoute
  @Serializable data object DownloadManager : AppRoute
  @Serializable data object DownloadHistory : AppRoute
  @Serializable data object FileManager : AppRoute
  @Serializable data class VideoPlayer(val uriString: String? = null) : AppRoute
  @Serializable data class MusicPlayer(val uriString: String? = null) : AppRoute
  @Serializable data object Settings : AppRoute
}
