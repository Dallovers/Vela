package com.dallovers.phoneagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import com.dallovers.phoneagent.proactive.ProactiveChatMessage
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** UI-facing progress step emitted while Vela works inside the proactive chat. */
data class ProactiveToolStep(
    val name: String,
    val label: String,
    val path: String = "",
    /** False while waiting for the owner's confirmation (e.g. file write diff card). */
    val done: Boolean = true,
    val ok: Boolean = true,
)

/** One tool call assembled from a streamed assistant message. */
data class ProactiveStreamToolCall(
    val id: String,
    val name: String,
    val arguments: String,
)

data class ProactiveStreamOutcome(
    val text: String,
    val toolCalls: List<ProactiveStreamToolCall>,
    val finishReason: String,
    val reasoningContent: String = "",
)

/**
 * Result of one proactive chat turn. [fallbackReason] is non-blank when the model could not
 * answer and the deterministic offline reply was used instead, so the chat can say why and
 * offer a retry instead of silently pretending it was a normal reply.
 */
data class ProactiveChatReply(
    val text: String,
    val fallbackReason: String = "",
) {
    val degraded: Boolean get() = fallbackReason.isNotBlank()
}

/**
 * Streaming contract for one proactive chat turn: text deltas arrive through `onDelta`
 * (cumulative text so far), tool progress through `onStep`, and the final answer is returned.
 * Implemented in MainActivity by [ProactiveChatResponder] and faked in unit tests.
 */
interface ProactiveChatDelegate {
    suspend fun reply(
        history: List<ProactiveChatMessage>,
        userMessage: String,
        onDelta: (String) -> Unit,
        onStep: (ProactiveToolStep) -> Unit,
        focusedProposal: com.dallovers.phoneagent.proactive.ProactiveProposal? = null,
        imageDataUrls: List<String> = emptyList(),
    ): ProactiveChatReply
}

/**
 * Control-flow signal thrown by [ProactivePhoneToolExecutor] when a CHAT session wants to hand
 * off a `run_phone_task` call directly to the full PHONE agent loop instead of executing inline.
 * Must NOT be caught and converted to [ProactivePhoneOutcome.Failed] by [ProactiveChatRunner].
 */
internal class ChatPhoneHandoffException(val goal: String) : Exception("chat_phone_handoff")

/** Outcome of a phone task run in place from the Proactive Chat stream. */
sealed interface ProactivePhoneOutcome {
    data class Done(val summary: String) : ProactivePhoneOutcome
    data class Failed(val message: String) : ProactivePhoneOutcome
}

/** Tool name exposed to the proactive chat model so spoken instructions really operate the phone. */
internal const val PROACTIVE_PHONE_TOOL_NAME = "run_phone_task"

/** Tool names for pure-HTTP webpage reading, website monitoring, and direct system calendar writing. */
internal const val FETCH_URL_TOOL_NAME = "fetch_url"
internal const val WATCH_WEBSITE_TOOL_NAME = "watch_website"
internal const val ADD_CALENDAR_EVENTS_TOOL_NAME = "add_calendar_events"

/** Pure-HTTP web fetch, website-watch & direct system calendar bridge for Chat / OpenClaw tool calls. */
internal interface ProactiveWebToolExecutor {
    suspend fun fetchUrl(url: String): JSONObject
    suspend fun watchWebsite(url: String, title: String, intervalMinutes: Int, keyword: String): JSONObject
    suspend fun addCalendarEvents(events: JSONArray): JSONObject =
        JSONObject().put("ok", false).put("error", "当前未连接系统日历写入工具")
}

/**
 * Bridge behind the model's `run_phone_task` tool: executes a real phone task through
 * [AgentController.executeProactivePhoneTask] and reports progress/questions back into the chat.
 */
internal fun interface ProactivePhoneToolExecutor {
    suspend fun execute(
        goal: String,
        onProgress: (String) -> Unit,
        onQuestion: (String) -> Unit,
    ): ProactivePhoneOutcome
}

