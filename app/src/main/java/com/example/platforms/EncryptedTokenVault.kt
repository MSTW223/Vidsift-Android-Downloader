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
  val accountLabel: String = "",
  val customClientId: String = "",
)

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
        put("accountLabel", creds.accountLabel)
        put("customClientId", creds.customClientId)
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
        accountLabel = json.optString("accountLabel"),
        customClientId = json.optString("customClientId"),
      )
    }.getOrNull()
  }

  @Synchronized
  fun clearTokenKeepClientId(platform: SocialPlatformId) {
    val existing = loadCredentials(platform) ?: return
    if (existing.customClientId.isBlank()) {
      prefs.edit().remove(keyFor(platform)).apply()
    } else {
      saveCredentials(
        StoredOAuthCredentials(
          platform = platform,
          customClientId = existing.customClientId,
        )
      )
    }
  }

  @Synchronized
  fun deleteAllForPlatform(platform: SocialPlatformId) {
    prefs.edit().remove(keyFor(platform)).apply()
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
      // Fallback for JVM test environments without AndroidKeyStore hardware provider:
      // Generate & store a random 256-bit wrapping key in app-private prefs.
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

  companion object {
    private const val PREFS_NAME = "streamvault_secure_tokens"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "streamvault_oauth_master_key"
    private const val FALLBACK_KEY_PREF = "_vault_wrap_seed"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
  }
}
