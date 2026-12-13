package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppLanguage
import com.example.network.UrlNormalizer
import com.example.ui.MainViewModel
import com.example.ui.StreamVaultApp
import com.example.ui.theme.StreamVaultTheme
import com.example.utils.LocaleHelper

class MainActivity : ComponentActivity() {

  private val viewModel: MainViewModel by viewModels()
  private val incomingSharedUrl = mutableStateOf<String?>(null)

  @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleIncomingIntent(intent)

    (application as StreamVaultApplication).container.adConsentManager.gatherConsentAndInitialize(this)

    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val windowSizeClass = calculateWindowSizeClass(this)
      val baseContext = LocalContext.current
      val localizedContext =
        remember(settings.language, baseContext) {
          LocaleHelper.createLocalizedContext(baseContext, settings.language)
        }
      val layoutDirection =
        remember(settings.language) {
          LocaleHelper.resolveLayoutDirection(settings.language)
        }
      val isArabic =
        settings.language == AppLanguage.ARABIC ||
          (settings.language == AppLanguage.SYSTEM && LocaleHelper.resolveLocale(AppLanguage.SYSTEM).language == "ar")

      CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalLayoutDirection provides layoutDirection,
        LocalActivityResultRegistryOwner provides this@MainActivity,
        LocalOnBackPressedDispatcherOwner provides this@MainActivity,
      ) {
        StreamVaultTheme(
          themeMode = settings.themeMode,
          isArabic = isArabic,
        ) {
          StreamVaultApp(
            viewModel = viewModel,
            widthSizeClass = windowSizeClass.widthSizeClass,
            sharedIncomingUrl = incomingSharedUrl.value,
            onConsumeSharedUrl = { incomingSharedUrl.value = null },
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    viewModel.onAuthBrowserReturned()
  }

  private fun handleIncomingIntent(intent: Intent?) {
    if (intent == null) return
    val data: Uri? = intent.data
    if (intent.action == Intent.ACTION_VIEW &&
      data != null &&
      data.scheme == "streamvault" &&
      data.host == "oauth"
    ) {
      viewModel.handleOAuthCallback(data)
      return
    }
    if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
      val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
      val cleanUrl = UrlNormalizer.extractAndNormalize(sharedText).normalizedUrl ?: sharedText
      incomingSharedUrl.value = cleanUrl
    }
  }
}
