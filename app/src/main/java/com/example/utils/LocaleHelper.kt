package com.example.utils

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.AppLanguage
import java.util.Locale

object LocaleHelper {

  fun resolveLocale(language: AppLanguage): Locale {
    return when (language) {
      AppLanguage.ENGLISH -> Locale("en")
      AppLanguage.ARABIC -> Locale("ar")
      AppLanguage.SYSTEM -> Locale.getDefault()
    }
  }

  fun resolveLayoutDirection(language: AppLanguage): LayoutDirection {
    val locale = resolveLocale(language)
    return if (locale.language.equals("ar", ignoreCase = true) ||
      android.text.TextUtils.getLayoutDirectionFromLocale(locale) == android.view.View.LAYOUT_DIRECTION_RTL
    ) {
      LayoutDirection.Rtl
    } else {
      LayoutDirection.Ltr
    }
  }

  fun createLocalizedContext(base: Context, language: AppLanguage): Context {
    val locale = resolveLocale(language)
    Locale.setDefault(locale)
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    config.setLayoutDirection(locale)
    return base.createConfigurationContext(config)
  }
}
