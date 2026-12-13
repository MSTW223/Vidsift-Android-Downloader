package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.platforms.AuthSupportLevel
import com.example.platforms.ConnectionStatus
import com.example.platforms.OAuthLaunchResult
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.RevocationOutcome
import com.example.platforms.SocialPlatformId
import java.text.DateFormat
import java.util.Date

@Composable
fun ConnectedAccountsScreen(
  platformAccounts: Map<SocialPlatformId, PlatformAccountState>,
  onStartLogin: (SocialPlatformId) -> OAuthLaunchResult,
  onDisconnect: (SocialPlatformId) -> Unit,
  onShowMessage: (String) -> Unit,
) {
  val context = LocalContext.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  LazyColumn(
    modifier = Modifier.fillMaxSize().testTag("accounts_lazy_list"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.accounts_title), style = MaterialTheme.typography.headlineSmall)
        Text(
          text = stringResource(R.string.accounts_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              Icons.Filled.Lock,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
              text = stringResource(R.string.accounts_security_badge),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          }
        }
      }
    }

    items(PlatformDetector.descriptors, key = { it.id.name }) { desc ->
      val state = platformAccounts[desc.id] ?: PlatformAccountState(platform = desc.id)
      AccountPlatformCard(
        descriptor = desc,
        accountState = state,
        isRtl = isRtl,
        onConnectClick = {
          if (state.isInProgress) return@AccountPlatformCard
          when (val res = onStartLogin(desc.id)) {
            is OAuthLaunchResult.LaunchCustomTab -> {
              runCatching { context.startActivity(res.intent) }
                .onFailure { onShowMessage("No browser available to open official OAuth page.") }
            }
            is OAuthLaunchResult.AlreadyInProgress -> Unit
            is OAuthLaunchResult.Unsupported -> onShowMessage(res.reason)
          }
        },
        onDisconnect = {
          if (!state.isInProgress) {
            onDisconnect(desc.id)
          }
        },
      )
    }
  }
}

