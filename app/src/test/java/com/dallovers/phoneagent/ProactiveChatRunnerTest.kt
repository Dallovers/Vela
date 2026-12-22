package com.dallovers.phoneagent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProactiveChatRunnerTest {
    private val settings = ModelSettings(
        endpoint = "https://api.deepseek.com/v1",
        model = "deepseek-chat",
        apiKey = "test-key",
    )

    private class FakeTools(
        private val handler: (String, JSONObject) -> JSONObject = { _, _ -> JSONObject().put("ok", true) },
    ) : FileTools {
        override val description = "fake file tools"
        val calls = mutableListOf<Pair<String, JSONObject>>()

        override fun execute(name: String, args: JSONObject): JSONObject = handler(name, args)

        override suspend fun executeAsync(name: String, args: JSONObject): JSONObject {
            calls += name to args
            return handler(name, args)
        }
    }

    private fun outcome(
        text: String = "",
        calls: List<ProactiveStreamToolCall> = emptyList(),
        finish: String = "stop",
    ) = ProactiveStreamOutcome(text = text, toolCalls = calls, finishReason = finish)

    private fun call(name: String, args: String, id: String = "call_1") =
        ProactiveStreamToolCall(id = id, name = name, arguments = args)

    private fun initialMessages(text: String = "帮我看看作业") = JSONArray().put(
        JSONObject().put("role", "user").put("content", text),
    )

    @Test
    fun plainTextReplyIsReturnedAndDeltasArriveCumulatively() = runBlocking {
        val deltas = mutableListOf<String>()
        val bodies = mutableListOf<JSONObject>()
        val runner = ProactiveChatRunner { _, body, onDelta ->
            bodies += body
            onDelta("好的，")
            onDelta("好的，已经帮你理好了")
            outcome(text = "好的，已经帮你理好了")
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val result = runner.run(initialMessages(), settings, FakeTools(), { deltas += it }, { steps += it })
        assertEquals("好的，已经帮你理好了", result)
        assertEquals(listOf("好的，", "好的，已经帮你理好了"), deltas)
        assertTrue(steps.isEmpty())
        assertEquals(1, bodies.size)
        assertTrue(bodies[0].getBoolean("stream"))
        assertEquals("deepseek-chat", bodies[0].getString("model"))
        assertEquals(8192, bodies[0].getInt("max_tokens"))
        assertEquals("auto", bodies[0].getString("tool_choice"))
        assertEquals(5, bodies[0].getJSONArray("tools").length())
    }

    @Test
    fun runnerOmitsToolSchemaWhenToolsAreNull() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += body
            outcome(text = "纯聊天回复")
        }
        val result = runner.run(initialMessages(), settings, null, {}, {})
        assertEquals("纯聊天回复", result)
        assertFalse(bodies[0].has("tools"))
        assertFalse(bodies[0].has("tool_choice"))
    }

    @Test
    fun lengthFinishReturnsPartialText() = runBlocking {
        val runner = ProactiveChatRunner { _, _, _ -> outcome(text = "写到一半", finish = "length") }
        assertEquals("写到一半", runner.run(initialMessages(), settings, null, {}, {}))
    }

    @Test
    fun unexpectedFinishReasonWithoutStopFails() = runBlocking {
        val runner = ProactiveChatRunner { _, _, _ -> outcome(text = "半截", finish = "content_filter") }
        try {
            runner.run(initialMessages(), settings, null, {}, {})
            fail("应当抛出异常")
        } catch (error: IllegalArgumentException) {
            assertEquals("回复未完整结束，请重试", error.message)
        }
    }

    @Test
    fun emptyTextReplyFails() = runBlocking {
        val runner = ProactiveChatRunner { _, _, _ -> outcome(text = "   ", finish = "stop") }
        try {
            runner.run(initialMessages(), settings, null, {}, {})
            fail("应当抛出异常")
        } catch (error: IllegalArgumentException) {
            assertEquals("回复未完整结束，请重试", error.message)
        }
    }

    @Test
    fun toolCallsExecuteFileToolsAndFeedResultsBack() = runBlocking {
        val tools = FakeTools { name, args ->
            if (name == "read_text") {
                JSONObject().put("ok", true).put("path", args.getString("path")).put("content", "第三章习题")
            } else {
                JSONObject().put("ok", false).put("message", "未知工具")
            }
        }
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("read_text", """{"path":"workspace/作业.txt"}""")), finish = "tool_calls"),
                outcome(text = "读到了，**第三章习题** 已经帮你整理好"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(initialMessages(), settings, tools, {}, { steps += it })
        assertEquals("读到了，**第三章习题** 已经帮你整理好", answer)
        assertEquals(1, tools.calls.size)
        assertEquals("read_text", tools.calls[0].first)
        assertEquals("workspace/作业.txt", tools.calls[0].second.getString("path"))
        assertEquals(1, steps.size)
        assertEquals("read_text", steps[0].name)
        assertEquals("读取 workspace/作业.txt", steps[0].label)
        assertEquals("workspace/作业.txt", steps[0].path)
        assertTrue(steps[0].done && steps[0].ok)

        assertEquals(2, bodies.size)
        val secondMessages = bodies[1].getJSONArray("messages")
        assertEquals(3, secondMessages.length())
        val assistant = secondMessages.getJSONObject(1)
        assertEquals("assistant", assistant.getString("role"))
        assertTrue(assistant.isNull("content"))
        assertEquals("read_text", assistant.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))
        val toolMessage = secondMessages.getJSONObject(2)
        assertEquals("tool", toolMessage.getString("role"))
        assertEquals("call_1", toolMessage.getString("tool_call_id"))
        assertEquals("第三章习题", JSONObject(toolMessage.getString("content")).getString("content"))
        assertTrue(bodies[1].has("tools"))
    }

    @Test
    fun rejectedWriteIsReportedAsNotWrittenAndModelContinues() = runBlocking {
        val tools = FakeTools { name, _ ->
            if (name == "write_text") {
                JSONObject().put("ok", false).put("message", "用户拒绝写入")
            } else {
                JSONObject().put("ok", true)
            }
        }
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(
                    calls = listOf(call("write_text", """{"path":"workspace/计划.md","text":"明天 8 点"}""")),
                    finish = "tool_calls",
                ),
                outcome(text = "好的，那我不写入了，**计划**保留给你自己决定。"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(initialMessages(), settings, tools, {}, { steps += it })
        assertTrue(answer.contains("那我不写入了"))
        assertEquals("write_text", tools.calls.single().first)
        val step = steps.single()
        assertEquals("未写入 workspace/计划.md", step.label)
        assertFalse(step.ok)
        val toolContent = bodies[1].getJSONArray("messages").getJSONObject(2).getString("content")
        assertTrue(toolContent.contains("用户拒绝写入"))
        assertFalse(JSONObject(toolContent).getBoolean("ok"))
    }

    @Test
    fun approvedWriteIsReportedAsWritten() = runBlocking {
        val tools = FakeTools { _, args ->
            JSONObject().put("ok", true).put("approved", true).put("path", args.getString("path"))
        }
        val script = ArrayDeque(
            listOf(
                outcome(
                    calls = listOf(
                        call("write_text", """{"path":"workspace/计划.md","text":"明天 8 点"}""", id = "c1"),
                        call("edit_text", """{"path":"workspace/计划.md","old":"8 点","new":"9 点"}""", id = "c2"),
                    ),
                    finish = "tool_calls",
                ),
                outcome(text = "已经帮你写好了 `计划.md`"),
            ),
        )
        val bodies = mutableListOf<JSONObject>()
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(initialMessages(), settings, tools, {}, { steps += it })
        assertEquals("已经帮你写好了 `计划.md`", answer)
        assertEquals(listOf("write_text", "edit_text"), tools.calls.map { it.first })
        assertEquals(listOf("写入 workspace/计划.md", "修改 workspace/计划.md"), steps.map { it.label })
        assertTrue(steps.all { it.ok && it.done })
        val toolMessages = bodies[1].getJSONArray("messages")
        assertEquals(4, toolMessages.length())
        assertEquals("c1", toolMessages.getJSONObject(2).getString("tool_call_id"))
        assertEquals("c2", toolMessages.getJSONObject(3).getString("tool_call_id"))
        assertTrue(JSONObject(toolMessages.getJSONObject(2).getString("content")).getBoolean("approved"))
    }

    @Test
    fun toolExceptionsBecomeErrorResultsInsteadOfCrashing() = runBlocking {
        val tools = object : FileTools {
            override val description = "throwing tools"
            override fun execute(name: String, args: JSONObject): JSONObject = error("不应走到同步路径")
            override suspend fun executeAsync(name: String, args: JSONObject): JSONObject = throw IllegalStateException("磁盘已满")
        }
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("read_file", """{"path":"workspace/a.pdf"}""")), finish = "tool_calls"),
                outcome(text = "读取失败了，磁盘空间不够"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(initialMessages(), settings, tools, {}, { steps += it })
        assertEquals("读取失败了，磁盘空间不够", answer)
        val step = steps.single()
        assertEquals("读取 workspace/a.pdf", step.label)
        assertFalse(step.ok)
        val toolContent = JSONObject(bodies[1].getJSONArray("messages").getJSONObject(2).getString("content"))
        assertEquals("磁盘已满", toolContent.getString("error"))
    }

    @Test
    fun invalidToolArgumentsAreRejectedWithoutCallingTools() = runBlocking {
        val tools = FakeTools()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("read_text", "{not json")), finish = "tool_calls"),
                outcome(text = "参数有问题，换个说法试试"),
            ),
        )
        val bodies = mutableListOf<JSONObject>()
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        runner.run(initialMessages(), settings, tools, {}, { steps += it })
        assertTrue(tools.calls.isEmpty())
        assertEquals("读取 文件", steps.single().label)
        assertFalse(steps.single().ok)
        assertEquals(
            "工具参数不是合法 JSON",
            JSONObject(bodies[1].getJSONArray("messages").getJSONObject(2).getString("content")).getString("error"),
        )
    }

    @Test
    fun toolCallsWithoutToolsFallBackToTextOrFail() = runBlocking {
        val withText = ProactiveChatRunner { _, _, _ ->
            outcome(text = "我现在没法直接操作文件", calls = listOf(call("read_text", "{}")), finish = "tool_calls")
        }
        assertEquals("我现在没法直接操作文件", withText.run(initialMessages(), settings, null, {}, {}))

        val withoutText = ProactiveChatRunner { _, _, _ ->
            outcome(calls = listOf(call("read_text", "{}")), finish = "tool_calls")
        }
        try {
            withoutText.run(initialMessages(), settings, null, {}, {})
            fail("应当抛出异常")
        } catch (error: IllegalStateException) {
            assertEquals("模型返回了不可用的工具调用", error.message)
        }
    }

    @Test
    fun exhaustingToolBudgetFailsWithClearMessage() = runBlocking {
        var rounds = 0
        val tools = FakeTools()
        val runner = ProactiveChatRunner { _, _, _ ->
            rounds++
            outcome(calls = listOf(call("list_directory", """{"path":"workspace"}""", id = "c$rounds")), finish = "tool_calls")
        }
        try {
            runner.run(initialMessages(), settings, tools, {}, {})
            fail("应当抛出异常")
        } catch (error: IllegalStateException) {
            assertEquals("本轮文件操作次数已用完", error.message)
        }
        assertEquals(12, tools.calls.size)
        assertEquals(13, rounds)
    }

    @Test
    fun accumulatorAssemblesFragmentedToolCallDeltas() {
        val acc = ProactiveStreamAccumulator()
        assertFalse(acc.accept("""{"choices":[{"delta":{"role":"assistant"},"finish_reason":null}]}"""))
        assertTrue(
            acc.accept(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"read_text","arguments":"{\"pa"}}]}}]}""",
            ),
        )
        assertTrue(
            acc.accept(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"th\":\"workspace/a.txt\"}"}}]}}]}""",
            ),
        )
        assertFalse(acc.accept("""{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""))
        assertEquals("tool_calls", acc.finishReason)
        val calls = acc.toolCalls()
        assertEquals(1, calls.size)
        assertEquals("call_1", calls[0].id)
        assertEquals("read_text", calls[0].name)
        assertEquals("""{"path":"workspace/a.txt"}""", calls[0].arguments)
    }

    @Test
    fun accumulatorStreamsCumulativeTextAndHandlesMissingIndex() {
        val acc = ProactiveStreamAccumulator()
        assertTrue(acc.accept("""{"choices":[{"delta":{"content":"你好，"}}]}"""))
        assertTrue(acc.accept("""{"choices":[{"delta":{"content":"**主人**"}}]}"""))
        assertTrue(
            acc.accept(
                """{"choices":[{"delta":{"tool_calls":[{"id":"call_x","function":{"name":"list_directory","arguments":""}}]}}]}""",
            ),
        )
        assertFalse(acc.accept("""{"choices":[{"delta":{},"finish_reason":"stop"}]}"""))
        assertEquals("你好，**主人**", acc.text)
        assertEquals("stop", acc.finishReason)
        val call = acc.toolCalls().single()
        assertEquals("call_x", call.id)
        assertEquals("list_directory", call.name)
        assertEquals("{}", call.arguments)
    }

    @Test
    fun accumulatorAcceptsNonStreamingMessagePayload() {
        val acc = ProactiveStreamAccumulator()
        val message = JSONObject()
            .put("role", "assistant")
            .put("content", "非流式回复")
            .put(
                "tool_calls",
                JSONArray().put(
                    JSONObject()
                        .put("id", "call_ns")
                        .put("type", "function")
                        .put("function", JSONObject().put("name", "read_text").put("arguments", """{"path":"workspace/b.txt"}""")),
                ),
            )
        acc.acceptMessage(message, "tool_calls")
        assertEquals("非流式回复", acc.text)
        assertEquals("tool_calls", acc.finishReason)
        val call = acc.toolCalls().single()
        assertEquals("call_ns", call.id)
        assertEquals("read_text", call.name)
        assertEquals("""{"path":"workspace/b.txt"}""", call.arguments)
    }

    @Test
    fun accumulatorRejectsErrorPayload() {
        val acc = ProactiveStreamAccumulator()
        try {
            acc.accept("""{"error":{"message":"invalid api key"}}""")
            fail("应当抛出异常")
        } catch (error: IllegalArgumentException) {
            assertEquals("模型流返回错误", error.message)
        }
    }

    @Test
    fun describeProactiveToolStepBuildsReadableLabels() {
        assertEquals(
            "查看目录 根目录",
            describeProactiveToolStep("list_directory", JSONObject(), JSONObject().put("ok", true)).label,
        )
        assertEquals(
            "查看目录 workspace",
            describeProactiveToolStep("list_directory", JSONObject().put("path", "workspace"), JSONObject().put("entries", JSONArray())).label,
        )
        assertEquals(
            "读取 文件",
            describeProactiveToolStep("read_text", null, JSONObject().put("error", "读取失败")).label,
        )
        assertFalse(describeProactiveToolStep("read_text", null, JSONObject().put("error", "读取失败")).ok)
        assertEquals(
            "写入 workspace/a.txt",
            describeProactiveToolStep("write_text", JSONObject().put("path", "workspace/a.txt"), JSONObject().put("ok", true)).label,
        )
        assertEquals(
            "未写入 workspace/a.txt",
            describeProactiveToolStep("write_text", JSONObject().put("path", "workspace/a.txt"), JSONObject().put("ok", false)).label,
        )
        assertEquals(
            "修改 workspace/a.txt",
            describeProactiveToolStep("edit_text", JSONObject().put("path", "workspace/a.txt"), JSONObject().put("ok", true)).label,
        )
        assertEquals(
            "未修改 workspace/a.txt",
            describeProactiveToolStep("edit_text", JSONObject().put("path", "workspace/a.txt"), JSONObject().put("ok", false)).label,
        )
        val unknown = describeProactiveToolStep("delete_file", JSONObject(), JSONObject().put("ok", true))
        assertEquals("delete_file", unknown.label)
        assertTrue(unknown.ok && unknown.done)
    }

    @Test
    fun accumulatorCapturesReasoningWithoutShowingInVisibleTextAndRunnerEchoesItOnToolTurn() = kotlinx.coroutines.runBlocking {
        val acc = ProactiveStreamAccumulator()
        assertFalse(acc.accept("""{"choices":[{"delta":{"reasoning_content":"先查目录"}}]}"""))
        assertEquals("", acc.text)
        assertEquals("先查目录", acc.reasoningContent)

        val requests = mutableListOf<JSONObject>()
        var round = 0
        val transport = ProactiveChatTransport { _, body, _ ->
            requests += JSONObject(body.toString())
            if (round++ == 0) {
                ProactiveStreamOutcome(
                    text = "",
                    toolCalls = listOf(ProactiveStreamToolCall("call_r1", "list_directory", """{"path":"workspace"}""")),
                    finishReason = "tool_calls",
                    reasoningContent = "先列出工作区文件",
                )
            } else {
                ProactiveStreamOutcome(text = "目录已查看。", toolCalls = emptyList(), finishReason = "stop")
            }
        }
        val fakeTools = object : FileTools {
            override val description: String = "可用目录：workspace/ 与 phone/内部存储/"
            override fun execute(name: String, arguments: JSONObject): JSONObject =
                JSONObject().put("ok", true).put("entries", JSONArray())
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "你是 Vela"))
            .put(JSONObject().put("role", "user").put("content", "看看工作区"))
        val answer = ProactiveChatRunner(transport).run(
            messages = messages,
            settings = ModelSettings("https://api.deepseek.com", "deepseek-chat", "sk-test", thinking = true),
            tools = fakeTools,
            onDelta = {},
            onStep = {},
        )
        assertEquals("目录已查看。", answer)
        assertEquals(2, requests.size)
        assertEquals(8192, requests[0].getInt("max_tokens"))
        val sysContent = requests[0].getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(sysContent.contains("phone/内部存储/"))
        val round2Messages = requests[1].getJSONArray("messages")
        val assistantMsg = round2Messages.getJSONObject(2)
        assertEquals("assistant", assistantMsg.getString("role"))
        assertEquals("先列出工作区文件", assistantMsg.getString("reasoning_content"))
    }
}