/**
 * Runs a phone task requested from the Proactive Chat with the same agent loop as the main
 * chat (`AgentController.executeProactivePhoneTask`), reporting steps and clarifications back
 * into the chat stream instead of leaving the page.
 */
fun interface ProactivePhoneRunner {
    suspend fun run(
        request: String,
        context: String,
        onQuestion: (String) -> Unit,
        onStep: (Int, String) -> Unit,
        preferSecondary: Boolean,
    ): ProactivePhoneOutcome
}

/** Assembles streamed `delta.content` / `delta.tool_calls` chunks into a final assistant turn. */
internal class ProactiveStreamAccumulator {
    private class PartialCall {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()
    }

    private val content = StringBuilder()
    private val reasoning = StringBuilder()
    private val partialCalls = LinkedHashMap<Int, PartialCall>()

    var finishReason: String = ""
        private set

    val text: String get() = content.toString()
    val reasoningContent: String get() = reasoning.toString()

    /** Feeds one SSE `data:` payload; returns true when the visible text changed. */
    fun accept(data: String): Boolean {
        val json = JSONObject(data)
        require(!json.has("error")) { "模型流返回错误" }
        val choice = json.optJSONArray("choices")?.optJSONObject(0) ?: return false
        if (!choice.isNull("finish_reason")) finishReason = choice.optString("finish_reason")
        val delta = choice.optJSONObject("delta") ?: return false
        var changed = false
        val thought = delta.opt("reasoning_content") as? String
        if (!thought.isNullOrEmpty() && reasoning.length + thought.length <= MAX_TEXT_CHARS) {
            reasoning.append(thought)
        }
        val piece = delta.opt("content") as? String
        if (!piece.isNullOrEmpty()) {
            require(content.length + piece.length <= MAX_TEXT_CHARS) { "回复过长" }
            content.append(piece)
            changed = true
        }
        val calls = delta.optJSONArray("tool_calls")
        if (calls != null) {
            for (i in 0 until calls.length()) {
                val obj = calls.optJSONObject(i) ?: continue
                val index = resolveIndex(obj)
                val call = partialCalls.getOrPut(index) { PartialCall() }
                val id = obj.optString("id")
                if (id.isNotBlank()) call.id = id
                val function = obj.optJSONObject("function")
                val name = function?.optString("name").orEmpty()
                if (name.isNotBlank()) call.name = name
                val args = function?.opt("arguments") as? String
                if (!args.isNullOrEmpty()) {
                    require(call.arguments.length + args.length <= MAX_ARGUMENT_CHARS) { "工具参数过长" }
                    call.arguments.append(args)
                }
                changed = true
            }
        }
        return changed
    }

    /** Accepts a plain non-streaming `choices[0].message` payload (some proxies ignore stream=true). */
    fun acceptMessage(message: JSONObject, finish: String) {
        finishReason = finish
        val thought = message.opt("reasoning_content") as? String
        if (!thought.isNullOrEmpty() && reasoning.length + thought.length <= MAX_TEXT_CHARS) {
            reasoning.append(thought)
        }
        val body = message.opt("content") as? String
        if (!body.isNullOrEmpty()) {
            require(content.length + body.length <= MAX_TEXT_CHARS) { "回复过长" }
            content.append(body)
        }
        val calls = message.optJSONArray("tool_calls") ?: return
        var index = partialCalls.keys.maxOrNull()?.plus(1) ?: 0
        for (i in 0 until calls.length()) {
            val obj = calls.optJSONObject(i) ?: continue
            val call = PartialCall()
            call.id = obj.optString("id")
            val function = obj.optJSONObject("function")
            call.name = function?.optString("name").orEmpty()
            call.arguments.append(function?.optString("arguments").orEmpty())
            partialCalls[index++] = call
        }
    }

    fun toolCalls(): List<ProactiveStreamToolCall> = partialCalls.entries
        .sortedBy { it.key }
        .mapNotNull { (index, call) ->
            if (call.name.isBlank()) return@mapNotNull null
            ProactiveStreamToolCall(
                id = call.id.ifBlank { "call_$index" },
                name = call.name,
                arguments = call.arguments.toString().ifBlank { "{}" },
            )
        }

