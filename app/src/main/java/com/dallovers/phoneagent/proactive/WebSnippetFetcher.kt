package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure URL / HTML policy shared by the web fetcher and the owner's announcement subscriptions.
 *
 * Everything here is deterministic and JVM-testable: link extraction from notification / SMS
 * text, SSRF guards (loopback / private / link-local / metadata / single-label hosts) and HTML
 * -> plain text digest extraction (<= 4000 chars).
 */
object WebSnippetPolicy {
    /** The snippet handed to the proactive pipeline is capped at this many characters. */
    const val MAX_RESPONSE_CHARS = 4000

    /** Connect + read timeout per request. */
    const val TIMEOUT_MS = 8000L

    /** Hard cap on downloaded bytes so a huge page can never exhaust memory. */
    const val MAX_BODY_BYTES = 512 * 1024

    const val MAX_REDIRECTS = 3
    const val MAX_URL_CHARS = 600

    private val URL_REGEX = Regex("https?://[^\\s，。；、）)】\\]\"'<>]+", RegexOption.IGNORE_CASE)
    private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '。', '，', '；', '：', '！', '？', '”', '』', '》')
    private val HOSTNAME = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /** Stable proposal / signal id for one URL (first 12 hex chars of its SHA-256). */
    fun pageKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(12)
    }

    /** Extracts every valid public http(s) URL from free text, de-duplicated in order. */
    fun extractUrls(text: String): List<String> = URL_REGEX.findAll(text)
        .map { trimTrailing(it.value) }
        .filter { isSafePublicUrl(it) }
        .map { it.trim() }
        .distinct()
        .toList()

    private fun trimTrailing(raw: String): String = raw.trimEnd(*TRAILING)

    /**
     * True only when [raw] is an http(s) URL whose host is a public internet address.
     * Blocks loopback, RFC1918 private ranges, link-local / cloud metadata, CGNAT,
     * multicast / reserved ranges, IPv6 loopback / ULA / link-local, single-label hosts
     * and numeric-obfuscated IP literals.
     */
    fun isSafePublicUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_CHARS) return false
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (!uri.userInfo.isNullOrBlank()) return false
        val port = uri.port
        if (port != -1 && port !in 1..65535) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        return isPublicHost(host)
    }

    fun isPublicHost(hostRaw: String): Boolean {
        val host = hostRaw.lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            host.endsWith(".internal") || host.endsWith(".lan") || host.endsWith(".home.arpa")
        ) {
            return false
        }
        if (host.startsWith("[") || host.contains(':')) {
            return isPublicIpv6(host.removePrefix("[").removeSuffix("]"))
        }
        val v4 = IPV4.matchEntire(host)
        if (v4 != null) {
            val parts = v4.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
            if (parts.any { it > 255 }) return false
            return isPublicIpv4(parts[0], parts[1], parts[2], parts[3])
        }
        // Decimal / octal / hex single-number hosts resolve to IPv4 literals (e.g. 2130706433).
        if (host.all { it.isDigit() || it == '.' }) return false
        if (host.contains("0x")) return false
        // Single-label names (intranet, metadata, ...) never reach the public internet.
        if (!HOSTNAME.matches(host)) return false
        val tld = host.substringAfterLast('.')
        return tld.length >= 2 && tld.all { it.isLetter() }
    }

    private fun isPublicIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
        if (d < 0 || d > 255) return false
        if (a == 0 || a == 10 || a == 127) return false
        if (a >= 224) return false
        if (a == 100 && b in 64..127) return false // CGNAT
        if (a == 169 && b == 254) return false // link-local / cloud metadata
        if (a == 172 && b in 16..31) return false
        if (a == 192 && b == 168) return false
        if (a == 192 && b == 0 && (c == 0 || c == 2)) return false
        if (a == 198 && b in 18..19) return false // benchmark
        if (a == 198 && b == 51 && c == 100) return false
        if (a == 203 && b == 0 && c == 113) return false
        if (a == 255 && b == 255 && c == 255 && d == 255) return false
        return true
    }

    private fun isPublicIpv6(raw: String): Boolean {
        val host = raw.lowercase(Locale.ROOT)
        if (host.isEmpty()) return false
        if (host == "::" || host == "::1") return false
        if (host.startsWith("::ffff:")) {
            // IPv4-mapped address: only public IPv4 is allowed.
            val mapped = host.removePrefix("::ffff:")
            val v4 = IPV4.matchEntire(mapped) ?: return false
            val parts = v4.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
            return parts.none { it > 255 } && isPublicIpv4(parts[0], parts[1], parts[2], parts[3])
        }
        if (host.startsWith("fc") || host.startsWith("fd")) return false // ULA fc00::/7
        if (host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") || host.startsWith("feb")) return false
        if (host.startsWith("ff")) return false // multicast
        if (host.startsWith("64:ff9b:")) return false // NAT64
        return host.any { it == ':' }
    }
}

