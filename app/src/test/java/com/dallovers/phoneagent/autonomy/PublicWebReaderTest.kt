package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/** v15: SSRF-guarded public web reader, encoding detection and Markdown extraction. */
class PublicWebReaderTest {
    private class ScriptedTransport(
        private val responses: Map<String, WebHttpResponse>,
    ) : WebHttpTransport {
        val visited = mutableListOf<String>()
        override fun open(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): WebHttpResponse {
            visited += url
            return responses[url] ?: WebHttpResponse(404)
        }
    }

    private fun htmlResponse(
        html: String,
        charset: String = "UTF-8",
        statusCode: Int = 200,
        location: String? = null,
    ): WebHttpResponse = WebHttpResponse(
        statusCode = statusCode,
        headers = buildMap {
            put("Content-Type", listOf("text/html; charset=$charset"))
            if (location != null) put("Location", listOf(location))
        },
        body = html.toByteArray(Charset.forName(charset)),
    )

    @Test
    fun blocksPrivateAndLocalAddresses() {
        val bad = listOf(
            "http://localhost/a", "http://127.0.0.1/a", "http://127.12.3.4/a",
            "http://[::1]/a", "http://10.0.0.1/a", "http://172.16.0.1/a",
            "http://172.31.255.254/a", "http://192.168.1.1/a", "http://169.254.169.254/latest/meta-data",
            "http://printer.local/a", "http://intranet/a", "https://0.0.0.0/a",
            "http://2130706433/a", "http://safe.example.com@127.0.0.1/a",
        )
        bad.forEach { url ->
            assertFalse("$url 必须被 SSRF 护栏拦截", PublicWebReader.isPublicHttpUrl(url))
        }
    }

    @Test
    fun blocksDangerousSchemesAndNonStandardPorts() {
        listOf("file:///C:/secret.txt", "content://com.android.settings", "ftp://example.com/a",
            "javascript:alert(1)", "https://example.com:8443/a",
        ).forEach { assertFalse("$it 不可访问", PublicWebReader.isPublicHttpUrl(it)) }
    }

    @Test
    fun allowsPublicHttpAndHttpsDomains() {
        assertTrue(PublicWebReader.isPublicHttpUrl("https://example.com/docs"))
        assertTrue(PublicWebReader.isPublicHttpUrl("http://www.example.org:80/a"))
        assertTrue(PublicWebReader.isPublicHttpUrl("https://www.example.org:443/"))
    }

    @Test
    fun privateUrlNeverTouchesTransport() {
        val transport = ScriptedTransport(emptyMap())
        val r = PublicWebReader(transport).fetch("http://127.0.0.1:80/secret")
        assertFalse(r.success)
        assertTrue(r.errorMessage.contains("不能访问"))
        assertTrue(transport.visited.isEmpty())
    }

    @Test
    fun extractsTitleHeadingsAndParagraphsWithoutNoise() {
        val html = """<html><head><title>教务通知</title><style>body{color:red}</style></head><body>
            <nav>首页 菜单</nav><h1>期末考试安排</h1><p>12月28日 10:00 思政考试。</p>
            <script>var token='abc';</script><footer>版权所有</footer><noscript>请开启脚本</noscript>
            </body></html>""".trimIndent()
        val r = PublicWebReader(ScriptedTransport(mapOf("https://example.com/notice" to htmlResponse(html))))
            .fetch("https://example.com/notice")
        assertTrue(r.success)
        assertEquals("教务通知", r.title)
        assertTrue(r.markdown.contains("# 期末考试安排"))
        assertTrue(r.markdown.contains("12月28日 10:00 思政考试"))
        listOf("首页 菜单", "color:red", "var token", "版权所有", "请开启脚本").forEach {
            assertFalse("噪音未清理：$it", r.markdown.contains(it))
        }
    }

    @Test
    fun decodesHtmlEntitiesAndNumericReferences() {
        val html = "<html><title>AM&amp;PM</title><body><p>苹果&nbsp;香蕉&#20013;&#25991;&#x4E2D;</p></body></html>"
        val r = PublicWebReader(ScriptedTransport(mapOf("https://example.com/e" to htmlResponse(html))))
            .fetch("https://example.com/e")
        assertEquals("AM&PM", r.title)
        assertTrue(r.markdown.contains("苹果 香蕉中文中"))
    }

