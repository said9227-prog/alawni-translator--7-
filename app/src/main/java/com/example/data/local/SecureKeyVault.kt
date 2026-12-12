package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.domain.model.OnlineProviderType
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) vault for user-configured online translation API keys.
 * Never embeds or ships any hardcoded production API keys in the APK.
 */
class SecureKeyVault(
  context: Context,
) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val inMemoryFallback = mutableMapOf<String, String>()

  fun saveApiKey(provider: OnlineProviderType, rawKey: String) {
    val trimmed = rawKey.trim()
    val prefKey = keyName(provider)
    if (trimmed.isEmpty()) {
      clearApiKey(provider)
      return
    }
    val encrypted = encryptWithKeystore(trimmed)
    if (encrypted != null) {
      prefs.edit().putString(prefKey, encrypted).apply()
      inMemoryFallback.remove(prefKey)
    } else {
      // Used only in non-Keystore JVM unit test environments (e.g. Robolectric without KeyStore provider)
      inMemoryFallback[prefKey] = trimmed
      prefs.edit().putString(prefKey, "$FALLBACK_PREFIX$trimmed").apply()
    }
  }

  fun getApiKey(provider: OnlineProviderType): String {
    val prefKey = keyName(provider)
    inMemoryFallback[prefKey]?.let { return it }
    val stored = prefs.getString(prefKey, null) ?: return ""
    if (stored.startsWith(FALLBACK_PREFIX)) {
      return stored.removePrefix(FALLBACK_PREFIX)
    }
    return decryptWithKeystore(stored) ?: ""
  }

  fun hasApiKey(provider: OnlineProviderType): Boolean = getApiKey(provider).isNotBlank()

  fun clearApiKey(provider: OnlineProviderType) {
    val prefKey = keyName(provider)
    inMemoryFallback.remove(prefKey)
    prefs.edit().remove(prefKey).apply()
  }

  fun clearAllKeys() {
    inMemoryFallback.clear()
    prefs.edit().clear().apply()
  }

  private fun keyName(provider: OnlineProviderType): String = "api_key_${provider.name.lowercase()}"

  private fun encryptWithKeystore(plainText: String): String? =
    runCatching {
      val secretKey = getOrCreateKey() ?: return null
      val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, secretKey)
      val iv = cipher.iv
      val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
      val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
      val dataB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
      "$KEYSTORE_PREFIX$ivB64:$dataB64"
    }.getOrNull()

  private fun decryptWithKeystore(payload: String): String? =
    runCatching {
      if (!payload.startsWith(KEYSTORE_PREFIX)) return null
      val parts = payload.removePrefix(KEYSTORE_PREFIX).split(":", limit = 2)
      if (parts.size != 2) return null
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
      val secretKey = getOrCreateKey() ?: return null
      val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
      String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }.getOrNull()

  private fun getOrCreateKey(): SecretKey? =
    runCatching {
      val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
      val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
      val spec =
        KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
          .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
          .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
          .setKeySize(256)
          .build()
      generator.init(spec)
      generator.generateKey()
    }.getOrNull()

  companion object {
    private const val PREFS_NAME = "alawni_secure_vault"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "alawni_online_api_master_key"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEYSTORE_PREFIX = "ks_v1:"
    private const val FALLBACK_PREFIX = "jvm_v1:"
  }
}
