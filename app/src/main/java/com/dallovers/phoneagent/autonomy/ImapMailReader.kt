package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLSocketFactory

/** Minimal, injectable transport so the IMAP state machine is fully JVM-testable. */
interface ImapSession : Closeable {
    fun readLine(): String?
    fun readLiteral(length: Int): String
    fun writeLine(line: String)
}

/** Real TLS 993 transport built only on the JDK's standard SSLSocketFactory. */
class TlsImapSession(private val socket: Socket) : ImapSession {
    private val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

    override fun readLine(): String? = reader.readLine()

    override fun readLiteral(length: Int): String {
        if (length < 0 || length > MAX_LITERAL_BYTES) throw IOException("邮件片段长度异常")
        val buffer = CharArray(length)
        var read = 0
        while (read < length) {
            val n = reader.read(buffer, read, length - read)
            if (n < 0) break
            read += n
        }
        return String(buffer, 0, read)
    }

    override fun writeLine(line: String) {
        writer.write(line)
        writer.write("\r\n")
        writer.flush()
    }

    override fun close() {
        runCatching { writer.close() }
        runCatching { reader.close() }
        runCatching { socket.close() }
    }

    private companion object {
        const val MAX_LITERAL_BYTES = 64 * 1024
    }
}

data class ImapMailConfig(
    val host: String,
    val port: Int = 993,
    val email: String,
    val authCode: String,
    val maxMails: Int = 10,
    val sinceDays: Int = 3,
)

data class ImapMailMessage(
    val uid: String,
    val from: String,
    val subject: String,
    val date: String,
    val snippet: String,
)

sealed class ImapReadResult {
    data class Success(
        val messages: List<ImapMailMessage>,
        val signals: List<ProactiveSignal>,
        /** Redacted commands for auditing; never contains an authorization code. */
        val commands: List<String> = emptyList(),
    ) : ImapReadResult()

    data class Failure(val reason: String) : ImapReadResult()
}

/**
 * Strictly read-only IMAP4rev1 over TLS 993.
 *
 * Always uses EXAMINE (read-only mailbox) and UID FETCH with BODY.PEEK[...] so
 * the server never sets the \Seen flag and the owner's unread red dot stays put.
 * SELECT and plain BODY[...] are structurally forbidden. No third-party mail jar.
 */