    @Test
    fun decodesGbkChinesePage() {
        val html = "<html><head><meta charset=\"gbk\"><title>中文页</title></head><body><p>选课通知已发布</p></body></html>"
        val body = html.toByteArray(Charset.forName("GBK"))
        val response = WebHttpResponse(200, mapOf("Content-Type" to listOf("text/html")), body)
        val r = PublicWebReader(ScriptedTransport(mapOf("https://example.com/gbk" to response)))
            .fetch("https://example.com/gbk")
        assertTrue(r.success)
        assertTrue("编码应识别为 GBK 系：${r.encoding}", r.encoding in setOf("GBK", "GB18030"))
        assertTrue(r.markdown.contains("选课通知已发布"))
    }

    @Test
    fun followsSafeRedirectAndRechecksSsrfOnEachHop() {
        val responses = mapOf(
            "https://example.com/start" to htmlResponse("", statusCode = 302, location = "/next"),
            "https://example.com/next" to htmlResponse("<html><title>正常页</title><body><p>正文内容</p></body></html>"),
        )
        val transport = ScriptedTransport(responses)
        val r = PublicWebReader(transport).fetch("https://example.com/start")
        assertTrue(r.success)
        assertEquals("https://example.com/next", r.url)
        assertEquals(listOf("https://example.com/start", "https://example.com/next"), transport.visited)
    }

    @Test
    fun blocksRedirectHijackToPrivateNetwork() {
        val responses = mapOf(
            "https://example.com/start" to htmlResponse("", statusCode = 302, location = "http://169.254.169.254/latest"),
        )
        val transport = ScriptedTransport(responses)
        val r = PublicWebReader(transport).fetch("https://example.com/start")
        assertFalse(r.success)
        assertEquals(1, transport.visited.size)
        assertTrue(r.errorMessage.contains("不能访问"))
    }

    @Test
    fun blocksExcessiveRedirects() {
        val responses = (1..5).associate { i ->
            "https://example.com/hop$i" to htmlResponse("", statusCode = 302, location = "/hop${i + 1}")
        }
        val r = PublicWebReader(ScriptedTransport(responses)).fetch("https://example.com/hop1")
        assertFalse(r.success)
        assertTrue(r.errorMessage.contains("跳转太多"))
    }

    @Test
    fun rejectsOversizedResponse() {
        val huge = "<p>" + "字".repeat(1_600_000) + "</p>"
        val r = PublicWebReader(
            ScriptedTransport(mapOf("https://example.com/big" to htmlResponse(huge))),
            maxBytes = 1_500_000,
        ).fetch("https://example.com/big")
        assertFalse(r.success)
        assertTrue(r.errorMessage.contains("太大"))
    }

    @Test
    fun httpErrorsGiveNaturalChineseReasons() {
        val transport = ScriptedTransport(mapOf(
            "https://example.com/404" to htmlResponse("", statusCode = 404),
            "https://example.com/403" to htmlResponse("", statusCode = 403),
        ))
        val reader = PublicWebReader(transport)
        assertTrue(reader.fetch("https://example.com/404").errorMessage.contains("找不到"))
        assertTrue(reader.fetch("https://example.com/403").errorMessage.contains("不让读"))
    }

    @Test
    fun trimsLongArticleWithin6000Chars() {
        val html = "<html><body><p>" + "这是一段正文。".repeat(2000) + "</p></body></html>"
        val r = PublicWebReader(ScriptedTransport(mapOf("https://example.com/long" to htmlResponse(html))), maxOutputChars = 6000)
            .fetch("https://example.com/long")
        assertTrue(r.success)
        assertTrue(r.markdown.length <= 6001)
        assertTrue(r.markdown.endsWith("…"))
    }

    @Test
    fun exposesFetchUrlToolSchema() {
        val schema = PublicWebReader().fetchUrlToolSchema()
        val fn = schema.getJSONObject("function")
        assertEquals("fetch_url", fn.getString("name"))
        assertEquals("function", schema.getString("type"))
        assertEquals("string", fn.getJSONObject("parameters").getJSONObject("properties").getJSONObject("url").getString("type"))
    }
}
