package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.platforms.OAuthLaunchResult
import com.example.platforms.PlatformAccountState
import com.example.platforms.PlatformAuthType
import com.example.platforms.PlatformDescriptor
import com.example.platforms.PlatformDetector
import com.example.platforms.SocialPlatformId

@Composable
fun ConnectedAccountsScreen(
  platformAccounts: Map<SocialPlatformId, PlatformAccountState>,
  onStartLogin: (SocialPlatformId) -> OAuthLaunchResult,
  onSaveClientId: (SocialPlatformId, String) -> Unit,
  onDisconnect: (SocialPlatformId) -> Unit,
  onOpenInBrowser: (String) -> Unit,
  onShowMessage: (String) -> Unit,
) {
  val context = LocalContext.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  var editingClientIdFor by remember { mutableStateOf<PlatformDescriptor?>(null) }
  var clientIdDraft by remember { mutableStateOf("") }

  editingClientIdFor?.let { desc ->
    AlertDialog(
      onDismissRequest = { editingClientIdFor = null },
      title = { Text("${desc.displayName} • ${stringResource(R.string.accounts_configure_client_id)}") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = if (isRtl) desc.policySummaryAr else desc.policySummaryEn,
            style = MaterialTheme.typography.bodySmall,
          )
          OutlinedTextField(
            value = clientIdDraft,
            onValueChange = { clientIdDraft = it },
            label = { Text(stringResource(R.string.accounts_client_id_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("accounts_client_id_input"),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onSaveClientId(desc.id, clientIdDraft)
            editingClientIdFor = null
          },
          modifier = Modifier.testTag("accounts_save_client_id_btn"),
        ) {
          Text(stringResource(R.string.accounts_save_client_id))
        }
      },
      dismissButton = {
        TextButton(onClick = { editingClientIdFor = null }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
  }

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
      val state = platformAccounts[desc.id] ?: PlatformAccountState(desc.id)
      AccountPlatformCard(
        descriptor = desc,
        accountState = state,
        isRtl = isRtl,
        onConnectClick = {
          when (val res = onStartLogin(desc.id)) {
            is OAuthLaunchResult.LaunchBrowser -> {
              runCatching { context.startActivity(res.intent) }
                .onFailure { onShowMessage("No browser available to open OAuth flow.") }
            }
            is OAuthLaunchResult.UseIntegratedBrowserSession -> {
              onOpenInBrowser(res.url)
            }
            is OAuthLaunchResult.ClientIdRequired -> {
              clientIdDraft = state.customClientId
              editingClientIdFor = desc
              onShowMessage(res.reason)
            }
            is OAuthLaunchResult.Unsupported -> onShowMessage(res.reason)
          }
        },
        onConfigureClientId = {
          clientIdDraft = state.customClientId
          editingClientIdFor = desc
        },
        onDisconnect = { onDisconnect(desc.id) },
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
  onConfigureClientId: () -> Unit,
  onDisconnect: () -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier.fillMaxWidth().testTag("account_card_${descriptor.id.name.lowercase()}"),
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
          PlatformBadge(descriptor = descriptor, size = 36)
          Column {
            Text(descriptor.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
              text =
                when (descriptor.authType) {
                  PlatformAuthType.OAUTH2_PKCE -> "OAuth 2.0 PKCE"
                  PlatformAuthType.OFFICIAL_BROWSER_SESSION -> stringResource(R.string.social_status_browser_session)
                  PlatformAuthType.NONE -> stringResource(R.string.accounts_no_auth_needed)
                },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Surface(
          shape = RoundedCornerShape(50),
          color =
            when {
              accountState.isExpired -> MaterialTheme.colorScheme.errorContainer
              accountState.isConnected -> MaterialTheme.colorScheme.secondaryContainer
              else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ) {
          Text(
            text =
              when {
                accountState.isExpired -> stringResource(R.string.accounts_expired)
                accountState.isConnected -> stringResource(R.string.accounts_connected)
                else -> stringResource(R.string.accounts_not_connected)
              },
            style = MaterialTheme.typography.labelSmall,
            color =
              when {
                accountState.isExpired -> MaterialTheme.colorScheme.onErrorContainer
                accountState.isConnected -> MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
              },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
      }

      Text(
        text = if (isRtl) descriptor.policySummaryAr else descriptor.policySummaryEn,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!accountState.isConnected || accountState.isExpired) {
          Button(
            onClick = onConnectClick,
            modifier = Modifier.weight(1f).testTag("account_connect_${descriptor.id.name.lowercase()}"),
          ) {
            Icon(
              imageVector =
                if (descriptor.authType == PlatformAuthType.OFFICIAL_BROWSER_SESSION) Icons.Filled.Language
                else Icons.AutoMirrored.Filled.Login,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text =
                stringResource(
                  if (descriptor.authType == PlatformAuthType.OFFICIAL_BROWSER_SESSION) {
                    R.string.accounts_open_browser_login
                  } else {
                    R.string.accounts_connect_oauth
                  },
                ),
              maxLines = 1,
            )
          }
        } else {
          OutlinedButton(
            onClick = onDisconnect,
            modifier = Modifier.weight(1f).testTag("account_disconnect_${descriptor.id.name.lowercase()}"),
          ) {
            Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.accounts_disconnect))
          }
        }

        if (descriptor.authType == PlatformAuthType.OAUTH2_PKCE) {
          OutlinedButton(
            onClick = onConfigureClientId,
            modifier = Modifier.testTag("account_clientid_${descriptor.id.name.lowercase()}"),
          ) {
            Icon(Icons.Filled.Key, contentDescription = stringResource(R.string.accounts_configure_client_id), modifier = Modifier.size(16.dp))
          }
        }
      }
    }
  }
}
