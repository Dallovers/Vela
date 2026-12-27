package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.io.File

/** Non-secret configuration and long-poll cursor for the WeChat ClawBot connection. */
data class WeChatBotAccountConfig(
    val enabled: Boolean = false,
    val baseUrl: String = ClawBotProtocol.DEFAULT_API_BASE_URL,
    val botId: String = "",
    val lastUserId: String = "",
    val lastContextToken: String = "",
    val updatesCursor: String = "",
)

/** External encrypted storage callback owned by the app layer (e.g. Android Keystore AES-GCM). */
interface WeChatBotSecretStore {
    fun save(accountKey: String, botToken: String)
    fun load(accountKey: String): String?
    fun clear(accountKey: String)
}

/**
 * Plain JSON holds only the whitelist of non-secret fields above. `bot_token` is
 * NEVER written here, never logged, and never included in [OwnerMemoryBackupCodec]
 * exports: saving it is refused unless an external [WeChatBotSecretStore] is injected.
 */
class WeChatBotAccountStore(
    private val storageFile: File,
    private val secretStore: WeChatBotSecretStore? = null,
    private val accountKey: String = "vela_wechat_bot_default",
) {
    fun config(): WeChatBotAccountConfig {
        if (!storageFile.isFile) return WeChatBotAccountConfig()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return WeChatBotAccountConfig()
            WeChatBotAccountConfig(
                enabled = root.optBoolean("enabled", false),
                baseUrl = root.optString("baseUrl", ClawBotProtocol.DEFAULT_API_BASE_URL).take(200),
                botId = root.optString("botId").take(120),
                lastUserId = root.optString("lastUserId").take(120),
                lastContextToken = root.optString("lastContextToken").take(1024),
                updatesCursor = root.optString("updatesCursor").take(2048),
            )
        }.getOrDefault(WeChatBotAccountConfig())
    }

    fun saveConfig(config: WeChatBotAccountConfig) {
        val clean = config.copy(
            baseUrl = config.baseUrl.trim().ifBlank { ClawBotProtocol.DEFAULT_API_BASE_URL }.take(200),
            botId = config.botId.trim().take(120),
            lastUserId = config.lastUserId.trim().take(120),
            lastContextToken = config.lastContextToken.trim().take(1024),
            updatesCursor = config.updatesCursor.trim().take(2048),
        )
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("enabled", clean.enabled)
                put("baseUrl", clean.baseUrl)
                put("botId", clean.botId)
                put("lastUserId", clean.lastUserId)
                put("lastContextToken", clean.lastContextToken)
                put("updatesCursor", clean.updatesCursor)
            }
            writeAtomically(root.toString())
        }
    }

    /** Returns false rather than writing plaintext when no encrypted store is injected. */
    fun saveBotToken(botToken: String): Boolean {
        val token = botToken.trim()
        val store = secretStore ?: return false
        if (token.isEmpty()) return false
        return runCatching {
            store.save(accountKey, token)
            true
        }.getOrDefault(false)
    }

    fun loadBotToken(): String? = secretStore?.let { runCatching { it.load(accountKey) }.getOrNull() }

    fun clearBotToken() {
        runCatching { secretStore?.clear(accountKey) }
    }

    /** Only advances when the server returns a nonempty cursor. */
    fun updateCursor(cursor: String) {
        val clean = cursor.trim()
        if (clean.isEmpty()) return
        val current = config()
        saveConfig(current.copy(updatesCursor = clean.take(2048)))
    }

    fun updateLastConversation(userId: String, contextToken: String) {
        val current = config()
        saveConfig(current.copy(lastUserId = userId.trim().take(120), lastContextToken = contextToken.trim().take(1024)))
    }

    fun clearSession() {
        val current = config()
        saveConfig(current.copy(updatesCursor = "", lastUserId = "", lastContextToken = ""))
    }

    fun clear() {
        clearBotToken()
        runCatching { if (storageFile.isFile) storageFile.delete() }
    }

    private fun writeAtomically(text: String) {
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}