    private fun resolveIndex(obj: JSONObject): Int {
        if (obj.has("index")) return obj.optInt("index")
        val id = obj.optString("id")
        if (id.isNotBlank()) {
            partialCalls.entries.forEach { (index, call) -> if (call.id == id) return index }
            return (partialCalls.keys.maxOrNull() ?: -1) + 1
        }
        return partialCalls.keys.maxOrNull() ?: 0
    }

    companion object {
        private const val MAX_TEXT_CHARS = 100_000
        private const val MAX_ARGUMENT_CHARS = 64_000
    }
}

/** Transport abstraction so the tool loop can be unit-tested without a network server. */
internal fun interface ProactiveChatTransport {
    suspend fun stream(settings: ModelSettings, body: JSONObject, onDelta: (String) -> Unit): ProactiveStreamOutcome
}

/** OkHttp SSE transport for the proactive chat (thinking / max_tokens already set by the runner). */
internal class ProactiveStreamingTransport(
    private val client: OkHttpClient = defaultClient(),
    private val dshTokenProvider: () -> String? = { null },
) : ProactiveChatTransport {
    override suspend fun stream(
        settings: ModelSettings,
        body: JSONObject,
        onDelta: (String) -> Unit,
    ): ProactiveStreamOutcome {
        settings.validate()
        val key = settings.apiKey.trim()
        require(key.all { it in ' '..'~' }) { "访问密钥里有无法识别的字符，请检查后再填" }
        val base = settings.endpoint.trim().trimEnd('/')
        val url = (if (base.endsWith("/chat/completions")) base else "$base/chat/completions").toHttpUrlOrNull()
            ?: error("接口地址格式有误")
        val requestBuilder = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        ModelAuth.headers(url.host, key, dshTokenProvider()).forEach { (name, value) ->
            requestBuilder.header(name, value)
        }
        val request = requestBuilder.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException("连接模型失败或超时，请检查网络"))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!response.isSuccessful) {
                                throw IOException("聊天接口返回 HTTP ${response.code}，请检查模型和接口配置")
                            }
                            val source = response.body ?: throw IOException("模型返回空响应")
                            val accumulator = ProactiveStreamAccumulator()
                            if (source.contentType()?.subtype?.contains("event-stream") == true) {
                                source.charStream().buffered().use { reader ->
                                    while (continuation.isActive) {
                                        val line = reader.readLine() ?: break
                                        if (line.length > 200_000) throw IOException("模型返回的数据过长")
                                        if (line.startsWith("data:")) {
                                            val data = line.removePrefix("data:").trim()
                                            if (data == "[DONE]") break
                                            if (data.isNotEmpty() && accumulator.accept(data)) {
                                                onDelta(accumulator.text)
                                            }
                                        }
                                    }
                                }
                            } else {
                                val json = JSONObject(source.string())
                                val choice = json.getJSONArray("choices").getJSONObject(0)
                                accumulator.acceptMessage(choice.getJSONObject("message"), choice.optString("finish_reason"))
                                if (accumulator.text.isNotEmpty()) onDelta(accumulator.text)
                            }
                            if (continuation.isActive) {
                                continuation.resume(
                                    ProactiveStreamOutcome(
                                        text = accumulator.text,
                                        toolCalls = accumulator.toolCalls(),
                                        finishReason = accumulator.finishReason.ifBlank { "stop" },
                                        reasoningContent = accumulator.reasoningContent,
                                    ),
                                )
                            }
                        } catch (error: Exception) {
                            if (continuation.isActive) {
                                val message = error.message?.takeIf { it.isNotBlank() }
                                    ?: "聊天回复不完整或格式有误，请检查模型配置"
                                continuation.resumeWithException(
                                    if (error is IOException) error else IOException(message),
                                )
                            }
                        }
                    }
                }
            })
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(210, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}

