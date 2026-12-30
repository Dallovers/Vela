package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

data class WebHttpResponse(
    val statusCode: Int = 0,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: ByteArray = ByteArray(0),
)

interface WebHttpTransport {
    fun open(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): WebHttpResponse
}

/** Pure-JDK HttpURLConnection boundary; redirects are handled by [PublicWebReader]. */
class JdkWebHttpTransport : WebHttpTransport {
    override fun open(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): WebHttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.setRequestProperty("Accept", "text/html,text/plain,application/json;q=0.9,*/*;q=0.5")
        connection.setRequestProperty("User-Agent", "Vela/1.0 (+public-web-reader)")
        try {
            val bytes = readCapped(connection.inputStream, MAX_RESPONSE_BYTES)
            return WebHttpResponse(connection.responseCode, connection.headerFields, bytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(input: InputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > cap) throw IllegalStateException("response too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 1_500_000
    }
}

data class WebReadResult(
    val success: Boolean = false,
    val url: String = "",
    val title: String = "",
    val markdown: String = "",
    val encoding: String = "",
    val statusCode: Int = 0,
    val errorMessage: String = "",
) {
    val readable: Boolean get() = success && markdown.isNotBlank()
}

/**
 * SSRF-guarded, pure-JDK web page reader with clean Markdown extraction and
 * DeepSeek Function Calling schema. Zero Android / third-party dependencies.
 */
class PublicWebReader(
    private val transport: WebHttpTransport = JdkWebHttpTransport(),
    private val maxRedirects: Int = 3,
    private val maxBytes: Int = 1_500_000,
    private val maxOutputChars: Int = 6_000,
) {
    fun fetch(url: String): WebReadResult {
        val initial = url.trim()
        if (!isPublicHttpUrl(initial)) {
            return WebReadResult(errorMessage = "这个地址不能访问，请换成公开网页链接")
        }
        var current = initial
        var redirects = 0
        while (true) {
            val response = runCatching { transport.open(current, 8_000, 12_000) }.getOrElse {
                return WebReadResult(url = current, errorMessage = "网页暂时打不开，稍后再试")
            }
            if (response.statusCode in 300..399) {
                val location = locationOf(response.headers)
                if (location.isNullOrBlank()) {
                    return WebReadResult(url = current, statusCode = response.statusCode, errorMessage = "这个页面跳转到了空地址")
                }
                if (redirects >= maxRedirects) {
                    return WebReadResult(url = current, statusCode = response.statusCode, errorMessage = "这个页面跳转太多次了")
                }
                val next = runCatching { URI(current).resolve(location).toString() }.getOrNull()
                    ?: return WebReadResult(url = current, errorMessage = "这个地址没法打开")
                if (!isPublicHttpUrl(next)) {
                    return WebReadResult(url = next, errorMessage = "这个地址不能访问，请换成公开网页链接")
                }
                redirects++
                current = next
                continue
            }
            if (response.statusCode !in 200..299) {
                return WebReadResult(
                    url = current,
                    statusCode = response.statusCode,
                    errorMessage = when (response.statusCode) {
                        in setOf(404, 410) -> "这个页面找不到了"
                        in setOf(403, 401) -> "这个页面暂时不让读"
                        else -> "网页暂时打不开，稍后再试"
                    },
                )
            }
            if (response.body.isEmpty()) {
                return WebReadResult(url = current, statusCode = response.statusCode, errorMessage = "这个页面没有内容")
            }
            if (response.body.size > maxBytes) {
                return WebReadResult(url = current, statusCode = response.statusCode, errorMessage = "网页太大了，暂时读不完")
            }
            val decoded = decode(response.body, contentTypeOf(response.headers))
            val title = extractTitle(decoded.text)
            val cleaned = toMarkdown(decoded.text, maxOutputChars)
            if (cleaned.isBlank()) {
                return WebReadResult(url = current, statusCode = response.statusCode, errorMessage = "这个页面里没有能读出的正文")
            }
            return WebReadResult(
                success = true,
                url = current,
                title = title,
                markdown = cleaned,
                encoding = decoded.encoding,
                statusCode = response.statusCode,
            )
        }
    }

    fun fetchUrlToolSchema(): JSONObject = JSONObject()
        .put("type", "function")
        .put("function", JSONObject()
            .put("name", "fetch_url")
            .put("description", "读取公开网页正文，返回干净的标题与摘要，不读取内网或本机地址")
            .put("parameters", JSONObject()
                .put("type", "object")
                .put("properties", JSONObject()
                    .put("url", JSONObject().put("type", "string").put("description", "公开的 http 或 https 网页地址")))
                .put("required", org.json.JSONArray(listOf("url")))))

    private fun decode(body: ByteArray, contentType: String): DecodedText {
        val bom = when {
            body.size >= 3 && body[0] == 0xEF.toByte() && body[1] == 0xBB.toByte() && body[2] == 0xBF.toByte() -> "UTF-8" to 3
            body.size >= 2 && body[0] == 0xFF.toByte() && body[1] == 0xFE.toByte() -> "UTF-16LE" to 2
            body.size >= 2 && body[0] == 0xFE.toByte() && body[1] == 0xFF.toByte() -> "UTF-16BE" to 2
            else -> null to 0
        }
        if (bom.first != null) {
            return DecodedText(String(body, bom.second, body.size - bom.second, Charset.forName(bom.first!!)), bom.first!!)
        }
        val candidates = linkedSetOf<String>()
        CHARSET_REGEX.find(contentType)?.groupValues?.getOrNull(1)?.trim()?.let { candidates += it }
        val head = String(body, 0, minOf(body.size, 4096), Charsets.ISO_8859_1)
        META_CHARSET_REGEX.find(head)?.groupValues?.getOrNull(1)?.trim()?.let { candidates += it }
        candidates += listOf("UTF-8", "GB18030", "GBK")
        candidates.forEach { name ->
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: return@forEach
            val strict = runCatching {
                charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString()
            }.getOrNull()
            if (strict != null && garbleRate(strict) < 0.15) return DecodedText(strict, name.uppercase(Locale.getDefault()))
        }
        return DecodedText(String(body, Charset.forName("GB18030")), "GB18030")
    }

    private fun toMarkdown(html: String, maxChars: Int): String {
        var s = html
        NOISE_BLOCKS.forEach { s = it.replace(s, " ") }
        s = HTML_COMMENT_REGEX.replace(s, " ")
        H1_REGEX.replace(s) { m -> "\n\n# ${m.groupValues[1].trim()}\n\n" }.let { s = it }
        H2_REGEX.replace(s) { m -> "\n\n## ${m.groupValues[1].trim()}\n\n" }.let { s = it }
        H3_REGEX.replace(s) { m -> "\n\n### ${m.groupValues[1].trim()}\n\n" }.let { s = it }
        s = Regex("""(?i)<li\b[^>]*>""").replace(s, "\n- ")
        s = LINE_BREAK_REGEX.replace(s, "\n")
        s = HTML_TAG_REGEX.replace(s, " ")
        s = decodeEntities(s)
        val lines = s.lines()
            .map { it.replace(Regex("""[ \t\u00A0]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
        var out = lines.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
        if (out.length > maxChars) {
            val cut = out.take(maxChars)
            val boundary = maxOf(cut.lastIndexOf('\n'), cut.lastIndexOf('。'), cut.lastIndexOf('，'))
            out = (if (boundary > maxChars * 2 / 3) cut.take(boundary + 1) else cut).trimEnd() + "…"
        }
        return out
    }

    private fun extractTitle(html: String): String {
        val raw = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1) ?: return ""
        return decodeEntities(raw).replace(Regex("""\s+"""), " ").trim().take(80)
    }

    private fun decodeEntities(text: String): String {
        var s = text
        NAMED_ENTITIES.forEach { (entity, value) -> s = s.replace(entity, value) }
        s = DEC_ENTITY.replace(s) { m ->
            runCatching { m.groupValues[1].toInt().toChar().toString() }.getOrDefault(" ")
        }
        s = HEX_ENTITY.replace(s) { m ->
            runCatching { m.groupValues[1].toInt(16).toChar().toString() }.getOrDefault(" ")
        }
        return s
    }

    private fun garbleRate(text: String): Double {
        if (text.isEmpty()) return 1.0
        val bad = text.count { it == '\uFFFD' }
        return bad.toDouble() / text.length
    }

    private fun locationOf(headers: Map<String, List<String>>): String? =
        headers.entries.firstOrNull { it.key.equals("Location", ignoreCase = true) }?.value?.firstOrNull()

    private fun contentTypeOf(headers: Map<String, List<String>>): String =
        headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value?.firstOrNull().orEmpty()

    private data class DecodedText(val text: String, val encoding: String)

    companion object {
        fun isPublicHttpUrl(raw: String): Boolean {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.getDefault()).orEmpty()
            if (scheme != "http" && scheme != "https") return false
            if (uri.userInfo != null) return false
            val host = uri.host?.lowercase(Locale.getDefault())?.trimEnd('.').orEmpty()
            if (host.isEmpty()) return false
            if (host.startsWith("[") && host.endsWith("]")) return false // raw IPv6 literal
            if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
                host.endsWith(".internal") || host == "0.0.0.0" || host == "::1"
            ) return false
            if (!host.contains('.')) return false
            val parts = host.split('.')
            if (parts.last().all { it.isDigit() }) return false
            if (host == "127.0.0.1" || host.startsWith("127.") || host.startsWith("10.") ||
                host.startsWith("192.168.") || host.startsWith("169.254.") || host.startsWith("0.")
            ) return false
            if (host.startsWith("172.") && parts.size >= 2) {
                val second = parts[1].toIntOrNull()
                if (second != null && second in 16..31) return false
            }
            if (host.contains(':')) return false
            val port = uri.port
            return port == -1 || port == 80 || port == 443
        }

        private val CHARSET_REGEX = Regex("""(?i)charset\s*=\s*"?([A-Za-z0-9_\-]+)""")
        private val META_CHARSET_REGEX = Regex("""(?i)(?:charset\s*=\s*|charset=["'])([A-Za-z0-9_\-]+)""")
        private val TITLE_REGEX = Regex("""(?is)<title\b[^>]*>(.*?)</title>""")
        private val DEC_ENTITY = Regex("""&#(\d{1,6});""")
        private val HEX_ENTITY = Regex("""(?i)&#x([0-9A-Fa-f]{1,6});""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val HTML_COMMENT_REGEX = Regex("""(?s)<!--.*?-->""")
        private val LINE_BREAK_REGEX = Regex("""(?i)<(br\s*/?|/p|/div|/li|/tr|/h[1-6]|/article|/section)\b[^>]*>""")
        private val H1_REGEX = Regex("""(?is)<h1\b[^>]*>(.*?)</h1>""")
        private val H2_REGEX = Regex("""(?is)<h2\b[^>]*>(.*?)</h2>""")
        private val H3_REGEX = Regex("""(?is)<h3\b[^>]*>(.*?)</h3>""")
        private val NOISE_BLOCKS = listOf(
            Regex("""(?is)<script\b[^>]*>.*?</script>"""),
            Regex("""(?is)<style\b[^>]*>.*?</style>"""),
            Regex("""(?is)<nav\b[^>]*>.*?</nav>"""),
            Regex("""(?is)<footer\b[^>]*>.*?</footer>"""),
            Regex("""(?is)<noscript\b[^>]*>.*?</noscript>"""),
        )
        private val NAMED_ENTITIES = mapOf(
            "&nbsp;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">",
            "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&mdash;" to "—",
        )
    }
}