class ImapMailReader(
    private val sessionFactory: (String, Int, Int) -> ImapSession = DEFAULT_FACTORY,
) {
    fun read(config: ImapMailConfig, nowMillis: Long = System.currentTimeMillis()): ImapReadResult {
        if (config.host.isBlank() || config.email.isBlank() || config.authCode.isBlank()) {
            return ImapReadResult.Failure("邮箱地址、服务器或授权码还没填完整")
        }
        val commands = mutableListOf<String>()
        var session: ImapSession? = null
        return try {
            session = sessionFactory(config.host.trim(), config.port, DEFAULT_TIMEOUT_MS)
            val greeting = session.readLine() ?: return ImapReadResult.Failure("邮箱服务器没有响应，未改动任何邮件状态")
            if (!greeting.startsWith("* OK", ignoreCase = true) &&
                !greeting.startsWith("* PREAUTH", ignoreCase = true)
            ) {
                return ImapReadResult.Failure("邮箱服务器暂时不可用，未改动任何邮件状态")
            }

            var tag = 1
            if (!greeting.startsWith("* PREAUTH", ignoreCase = true)) {
                val loginTag = "A${tag++}"
                val loginCmd = "$loginTag LOGIN ${quoteArg(config.email)} ${quoteArg(config.authCode)}"
                session.writeLine(loginCmd)
                commands += "$loginTag LOGIN ******"
                if (!waitTagged(session, loginTag)) {
                    return ImapReadResult.Failure("邮箱登录没有通过，请检查授权码，未改动任何邮件状态")
                }
            }

            // EXAMINE is read-only; SELECT is never sent.
            val examineTag = "A${tag++}"
            val examineCmd = "$examineTag EXAMINE INBOX"
            assertReadOnly(examineCmd)
            session.writeLine(examineCmd)
            commands += examineCmd
            if (!waitTagged(session, examineTag)) {
                return ImapReadResult.Failure("收件箱只读打开失败，未改动任何邮件状态")
            }

            val searchTag = "A${tag++}"
            val searchCmd = "$searchTag UID SEARCH UNSEEN"
            session.writeLine(searchCmd)
            commands += searchCmd
            val uids = mutableListOf<String>()
            if (!readSearch(session, searchTag, uids)) {
                return ImapReadResult.Failure("读取邮件列表失败，未改动任何邮件状态")
            }
            if (uids.isEmpty() && config.sinceDays > 0) {
                val sinceTag = "A${tag++}"
                val sinceCmd = "$sinceTag UID SEARCH SINCE ${formatSince(config.sinceDays, nowMillis)}"
                session.writeLine(sinceCmd)
                commands += sinceCmd
                if (!readSearch(session, sinceTag, uids)) {
                    return ImapReadResult.Failure("读取近期邮件失败，未改动任何邮件状态")
                }
            }
            if (uids.isEmpty()) {
                commands += logoutTag(session, tag)
                return ImapReadResult.Success(emptyList(), emptyList(), commands)
            }

            val selected = uids.mapNotNull { it.toLongOrNull() }
                .distinct()
                .sorted()
                .takeLast(config.maxMails.coerceIn(1, 20))
                .map { it.toString() }
            val fetchTag = "A${tag++}"
            val fetchCmd = "$fetchTag UID FETCH ${selected.joinToString(",")} " +
                "(BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)] BODY.PEEK[TEXT]<0.1200>)"
            assertReadOnly(fetchCmd)
            session.writeLine(fetchCmd)
            commands += fetchCmd
            val rawMessages = mutableMapOf<String, RawMail>()
            if (!readFetch(session, fetchTag, rawMessages)) {
                return ImapReadResult.Failure("读取邮件内容失败，未改动任何邮件状态")
            }

            val messages = selected.mapNotNull { uid -> parseMail(rawMessages[uid] ?: return@mapNotNull null) }
                .filterNot { isPromotional(it) }
            val signals = messages.map { it.toSignal(nowMillis) }
            commands += logoutTag(session, tag)
            ImapReadResult.Success(messages, signals, commands)
        } catch (t: SocketTimeoutException) {
            ImapReadResult.Failure("邮箱只读连接超时，未改动任何邮件状态")
        } catch (t: IOException) {
            ImapReadResult.Failure("邮箱只读连接中断，未改动任何邮件状态")
        } catch (t: Throwable) {
            ImapReadResult.Failure("邮箱只读连接失败，未改动任何邮件状态")
        } finally {
            runCatching { session?.close() }
        }
    }

    private fun logoutTag(session: ImapSession, tag: Int): String {
        val logout = "A$tag LOGOUT"
        runCatching { session.writeLine(logout) }
        return logout
    }

    private fun waitTagged(session: ImapSession, tag: String): Boolean {
        while (true) {
            val line = session.readLine() ?: return false
            if (line.startsWith("$tag ", ignoreCase = true)) {
                return line.contains(" OK ", ignoreCase = true)
            }
        }
    }

    private fun readSearch(session: ImapSession, tag: String, out: MutableList<String>): Boolean {
        while (true) {
            val line = session.readLine() ?: return false
            val trimmed = line.trim()
            if (trimmed.startsWith("$tag ", ignoreCase = true)) {
                return trimmed.contains(" OK ", ignoreCase = true)
            }
            if (trimmed.startsWith("* SEARCH", ignoreCase = true)) {
                trimmed.removePrefix("* SEARCH").trim()
                    .split(Regex("\\s+"))
                    .filter { it.isNotEmpty() && it.all(Char::isDigit) }
                    .let(out::addAll)
            }
        }
    }

    private fun readFetch(session: ImapSession, tag: String, out: MutableMap<String, RawMail>): Boolean {
        var currentUid: String? = null
        var currentPart = ""
        while (true) {
            val line = session.readLine() ?: return false
            val trimmed = line.trimStart()
            if (trimmed.startsWith("$tag ", ignoreCase = true)) {
                return trimmed.contains(" OK ", ignoreCase = true)
            }
            if (trimmed.startsWith("* ", ignoreCase = true) && trimmed.contains(" FETCH ", ignoreCase = true)) {
                currentUid = UID_REGEX.find(trimmed)?.groupValues?.get(1)
                currentPart = ""
            }
            val literal = LITERAL_REGEX.find(trimmed)
            if (literal != null) {
                val length = literal.groupValues[1].toIntOrNull() ?: return false
                val payload = session.readLiteral(length)
                val uid = currentUid
                if (uid != null) {
                    val raw = out.getOrPut(uid) { RawMail(uid) }
                    when {
                        trimmed.contains("BODY[HEADER.FIELDS", ignoreCase = true) -> raw.header += payload
                        trimmed.contains("BODY[TEXT]", ignoreCase = true) -> raw.text += payload
                    }
                }
                currentPart = ""
                continue
            }
            if (trimmed.contains("BODY[TEXT]", ignoreCase = true)) currentPart = "TEXT"
            else if (trimmed.contains("BODY[HEADER.FIELDS", ignoreCase = true)) currentPart = "HEADER"
            if (currentPart == "TEXT" && currentUid != null && trimmed.isNotBlank() && trimmed != ")") {
                // Some servers send a short unliteral text body on the same line.
                out.getOrPut(currentUid) { RawMail(currentUid) }.text += trimmed
            }
        }
    }

    private fun parseMail(raw: RawMail): ImapMailMessage {
        val headers = parseHeaders(raw.header)
        val subject = decodeRfc2047(headers["subject"].orEmpty())
        val from = decodeRfc2047(headers["from"].orEmpty())
        val date = headers["date"].orEmpty().trim()
        val snippet = htmlToSnippet(decodeRfc2047IfEncoded(raw.text))
        return ImapMailMessage(
            uid = raw.uid,
            from = from.take(120),
            subject = subject.take(180),
            date = date.take(60),
            snippet = snippet,
        )
    }

    private fun parseHeaders(header: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var lastKey = ""
        header.lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            if (line.first().isWhitespace() && lastKey.isNotEmpty()) {
                out[lastKey] = out[lastKey].orEmpty() + " " + line.trim()
            } else {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    lastKey = line.substring(0, idx).trim().lowercase(Locale.getDefault())
                    out[lastKey] = line.substring(idx + 1).trim()
                }
            }
        }
        return out
    }

    private fun isPromotional(mail: ImapMailMessage): Boolean {
        val text = "${mail.subject} ${mail.from} ${mail.snippet}".lowercase(Locale.getDefault())
        return AD_TOKENS.any { text.contains(it) }
    }

    private fun ImapMailMessage.toSignal(nowMillis: Long): ProactiveSignal = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = "邮箱",
        sourceLabel = "邮箱",
        title = subject.ifBlank { "新邮件" }.take(80),
        content = snippet.take(300),
        dedupKey = "mail-$uid",
        createdAt = nowMillis,
    )

    /** Guards against ever emitting a writable command, even after future edits. */
    private fun assertReadOnly(command: String) {
        check(!command.contains("SELECT", ignoreCase = true)) { "IMAP SELECT is forbidden" }
        if (command.contains("BODY[", ignoreCase = true)) {
            check(command.contains("BODY.PEEK[", ignoreCase = true)) { "Only BODY.PEEK is allowed" }
        }
    }

    private fun quoteArg(value: String): String {
        val safe = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$safe\""
    }

    private fun formatSince(days: Int, nowMillis: Long): String {
        val date = Date(nowMillis - days * 24L * 60L * 60L * 1000L)
        return SimpleDateFormat("dd-MMM-yyyy", Locale.US).format(date)
    }

    private data class RawMail(val uid: String, var header: String = "", var text: String = "")

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 8_000
        val DEFAULT_FACTORY: (String, Int, Int) -> ImapSession = { host, port, timeout ->
            val socket = SSLSocketFactory.getDefault().createSocket(host, port)
            socket.soTimeout = timeout
            TlsImapSession(socket)
        }
        val UID_REGEX = Regex("""UID\s+(\d+)""")
        val LITERAL_REGEX = Regex("""\{(\d+)\}\s*$""")
        val AD_TOKENS = listOf(
            "退订", "unsubscribe", "广告", "促销", "优惠", "限时", "折扣", "推广",
            "免息", "领券", "双十一", "双十二", "群发", "noreply", "no-reply",
            "marketing", "newsletter", "验证码", "verification code",
        )
    }
}

