package com.example

import android.content.Context
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppLanguage
import com.example.utils.LocaleHelper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read app_name in English and Arabic RTL`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("StreamVault", context.getString(R.string.app_name))

    val arContext = LocaleHelper.createLocalizedContext(context, AppLanguage.ARABIC)
    assertEquals("ستريم فولت", arContext.getString(R.string.app_name))
    assertEquals(LayoutDirection.Rtl, LocaleHelper.resolveLayoutDirection(AppLanguage.ARABIC))
    assertEquals(LayoutDirection.Ltr, LocaleHelper.resolveLayoutDirection(AppLanguage.ENGLISH))
  }
}
