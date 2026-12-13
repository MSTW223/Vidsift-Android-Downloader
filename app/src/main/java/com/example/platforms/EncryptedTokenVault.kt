package com.example.platforms

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class StoredOAuthCredentials(
  val platform: SocialPlatformId,
  val accessToken: String = "",
  val refreshToken: String = "",
  val tokenType: String = "Bearer",
  val expiresAtMs: Long = 0L,
  val lastAuthenticatedAtMs: Long = 0L,
  val accountId: String = "",
  val displayName: String = "",
  val accountHandle: String = "",
  val avatarUrl: String = "",
  val scope: String = "",
  val reconnectRequired: Boolean = false,
  val lastErrorMessage: String = "",
)

data class PendingOAuthTransaction(
  val platform: SocialPlatformId,
  val state: String,
  val codeVerifier: String,
  val redirectUri: String,
  val createdAtMs: Long = System.currentTimeMillis(),
) {
  fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
    nowMs - createdAtMs > TRANSACTION_TTL_MS

  companion object {
    const val TRANSACTION_TTL_MS = 10 * 60 * 1000L
  }
}

class EncryptedTokenVault(private val appContext: Context) {

  private val prefs: SharedPreferences by lazy {
    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  }

  private val aesKey: SecretKey by lazy { getOrCreateSecretKey() }

  @Synchronized
  fun saveCredentials(creds: StoredOAuthCredentials) {
    val json =
      JSONObject().apply {
        put("accessToken", creds.accessToken)
        put("refreshToken", creds.refreshToken)
        put("tokenType", creds.tokenType)
        put("expiresAtMs", creds.expiresAtMs)
        put("lastAuthenticatedAtMs", creds.lastAuthenticatedAtMs)
        put("accountId", creds.accountId)
        put("displayName", creds.displayName)
        put("accountHandle", creds.accountHandle)
        put("avatarUrl", creds.avatarUrl)
        put("scope", creds.scope)
        put("reconnectRequired", creds.reconnectRequired)
        put("lastErrorMessage", creds.lastErrorMessage)
      }
    val encrypted = encryptString(json.toString())
    prefs.edit().putString(keyFor(creds.platform), encrypted).apply()
  }

  @Synchronized
  fun loadCredentials(platform: SocialPlatformId): StoredOAuthCredentials? {
    val raw = prefs.getString(keyFor(platform), null) ?: return null
    val decrypted = decryptString(raw) ?: return null
    return runCatching {
      val json = JSONObject(decrypted)
      StoredOAuthCredentials(
        platform = platform,
        accessToken = json.optString("accessToken"),
        refreshToken = json.optString("refreshToken"),
        tokenType = json.optString("tokenType", "Bearer"),
        expiresAtMs = json.optLong("expiresAtMs", 0L),
        lastAuthenticatedAtMs = json.optLong("lastAuthenticatedAtMs", 0L),
        accountId = json.optString("accountId"),
        displayName = json.optString("displayName").ifBlank { json.optString("accountLabel") },
        accountHandle = json.optString("accountHandle"),
        avatarUrl = json.optString("avatarUrl"),
        scope = json.optString("scope"),
        reconnectRequired = json.optBoolean("reconnectRequired", false),
        lastErrorMessage = json.optString("lastErrorMessage"),
      )
    }.getOrNull()
  }

  @Synchronized
  fun deleteAllForPlatform(platform: SocialPlatformId) {
    prefs.edit().remove(keyFor(platform)).apply()
  }

  @Synchronized
  fun savePendingTransaction(tx: PendingOAuthTransaction) {
    val json =
      JSONObject().apply {
        put("platform", tx.platform.name)
        put("state", tx.state)
        put("codeVerifier", tx.codeVerifier)
        put("redirectUri", tx.redirectUri)
        put("createdAtMs", tx.createdAtMs)
      }
    val encrypted = encryptString(json.toString())
    prefs.edit().putString(pendingKeyFor(tx.state), encrypted).apply()
  }

  @Synchronized
  fun consumePendingTransaction(state: String): PendingOAuthTransaction? {
    if (state.isBlank()) return null
    val key = pendingKeyFor(state)
    val raw = prefs.getString(key, null) ?: return null
    // Single-use enforcement: remove immediately regardless of parse outcome
    prefs.edit().remove(key).apply()
    val decrypted = decryptString(raw) ?: return null
    return runCatching {
      val json = JSONObject(decrypted)
      val platform = SocialPlatformId.valueOf(json.getString("platform"))
      PendingOAuthTransaction(
        platform = platform,
        state = json.getString("state"),
        codeVerifier = json.getString("codeVerifier"),
        redirectUri = json.getString("redirectUri"),
        createdAtMs = json.optLong("createdAtMs", 0L),
      )
    }.getOrNull()
  }

  @Synchronized
  fun listPendingTransactions(): List<PendingOAuthTransaction> {
    return prefs.all.entries.mapNotNull { (k, v) ->
      if (!k.startsWith(PENDING_PREFIX) || v !is String) return@mapNotNull null
      val decrypted = decryptString(v) ?: return@mapNotNull null
      runCatching {
        val json = JSONObject(decrypted)
        PendingOAuthTransaction(
          platform = SocialPlatformId.valueOf(json.getString("platform")),
          state = json.getString("state"),
          codeVerifier = json.getString("codeVerifier"),
          redirectUri = json.getString("redirectUri"),
          createdAtMs = json.optLong("createdAtMs", 0L),
        )
      }.getOrNull()
    }
  }

  @Synchronized
  fun clearPendingTransactionsForPlatform(platform: SocialPlatformId) {
    val toRemove =
      listPendingTransactions()
        .filter { it.platform == platform }
        .map { pendingKeyFor(it.state) }
    if (toRemove.isNotEmpty()) {
      val editor = prefs.edit()
      toRemove.forEach { editor.remove(it) }
      editor.apply()
    }
  }

  private fun encryptString(plainText: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, aesKey)
    val iv = cipher.iv
    val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
    return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
  }

  private fun decryptString(payload: String): String? {
    return runCatching {
      val parts = payload.split(':')
      if (parts.size != 2) return null
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    }.getOrNull()
  }

  private fun getOrCreateSecretKey(): SecretKey {
    return runCatching {
      val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
      if (existing != null) return@runCatching existing

      val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
      val spec =
        KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build()
      keyGenerator.init(spec)
      keyGenerator.generateKey()
    }.getOrElse {
      val existingSalt = prefs.getString(FALLBACK_KEY_PREF, null)
      val keyBytes =
        if (existingSalt != null) {
          Base64.decode(existingSalt, Base64.NO_WRAP)
        } else {
          val generated = ByteArray(32).also { SecureRandom().nextBytes(it) }
          prefs.edit().putString(FALLBACK_KEY_PREF, Base64.encodeToString(generated, Base64.NO_WRAP)).apply()
          generated
        }
      val digest = MessageDigest.getInstance("SHA-256").digest(keyBytes)
      SecretKeySpec(digest, "AES")
    }
  }

  private fun keyFor(platform: SocialPlatformId): String = "creds_${platform.name.lowercase()}"
  private fun pendingKeyFor(state: String): String = "$PENDING_PREFIX$state"

  companion object {
    private const val PREFS_NAME = "streamvault_secure_tokens"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "streamvault_oauth_master_key"
    private const val FALLBACK_KEY_PREF = "_vault_wrap_seed"
    private const val PENDING_PREFIX = "pending_oauth_"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
  }
}
