package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ModelSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Exercises [ProactiveNarrator] against a throwaway loopback HTTP server, so the real
 * request shape (endpoint joining, bearer header, non-stream body) and every graceful
 * fallback path are covered without any network or model key.
 */
class ProactiveNarratorHttpTest {
    private data class CapturedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class MockServer(
        private val status: Int,
        private val responseBody: String,
    ) : Closeable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val captured = CopyOnWriteArrayList<CapturedRequest>()
        private val worker = Thread({
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = socket.getInputStream()
                        val headBytes = ArrayList<Byte>()
                        while (headBytes.size < 65_536) {
                            val b = input.read()
                            if (b < 0) break
                            headBytes.add(b.toByte())
                            val n = headBytes.size
                            if (n >= 4 &&
                                headBytes[n - 4] == '\r'.code.toByte() &&
                                headBytes[n - 3] == '\n'.code.toByte() &&
                                headBytes[n - 2] == '\r'.code.toByte() &&
                                headBytes[n - 1] == '\n'.code.toByte()
                            ) break
                        }
                        val lines = String(headBytes.toByteArray(), Charsets.ISO_8859_1)
                            .split("\r\n")
                            .filter { it.isNotEmpty() }
                        val requestLine = lines.firstOrNull().orEmpty().split(" ")
                        val headers = lines.drop(1).mapNotNull { line ->
                            val idx = line.indexOf(':')
                            if (idx <= 0) null
                            else line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
                        }.toMap()
                        val length = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(length)
                        var read = 0
                        while (read < length) {
                            val n = input.read(bodyBytes, read, length - read)
                            if (n < 0) break
                            read += n
                        }
                        captured += CapturedRequest(
                            method = requestLine.getOrElse(0) { "" },
                            path = requestLine.getOrElse(1) { "" },
                            headers = headers,
                            body = String(bodyBytes, 0, read, Charsets.UTF_8),
                        )
                        val payload = responseBody.toByteArray(Charsets.UTF_8)
                        val reason = if (status == 200) "OK" else "Error"
                        val out = socket.getOutputStream()
                        out.write(
                            ("HTTP/1.1 $status $reason\r\n" +
                                "Content-Type: application/json; charset=utf-8\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Connection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
                        )
                        out.write(payload)
                        out.flush()
                    }
                }
            }
        }, "proactive-narrator-mock").apply { isDaemon = true; start() }

        fun firstRequest(timeoutMs: Long = 5_000L): CapturedRequest {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (captured.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
            return captured.firstOrNull() ?: error("mock server received no request")
        }

        override fun close() {
            runCatching { server.close() }
        }
    }

    private fun completion(content: String): String = JSONObject()
        .put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))))
        .toString()

    private fun settings(port: Int) = ModelSettings(
        endpoint = "http://127.0.0.1:$port/v1",
        model = "deepseek-flash",
        apiKey = "test-key",
        thinking = false,
    )

    private fun proposal() = ProactiveProposal(
        id = "p-http",
        source = SignalSource.NOTIFICATION,
        sourceLabel = "学习通",
        title = "作业提醒",
        summary = "学习通发来作业提醒",
        recommendedPrompt = "帮我理一理",
        situation = "学习通发来作业提醒",
        assistantPitch = "我可以帮你整理要点",
        contextSummary = "《数据结构》实验三 12月25日 23:59 截止",
        conversationSeed = "学习通：实验三 12月25日 23:59 截止",
        sourceApp = "com.chaoxing.mobile",
        conversationKey = "com.chaoxing.mobile|作业提醒",
    )

    private fun record(app: String, title: String, text: String, at: Long) = NotificationRecord(
        id = "r-$at",
        packageName = "pkg",
        appLabel = app,
        threadLabel = title,
        threadKey = ProactiveSignalPolicy.threadKey("pkg", title),
        title = title,
        text = text,
        postedAt = at,
    )

    @Test
    fun narrateSendsOpenAiCompatibleRequestAndParsesRewrite() {
        val modelContent = """
            {"situation":"模型改写的情境","assistantPitch":"模型改写的建议",
             "actions":[{"label":"理一理","prompt":"帮我整理这些消息","kind":"chat"},
                        {"label":"记日历","prompt":"帮我记进日历","kind":"calendar"}]}
        """.trimIndent()
        MockServer(200, completion(modelContent)).use { mock ->
            val narrated = runBlocking { ProactiveNarrator().narrate(settings(mock.port), proposal()) }
            assertNotNull(narrated)
            assertEquals("模型改写的情境", narrated!!.situation)
            assertEquals("模型改写的建议", narrated.assistantPitch)
            assertEquals(2, narrated.actions.size)
            assertEquals(ProposalActionOption.KIND_CALENDAR, narrated.actions[1].kind)

            val request = mock.firstRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer test-key", request.headers["authorization"])
            val body = JSONObject(request.body)
            assertEquals("deepseek-flash", body.getString("model"))
            assertFalse(body.getBoolean("stream"))
            assertEquals(500, body.getInt("max_tokens"))
            val messages = body.getJSONArray("messages")
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            val user = messages.getJSONObject(1).getString("content")
            assertTrue(user.contains("实验三 12月25日 23:59 截止"))
            assertTrue(user.contains("来源：学习通"))
        }
    }

    @Test
    fun endpointAlreadyEndingWithChatCompletionsIsNotDoubled() {
        MockServer(200, completion("{\"situation\":\"ok\",\"assistantPitch\":\"可以\"}")).use { mock ->
            val base = settings(mock.port)
            val endpoint = base.copy(endpoint = "http://127.0.0.1:${mock.port}/v1/chat/completions")
            val narrated = runBlocking { ProactiveNarrator().narrate(endpoint, proposal()) }
            assertNotNull(narrated)
            assertEquals("/v1/chat/completions", mock.firstRequest().path)
        }
    }

    @Test
    fun summarizeUsesTodayRecordsAndReturnsModelSummary() {
        val base = 1_800_000_000_000L
        MockServer(200, completion("今天共 2 条通知，主要来自学习通。\n要留意的事：实验三 12 月 25 日截止。")).use { mock ->
            val records = listOf(
                record("学习通", "作业提醒", "实验三 12月25日 23:59 截止", base),
                record("微信", "妈妈", "晚上回来吃饭吗", base - 60_000L),
            )
            val summary = runBlocking { ProactiveNarrator().summarize(settings(mock.port), records, base) }
            assertNotNull(summary)
            assertTrue(summary!!.contains("要留意的事"))
            val body = JSONObject(mock.firstRequest().body)
            val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
            assertTrue(user.contains("【学习通】"))
            assertTrue(user.contains("晚上回来吃饭吗"))
            assertEquals(600, body.getInt("max_tokens"))
        }
    }

    @Test
    fun httpErrorDegradesToNull() {
        MockServer(500, "{\"error\":\"boom\"}").use { mock ->
            val narrator = ProactiveNarrator()
            assertNull(runBlocking { narrator.narrate(settings(mock.port), proposal()) })
            // The summary path returns null so the UI falls back to the local summary.
            assertNull(runBlocking { narrator.summarize(settings(mock.port), listOf(record("微信", "妈妈", "吃饭", 1L)), 1_000L) })
            mock.firstRequest()
        }
    }

    @Test
    fun malformedHttpOrModelContentDegradesToNull() {
        MockServer(200, "not json at all").use { mock ->
            assertNull(runBlocking { ProactiveNarrator().narrate(settings(mock.port), proposal()) })
            mock.firstRequest()
        }
        MockServer(200, completion("抱歉，我无法完成这个请求")).use { mock ->
            assertNull(runBlocking { ProactiveNarrator().narrate(settings(mock.port), proposal()) })
            mock.firstRequest()
        }
        MockServer(200, "{\"choices\":[]}").use { mock ->
            assertNull(runBlocking { ProactiveNarrator().narrate(settings(mock.port), proposal()) })
            mock.firstRequest()
        }
    }

    @Test
    fun unreachableEndpointDegradesToNull() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val result = runBlocking { ProactiveNarrator().narrate(settings(port), proposal()) }
        assertNull(result)
    }

    @Test
    fun emptyRecordsSummarySkipsNetworkEntirely() {
        // No server at all: an empty day returns the deterministic local summary, never null.
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val summary = runBlocking { ProactiveNarrator().summarize(settings(port), emptyList(), 1_000L) }
        assertNotNull(summary)
        assertTrue(summary!!.contains("还没有记录到通知"))
    }
}