/**
 * One proactive chat turn with the same file tools as the main conversation:
 * streams text deltas immediately, runs `list_directory / read_text / read_file /
 * write_text / edit_text` through [FileTools] (writes go through the confirm card),
 * plus the `run_phone_task` tool when [phoneExecutor] is wired so spoken instructions
 * ("去学习通看看有没有作业", "帮我查下美团订单") really operate the phone; feeds results
 * back to the model and repeats until a final answer arrives.
 */
internal class ProactiveChatRunner(
    private val transport: ProactiveChatTransport = ProactiveStreamingTransport(),
) {
    suspend fun run(
        messages: JSONArray,
        settings: ModelSettings,
        tools: FileTools?,
        onDelta: (String) -> Unit,
        onStep: (ProactiveToolStep) -> Unit,
        phoneExecutor: ProactivePhoneToolExecutor? = null,
        webExecutor: ProactiveWebToolExecutor? = null,
    ): String {
        val conversation = JSONArray(messages.toString())
        if (conversation.length() > 0) {
            val first = conversation.optJSONObject(0)
            if (first?.optString("role") == "system") {
                val base = first.optString("content")
                val additions = ArrayList<String>(3)
                if (tools != null && tools.description.isNotBlank() && !base.contains(tools.description)) {
                    additions += tools.description
                }
                if (phoneExecutor != null && !base.contains(PHONE_TOOL_GUIDE)) {
                    additions += PHONE_TOOL_GUIDE
                }
                if (webExecutor != null && !base.contains(WEB_TOOL_GUIDE)) {
                    additions += WEB_TOOL_GUIDE
                }
                if (additions.isNotEmpty()) {
                    first.put("content", base + additions.joinToString("") { "\n$it" })
                }
            }
        }
        var callsLeft = MAX_TOOL_CALLS
        while (true) {
            val body = ModelProtocol.options(
                JSONObject()
                    .put("model", settings.model.trim())
                    .put("stream", true)
                    .put("max_tokens", if (settings.thinking) 8192 else 4096)
                    .put("messages", conversation),
                official = settings.endpoint.trim().contains("api.deepseek.com"),
                thinking = settings.thinking,
                actionTool = null,
            )
            val toolSchema = JSONArray()
            if (tools != null) {
                val fileSchema = WorkspaceFileTools.schema()
                for (i in 0 until fileSchema.length()) toolSchema.put(fileSchema.get(i))
            }
            if (phoneExecutor != null) toolSchema.put(phoneToolSchema())
            if (webExecutor != null) {
                toolSchema.put(fetchUrlToolSchema())
                toolSchema.put(watchWebsiteToolSchema())
                toolSchema.put(addCalendarEventsToolSchema())
            }
            if (toolSchema.length() > 0) {
                body.put("tools", toolSchema)
                body.put("tool_choice", "auto")
            }
            val outcome = transport.stream(settings, body, onDelta)
            val calls = outcome.toolCalls
            if (calls.isEmpty()) {
                val text = outcome.text.trim()
                if (text.isNotEmpty() && outcome.finishReason == "length") return text
                require(outcome.finishReason == "stop" && text.isNotEmpty()) { "回复未完整结束，请重试" }
                return text
            }
            if (tools == null && phoneExecutor == null && webExecutor == null) {
                val text = outcome.text.trim()
                if (text.isNotEmpty()) return text
                error("模型返回了不可用的工具调用")
            }
            if (callsLeft <= 0) {
                val text = outcome.text.trim()
                if (text.isNotEmpty()) return text
                error(if (tools == null) "本轮操作次数已用完" else "本轮文件操作次数已用完")
            }
            val assistantMsg = JSONObject()
                .put("role", "assistant")
                .put("content", if (outcome.text.isBlank()) JSONObject.NULL else outcome.text)
                .put("tool_calls", JSONArray().apply {
                    calls.forEach { call ->
                        put(
                            JSONObject()
                                .put("id", call.id)
                                .put("type", "function")
                                .put(
                                    "function",
                                    JSONObject().put("name", call.name).put("arguments", call.arguments),
                                ),
                        )
                    }
                })
            if (outcome.reasoningContent.isNotEmpty()) {
                assistantMsg.put("reasoning_content", outcome.reasoningContent)
            }
            conversation.put(assistantMsg)
            calls.forEach { call ->
                callsLeft--
                val args = runCatching { JSONObject(call.arguments.trim().ifEmpty { "{}" }) }.getOrNull()
                val isPhoneCall = call.name == PROACTIVE_PHONE_TOOL_NAME
                val isWebCall = call.name == FETCH_URL_TOOL_NAME ||
                    call.name == WATCH_WEBSITE_TOOL_NAME ||
                    call.name == ADD_CALENDAR_EVENTS_TOOL_NAME
                val result: JSONObject = when {
                    args == null -> JSONObject().put("error", "工具参数不是合法 JSON")
                    isPhoneCall && phoneExecutor != null ->
                        executePhoneTool(call, args, phoneExecutor, onStep)
                    isPhoneCall -> JSONObject().put("error", "当前没有可用的手机操作通道")
                    isWebCall && webExecutor != null -> try {
                        when (call.name) {
                            FETCH_URL_TOOL_NAME -> webExecutor.fetchUrl(args.optString("url").trim())
                            ADD_CALENDAR_EVENTS_TOOL_NAME ->
                                webExecutor.addCalendarEvents(args.optJSONArray("events") ?: JSONArray())
                            else -> webExecutor.watchWebsite(
                                url = args.optString("url").trim(),
                                title = args.optString("title").trim(),
                                intervalMinutes = args.optInt("interval_minutes", 30),
                                keyword = args.optString("keyword").trim(),
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        JSONObject().put("ok", false).put("error", error.message?.take(180) ?: "工具执行失败")
                    }
                    isWebCall -> JSONObject().put("error", "当前没有可用的网页监控工具")
                    tools == null -> JSONObject().put("error", "文件工具未连接")
                    else -> try {
                        tools.executeAsync(call.name, args)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        JSONObject().put("error", error.message?.take(200) ?: "文件操作失败，请检查路径、权限或文件格式")
                    }
                }
                if (!isPhoneCall || phoneExecutor == null) {
                    onStep(describeProactiveToolStep(call.name, args, result))
                }
                conversation.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", call.id)
                        .put("content", result.toString()),
                )
            }
        }
    }

    /** Runs `run_phone_task` against the real phone agent and returns an honest result payload. */
    private suspend fun executePhoneTool(
        call: ProactiveStreamToolCall,
        args: JSONObject,
        executor: ProactivePhoneToolExecutor,
        onStep: (ProactiveToolStep) -> Unit,
    ): JSONObject {
        val goal = args.optString("goal").trim()
        if (goal.isEmpty()) {
            onStep(ProactiveToolStep(name = call.name, label = "手机操作目标为空", done = true, ok = false))
            return JSONObject().put("error", "goal 不能为空：请写清要操作的完整目标")
        }
        val cleanGoal = goal.replace(Regex("\\s+"), " ").trim()
        onStep(ProactiveToolStep(name = call.name, label = "准备操作手机：${cleanGoal.take(48)}", done = false, ok = true))
        val outcome: ProactivePhoneOutcome = try {
            executor.execute(
                goal = goal,
                onProgress = { line ->
                    onStep(
                        ProactiveToolStep(
                            name = call.name,
                            label = line.replace(Regex("\\s+"), " ").trim().take(80),
                            done = false,
                            ok = true,
                        ),
                    )
                },
                onQuestion = { prompt ->
                    onStep(
                        ProactiveToolStep(
                            name = call.name,
                            label = "需要你确认：${prompt.replace(Regex("\\s+"), " ").trim().take(72)}",
                            done = false,
                            ok = true,
                        ),
                    )
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (handoff: ChatPhoneHandoffException) {
            throw handoff
        } catch (error: Exception) {
            ProactivePhoneOutcome.Failed(error.message?.take(160) ?: "手机操作中断")
        }
        return when (outcome) {
            is ProactivePhoneOutcome.Done -> {
                val summary = outcome.summary.replace(Regex("\\s+"), " ").trim()
                onStep(
                    ProactiveToolStep(
                        name = call.name,
                        label = "手机操作完成：${summary.ifBlank { "已处理" }.take(56)}",
                        done = true,
                        ok = true,
                    ),
                )
                JSONObject()
                    .put("ok", true)
                    .put("status", "done")
                    .put("summary", outcome.summary.take(800))
            }
            is ProactivePhoneOutcome.Failed -> {
                val stopped = STOP_HINT.containsMatchIn(outcome.message)
                val message = outcome.message.replace(Regex("\\s+"), " ").trim()
                onStep(
                    ProactiveToolStep(
                        name = call.name,
                        label = if (stopped) "手机操作已停止" else "手机操作未完成：${message.take(48)}",
                        done = true,
                        ok = false,
                    ),
                )
                JSONObject()
                    .put("ok", false)
                    .put("status", if (stopped) "cancelled" else "failed")
                    .put("message", outcome.message.take(400))
            }
        }
    }

    private fun phoneToolSchema(): JSONObject = JSONObject().put("type", "function").put(
        "function",
        JSONObject()
            .put("name", PROACTIVE_PHONE_TOOL_NAME)
            .put("description", PHONE_TOOL_DESCRIPTION)
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put(
                        "properties",
                        JSONObject().put(
                            "goal",
                            JSONObject()
                                .put("type", "string")
                                .put("description", "完整、可执行的手机操作目标，带上必要的对象与上文指代，例如“打开学习通查看有没有新作业”“打开设置看看 Wi-Fi 状态”“打开小红书搜一下周末去哪玩”（严禁操作微信或金融应用）"),
                        ),
                    )
                    .put("required", JSONArray().put("goal"))
                    .put("additionalProperties", false),
            ),
    )

    private fun fetchUrlToolSchema(): JSONObject = JSONObject().put("type", "function").put(
        "function",
        JSONObject()
            .put("name", FETCH_URL_TOOL_NAME)
            .put("description", "直接后台抓取公开网页（学校教务通知、公告栏、新闻文章等）的正文内容，无需打开手机浏览器。用户发来网址让你总结或查看内容时优先调用。")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject().put("url", JSONObject().put("type", "string").put("description", "以 http:// 或 https:// 开头的公开网页链接")))
                    .put("required", JSONArray().put("url"))
                    .put("additionalProperties", false),
            ),
    )

    private fun watchWebsiteToolSchema(): JSONObject = JSONObject().put("type", "function").put(
        "function",
        JSONObject()
            .put("name", WATCH_WEBSITE_TOOL_NAME)
            .put("description", "创建定时后台网页监控任务（每 5–60 分钟静默抓一次公开网页并比对内容变化，有新公告立刻提醒主人，0 抢屏）。当用户说“帮我盯着这个学校通知网站/公告栏，有更新告诉我”时调用。")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put(
                        "properties",
                        JSONObject()
                            .put("url", JSONObject().put("type", "string").put("description", "要监控的公开网页链接（http:// 或 https://）"))
                            .put("title", JSONObject().put("type", "string").put("description", "监控任务简称，例如「学校教务处通知」"))
                            .put("interval_minutes", JSONObject().put("type", "integer").put("description", "巡检间隔分钟数，默认 30，最小 5"))
                            .put("keyword", JSONObject().put("type", "string").put("description", "可选：重点关注关键词，如「奖学金」「考试」")),
                    )
                    .put("required", JSONArray().put("url").put("title"))
                    .put("additionalProperties", false),
            ),
    )

    private fun addCalendarEventsToolSchema(): JSONObject = JSONObject().put("type", "function").put(
        "function",
        JSONObject()
            .put("name", ADD_CALENDAR_EVENTS_TOOL_NAME)
            .put("description", "直接把一条或多条考试、会议、截止提醒写入手机系统日历（纯后台静默写入，不打开日历 App、不碰屏幕、0 微信风控）。当主人说「帮我导入日历」「记进日历」「加到日程」时必须调用此工具。")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put(
                        "properties",
                        JSONObject().put(
                            "events",
                            JSONObject()
                                .put("type", "array")
                                .put(
                                    "items",
                                    JSONObject()
                                        .put("type", "object")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put("title", JSONObject().put("type", "string").put("description", "日程标题，如「微积分 1 期末考试」"))
                                                .put("start_time", JSONObject().put("type", "string").put("description", "开始时间，格式 yyyy-MM-dd HH:mm，如 2027-01-04 10:05"))
                                                .put("end_time", JSONObject().put("type", "string").put("description", "可选：结束时间，格式 yyyy-MM-dd HH:mm，默认开始后 1 小时"))
                                                .put("location", JSONObject().put("type", "string").put("description", "可选：地点/考场"))
                                                .put("description", JSONObject().put("type", "string").put("description", "可选：备注"))
                                                .put("reminder_minutes", JSONObject().put("type", "integer").put("description", "提前提醒分钟数，默认 30")),
                                        )
                                        .put("required", JSONArray().put("title").put("start_time"))
                                        .put("additionalProperties", false),
                                ),
                        ),
                    )
                    .put("required", JSONArray().put("events"))
                    .put("additionalProperties", false),
            ),
    )

    companion object {
        private const val MAX_TOOL_CALLS = 12
        private val STOP_HINT = Regex("停止|取消|中断|中止|撤回|已暂停")
        private const val PHONE_TOOL_DESCRIPTION =
            "真正去操作主人的手机或副屏：打开 App、查看屏幕内容、点击滑动、发消息回消息、签到打卡、下单付款、查订单/作业/通知等。主人用口语让你去做事时调用；纯聊天、只要建议、查文件或记日历不要调用。goal 写清完整目标和指代对象。调用后必须依据返回值：只有 ok=true 且 status=done 才能说已经操作成功，failed/cancelled/暂停要如实说明没办成及原因，严禁在没执行成功前谎称已操作。"
        private const val PHONE_TOOL_GUIDE =
            "你可以调用 run_phone_task 工具真正操作主人手机或副屏（打开 App、看屏幕、发消息、签到、查订单/作业等）：主人用口语或指代让你办事时要调用它，而不是只用文字答应。只有工具返回 ok=true/status=done 才能说操作成功；failed/cancelled/暂停必须如实说明原因，严禁谎称已操作。"
        private const val WEB_TOOL_GUIDE =
            "你有三项纯后台零触屏工具（即使在微信助手里也可安全直接调用）：(1) 主人要求导入/添加日程或考试进日历时，必须调用 add_calendar_events 直接写入手机系统日历，不要推辞说没有日历权限；(2) 主人发来公开网页链接让你总结时，调用 fetch_url 直接抓正文；(3) 主人让你长期盯着某个学校通知网站更新时，调用 watch_website 建立定时监控。"
    }
}