/** RFC 2047 encoded-word decoding, including UTF-8 / GBK Base64 and Q encoding. */
fun decodeRfc2047(raw: String): String {
    if (raw.isBlank()) return ""
    val folded = raw.replace(Regex("""\r?\n[ \t]+"""), " ")
    val word = Regex("""=\?([^?\s]+)\?([BbQq])\?([^?\s]*)\?=""")
    val result = StringBuilder()
    var lastEnd = 0
    var previousWasEncoded = false
    for (match in word.findAll(folded)) {
        val gap = folded.substring(lastEnd, match.range.first)
        if (gap.isNotEmpty()) {
            if (!(previousWasEncoded && gap.all { it.isWhitespace() })) result.append(gap)
        }
        val bytes = when (match.groupValues[2].uppercase(Locale.getDefault())) {
            "B" -> runCatching { Base64.getDecoder().decode(match.groupValues[3]) }.getOrDefault(ByteArray(0))
            "Q" -> decodeQuotedPrintable(match.groupValues[3])
            else -> ByteArray(0)
        }
        result.append(decodeCharset(bytes, match.groupValues[1]))
        lastEnd = match.range.last + 1
        previousWasEncoded = true
    }
    if (lastEnd < folded.length) result.append(folded.substring(lastEnd))
    return result.toString().trim()
}

