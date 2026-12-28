package com.dallovers.phoneagent

import kotlinx.coroutines.CancellationException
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
    fun runPhoneTaskToolBridgesRealExecutionAndFeedsHonestResultBack() = runBlocking {
        val tools = FakeTools()
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(
                    calls = listOf(call("run_phone_task", """{"goal":"打开设置看看 Wi-Fi 状态"}""", id = "ph1")),
                    finish = "tool_calls",
                ),
                outcome(text = "已经去设置里帮你看过了，Wi-Fi 现在是连着的。"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val goals = mutableListOf<String>()
        val executor = ProactivePhoneToolExecutor { goal, onProgress, onQuestion ->
            goals += goal
            onProgress("步骤 1 · 打开设置")
            onQuestion("要帮你顺手打开 Wi-Fi 吗？")
            ProactivePhoneOutcome.Done("已打开设置，Wi-Fi 已连接")
        }
        val answer = runner.run(
            chatWithSystem("去打开设置看看 Wi-Fi"),
            settings,
            tools,
            {},
            { steps += it },
            phoneExecutor = executor,
        )
        assertEquals("已经去设置里帮你看过了，Wi-Fi 现在是连着的。", answer)
        assertEquals(listOf("打开设置看看 Wi-Fi 状态"), goals)
        assertTrue(tools.calls.isEmpty())

        // Schema: 5 file tools + run_phone_task with a required `goal`.
        val toolArray = bodies[0].getJSONArray("tools")
        assertEquals(6, toolArray.length())
        val phoneFunction = toolArray.getJSONObject(5).getJSONObject("function")
        assertEquals(PROACTIVE_PHONE_TOOL_NAME, phoneFunction.getString("name"))
        val required = phoneFunction.getJSONObject("parameters").getJSONArray("required")
        assertEquals(listOf("goal"), (0 until required.length()).map { required.getString(it) })
        assertEquals("auto", bodies[0].getString("tool_choice"))
        val system = bodies[0].getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(system.contains(PROACTIVE_PHONE_TOOL_NAME))
        assertTrue(system.contains("严禁"))

        // Progress steps: prepare -> progress/question steps -> final result; never done early.
        assertEquals(4, steps.size)
        assertFalse(steps[0].done)
        assertTrue(steps[0].label.startsWith("准备操作手机"))
        assertFalse(steps[1].done)
        assertEquals("步骤 1 · 打开设置", steps[1].label)
        assertFalse(steps[2].done)
        assertTrue(steps[2].label.startsWith("需要你确认："))
        assertTrue(steps[3].done && steps[3].ok)
        assertTrue(steps[3].label.startsWith("手机操作完成"))

        // The real outcome is fed back to the model as the tool message.
        val toolMessage = bodies[1].getJSONArray("messages").getJSONObject(3)
        assertEquals("tool", toolMessage.getString("role"))
        assertEquals("ph1", toolMessage.getString("tool_call_id"))
        val payload = JSONObject(toolMessage.getString("content"))
        assertTrue(payload.getBoolean("ok"))
        assertEquals("done", payload.getString("status"))
        assertEquals("已打开设置，Wi-Fi 已连接", payload.getString("summary"))
    }

    @Test
    fun phoneToolIsTheOnlySchemaWhenFileToolsAreNull() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(
                    calls = listOf(call("run_phone_task", """{"goal":"去学习通看看有没有作业"}""")),
                    finish = "tool_calls",
                ),
                outcome(text = "学习通里暂时没有新作业。"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val executor = ProactivePhoneToolExecutor { _, _, _ ->
            ProactivePhoneOutcome.Done("已打开学习通，没有新作业")
        }
        val answer = runner.run(
            chatWithSystem("去学习通看看有没有作业"),
            settings,
            null,
            {},
            {},
            phoneExecutor = executor,
        )
        assertEquals("学习通里暂时没有新作业。", answer)
        val toolArray = bodies[0].getJSONArray("tools")
        assertEquals(1, toolArray.length())
        assertEquals(
            PROACTIVE_PHONE_TOOL_NAME,
            toolArray.getJSONObject(0).getJSONObject("function").getString("name"),
        )
        assertEquals("auto", bodies[0].getString("tool_choice"))
        assertTrue(
            bodies[0].getJSONArray("messages").getJSONObject(0).getString("content")
                .contains(PROACTIVE_PHONE_TOOL_NAME),
        )
        val toolMessage = bodies[1].getJSONArray("messages").getJSONObject(3)
        assertTrue(JSONObject(toolMessage.getString("content")).getBoolean("ok"))
    }

    @Test
    fun phoneToolFailureIsReportedAsCancelledOrFailedWithoutPretendingSuccess() = runBlocking {
        data class Case(val outcome: ProactivePhoneOutcome, val status: String, val labelPrefix: String, val message: String)
        val cases = listOf(
            Case(ProactivePhoneOutcome.Failed("已停止手机操作"), "cancelled", "手机操作已停止", "已停止手机操作"),
            Case(ProactivePhoneOutcome.Failed("副屏未连接，请先连接副屏"), "failed", "手机操作未完成：副屏未连接", "副屏未连接，请先连接副屏"),
        )
        cases.forEach { case ->
            val bodies = mutableListOf<JSONObject>()
            val script = ArrayDeque(
                listOf(
                    outcome(calls = listOf(call("run_phone_task", """{"goal":"去群里看下刚发了啥"}""")), finish = "tool_calls"),
                    outcome(text = "没能帮你在手机上完成这一步。"),
                ),
            )
            val runner = ProactiveChatRunner { _, body, _ ->
                bodies += JSONObject(body.toString())
                script.removeFirst()
            }
            val steps = mutableListOf<ProactiveToolStep>()
            val executor = ProactivePhoneToolExecutor { _, _, _ -> case.outcome }
            val answer = runner.run(
                chatWithSystem("去群里看下刚发了啥"),
                settings,
                null,
                {},
                { steps += it },
                phoneExecutor = executor,
            )
            assertEquals("没能帮你在手机上完成这一步。", answer)
            val payload = JSONObject(bodies[1].getJSONArray("messages").getJSONObject(3).getString("content"))
            assertFalse(payload.getBoolean("ok"))
            assertEquals(case.status, payload.getString("status"))
            assertEquals(case.message, payload.getString("message"))
            val last = steps.last()
            assertTrue(last.done)
            assertFalse(last.ok)
            assertTrue(last.label + " / " + case.labelPrefix, last.label.startsWith(case.labelPrefix))
            assertTrue(steps.dropLast(1).none { it.done && it.ok })
        }
    }

    @Test
    fun chatPhoneHandoffExceptionPropagatesOutOfRunnerWithoutBeingSwallowed() = runBlocking {
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("run_phone_task", """{"goal":"打开学习通查看未完成作业"}""")), finish = "tool_calls"),
                outcome(text = "不应进入第二轮模型调用"),
            ),
        )
        val runner = ProactiveChatRunner { _, _, _ -> script.removeFirst() }
        val executor = ProactivePhoneToolExecutor { goal, _, _ ->
            throw ChatPhoneHandoffException(goal)
        }
        var caught: ChatPhoneHandoffException? = null
        try {
            runner.run(
                chatWithSystem("去学习通看看有没有没完成的作业"),
                settings,
                null,
                {},
                {},
                phoneExecutor = executor,
            )
        } catch (handoff: ChatPhoneHandoffException) {
            caught = handoff
        }
        assertEquals("打开学习通查看未完成作业", caught?.goal)
        assertEquals(1, script.size)
    }

    @Test
    fun phoneToolExceptionBecomesFailedResultInsteadOfCrashing() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("run_phone_task", """{"goal":"帮我查下美团订单"}""")), finish = "tool_calls"),
                outcome(text = "手机操作服务断开了，没查到订单。"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val executor = ProactivePhoneToolExecutor { _, _, _ -> throw IllegalStateException("手机操作服务断开") }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(
            chatWithSystem("帮我查下美团订单"),
            settings,
            null,
            {},
            { steps += it },
            phoneExecutor = executor,
        )
        assertEquals("手机操作服务断开了，没查到订单。", answer)
        val payload = JSONObject(bodies[1].getJSONArray("messages").getJSONObject(3).getString("content"))
        assertFalse(payload.getBoolean("ok"))
        assertEquals("failed", payload.getString("status"))
        assertEquals("手机操作服务断开", payload.getString("message"))
        assertFalse(steps.last().ok)
    }

    @Test
    fun phoneToolEmptyGoalIsRejectedWithoutTouchingExecutor() = runBlocking {
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("run_phone_task", """{"goal":"   "}""")), finish = "tool_calls"),
                outcome(text = "你想让我在手机上做什么呢？"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        var invoked = 0
        val executor = ProactivePhoneToolExecutor { _, _, _ ->
            invoked++
            ProactivePhoneOutcome.Done("不应被调用")
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(
            chatWithSystem("你帮我"),
            settings,
            null,
            {},
            { steps += it },
            phoneExecutor = executor,
        )
        assertEquals("你想让我在手机上做什么呢？", answer)
        assertEquals(0, invoked)
        val step = steps.single()
        assertEquals("手机操作目标为空", step.label)
        assertTrue(step.done)
        assertFalse(step.ok)
        val payload = JSONObject(bodies[1].getJSONArray("messages").getJSONObject(3).getString("content"))
        assertTrue(payload.getString("error").contains("goal"))
        assertFalse(payload.has("ok"))
    }

    @Test
    fun phoneToolCancellationStopsTheTurnAndPropagates() = runBlocking {
        var requests = 0
        val runner = ProactiveChatRunner { _, _, _ ->
            requests++
            outcome(calls = listOf(call("run_phone_task", """{"goal":"打开微信给张敬哲发消息"}""")), finish = "tool_calls")
        }
        val executor = ProactivePhoneToolExecutor { _, _, _ ->
            throw CancellationException("已停止手机操作")
        }
        try {
            runner.run(chatWithSystem("打开微信给张敬哲发消息"), settings, null, {}, {}, phoneExecutor = executor)
            fail("取消应当向上传播")
        } catch (cancelled: CancellationException) {
            assertEquals("已停止手机操作", cancelled.message)
        }
        assertEquals(1, requests)
    }

    @Test
    fun phoneToolCallWithoutExecutorReturnsErrorAndKeepsFileToolsWorking() = runBlocking {
        val tools = FakeTools()
        val bodies = mutableListOf<JSONObject>()
        val script = ArrayDeque(
            listOf(
                outcome(calls = listOf(call("run_phone_task", """{"goal":"打开设置"}""")), finish = "tool_calls"),
                outcome(text = "现在没法直接操作手机。"),
            ),
        )
        val runner = ProactiveChatRunner { _, body, _ ->
            bodies += JSONObject(body.toString())
            script.removeFirst()
        }
        val steps = mutableListOf<ProactiveToolStep>()
        val answer = runner.run(chatWithSystem(), settings, tools, {}, { steps += it })
        assertEquals("现在没法直接操作手机。", answer)
        assertTrue(tools.calls.isEmpty())
        val payload = JSONObject(bodies[1].getJSONArray("messages").getJSONObject(3).getString("content"))
        assertEquals("当前没有可用的手机操作通道", payload.getString("error"))
        assertEquals(5, bodies[0].getJSONArray("tools").length())
        assertFalse(steps.single().ok)
    }

    @Test
    fun reasoningContentIsStillEchoedWhenThePhoneToolRuns() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        var round = 0
        val transport = ProactiveChatTransport { _, body, _ ->
            requests += JSONObject(body.toString())
            if (round++ == 0) {
                ProactiveStreamOutcome(
                    text = "",
                    toolCalls = listOf(ProactiveStreamToolCall("call_p1", PROACTIVE_PHONE_TOOL_NAME, """{"goal":"帮我查下美团订单"}""")),
                    finishReason = "tool_calls",
                    reasoningContent = "主人要查美团订单，先调用手机操作",
                )
            } else {
                ProactiveStreamOutcome(text = "美团上最近有一单待取餐。", toolCalls = emptyList(), finishReason = "stop")
            }
        }
        val executor = ProactivePhoneToolExecutor { _, _, _ ->
            ProactivePhoneOutcome.Done("美团最近订单：一份麻辣香锅待取餐")
        }
        val answer = ProactiveChatRunner(transport).run(
            chatWithSystem("帮我查下美团订单"),
            settings,
            null,
            {},
            {},
            phoneExecutor = executor,
        )
        assertEquals("美团上最近有一单待取餐。", answer)
        assertEquals(2, requests.size)
        val round2 = requests[1].getJSONArray("messages")
        val assistant = round2.getJSONObject(2)
        assertEquals("assistant", assistant.getString("role"))
        assertEquals("主人要查美团订单，先调用手机操作", assistant.getString("reasoning_content"))
        val toolMessage = round2.getJSONObject(3)
        assertEquals("tool", toolMessage.getString("role"))
        assertTrue(JSONObject(toolMessage.getString("content")).getBoolean("ok"))
    }

    private fun chatWithSystem(text: String = "帮我看看作业") = JSONArray()
        .put(JSONObject().put("role", "system").put("content", "你是 Vela"))
        .put(JSONObject().put("role", "user").put("content", text))

    @Test
    fun accumulatorCapturesReasoningWithoutShowingInVisibleTextAndRunnerEchoesItOnToolTurn() = runBlocking {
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