/** One fetched public page, already reduced to its title + plain text digest. */
data class WebSnippet(
    val url: String,
    val title: String,
    val text: String,
    val truncated: Boolean = false,
)

enum class WebRejectReason(val label: String) {
    INVALID_URL("网址格式不合法"),
    UNSAFE_ADDRESS("只能抓取公网 http/https 地址"),
    UNSAFE_REDIRECT("跳转到了不安全的地址，已停止"),
}

sealed interface WebFetchResult {
    data class Success(val snippet: WebSnippet) : WebFetchResult
    data class Rejected(val reason: WebRejectReason) : WebFetchResult
    data class Failed(val message: String) : WebFetchResult
}

/** Outcome of one raw HTTP GET (kept free of Android types so tests can fake it). */
data class WebHttpResponse(
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String = "",
    val body: String = "",
)

class UnsafeRedirectException : IOException("redirect to an unsafe address")

fun interface WebHttpTransport {
    @Throws(IOException::class)
    suspend fun get(url: String): WebHttpResponse
}

/**
 * Read-only web page fetcher for announcement subscriptions and links found in
 * notifications / SMS. Never executes scripts, never sends cookies or credentials, refuses
 * non-public hosts before any socket is opened and re-validates every redirect target.
 */
object WebSnippetFetcher {
    suspend fun fetch(url: String, transport: WebHttpTransport = UrlConnectionTransport): WebFetchResult {
        val clean = url.trim()
        if (!WebSnippetPolicy.isSafePublicUrl(clean)) {
            val scheme = runCatching { URI(clean).scheme?.lowercase(Locale.ROOT) }.getOrNull()
            return WebFetchResult.Rejected(
                if (scheme == "http" || scheme == "https") WebRejectReason.UNSAFE_ADDRESS else WebRejectReason.INVALID_URL,
            )
        }
        val response = try {
            transport.get(clean)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unsafe: UnsafeRedirectException) {
            return WebFetchResult.Rejected(WebRejectReason.UNSAFE_REDIRECT)
        } catch (timeout: SocketTimeoutException) {
            return WebFetchResult.Failed("抓取超时（${WebSnippetPolicy.TIMEOUT_MS / 1000} 秒）")
        } catch (error: Exception) {
            if (error is InterruptedException) throw error
            val message = error.message.orEmpty()
            val timedOut = message.contains("timed out", true) || message.contains("timeout", true) || message.contains("超时")
            return WebFetchResult.Failed(
                if (timedOut) "抓取超时（${WebSnippetPolicy.TIMEOUT_MS / 1000} 秒）"
                else "抓取失败：${message.take(80).ifBlank { "网络不可用" }}",
            )
        }
        if (!WebSnippetPolicy.isSafePublicUrl(response.finalUrl)) {
            return WebFetchResult.Rejected(WebRejectReason.UNSAFE_REDIRECT)
        }
        if (response.statusCode !in 200..299) {
            return WebFetchResult.Failed("目标页面返回 HTTP ${response.statusCode}")
        }
        return WebFetchResult.Success(parseHtml(response.finalUrl, response.body))
    }

