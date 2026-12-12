package com.example.ads

import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.utils.AppLogger
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView

@Composable
fun BannerAdBar(
  adUnitId: String,
  canRequestAds: Boolean,
  modifier: Modifier = Modifier,
) {
  if (!canRequestAds || adUnitId.isBlank()) return
  var adLoaded by remember(adUnitId) { mutableStateOf(false) }

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    AndroidView(
      modifier = Modifier.fillMaxWidth(),
      factory = { context ->
        AdView(context).apply {
          setAdSize(AdSize.BANNER)
          this.adUnitId = adUnitId
          adListener =
            object : AdListener() {
              override fun onAdLoaded() {
                adLoaded = true
              }

              override fun onAdFailedToLoad(error: LoadAdError) {
                adLoaded = false
                AppLogger.w("AdMob", "Banner load failed: ${error.message}")
              }
            }
          loadAd(AdRequest.Builder().build())
        }
      },
      onRelease = { adView ->
        adView.destroy()
      },
    )
  }
}

@Composable
fun NativeAdCard(
  adUnitId: String,
  canRequestAds: Boolean,
  modifier: Modifier = Modifier,
) {
  if (!canRequestAds || adUnitId.isBlank()) return
  val context = LocalContext.current
  var loadedAd by remember(adUnitId) { mutableStateOf<NativeAd?>(null) }

  DisposableEffect(adUnitId, canRequestAds) {
    val adLoader =
      AdLoader.Builder(context, adUnitId)
        .forNativeAd { nativeAd ->
          loadedAd?.destroy()
          loadedAd = nativeAd
        }
        .withAdListener(
          object : AdListener() {
            override fun onAdFailedToLoad(error: LoadAdError) {
              AppLogger.w("AdMob", "Native ad load failed: ${error.message}")
            }
          }
        )
        .withNativeAdOptions(NativeAdOptions.Builder().build())
        .build()

    adLoader.loadAd(AdRequest.Builder().build())

    onDispose {
      loadedAd?.destroy()
      loadedAd = null
    }
  }

  val currentAd = loadedAd ?: return
  val cardBg = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
  val titleColor = MaterialTheme.colorScheme.onSurface.toArgb()
  val bodyColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
  val ctaBg = MaterialTheme.colorScheme.primary.toArgb()
  val ctaText = MaterialTheme.colorScheme.onPrimary.toArgb()

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    tonalElevation = 2.dp,
  ) {
    AndroidView(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      factory = { ctx ->
        val nativeAdView = NativeAdView(ctx)
        val container =
          LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams =
              FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
              )
            setBackgroundColor(cardBg)
          }

        val badge =
          TextView(ctx).apply {
            text = "Ad"
            textSize = 10f
            setTextColor(bodyColor)
          }

        val headline =
          TextView(ctx).apply {
            textSize = 15f
            setTextColor(titleColor)
          }

        val body =
          TextView(ctx).apply {
            textSize = 12f
            setTextColor(bodyColor)
          }

        val cta =
          Button(ctx).apply {
            setBackgroundColor(ctaBg)
            setTextColor(ctaText)
            gravity = Gravity.CENTER
          }

        container.addView(badge)
        container.addView(headline)
        container.addView(body)
        container.addView(cta)

        nativeAdView.addView(container)
        nativeAdView.headlineView = headline
        nativeAdView.bodyView = body
        nativeAdView.callToActionView = cta
        nativeAdView
      },
      update = { nativeAdView ->
        (nativeAdView.headlineView as? TextView)?.text = currentAd.headline.orEmpty()
        (nativeAdView.bodyView as? TextView)?.text = currentAd.body.orEmpty()
        val ctaBtn = nativeAdView.callToActionView as? Button
        if (currentAd.callToAction != null) {
          ctaBtn?.text = currentAd.callToAction
          ctaBtn?.visibility = android.view.View.VISIBLE
        } else {
          ctaBtn?.visibility = android.view.View.GONE
        }
        nativeAdView.setNativeAd(currentAd)
      },
    )
  }
}
