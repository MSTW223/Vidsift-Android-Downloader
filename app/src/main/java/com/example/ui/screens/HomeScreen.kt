package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ads.NativeAdCard
import com.example.data.AppSettings
import com.example.data.DownloadCategory
import com.example.data.DownloadRecord
import com.example.data.MediaType
import com.example.data.SampleMediaCatalog
import com.example.network.UrlNormalizer
import com.example.utils.FormatUtils

@Composable
fun HomeScreen(
  downloads: List<DownloadRecord>,
  settings: AppSettings,
  canRequestAds: Boolean,
  onInspectVideoUrl: (String) -> Unit,
  onInspectMusicUrl: (String) -> Unit,
  onOpenSocialPlatforms: () -> Unit = {},
  onOpenConnectedAccounts: () -> Unit = {},
  onOpenBrowser: () -> Unit,
  onOpenDownloads: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenFiles: () -> Unit,
  onOpenVideoPlayer: () -> Unit,
  onOpenMusicPlayer: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  var quickUrl by rememberSaveable { mutableStateOf("") }
  val clipboard = LocalClipboardManager.current
  val activeDownloads = downloads.filter { it.category == DownloadCategory.DOWNLOADING }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    // Hero Banner with custom art
    item {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(RoundedCornerShape(22.dp)),
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_home_hero),
          contentDescription = stringResource(R.string.home_hero_title),
          modifier = Modifier.fillMaxSize(),
          contentScale = ContentScale.Crop,
        )
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .background(
                Brush.verticalGradient(
                  colors = listOf(Color(0x660E1015), Color(0xEA0E1015)),
                )
              ),
        )
        Column(
          modifier = Modifier.fillMaxSize().padding(18.dp),
          verticalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Surface(
              shape = RoundedCornerShape(50),
              color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
            ) {
              Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
              )
            }
            IconButton(
              onClick = onOpenSettings,
              modifier = Modifier.testTag("home_settings_btn"),
            ) {
              Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = stringResource(R.string.nav_settings),
                tint = Color.White,
              )
            }
          }
          Column {
            Text(
              text = stringResource(R.string.home_hero_title),
              style = MaterialTheme.typography.headlineSmall,
              color = Color.White,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.home_hero_subtitle),
              style = MaterialTheme.typography.bodyMedium,
              color = Color(0xFFCBD5E1),
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    // Quick URL Paste & Inspect Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OutlinedTextField(
            value = quickUrl,
            onValueChange = { quickUrl = it },
            placeholder = { Text(stringResource(R.string.home_paste_hint)) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
              IconButton(
                onClick = {
                  clipboard.getText()?.text?.let { quickUrl = it.trim() }
                },
                modifier = Modifier.testTag("home_paste_btn"),
              ) {
                Icon(Icons.Filled.ContentPaste, contentDescription = stringResource(R.string.home_paste_btn))
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("home_url_input"),
            shape = RoundedCornerShape(14.dp),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Button(
              onClick = {
                if (quickUrl.isNotBlank()) {
                  val target = UrlNormalizer.extractAndNormalize(quickUrl).normalizedUrl ?: quickUrl.trim()
                  onInspectVideoUrl(target)
                }
              },
              modifier = Modifier.weight(1f).testTag("home_inspect_video_btn"),
            ) {
              Icon(Icons.Filled.VideoFile, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.nav_video_dl))
            }
            FilledTonalButton(
              onClick = {
                if (quickUrl.isNotBlank()) {
                  val target = UrlNormalizer.extractAndNormalize(quickUrl).normalizedUrl ?: quickUrl.trim()
                  onInspectMusicUrl(target)
                }
              },
              modifier = Modifier.weight(1f).testTag("home_inspect_music_btn"),
            ) {
              Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.nav_music_dl))
            }
          }
        }
      }
    }

    // Social Platforms Hub Shortcut Card
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Surface(
          modifier = Modifier.weight(1.4f).height(72.dp).clickable(onClick = onOpenSocialPlatforms).testTag("home_social_platforms_btn"),
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          tonalElevation = 2.dp,
        ) {
          Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Public,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(26.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.nav_social_platforms),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = stringResource(R.string.social_all_platforms),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
        Surface(
          modifier = Modifier.weight(1f).height(72.dp).clickable(onClick = onOpenConnectedAccounts).testTag("home_connected_accounts_btn"),
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
          tonalElevation = 1.dp,
        ) {
          Column(
            modifier = Modifier.fillMaxSize().padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.AccountCircle,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.social_manage_accounts),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    // Studio Quick Tools Grid (access to all sections cleanly)
    item {
      Text(
        text = stringResource(R.string.home_quick_tools),
        style = MaterialTheme.typography.titleLarge,
      )
      Spacer(Modifier.height(10.dp))
      val tools =
        listOf(
          Triple(stringResource(R.string.nav_browser), Icons.Filled.Language, onOpenBrowser),
          Triple(stringResource(R.string.nav_downloads), Icons.Filled.Download, onOpenDownloads),
          Triple(stringResource(R.string.nav_files), Icons.Filled.Folder, onOpenFiles),
          Triple(stringResource(R.string.nav_history), Icons.Filled.History, onOpenHistory),
          Triple(stringResource(R.string.nav_video_player), Icons.Filled.PlayCircle, onOpenVideoPlayer),
          Triple(stringResource(R.string.nav_music_player), Icons.Filled.LibraryMusic, onOpenMusicPlayer),
        )
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tools.chunked(3).forEach { rowItems ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            rowItems.forEach { (label, icon, action) ->
              StudioToolTile(
                label = label,
                icon = icon,
                onClick = action,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }
    }

    // Active Downloads summary widget
    if (activeDownloads.isNotEmpty()) {
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "${stringResource(R.string.home_active_queue)} (${activeDownloads.size})",
            style = MaterialTheme.typography.titleMedium,
          )
          TextButton(onClick = onOpenDownloads) {
            Text(stringResource(R.string.home_view_all))
          }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          activeDownloads.take(2).forEach { item ->
            Card(
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
              modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDownloads),
            ) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  Text(
                    text = FormatUtils.formatSpeedMbPerSec(item.speedBytesPerSec),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                  )
                }
                if (item.totalBytes > 0 || item.totalSegments > 0) {
                  LinearProgressIndicator(
                    progress = { item.progressFraction },
                    modifier = Modifier.fillMaxWidth(),
                  )
                } else {
                  LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
              }
            }
          }
        }
      }
    }

    // Public Domain & Creative Commons Sample Media Carousel
    item {
      Column {
        Text(
          text = stringResource(R.string.home_sample_header),
          style = MaterialTheme.typography.titleLarge,
        )
        Text(
          text = stringResource(R.string.home_sample_sub),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          items(SampleMediaCatalog.items) { sample ->
            Card(
              modifier =
                Modifier
                  .width(248.dp)
                  .clickable {
                    if (sample.mediaType == MediaType.AUDIO) {
                      onInspectMusicUrl(sample.url)
                    } else {
                      onInspectVideoUrl(sample.url)
                    }
                  },
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
              shape = RoundedCornerShape(16.dp),
            ) {
              Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                  ) {
                    Text(
                      text = sample.sourceLicense,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                  )
                }
                Text(
                  text = sample.title,
                  style = MaterialTheme.typography.titleMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = sample.subtitle,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }

    // Native Ad Card (renders only when consent granted & ad loaded)
    item {
      NativeAdCard(
        adUnitId = settings.nativeAdUnitId,
        canRequestAds = canRequestAds,
      )
    }

    // Legal & Supported Sources Info Card
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Filled.Shield,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.secondary,
          )
          Text(
            text = stringResource(R.string.home_legal_banner),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun StudioToolTile(
  label: String,
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier.height(92.dp).clickable(onClick = onClick),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    tonalElevation = 1.dp,
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Box(
        modifier =
          Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = icon,
          contentDescription = label,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(20.dp),
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
