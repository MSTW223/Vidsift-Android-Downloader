package com.example.platforms.auth

import android.util.Base64
import com.example.platforms.AuthSupportLevel
import com.example.platforms.RevocationOutcome
import com.example.platforms.SocialPlatformId
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.nio.charset.StandardCharsets

sealed class OAuthTokenExchangeOutcome {
  data class Success(
    val accessToken: String,
    val refreshToken: String = "",
    val tokenType: String = "Bearer",
    val expiresInSeconds: Long = 3600L,
    val scope: String = "",
  ) : OAuthTokenExchangeOutcome()

  data class Failure(
    val reason: String,
    val requiresReconnect: Boolean = false,
  ) : OAuthTokenExchangeOutcome()
}

sealed class OAuthProfileOutcome {
  data class Verified(
    val accountId: String,
    val displayName: String,
    val accountHandle: String? = null,
    val avatarUrl: String? = null,
  ) : OAuthProfileOutcome()

  data class Failure(
    val reason: String,
    val isUnauthorized: Boolean = false,
  ) : OAuthProfileOutcome()
}

data class PlatformRevocationOutcome(
  val outcome: RevocationOutcome,
  val detailMessage: String,
)

interface PlatformAuthProvider {
  val platformId: SocialPlatformId
  val providerName: String
  val supportLevel: AuthSupportLevel
  val supportsExternalRevocation: Boolean
  val requirementsSummaryEn: String
  val requirementsSummaryAr: String

  fun isConfigured(config: OAuthAppConfig): Boolean
  fun unconfiguredReason(config: OAuthAppConfig): String

  fun buildAuthorizeUrl(
    config: OAuthAppConfig,
    state: String,
    codeChallenge: String,
    redirectUri: String,
  ): String

  suspend fun exchangeCode(
    client: OkHttpClient,
    config: OAuthAppConfig,
    code: String,
    codeVerifier: String,
    redirectUri: String,
  ): OAuthTokenExchangeOutcome

  suspend fun fetchUserProfile(
    client: OkHttpClient,
    accessToken: String,
  ): OAuthProfileOutcome

  suspend fun refreshAccessToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    refreshToken: String,
  ): OAuthTokenExchangeOutcome

  suspend fun revokeToken(
    client: OkHttpClient,
    config: OAuthAppConfig,
    accessToken: String,
    refreshToken: String,
  ): PlatformRevocationOutcome
}

internal object OAuthHttpSupport {

  fun executeTokenPost(
    client: OkHttpClient,
    providerName: String,
    tokenUrl: String,
    formParams: Map<String, String>,
    basicAuthClientId: String? = null,
  ): OAuthTokenExchangeOutcome {
    val form = FormBody.Builder()
    formParams.forEach { (k, v) -> form.add(k, v) }
    val reqBuilder =
      Request.Builder()
        .url(tokenUrl)
        .header("Accept", "application/json")
        .post(form.build())
    if (basicAuthClientId != null) {
      val creds = Base64.encodeToString("$basicAuthClientId:".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
      reqBuilder.header("Authorization", "Basic $creds")
    }
    return try {
      client.newCall(reqBuilder.build()).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        val json = runCatching { JSONObject(raw) }.getOrNull()
        if (!resp.isSuccessful) {
          val apiErr =
            json?.optString("error_description")?.takeIf { it.isNotBlank() }
              ?: json?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
              ?: json?.optString("error")?.takeIf { it.isNotBlank() }
              ?: "HTTP ${resp.code}"
          val invalidGrant =
            raw.contains("invalid_grant", ignoreCase = true) ||
              resp.code == 400 ||
              resp.code == 401
          return OAuthTokenExchangeOutcome.Failure(
            reason = "$providerName token request failed ($apiErr).",
            requiresReconnect = invalidGrant,
          )
        }
        val payload = json?.optJSONObject("data") ?: json
        val access = payload?.optString("access_token").orEmpty()
        if (access.isBlank()) {
          return OAuthTokenExchangeOutcome.Failure("$providerName did not return an access token.")
        }
        val refresh = payload?.optString("refresh_token").orEmpty()
        val tokenType = payload?.optString("token_type", "Bearer")?.ifBlank { "Bearer" } ?: "Bearer"
        val expiresIn = payload?.optLong("expires_in", 3600L) ?: 3600L
        val scope = payload?.optString("scope").orEmpty()
        OAuthTokenExchangeOutcome.Success(
          accessToken = access,
          refreshToken = refresh,
          tokenType = tokenType,
          expiresInSeconds = expiresIn.coerceAtLeast(30L),
          scope = scope,
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      OAuthTokenExchangeOutcome.Failure("Network error reaching $providerName token endpoint: ${e.message ?: e.javaClass.simpleName}")
    } catch (e: Exception) {
      OAuthTokenExchangeOutcome.Failure("Unexpected $providerName token error: ${e.message ?: e.javaClass.simpleName}")
    }
  }

  fun executeAuthorizedJsonGet(
    client: OkHttpClient,
    url: String,
    accessToken: String,
  ): Pair<Int, JSONObject?> {
    val req =
      Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $accessToken")
        .header("Accept", "application/json")
        .get()
        .build()
    client.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      val json = runCatching { JSONObject(body) }.getOrNull()
      return resp.code to json
    }
  }

  fun executeFormRevoke(
    client: OkHttpClient,
    providerName: String,
    revokeUrl: String,
    formParams: Map<String, String>,
    basicAuthClientId: String? = null,
    bearerToken: String? = null,
  ): PlatformRevocationOutcome {
    return try {
      val form = FormBody.Builder()
      formParams.forEach { (k, v) -> form.add(k, v) }
      val reqBuilder =
        Request.Builder()
          .url(revokeUrl)
          .header("Accept", "application/json")
          .post(form.build())
      if (basicAuthClientId != null) {
        val creds = Base64.encodeToString("$basicAuthClientId:".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        reqBuilder.header("Authorization", "Basic $creds")
      } else if (!bearerToken.isNullOrBlank()) {
        reqBuilder.header("Authorization", "Bearer $bearerToken")
      }
      client.newCall(reqBuilder.build()).execute().use { resp ->
        if (resp.isSuccessful) {
          PlatformRevocationOutcome(
            outcome = RevocationOutcome.LOCAL_AND_PLATFORM_REVOKED,
            detailMessage = "Local session cleared and $providerName access token revoked on platform.",
          )
        } else {
          PlatformRevocationOutcome(
            outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
            detailMessage = "Local session cleared, but $providerName revocation returned HTTP ${resp.code}.",
          )
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      PlatformRevocationOutcome(
        outcome = RevocationOutcome.LOCAL_CLEARED_PLATFORM_REVOCATION_FAILED,
        detailMessage = "Local session cleared, but $providerName revocation failed: ${e.message ?: e.javaClass.simpleName}",
      )
    }
  }
}