/** Human-readable progress line for one executed file tool call. */
internal fun describeProactiveToolStep(name: String, args: JSONObject?, result: JSONObject): ProactiveToolStep {
    val path = args?.optString("path").orEmpty().ifBlank { args?.optString("url").orEmpty() }
    val ok = result.optBoolean("ok", !result.has("error"))
    val label = when (name) {
        "list_directory" -> "查看目录 ${path.ifBlank { "根目录" }}"
        "read_text", "read_file" -> "读取 ${path.ifBlank { "文件" }}"
        "write_text" -> if (ok) "写入 $path" else "未写入 $path"
        "edit_text" -> if (ok) "修改 $path" else "未修改 $path"
        "find_files" -> if (ok) "已按名检索文件" else "文件检索未完成"
        "search_text" -> if (ok) "已全文搜索文件内容" else "全文搜索未完成"
        FETCH_URL_TOOL_NAME -> if (ok) "已读取网页正文" else "网页读取失败"
        WATCH_WEBSITE_TOOL_NAME -> if (ok) "已建立定时网页监控" else "未建立网页监控"
        ADD_CALENDAR_EVENTS_TOOL_NAME -> if (ok) "已写入系统日历" else "日历写入未完成"
        else -> name
    }
    return ProactiveToolStep(name = name, label = label, path = path, done = true, ok = ok)
}
