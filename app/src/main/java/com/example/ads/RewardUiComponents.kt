package com.example.ads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R

@Composable
fun rewardTitleRes(type: RewardType): Int =
  when (type) {
    RewardType.EXTRA_CONCURRENT_DOWNLOADS -> R.string.reward_concurrent_title
    RewardType.HIDE_BANNER -> R.string.reward_hide_banner_title
    RewardType.QUEUE_PRIORITY -> R.string.reward_priority_title
  }

@Composable
fun rewardDescRes(type: RewardType): Int =
  when (type) {
    RewardType.EXTRA_CONCURRENT_DOWNLOADS -> R.string.reward_concurrent_desc
    RewardType.HIDE_BANNER -> R.string.reward_hide_banner_desc
    RewardType.QUEUE_PRIORITY -> R.string.reward_priority_desc
  }

fun rewardIcon(type: RewardType): ImageVector =
  when (type) {
    RewardType.EXTRA_CONCURRENT_DOWNLOADS -> Icons.Filled.Speed
    RewardType.HIDE_BANNER -> Icons.Filled.VisibilityOff
    RewardType.QUEUE_PRIORITY -> Icons.Filled.Bolt
  }

@Composable
fun RewardBoostChipsRow(
  rewardState: RewardState,
  canRequestAds: Boolean,
  isPremiumAdFree: Boolean,
  onSelectReward: (RewardType) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (isPremiumAdFree) return
  if (!canRequestAds && rewardState.activeRewards.isEmpty()) return

  LazyRow(
    modifier = modifier.fillMaxWidth().testTag("reward_boost_chips_row"),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    items(RewardType.entries) { type ->
      val active = rewardState.activeRewards[type]
      val label =
        if (active != null) {
          "${stringResource(rewardTitleRes(type))} (${stringResource(R.string.reward_active_badge, active.remainingMinutesCeil)})"
        } else {
          stringResource(rewardTitleRes(type))
        }
      AssistChip(
        onClick = { onSelectReward(type) },
        enabled = active != null || canRequestAds,
        label = { Text(label, maxLines = 1) },
        leadingIcon = {
          Icon(
            imageVector = if (active != null) Icons.Filled.CheckCircle else rewardIcon(type),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        },
        colors =
          if (active != null) {
            AssistChipDefaults.assistChipColors(
              containerColor = MaterialTheme.colorScheme.secondaryContainer,
              labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          } else {
            AssistChipDefaults.assistChipColors()
          },
        modifier = Modifier.testTag("reward_chip_${type.storageKey}"),
      )
    }
  }
}

@Composable
fun OptionalRewardBoostsCard(
  rewardState: RewardState,
  rewardedAdState: RewardedAdLoadState,
  canRequestAds: Boolean,
  isPremiumAdFree: Boolean,
  onRequestUnlock: (RewardType) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (isPremiumAdFree) return

  Card(
    modifier = modifier.fillMaxWidth().testTag("optional_rewards_card"),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        text = stringResource(R.string.rewards_section_title),
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        text = stringResource(R.string.rewards_section_subtitle),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      RewardType.entries.forEach { type ->
        val active = rewardState.activeRewards[type]
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = rewardIcon(type),
              contentDescription = null,
              tint =
                if (active != null) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = stringResource(rewardTitleRes(type)),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = stringResource(rewardDescRes(type)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (active != null) {
                Text(
                  text = stringResource(R.string.reward_active_badge, active.remainingMinutesCeil),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.secondary,
                  fontWeight = FontWeight.Medium,
                  modifier = Modifier.testTag("reward_active_label_${type.storageKey}"),
                )
              }
            }
            if (active == null) {
              val isLoading = rewardedAdState is RewardedAdLoadState.Loading
              FilledTonalButton(
                onClick = { onRequestUnlock(type) },
                enabled = canRequestAds && !isLoading,
                modifier = Modifier.testTag("reward_unlock_btn_${type.storageKey}"),
              ) {
                Icon(Icons.Filled.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                  text =
                    if (isLoading) stringResource(R.string.reward_ad_loading_btn)
                    else stringResource(R.string.reward_unlock_btn),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun RewardConfirmationDialog(
  rewardType: RewardType,
  onConfirmWatch: () -> Unit,
  onDismiss: () -> Unit,
) {
  val durationMinutes = (rewardType.durationMs / 60_000L).toInt()
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.reward_dialog_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = stringResource(rewardTitleRes(rewardType)),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = stringResource(rewardDescRes(rewardType)),
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          text = stringResource(R.string.reward_dialog_duration, durationMinutes),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = stringResource(R.string.reward_dialog_optional_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirmWatch,
        modifier = Modifier.testTag("reward_confirm_watch_btn"),
      ) {
        Text(stringResource(R.string.reward_dialog_watch_btn))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("reward_dismiss_btn"),
      ) {
        Text(stringResource(R.string.reward_dialog_not_now))
      }
    },
  )
}
