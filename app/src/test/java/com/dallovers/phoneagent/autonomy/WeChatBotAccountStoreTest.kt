package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v9: non-secret account/cursor persistence, atomic writes, external encrypted token storage. */
class WeChatBotAccountStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class MemorySecretStore : WeChatBotSecretStore {
        val values = mutableMapOf<String, String>()
        var saves = 0
        var clears = 0
        override fun save(accountKey: String, botToken: String) {
            saves++
            values[accountKey] = botToken
        }
        override fun load(accountKey: String): String? = values[accountKey]
        override fun clear(accountKey: String) {
            clears++
            values.remove(accountKey)
        }
    }

    private fun store(
        file: File = temp.newFile("wechat_bot.json"),
        secret: MemorySecretStore? = null,
    ) = WeChatBotAccountStore(file, secret)

    @Test
    fun defaultConfigUsesOfficialBaseUrl() {
        val config = store().config()
        assertFalse(config.enabled)
        assertEquals(ClawBotProtocol.DEFAULT_API_BASE_URL, config.baseUrl)
        assertEquals("", config.botId)
        assertEquals("", config.updatesCursor)
    }

    @Test
    fun saveAndReloadConfigRoundTrip() {
        val file = temp.newFile("config.json")
        val s = store(file)
        s.saveConfig(
            WeChatBotAccountConfig(
                enabled = true,
                baseUrl = "https://ilink.example.com",
                botId = "bot-88",
                lastUserId = "owner-88",
                lastContextToken = "ctx-88",
                updatesCursor = "cursor-88",
            ),
        )
        val loaded = store(file).config()
        assertEquals(WeChatBotAccountConfig(
            enabled = true,
            baseUrl = "https://ilink.example.com",
            botId = "bot-88",
            lastUserId = "owner-88",
            lastContextToken = "ctx-88",
            updatesCursor = "cursor-88",
        ), loaded)
    }

    @Test
    fun atomicWriteRecoversFromBrokenJsonAndOldSchema() {
        val file = temp.newFile("broken.json")
        file.writeText("{not-json", Charsets.UTF_8)
        assertEquals(false, store(file).config().enabled)

        file.writeText("""{"schemaVersion":999,"enabled":true}""", Charsets.UTF_8)
        assertFalse(store(file).config().enabled)

        val fresh = temp.newFile("fresh.json")
        val s = store(fresh)
        s.saveConfig(WeChatBotAccountConfig(enabled = true, botId = "b1"))
        assertTrue(fresh.isFile)
        assertFalse(temp.root.listFiles()!!.any { it.name == "fresh.json.tmp" })
    }

    @Test
    fun saveBotTokenRefusedWithoutSecretStore() {
        val file = temp.newFile("no_secret.json")
        val s = store(file)
        assertFalse(s.saveBotToken("TOP_SECRET_BOT_TOKEN"))
        assertNull(s.loadBotToken())
        assertFalse(file.readText(Charsets.UTF_8).contains("TOP_SECRET_BOT_TOKEN"))
    }

    @Test
    fun botTokenDelegatesToExternalSecretStoreAndNeverEntersPlainJson() {
        val file = temp.newFile("secret.json")
        val secret = MemorySecretStore()
        val s = store(file, secret)
        assertTrue(s.saveBotToken("TOP_SECRET_BOT_TOKEN"))
        assertEquals("TOP_SECRET_BOT_TOKEN", s.loadBotToken())
        assertEquals(1, secret.saves)
        s.saveConfig(WeChatBotAccountConfig(enabled = true, botId = "bot-1", updatesCursor = "cur-1"))
        val text = file.readText(Charsets.UTF_8)
        assertFalse("明文 JSON 不得出现 bot_token", text.contains("TOP_SECRET_BOT_TOKEN"))
        assertFalse("明文 JSON 不得出现 bot_token 键名", text.contains("bot_token"))
        assertTrue(text.contains("bot-1"))

        s.clearBotToken()
        assertNull(s.loadBotToken())
        assertEquals(1, secret.clears)
    }

    @Test
    fun unknownBotTokenFieldInJsonIsIgnored() {
        val file = temp.newFile("intruder.json")
        file.writeText("""{"schemaVersion":1,"enabled":true,"bot_token":"SHOULD_NOT_BE_USED"}""", Charsets.UTF_8)
        val s = store(file)
        assertTrue(s.config().enabled)
        assertNull(s.loadBotToken())
    }

    @Test
    fun updateCursorOnlyAdvancesOnNonEmptyValue() {
        val s = store()
        s.saveConfig(WeChatBotAccountConfig(updatesCursor = "cursor-1"))
        s.updateCursor("")
        assertEquals("cursor-1", s.config().updatesCursor)
        s.updateCursor("cursor-2")
        assertEquals("cursor-2", s.config().updatesCursor)
    }

    @Test
    fun updateLastConversationAndClearSession() {
        val s = store()
        s.updateLastConversation("owner-7", "ctx-7")
        s.updateCursor("cur-7")
        assertEquals("owner-7", s.config().lastUserId)
        assertEquals("ctx-7", s.config().lastContextToken)
        s.clearSession()
        assertEquals("", s.config().updatesCursor)
        assertEquals("", s.config().lastUserId)
        assertEquals("", s.config().lastContextToken)
    }

    @Test
    fun ownerMemoryBackupNeverIncludesBotToken() {
        val file = temp.newFile("backup_store.json")
        val secret = MemorySecretStore()
        val s = store(file, secret)
        s.saveBotToken("BACKUP_SECRET_TOKEN")
        s.updateLastConversation("owner-1", "ctx-1")
        val backup = OwnerMemoryBackupCodec.export(
            com.dallovers.phoneagent.memory.OwnerMemoryProfile(identityNote = "主人"),
            emptyList(),
        )
        assertFalse(backup.contains("BACKUP_SECRET_TOKEN"))
        assertFalse(file.readText(Charsets.UTF_8).contains("BACKUP_SECRET_TOKEN"))
    }

    @Test
    fun clearRemovesBothSecretAndPlainFile() {
        val file = temp.newFile("clear.json")
        val secret = MemorySecretStore()
        val s = store(file, secret)
        s.saveBotToken("TOKEN_CLEAR")
        s.saveConfig(WeChatBotAccountConfig(enabled = true))
        s.clear()
        assertNull(s.loadBotToken())
        assertFalse(file.isFile)
        assertEquals(false, s.config().enabled)
    }

    @Test
    fun unwritableDirectoryDoesNotThrow() {
        val dirAsFile = temp.newFolder("dir_as_file")
        val s = store(dirAsFile, MemorySecretStore())
        s.saveConfig(WeChatBotAccountConfig(enabled = true, botId = "b"))
        assertFalse(s.config().enabled)
    }
}