@Composable
private fun AccountPlatformCard(
  descriptor: PlatformDescriptor,
  accountState: PlatformAccountState,
  isRtl: Boolean,
  onConnectClick: () -> Unit,
  onDisconnect: () -> Unit,
) {
  val key = descriptor.id.name.lowercase()
  val status = accountState.connectionStatus

  val badgeContainerColor =
    when (status) {
      ConnectionStatus.CONNECTED -> MaterialTheme.colorScheme.secondaryContainer
      ConnectionStatus.CONNECTING,
      ConnectionStatus.DISCONNECTING -> MaterialTheme.colorScheme.primaryContainer
      ConnectionStatus.RECONNECT_REQUIRED,
      ConnectionStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
      ConnectionStatus.UNSUPPORTED,
      ConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

  val badgeContentColor =
    when (status) {
      ConnectionStatus.CONNECTED -> MaterialTheme.colorScheme.onSecondaryContainer
      ConnectionStatus.CONNECTING,
      ConnectionStatus.DISCONNECTING -> MaterialTheme.colorScheme.onPrimaryContainer
      ConnectionStatus.RECONNECT_REQUIRED,
      ConnectionStatus.ERROR -> MaterialTheme.colorScheme.onErrorContainer
      ConnectionStatus.UNSUPPORTED,
      ConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

  val statusLabel =
    when (status) {
      ConnectionStatus.CONNECTED -> stringResource(R.string.accounts_connected)
      ConnectionStatus.CONNECTING -> stringResource(R.string.accounts_connecting)
      ConnectionStatus.DISCONNECTING -> stringResource(R.string.accounts_disconnecting)
      ConnectionStatus.RECONNECT_REQUIRED -> stringResource(R.string.accounts_reconnect_required)
      ConnectionStatus.ERROR -> stringResource(R.string.accounts_error_state)
      ConnectionStatus.UNSUPPORTED -> stringResource(R.string.accounts_unsupported_state)
      ConnectionStatus.DISCONNECTED -> stringResource(R.string.accounts_not_connected)
    }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier.fillMaxWidth().testTag("account_card_$key"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.weight(1f),
        ) {
          if (status == ConnectionStatus.CONNECTED && !accountState.avatarUrl.isNullOrBlank()) {
            AsyncImage(
              model = accountState.avatarUrl,
              contentDescription = accountState.displayName ?: descriptor.displayName,
              contentScale = ContentScale.Crop,
              modifier = Modifier.size(38.dp).clip(CircleShape).testTag("account_avatar_$key"),
            )
          } else {
            PlatformBadge(descriptor = descriptor, size = 38)
          }
          Column {
            Text(descriptor.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
              text =
                when (accountState.authSupportLevel) {
                  AuthSupportLevel.NATIVE_OAUTH2_PKCE -> "OAuth 2.0 PKCE"
                  AuthSupportLevel.CONFIDENTIAL_BACKEND_REQUIRED -> stringResource(R.string.accounts_backend_proxy_type)
                  AuthSupportLevel.NO_PUBLIC_OAUTH -> stringResource(R.string.accounts_no_auth_needed)
                },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Surface(
          shape = RoundedCornerShape(50),
          color = badgeContainerColor,
          modifier = Modifier.testTag("account_status_$key"),
        ) {
          Text(
            text = statusLabel,
            style = MaterialTheme.typography.labelSmall,
            color = badgeContentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
          )
        }
      }

      // Verified Connected Account Metadata
      if (status == ConnectionStatus.CONNECTED || status == ConnectionStatus.RECONNECT_REQUIRED) {
        val displayTitle = accountState.accountLabel
        if (!displayTitle.isNullOrBlank() || !accountState.accountId.isNullOrBlank()) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().testTag("account_profile_$key"),
          ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              if (!displayTitle.isNullOrBlank()) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                  )
                  Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              if (!accountState.accountId.isNullOrBlank()) {
                Text(
                  text = stringResource(R.string.accounts_account_id, accountState.accountId),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (accountState.lastAuthenticatedAtMs > 0L) {
                Text(
                  text = stringResource(R.string.accounts_last_auth, formatTimestamp(accountState.lastAuthenticatedAtMs)),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (accountState.tokenExpiresAtMs > 0L) {
                Text(
                  text = stringResource(R.string.accounts_expires_at, formatTimestamp(accountState.tokenExpiresAtMs)),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }

      Text(
        text = if (isRtl) descriptor.policySummaryAr else descriptor.policySummaryEn,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      // Error / Unsupported / Post-Revocation detail banner
      val bannerText =
        when {
          !accountState.lastAuthError.isNullOrBlank() &&
            (status == ConnectionStatus.ERROR || status == ConnectionStatus.RECONNECT_REQUIRED) ->
            accountState.lastAuthError
          status == ConnectionStatus.UNSUPPORTED && !accountState.statusMessage.isNullOrBlank() ->
            accountState.statusMessage
          accountState.revocationOutcome != RevocationOutcome.NONE ->
            accountState.statusMessage
              ?: when (accountState.revocationOutcome) {
                RevocationOutcome.LOCAL_AND_PLATFORM_REVOKED -> stringResource(R.string.accounts_revoked_remote)
                RevocationOutcome.LOCAL_CLEARED_PLATFORM_UNSUPPORTED -> stringResource(R.string.accounts_revoked_local_only)
                RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED -> stringResource(R.string.accounts_revoked_remote_failed)
                RevocationOutcome.NONE -> null
              }
          else -> null
        }

      if (!bannerText.isNullOrBlank()) {
        val isErrorTone =
          status == ConnectionStatus.ERROR ||
            status == ConnectionStatus.RECONNECT_REQUIRED ||
            accountState.revocationOutcome == RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED
        Surface(
          shape = RoundedCornerShape(10.dp),
          color =
            if (isErrorTone) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.fillMaxWidth().testTag("account_detail_$key"),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = if (isErrorTone) Icons.Filled.ErrorOutline else Icons.Filled.Info,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint =
                if (isErrorTone) MaterialTheme.colorScheme.onErrorContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = bannerText,
              style = MaterialTheme.typography.bodySmall,
              color =
                if (isErrorTone) MaterialTheme.colorScheme.onErrorContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      // Action Buttons (min 48dp touch height, double-click locked during in-progress)
      when (status) {
        ConnectionStatus.DISCONNECTED,
        ConnectionStatus.ERROR -> {
          Button(
            onClick = onConnectClick,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account_connect_$key"),
          ) {
            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              text =
                stringResource(
                  if (status == ConnectionStatus.ERROR) R.string.accounts_retry_btn else R.string.accounts_connect_oauth,
                ),
              maxLines = 1,
            )
          }
        }
        ConnectionStatus.CONNECTING -> {
          Button(
            onClick = {},
            enabled = false,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account_connect_$key"),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.accounts_connecting), maxLines = 1)
          }
        }
        ConnectionStatus.CONNECTED -> {
          OutlinedButton(
            onClick = onDisconnect,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account_disconnect_$key"),
          ) {
            Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.accounts_disconnect), maxLines = 1)
          }
        }
        ConnectionStatus.RECONNECT_REQUIRED -> {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = onConnectClick,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("account_connect_$key"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.accounts_reconnect_btn), maxLines = 1)
            }
            OutlinedButton(
              onClick = onDisconnect,
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("account_disconnect_$key"),
            ) {
              Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.accounts_disconnect), maxLines = 1)
            }
          }
        }
        ConnectionStatus.DISCONNECTING -> {
          OutlinedButton(
            onClick = {},
            enabled = false,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account_disconnect_$key"),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.accounts_disconnecting), maxLines = 1)
          }
        }
        ConnectionStatus.UNSUPPORTED -> {
          // Honest disabled state — never offer fake login or ID entry
          OutlinedButton(
            onClick = {},
            enabled = false,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("account_unsupported_$key"),
          ) {
            Text(stringResource(R.string.accounts_unsupported_state), maxLines = 1)
          }
        }
      }
    }
  }
}

private fun formatTimestamp(epochMs: Long): String {
  return runCatching {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochMs))
  }.getOrDefault(epochMs.toString())
}
