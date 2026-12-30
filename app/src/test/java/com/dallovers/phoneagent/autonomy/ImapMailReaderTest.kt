package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import java.util.Base64
import java.util.Locale

/** v7 P0: strictly read-only IMAP4rev1, RFC 2047 decoding, ad filtering and secret hygiene. */
class ImapMailReaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val config = ImapMailConfig(
        host = "imap.qq.com",
        port = 993,
        email = "owner@example.com",
        authCode = "SECRET_AUTH_CODE_98765",
    )

    private class FakeImapSession : ImapSession {
        val lines = ArrayDeque<String>()
        val literals = ArrayDeque<String>()
        val written = mutableListOf<String>()
        var failOnReadWith: Throwable? = null

        override fun readLine(): String? {
            failOnReadWith?.let { throw it }
            return if (lines.isEmpty()) null else lines.removeFirst()
        }

        override fun readLiteral(length: Int): String =
            if (literals.isEmpty()) "" else literals.removeFirst().take(length)

        override fun writeLine(line: String) {
            written += line
        }

        override fun close() = Unit
    }

    private fun scriptFor(vararg mails: Pair<String, String>): FakeImapSession {
        val session = FakeImapSession()
        session.lines += "* OK IMAP4rev1 service ready"
        session.lines += "A1 OK LOGIN completed"
        session.lines += "A2 OK [READ-ONLY] EXAMINE completed"
        val uids = listOf("101", "102", "103").take(mails.size)
        session.lines += "* SEARCH ${uids.joinToString(" ")}"
        session.lines += "A3 OK UID SEARCH completed"
        uids.forEachIndexed { index, uid ->
            val (subject, body) = mails[index]
            val header = "From: 教务处 <edu@example.edu.cn>\r\nSubject: $subject\r\nDate: Thu, 25 Dec 2026 10:00:00 +0800\r\n\r\n"
            session.lines += "* ${index + 1} FETCH (UID $uid BODY[HEADER.FIELDS (FROM SUBJECT DATE)] {${header.length}}"
            session.literals += header
            session.lines += " BODY[TEXT]<0> {${body.length}}"
            session.literals += body
            session.lines += ")"
        }
        session.lines += "A4 OK FETCH completed"
        session.lines += "A5 OK LOGOUT completed"
        return session
    }

    private fun utf8B64(text: String) = "=?UTF-8?B?${Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))}?="

    private fun gbkB64(text: String) =
        "=?GBK?B?${Base64.getEncoder().encodeToString(text.toByteArray(Charset.forName("GBK")))}?="

    @Test
    fun commandsContainExamineAndPeekAndNeverSelectOrPlainBody() {
        val session = scriptFor("高数测验安排" to "<p>明天下午3点测验</p>")
        val result = ImapMailReader { _, _, _ -> session }.read(config)
        assertTrue(result is ImapReadResult.Success)
        val sent = session.written.joinToString("\n")
        assertTrue(sent.contains("EXAMINE INBOX"))
        assertTrue(sent.contains("BODY.PEEK[HEADER.FIELDS"))
        assertTrue(sent.contains("BODY.PEEK[TEXT]"))
        assertFalse("绝不允许 SELECT", sent.contains("SELECT"))
        assertFalse("绝不允许非 PEEK 的 BODY[", sent.contains("BODY["))
        assertTrue(sent.contains("LOGOUT"))
        val commands = (result as ImapReadResult.Success).commands.joinToString("\n")
        assertFalse(commands.contains("SELECT"))
        assertFalse(commands.contains("BODY["))
    }

    @Test
    fun commandsNeverContainAuthorizationCode() {
        val session = scriptFor("课程通知" to "请查看附件")
        val result = ImapMailReader { _, _, _ -> session }.read(config)
        assertTrue(result is ImapReadResult.Success)
        assertFalse((result as ImapReadResult.Success).commands.joinToString("\n").contains(config.authCode))
        assertTrue(result.commands.any { it.contains("LOGIN ******") })
    }

    @Test
    fun decodesUtf8Base64Subject() {
        val session = scriptFor(utf8B64("高数测验安排") to "<p>明天下午3点测验</p>")
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals("高数测验安排", result.messages.single().subject)
    }

    @Test
    fun decodesGbkBase64Subject() {
        val session = scriptFor(gbkB64("教务通知") to "<p>请按时报到</p>")
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals("教务通知", result.messages.single().subject)
    }

    @Test
    fun decodesQEncodedSubject() {
        val q = "=?UTF-8?Q?" + "攀登杯赛".toByteArray(Charsets.UTF_8).joinToString("") { b ->
            "=%02X".format(Locale.US, b)
        } + "?="
        val session = scriptFor(q to "<p>报名回执</p>")
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals("攀登杯赛", result.messages.single().subject)
    }

    @Test
    fun stripsHtmlTagsAndEntitiesFromSnippet() {
        val html = "<html><style>body{color:red}</style><p>明天下午3点高数测验&nbsp;&amp;请带好学生证</p><script>x()</script></html>"
        val session = scriptFor("测验通知" to html)
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals("明天下午3点高数测验 &请带好学生证", result.messages.single().snippet)
    }

    @Test
    fun filtersPromotionalAndUnsubscribeMails() {
        val session = scriptFor(
            "高数测验安排" to "<p>明天下午3点测验</p>",
            "限时优惠，点击退订" to "广告推广，立即下单享受折扣",
        )
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals(1, result.messages.size)
        assertEquals("mail-101", result.signals.single().dedupKey)
        assertEquals("邮箱", result.signals.single().sourceApp)
    }

    @Test
    fun emitsStableMailDedupKeys() {
        val session = scriptFor(
            "高数测验安排" to "<p>明天下午3点测验</p>",
            "攀登杯报名回执" to "<p>已收到报名材料</p>",
        )
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertEquals(listOf("mail-101", "mail-102"), result.signals.map { it.dedupKey })
        assertTrue(result.signals.all { it.sourceApp == "邮箱" })
    }

    @Test
    fun timeoutDegradesWithoutLeakingSecrets() {
        val session = FakeImapSession().apply { failOnReadWith = SocketTimeoutException("read timed out") }
        val result = ImapMailReader { _, _, _ -> session }.read(config)
        assertTrue(result is ImapReadResult.Failure)
        val reason = (result as ImapReadResult.Failure).reason
        assertTrue(reason.contains("超时"))
        assertFalse(reason.contains(config.authCode))
    }

    @Test
    fun emptyUnseenClosesConnectionCleanly() {
        val session = FakeImapSession().apply {
            lines += "* OK ready"
            lines += "A1 OK LOGIN completed"
            lines += "A2 OK [READ-ONLY] EXAMINE completed"
            lines += "A3 OK UID SEARCH completed"
            lines += "A4 OK LOGOUT completed"
        }
        val result = ImapMailReader { _, _, _ -> session }.read(config) as ImapReadResult.Success
        assertTrue(result.messages.isEmpty())
        assertFalse(session.written.joinToString("\n").contains("FETCH"))
    }

    @Test
    fun mailAccountStoreAndBackupNeverContainAuthorizationCode() {
        val file: File = temp.newFile("mail-account.json")
        val secretHolder = mutableMapOf<String, String>()
        val secretStore = object : MailSecretStore {
            override fun save(accountKey: String, authCode: String) { secretHolder[accountKey] = authCode }
            override fun load(accountKey: String): String? = secretHolder[accountKey]
            override fun clear(accountKey: String) { secretHolder.remove(accountKey) }
        }
        val store = MailAccountStore(file, secretStore)
        store.saveConfig(MailAccountConfig(email = "owner@example.com", provider = "qq", enabled = true))
        assertTrue(store.saveAuthCode(config.authCode))
        assertFalse(file.readText(Charsets.UTF_8).contains(config.authCode))
        assertEquals(config.authCode, store.loadAuthCode())

        val backup = OwnerMemoryBackupCodec.export(OwnerMemoryProfile(), emptyList())
        assertFalse(backup.contains(config.authCode))
        assertFalse(backup.contains("authCode"))

        val plainStore = MailAccountStore(temp.newFile("mail-plain.json"))
        assertFalse(plainStore.saveAuthCode(config.authCode))
        assertFalse(plainStore.config().enabled)
    }
}
