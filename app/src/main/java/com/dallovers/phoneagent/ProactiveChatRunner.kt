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
    ): ProactiveChatReply
}

/** Outcome of a phone task run in place from the Proactive Chat stream. */
sealed interface ProactivePhoneOutcome {
    data class Done(val summary: String) : ProactivePhoneOutcome
    data class Failed(val message: String) : ProactivePhoneOutcome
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
) : ProactiveChatTransport {
    override suspend fun stream(
        settings: ModelSettings,
        body: JSONObject,
        onDelta: (String) -> Unit,
    ): ProactiveStreamOutcome {
        settings.validate()
        val key = settings.apiKey.trim()
        require(key.all { it in ' '..'~' }) { "API key 中含有无效字符" }
        val base = settings.endpoint.trim().trimEnd('/')
        val url = (if (base.endsWith("/chat/completions")) base else "$base/chat/completions").toHttpUrlOrNull()
            ?: error("接口地址格式有误")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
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
 * feeds results back to the model and repeats until a final answer arrives.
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
    ): String {
        val conversation = JSONArray(messages.toString())
        if (tools != null && tools.description.isNotBlank() && conversation.length() > 0) {
            val first = conversation.optJSONObject(0)
            if (first?.optString("role") == "system") {
                val base = first.optString("content")
                if (!base.contains(tools.description)) {
                    first.put("content", "$base\n${tools.description}")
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
            if (tools != null) {
                body.put("tools", WorkspaceFileTools.schema())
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
            if (tools == null) {
                val text = outcome.text.trim()
                if (text.isNotEmpty()) return text
                error("模型返回了不可用的工具调用")
            }
            if (callsLeft <= 0) {
                val text = outcome.text.trim()
                if (text.isNotEmpty()) return text
                error("本轮文件操作次数已用完")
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
                val result: JSONObject = when {
                    args == null -> JSONObject().put("error", "工具参数不是合法 JSON")
                    else -> try {
                        tools.executeAsync(call.name, args)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        JSONObject().put("error", error.message?.take(200) ?: "文件操作失败，请检查路径、权限或文件格式")
                    }
                }
                onStep(describeProactiveToolStep(call.name, args, result))
                conversation.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", call.id)
                        .put("content", result.toString()),
                )
            }
        }
    }

    companion object {
        private const val MAX_TOOL_CALLS = 12
    }
}

/** Human-readable progress line for one executed file tool call. */
internal fun describeProactiveToolStep(name: String, args: JSONObject?, result: JSONObject): ProactiveToolStep {
    val path = args?.optString("path").orEmpty()
    val ok = result.optBoolean("ok", !result.has("error"))
    val label = when (name) {
        "list_directory" -> "查看目录 ${path.ifBlank { "根目录" }}"
        "read_text", "read_file" -> "读取 ${path.ifBlank { "文件" }}"
        "write_text" -> if (ok) "写入 $path" else "未写入 $path"
        "edit_text" -> if (ok) "修改 $path" else "未修改 $path"
        else -> name
    }
    return ProactiveToolStep(name = name, label = label, path = path, done = true, ok = ok)
}