    /** Extracts `<title>` (fallback: first text line) plus a plain-text digest <= 4000 chars. */
    fun parseHtml(url: String, html: String, maxChars: Int = WebSnippetPolicy.MAX_RESPONSE_CHARS): WebSnippet {
        val text = htmlToText(html)
        val rawTitle = TITLE.find(html)?.groupValues?.get(1)?.let { htmlToText(it) }
            ?.replace('\n', ' ')?.trim().orEmpty()
        val title = rawTitle.ifBlank {
            text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        }.take(120)
        val truncated = text.length > maxChars
        return WebSnippet(url = url, title = title, text = text.take(maxChars), truncated = truncated)
    }

    fun htmlToText(html: String): String {
        if (html.isBlank()) return ""
        // Prefer semantic main/article region first so VitePress/Docusaurus/portal navbars & theme toggles are skipped.
        val focused = extractMainRegion(html) ?: html
        val primary = stripHtmlToCleanLines(focused)
        val lines = if (primary.length >= 60 || focused === html) primary else stripHtmlToCleanLines(html)
        return lines
    }

    /** Picks a natural human-readable summary sentence from extracted webpage lines, skipping leftover nav noise. */
    fun extractHumanSummary(text: String, maxChars: Int = 140): String {
        val candidates = text.lines()
            .map { it.trim() }
            .filter { it.length >= 12 && !isUiChromeLine(it) }
        val joined = candidates.take(3).joinToString("；")
        if (joined.isBlank()) return text.replace('\n', ' ').trim().take(maxChars)
        return if (joined.length <= maxChars) joined else joined.take(maxChars - 1).trimEnd('，', '、', '：', '；', '(', '（') + "…"
    }

    private fun extractMainRegion(html: String): String? {
        val article = ARTICLE_REGION.find(html)?.groupValues?.get(1)
        if (!article.isNullOrBlank() && stripHtmlToCleanLines(article).length >= 60) return article
        val main = MAIN_REGION.find(html)?.groupValues?.get(1)
        if (!main.isNullOrBlank() && stripHtmlToCleanLines(main).length >= 60) return main
        return null
    }