private fun decodeQuotedPrintable(input: String): ByteArray {
    val out = mutableListOf<Byte>()
    var i = 0
    while (i < input.length) {
        val c = input[i]
        if (c == '_') {
            out.add(' '.code.toByte())
            i++
        } else if (c == '=' && i + 2 < input.length) {
            val hex = input.substring(i + 1, i + 3)
            val byte = hex.toIntOrNull(16)
            if (byte != null) {
                out.add(byte.toByte())
                i += 3
            } else {
                out.add(c.code.toByte())
                i++
            }
        } else {
            out.add(c.code.toByte())
            i++
        }
    }
    return out.toByteArray()
}

private fun decodeCharset(bytes: ByteArray, charsetName: String): String {
    val normalized = charsetName.trim().lowercase(Locale.getDefault())
        .replace("gb2312", "GBK").replace("gb18030", "GBK")
    val charset = runCatching { Charset.forName(normalized) }.getOrElse { Charsets.UTF_8 }
    return String(bytes, charset)
}

private fun decodeRfc2047IfEncoded(text: String): String =
    if (text.contains("=?", ignoreCase = false)) decodeRfc2047(text) else text

/** Strips HTML tags and entities into a short plain-text summary. */
fun htmlToSnippet(raw: String): String {
    var text = raw
    text = Regex("""(?is)<(script|style)[^>]*>.*?</\1>""").replace(text, " ")
    text = Regex("""(?s)<[^>]+>""").replace(text, " ")
    text = text.replace("&nbsp;", " ").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
    text = Regex("""&#(\d+);""").replace(text) { m ->
        m.groupValues[1].toIntOrNull()?.toChar()?.toString().orEmpty()
    }
    return text.replace(Regex("""\s+"""), " ").trim().take(300)
}
