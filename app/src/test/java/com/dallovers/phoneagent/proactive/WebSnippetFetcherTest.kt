package com.dallovers.phoneagent.proactive

import kotlinx.coroutines.runBlocking
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSnippetFetcherTest {
    private val pageHtml = """
        <!DOCTYPE html>
        <html>
        <head>
            <title>关于 2026 年期末考试安排的通知</title>
            <style>body { color: red; }</style>
        </head>
        <body>
            <script>alert('xss')</script>
            <h1>期末考试安排</h1>
            <p>各学院：期末考试定于 2026年12月28日 开始。</p>
            <p>请同学们提前复习 &amp; 带好学生证。</p>
            <!-- hidden comment -->
        </body>
        </html>
    """.trimIndent()

    @Test
    fun extractsHtmlTitleAndPlainText() {
        val snippet = WebSnippetFetcher.parseHtml("https://jwc.example.edu.cn/notice/1", pageHtml)
        assertEquals("关于 2026 年期末考试安排的通知", snippet.title)
        assertTrue(snippet.text.contains("各学院：期末考试定于 2026年12月28日 开始。"))
        assertTrue(snippet.text.contains("提前复习 & 带好学生证"))
        assertFalse(snippet.text.contains("alert"))
        assertFalse(snippet.text.contains("color: red"))
        assertFalse(snippet.text.contains("hidden comment"))
        assertFalse(snippet.truncated)
    }

    @Test
    fun blocksUnsafeUrlsBeforeAnyRequest() {
        var calls = 0
        val transport = WebHttpTransport {
            calls++
            WebHttpResponse(finalUrl = it, statusCode = 200, body = "should not be fetched")
        }
        val unsafe = listOf(
            "http://localhost:8080/admin",
            "http://127.0.0.1/secret",
            "http://10.1.2.3/internal",
            "http://172.20.0.1/internal",
            "http://192.168.1.1/router",
            "http://169.254.169.254/latest/meta-data/",
            "http://100.64.0.1/cgnat",
            "http://[::1]/loopback",
            "http://0.0.0.0/",
            "http://2130706433/",
            "http://intranet/notice",
            "http://metadata.google.internal/",
            "http://user:pass@example.com/notice",
            "file:///etc/passwd",
            "javascript:alert(1)",
        )
        runBlocking {
            unsafe.forEach { url ->
                assertFalse(url, WebSnippetPolicy.isSafePublicUrl(url))
                val result = WebSnippetFetcher.fetch(url, transport)
                assertTrue(url, result is WebFetchResult.Rejected)
            }
        }
        assertEquals(0, calls)
        assertTrue(WebSnippetPolicy.isSafePublicUrl("https://www.example.com/notice?id=1"))
        assertTrue(WebSnippetPolicy.isSafePublicUrl("http://jwc.example.edu.cn/a?b=1"))
    }

    @Test
    fun truncatesHugePagesToFourThousandChars() {
        val html = "<html><head><title>大页面</title></head><body>" +
            (1..600).joinToString("\n") { "<p>第${it}段：" + "公告内容".repeat(12) + "</p>" } +
            "</body></html>"
        val snippet = WebSnippetFetcher.parseHtml("https://example.com/big", html)
        assertEquals(WebSnippetPolicy.MAX_RESPONSE_CHARS, snippet.text.length)
        assertTrue(snippet.truncated)
        assertEquals("大页面", snippet.title)
    }

    @Test
    fun timeoutIsReportedAsFailure() {
        val transport = object : WebHttpTransport {
            override suspend fun get(url: String): WebHttpResponse = throw SocketTimeoutException("Read timed out")
        }
        val result = runBlocking { WebSnippetFetcher.fetch("https://example.com/slow", transport) }
        assertTrue(result is WebFetchResult.Failed)
        assertTrue((result as WebFetchResult.Failed).message.contains("超时"))
    }

    @Test
    fun redirectToInternalAddressIsRejected() {
        val transport = object : WebHttpTransport {
            override suspend fun get(url: String): WebHttpResponse = WebHttpResponse(
                finalUrl = "http://127.0.0.1/admin",
                statusCode = 200,
                body = "<html><body>internal</body></html>",
            )
        }
        val result = runBlocking { WebSnippetFetcher.fetch("https://example.com/redirect", transport) }
        assertEquals(WebFetchResult.Rejected(WebRejectReason.UNSAFE_REDIRECT), result)
    }

    @Test
    fun extractsOnlyPublicUrlsFromFreeText() {
        val text = "请查看 https://jwc.example.edu.cn/notice/2026?id=1 ，也可以参考 http://127.0.0.1/admin 或 ftp://example.com/a 。"
        assertEquals(
            listOf("https://jwc.example.edu.cn/notice/2026?id=1"),
            WebSnippetPolicy.extractUrls(text),
        )
        assertTrue(WebSnippetPolicy.extractUrls("没有链接的普通文本").isEmpty())
    }

    @Test
    fun pageKeyIsStablePerUrl() {
        val a = WebSnippetPolicy.pageKey("https://example.com/notice/1")
        val b = WebSnippetPolicy.pageKey("https://example.com/notice/1")
        val c = WebSnippetPolicy.pageKey("https://example.com/notice/2")
        assertEquals(a, b)
        assertEquals(12, a.length)
        assertTrue(a != c)
    }
}