    private fun stripHtmlToCleanLines(raw: String): String {
        var value = raw
        REMOVE_BLOCKS.forEach { regex -> value = regex.replace(value, " ") }
        value = BLOCK_BREAK.replace(value, "\n")
        value = ANY_TAG.replace(value, " ")
        value = decodeEntities(value)
        value = value.replace('\u00a0', ' ')
        value = INLINE_SPACES.replace(value, " ")
        return value.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isUiChromeLine(it) }
            .joinToString("\n")
            .trim()
    }

    private fun isUiChromeLine(line: String): Boolean {
        val lower = line.lowercase(Locale.ROOT)
        if (UI_CHROME_EXACT.any { lower == it }) return true
        if (line.length <= 45 && UI_CHROME_HINTS.any { lower.contains(it) }) return true
        return false
    }

    fun decodeEntities(input: String): String {
        var value = NUMERIC_ENTITY.replace(input) { match ->
            val code = match.groupValues[1].toIntOrNull(16) ?: match.groupValues[1].toIntOrNull() ?: return@replace match.value
            if (code in 1..0x10FFFF) String(Character.toChars(code)) else match.value
        }
        NamedEntities.forEach { (entity, replacement) -> value = value.replace(entity, replacement) }
        return value
    }

    private val NamedEntities: List<Pair<String, String>> = listOf(
        "&nbsp;" to " ",
        "&quot;" to "\"",
        "&#39;" to "'",
        "&apos;" to "'",
        "&lt;" to "<",
        "&gt;" to ">",
        "&mdash;" to "—",
        "&ndash;" to "–",
        "&hellip;" to "…",
        "&ldquo;" to "“",
        "&rdquo;" to "”",
        "&lsquo;" to "‘",
        "&rsquo;" to "’",
        "&copy;" to "©",
        "&reg;" to "®",
        "&trade;" to "™",
        "&middot;" to "·",
        "&amp;" to "&",
    )

    private val NUMERIC_ENTITY = Regex("&#(x?[0-9a-fA-F]+);")
    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ARTICLE_REGION = Regex("<article\\b[^>]*>(.*?)</article\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val MAIN_REGION = Regex("<main\\b[^>]*>(.*?)</main\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val UI_CHROME_EXACT = setOf(
        "跳转到内容", "skip to content", "搜索", "search", "取消", "cancel",
        "深色", "浅色", "自动", "选择主题", "返回顶部", "目录", "on this page", "menu", "外观",
    )
    private val UI_CHROME_HINTS = listOf(
        "ctrl k", "ctrl+k", "⌘k", "跳转到内容", "skip to content", "选择主题", "深色 浅色",
    )
    private val REMOVE_BLOCKS = listOf(
        Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL),
        Regex("<script\\b[^>]*>.*?</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<style\\b[^>]*>.*?</style\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<noscript\\b[^>]*>.*?</noscript\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<svg\\b[^>]*>.*?</svg\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<nav\\b[^>]*>.*?</nav\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<aside\\b[^>]*>.*?</aside\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<header\\b[^>]*>.*?</header\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<footer\\b[^>]*>.*?</footer\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
        Regex("<head\\b[^>]*>.*?</head\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
    )
    private val BLOCK_BREAK = Regex(
        "</?(?:p|div|br|hr|li|ul|ol|dl|dt|dd|tr|td|th|table|tbody|thead|section|article|header|footer|aside|main|nav|blockquote|pre|h[1-6]|title)\\b[^>]*>",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG = Regex("<[^>]{0,4000}>")
    private val INLINE_SPACES = Regex("[ \\t\\x0B\\f\\r]+")
}

/**
 * Default read-only transport: plain HTTP GET on [Dispatchers.IO], manual redirect handling
 * (max 3 hops, every hop must stay on a public address), connect/read timeout 8 s and a
 * hard byte cap at [WebSnippetPolicy.MAX_BODY_BYTES].
 */
object UrlConnectionTransport : WebHttpTransport {
    override suspend fun get(url: String): WebHttpResponse = withContext(Dispatchers.IO) {
        var current = url
        var hops = 0
        while (true) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = WebSnippetPolicy.TIMEOUT_MS.toInt()
                readTimeout = WebSnippetPolicy.TIMEOUT_MS.toInt()
                useCaches = false
                setRequestProperty("User-Agent", "VelaProactiveReader/1.0 (Android; read-only)")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
                setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank() || hops >= WebSnippetPolicy.MAX_REDIRECTS) {
                        throw IOException("重定向次数过多")
                    }
                    val target = runCatching { URI(current).resolve(location.trim()).toString() }.getOrNull()
                        ?: throw IOException("重定向地址不合法")
                    if (!WebSnippetPolicy.isSafePublicUrl(target)) throw UnsafeRedirectException()
                    current = target
                    hops++
                    continue
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                val contentType = connection.contentType.orEmpty()
                val bytes = connection.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var total = 0
                    while (total < WebSnippetPolicy.MAX_BODY_BYTES) {
                        val read = input.read(buffer, 0, minOf(buffer.size, WebSnippetPolicy.MAX_BODY_BYTES - total))
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
                return@withContext WebHttpResponse(
                    finalUrl = current,
                    statusCode = code,
                    contentType = contentType,
                    body = String(bytes, charsetOf(contentType)),
                )
            } finally {
                connection.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        WebHttpResponse(current, 0, "", "")
    }

    private fun charsetOf(contentType: String): Charset {
        val match = Regex("charset\\s*=\\s*\"?([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE).find(contentType)
        val name = match?.groupValues?.getOrNull(1).orEmpty()
        if (name.isNotBlank()) {
            val charset = runCatching { Charset.forName(name) }.getOrNull()
            if (charset != null) return charset
        }
        return Charsets.UTF_8
    }
}
