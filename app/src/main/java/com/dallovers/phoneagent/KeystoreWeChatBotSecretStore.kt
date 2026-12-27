package com.dallovers.phoneagent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.dallovers.phoneagent.autonomy.WeChatBotSecretStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES/GCM) implementation of Member C's
 * [WeChatBotSecretStore]. Official WeChat iLink `bot_token` values are encrypted
 * in private app preferences and never written to plain JSON, logs, or backups.
 */
class KeystoreWeChatBotSecretStore(context: Context) : WeChatBotSecretStore {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun save(accountKey: String, botToken: String) {
        val cleanKey = accountKey.trim()
        val cleanToken = botToken.trim()
        if (cleanKey.isEmpty() || cleanToken.isEmpty()) return
        val encrypted = encrypt(cleanToken)
        check(preferences.edit().putString(cleanKey, encrypted).commit()) { "微信助手凭据保存失败" }
    }

    override fun load(accountKey: String): String? {
        val cleanKey = accountKey.trim()
        if (cleanKey.isEmpty()) return null
        val cipherText = preferences.getString(cleanKey, null) ?: return null
        return runCatching { decrypt(cipherText) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    override fun clear(accountKey: String) {
        val cleanKey = accountKey.trim()
        if (cleanKey.isEmpty()) return
        preferences.edit().remove(cleanKey).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val parts = value.split('.', limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)),
        )
        return cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }

    private companion object {
        const val PREFS_NAME = "vela_wechat_bot_secrets"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "phone_agent_wechat_bot_secret"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
