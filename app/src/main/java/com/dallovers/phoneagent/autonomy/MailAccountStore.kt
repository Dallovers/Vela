package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.io.File

/** Non-secret settings for the read-only IMAP connection. */
data class MailAccountConfig(
    val provider: String = PROVIDER_QQ,
    val host: String = "imap.qq.com",
    val port: Int = 993,
    val email: String = "",
    val enabled: Boolean = false,
) {
    companion object {
        const val PROVIDER_QQ = "qq"
        const val PROVIDER_163 = "163"
        const val PROVIDER_CUSTOM = "custom"
    }
}

/** External encryption callback; the app layer owns the key and storage. */
interface MailSecretStore {
    fun save(accountKey: String, authCode: String)
    fun load(accountKey: String): String?
    fun clear(accountKey: String)
}

/**
 * Stores only host, port, address and switch. Mail authorization codes are NEVER
 * written here, never logged, and never included in [OwnerMemoryBackupCodec] exports.
 * A code is accepted only when an external encrypted [MailSecretStore] is injected.
 */
class MailAccountStore(
    private val storageFile: File,
    private val secretStore: MailSecretStore? = null,
) {
    fun config(): MailAccountConfig {
        if (!storageFile.isFile) return MailAccountConfig()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return MailAccountConfig()
            val provider = root.optString("provider", MailAccountConfig.PROVIDER_QQ)
            val defaults = defaultsFor(provider)
            MailAccountConfig(
                provider = provider,
                host = root.optString("host", defaults.first).take(120),
                port = root.optInt("port", defaults.second).coerceIn(1, 65535),
                email = root.optString("email").take(120),
                enabled = root.optBoolean("enabled", false),
            )
        }.getOrDefault(MailAccountConfig())
    }

    fun saveConfig(config: MailAccountConfig) {
        val clean = config.copy(
            host = config.host.trim().take(120),
            email = config.email.trim().take(120),
            port = config.port.coerceIn(1, 65535),
        )
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("provider", clean.provider.take(20))
                put("host", clean.host)
                put("port", clean.port)
                put("email", clean.email)
                put("enabled", clean.enabled)
            }
            val text = root.toString()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    /** Returns false instead of writing plaintext when no encrypted store is injected. */
    fun saveAuthCode(authCode: String): Boolean {
        val code = authCode.trim()
        val store = secretStore ?: return false
        if (code.isEmpty()) return false
        return runCatching {
            store.save(accountKey(), code)
            true
        }.getOrDefault(false)
    }

    fun loadAuthCode(): String? = secretStore?.let { runCatching { it.load(accountKey()) }.getOrNull() }

    fun clearAuthCode() {
        runCatching { secretStore?.clear(accountKey()) }
    }

    private fun accountKey(): String = config().email.ifBlank { "vela_mail_default" }

    companion object {
        const val SCHEMA_VERSION = 1
        fun defaultsFor(provider: String): Pair<String, Int> = when (provider) {
            MailAccountConfig.PROVIDER_163 -> "imap.163.com" to 993
            MailAccountConfig.PROVIDER_CUSTOM -> "" to 993
            else -> "imap.qq.com" to 993
        }
    }
}
