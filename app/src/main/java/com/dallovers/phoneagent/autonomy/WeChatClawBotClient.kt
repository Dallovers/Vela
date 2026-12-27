package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

/**
 * Pure-JVM client for the official Weixin iLink Bot HTTPS JSON protocol used by
 * `Tencent/openclaw-weixin` (ClawBot). No Android APIs, no accessibility service,
 * no virtual display, no third-party jars — only JDK `HttpURLConnection` / TLS.
 *
 * Protocol reference: https://github.com/Tencent/openclaw-weixin/blob/main/docs/protocol.md
 */
object ClawBotProtocol {
    const val DEFAULT_API_BASE_URL = "https://ilinkai.weixin.qq.com"
    const val DEFAULT_CDN_BASE_URL = "https://novac2c.cdn.weixin.qq.com/c2c"
    const val APP_ID = "bot"
    const val AUTHORIZATION_TYPE = "ilink_bot_token"
    const val DEFAULT_CHANNEL_VERSION = "3.0.1"
    const val DEFAULT_BOT_AGENT = "OpenClaw"
    const val QRCODE_BOT_TYPE = 3
    const val MESSAGE_TYPE_BOT = 2
    const val MESSAGE_STATE_FINISHED = 2
    const val ITEM_TEXT = 1
    const val ITEM_IMAGE = 2
    const val ITEM_VOICE = 3
    const val ITEM_FILE = 4
    const val ITEM_VIDEO = 5
    const val MAX_TEXT_CHARS = 3500
    const val PAUSE_ERROR_CODE = -14
    const val VERIFY_PIN_BUSINESS_DATA = "eyJ2ZXJpZnlfcGluIjoxfQ=="
    const val SOURCE_LABEL = "微信助手"

    const val PATH_GET_BOT_QRCODE = "/ilink/bot/get_bot_qrcode?bot_type=3"
    const val PATH_GET_QRCODE_STATUS = "/ilink/bot/get_qrcode_status"
    const val PATH_GET_UPDATES = "/ilink/bot/getupdates"
    const val PATH_SEND_MESSAGE = "/ilink/bot/sendmessage"
}

/** Injectable HTTP boundary; tests supply a deterministic fake, production uses [JdkClawBotHttpTransport]. */
interface ClawBotHttpTransport {
    fun request(request: ClawBotHttpRequest): ClawBotHttpResponse
}

data class ClawBotHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 40_000,
)

data class ClawBotHttpResponse(
    val statusCode: Int,
    val body: String = "",
)

/** Default JDK-only TLS transport. Plain HTTP is rejected so tokens never travel unencrypted. */
class JdkClawBotHttpTransport : ClawBotHttpTransport {
    override fun request(request: ClawBotHttpRequest): ClawBotHttpResponse {
        require(request.url.startsWith("https://", ignoreCase = true)) { "微信助手只走安全连接" }
        val connection = URL(request.url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = request.method
            connection.connectTimeout = request.connectTimeoutMs
            connection.readTimeout = request.readTimeoutMs
            request.headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            val payload = request.body?.toByteArray(StandardCharsets.UTF_8)
            if (payload != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
            }
            val stream = try {
                connection.inputStream
            } catch (_: IOException) {
                connection.errorStream
            }
            val text = stream?.use { it.readBytes().toString(StandardCharsets.UTF_8) } ?: ""
            ClawBotHttpResponse(connection.responseCode, text)
        } finally {
            connection.disconnect()
        }
    }
}

/** Builds the official iLink headers, `base_info` and random `X-WECHAT-UIN`. */
class ClawBotHeaderFactory(
    private val channelVersion: String = ClawBotProtocol.DEFAULT_CHANNEL_VERSION,
    private val botAgent: String = ClawBotProtocol.DEFAULT_BOT_AGENT,
    private val uinProvider: () -> Long = { Random.nextLong(0L, 0x1_0000_0000L) },
    val routeTag: String = "",
) {
    fun appHeaders(): Map<String, String> = buildMap {
        put("iLink-App-Id", ClawBotProtocol.APP_ID)
        put("iLink-App-ClientVersion", clientVersionCode(channelVersion))
        if (routeTag.isNotBlank()) put("SKRouteTag", routeTag.trim())
    }

    /**
     * JSON POST headers. QR-code creation includes `AuthorizationType` and
     * `X-WECHAT-UIN` but omits `Authorization`; authenticated bot calls pass [botToken].
     */
    fun jsonPostHeaders(botToken: String? = null): Map<String, String> = buildMap {
        putAll(appHeaders())
        put("Content-Type", "application/json")
        put("AuthorizationType", ClawBotProtocol.AUTHORIZATION_TYPE)
        put("X-WECHAT-UIN", encodeUin(uinProvider()))
        if (!botToken.isNullOrBlank()) put("Authorization", "Bearer $botToken")
    }

    fun baseInfo(): JSONObject = JSONObject().apply {
        put("channel_version", channelVersion)
        put("bot_agent", botAgent.trim().ifBlank { ClawBotProtocol.DEFAULT_BOT_AGENT })
    }

    fun endpointUrl(baseUrl: String, path: String): String {
        val normalized = normalizeBaseUrl(baseUrl)
        val raw = normalized + path
        return if (routeTag.isBlank()) raw else {
            val separator = if (raw.contains("?")) "&" else "?"
            "$raw${separator}_cradle_hostname=g${routeTag.trim()}"
        }
    }

    companion object {
        private val VERSION_REGEX = Regex("""^[vV]?(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")

        /** `0x00MMNNPP` encoded as a decimal string, e.g. `3.0.1` -> `196609`. */
        fun clientVersionCode(version: String): String {
            val match = VERSION_REGEX.find(version.trim()) ?: return clientVersionCode(ClawBotProtocol.DEFAULT_CHANNEL_VERSION)
            val major = match.groupValues[1].toInt().coerceIn(0, 255)
            val minor = match.groupValues[2].toInt().coerceIn(0, 255)
            val patch = match.groupValues[3].toInt().coerceIn(0, 255)
            return ((major shl 16) or (minor shl 8) or patch).toString()
        }

        fun encodeUin(uin: Long): String =
            Base64.getEncoder().encodeToString((uin and 0xFFFF_FFFFL).toString().toByteArray(StandardCharsets.UTF_8))

        fun normalizeBaseUrl(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            val effective = if (trimmed.isEmpty()) ClawBotProtocol.DEFAULT_API_BASE_URL else trimmed
            require(effective.startsWith("https://", ignoreCase = true)) { "微信助手只走安全连接" }
            return effective
        }
    }
}

/** Single-purpose redaction helper for any diagnostic string that might carry a token. */
object ClawBotPrivacy {
    fun redact(text: String, vararg secrets: String?): String {
        var result = text
        for (secret in secrets) {
            if (secret.isNullOrBlank()) continue
            result = result.replace(secret, "***")
        }
        return result
    }
}

data class ClawBotQrCode(
    val qrcode: String,
    val qrcodeImgContent: String,
    val hint: String = "请用微信扫一扫，扫完点确认就能连上助手",
) {
    override fun toString(): String = "ClawBotQrCode(qrcode=***, qrcodeImgContent=${qrcodeImgContent.take(48)}, hint=$hint)"
}

sealed class ClawBotQrResult {
    data class Ready(val qrCode: ClawBotQrCode) : ClawBotQrResult()
    data class Failure(val reason: String) : ClawBotQrResult()
}

enum class ClawBotLoginStatus {
    WAIT, SCANNED, CONFIRMED, EXPIRED, ERROR,
    VERIFY_CODE_NEEDED, REDIRECT, ALREADY_BOUND,
}

data class ClawBotLoginState(
    val status: ClawBotLoginStatus,
    val botToken: String = "",
    val botId: String = "",
    val baseUrl: String = "",
    val userId: String = "",
    val redirectHost: String = "",
    val verifyCode: Boolean = false,
    val userMessage: String = "",
) {
    override fun toString(): String =
        "ClawBotLoginState(status=$status, botId=$botId, baseUrl=$baseUrl, userId=$userId, " +
            "redirectHost=$redirectHost, verifyCode=$verifyCode, userMessage=$userMessage, botToken=***)"
}

enum class ClawBotMessageKind { TEXT, IMAGE, VOICE, FILE, VIDEO, UNSUPPORTED }

data class ClawBotMedia(
    val encryptQueryParam: String = "",
    val aesKey: String = "",
    val encryptType: Int = 0,
    val fullUrl: String = "",
    val aesKeyHex: String = "",
    val fileName: String = "",
    val fileSizeText: String = "",
    val transcript: String = "",
    val durationMs: Long = 0L,
    val midSize: Long = 0L,
    val videoSize: Long = 0L,
) {
    fun downloadUrl(cdnBaseUrl: String = ClawBotProtocol.DEFAULT_CDN_BASE_URL): String {
        if (fullUrl.startsWith("https://", ignoreCase = true)) return fullUrl
        if (encryptQueryParam.isBlank()) return ""
        val base = cdnBaseUrl.trim().trimEnd('/')
        if (!base.startsWith("https://", ignoreCase = true)) return ""
        return "$base/download?encrypted_query_param=${URLEncoder.encode(encryptQueryParam, "UTF-8")}"
    }

    override fun toString(): String =
        "ClawBotMedia(fileName=$fileName, fullUrl=${fullUrl.take(48)}, downloadUrl=${downloadUrl().take(48)}, " +
            "encryptType=$encryptType, hasKey=${aesKey.isNotBlank() || aesKeyHex.isNotBlank()})"
}

data class ClawBotInboundMessage(
    val msgId: String,
    val fromUserId: String,
    val toUserId: String = "",
    val contextToken: String = "",
    val sessionId: String = "",
    val groupId: String = "",
    val createTimeMs: Long = 0L,
    val kind: ClawBotMessageKind = ClawBotMessageKind.UNSUPPORTED,
    val text: String = "",
    val media: ClawBotMedia? = null,
    val rawTypes: List<Int> = emptyList(),
) {
    val dedupKey: String get() = "wxbot-$msgId"

    override fun toString(): String =
        "ClawBotInboundMessage(msgId=$msgId, fromUserId=$fromUserId, kind=$kind, " +
            "text=${text.take(40)}, contextToken=***)"
}

data class ClawBotUpdatesResult(
    val success: Boolean = true,
    val messages: List<ClawBotInboundMessage> = emptyList(),
    val cursor: String = "",
    val sessionPaused: Boolean = false,
    val errorCode: Int = 0,
    val errorMessage: String = "",
    val longPollingTimeoutMs: Long = 0L,
)

data class ClawBotSendResult(
    val success: Boolean = false,
    val segments: Int = 0,
    val errorMessage: String = "",
    val clientIds: List<String> = emptyList(),
)

/** Converts a ClawBot forwarded message into the mainline proactive signal contract. */
fun ClawBotInboundMessage.toProactiveSignal(
    nowMillis: Long = System.currentTimeMillis(),
    sourceLabel: String = ClawBotProtocol.SOURCE_LABEL,
): ProactiveSignal {
    val title: String
    val body: String
    when (kind) {
        ClawBotMessageKind.FILE -> {
            val name = media?.fileName.orBlank()
            title = if (name.isEmpty()) "微信里转发来的文件" else "转发来的文件：$name".take(48)
            body = buildString {
                if (name.isNotEmpty()) append("文件：").append(name)
                if (text.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(text)
                }
                if (isEmpty()) append("微信里转发来了一个文件")
            }
        }
        ClawBotMessageKind.IMAGE -> {
            title = "微信里转发来的图片"
            body = text.ifBlank { "微信里转发来了一张图片" }
        }
        ClawBotMessageKind.VOICE -> {
            title = "微信里转发来的语音"
            body = text.ifBlank { "微信里转发来了一条语音" }
        }
        ClawBotMessageKind.VIDEO -> {
            title = "微信里转发来的视频"
            body = text.ifBlank { "微信里转发来了一段视频" }
        }
        else -> {
            title = "微信里转发来的消息"
            body = text.ifBlank { "微信里转发来了一条消息" }
        }
    }
    return ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = sourceLabel,
        title = title,
        content = body.take(4000),
        dedupKey = dedupKey,
        createdAt = nowMillis,
        sourceLabel = sourceLabel,
    )
}

private fun String?.orBlank(): String = this?.trim().orEmpty()

/** Official iLink Bot HTTPS JSON client. All user-facing text is plain, warm Chinese. */
class WeChatClawBotClient(
    private val transport: ClawBotHttpTransport = JdkClawBotHttpTransport(),
    private val headerFactory: ClawBotHeaderFactory = ClawBotHeaderFactory(),
    private val apiBaseUrl: String = ClawBotProtocol.DEFAULT_API_BASE_URL,
) {
    /** Step 1: create the bind QR code (`POST /ilink/bot/get_bot_qrcode?bot_type=3`). */
    fun fetchQrCode(botSpamTicket: String = "", verifyPin: Boolean = false): ClawBotQrResult {
        val url = runCatching { headerFactory.endpointUrl(apiBaseUrl, ClawBotProtocol.PATH_GET_BOT_QRCODE) }
            .getOrElse { return ClawBotQrResult.Failure("连接地址不安全，请重新绑定") }
        val body = JSONObject().apply {
            put("local_token_list", JSONArray())
            val ticket = botSpamTicket.trim()
            if (ticket.matches(Regex("""^[0-9a-fA-F]{32}$"""))) put("bot_spam_ticket", ticket)
            if (verifyPin) put("bot_spam_business_data", ClawBotProtocol.VERIFY_PIN_BUSINESS_DATA)
        }
        val response = runCatching {
            transport.request(
                ClawBotHttpRequest(
                    method = "POST",
                    url = url,
                    headers = headerFactory.jsonPostHeaders(),
                    body = body.toString(),
                ),
            )
        }.getOrElse { return ClawBotQrResult.Failure("暂时拿不到二维码，稍后再点一次") }
        if (response.statusCode !in 200..299) return ClawBotQrResult.Failure("暂时拿不到二维码，稍后再点一次")
        val root = runCatching { JSONObject(response.body) }.getOrElse { return ClawBotQrResult.Failure("二维码没准备好，请重新生成") }
        val qrcode = root.optString("qrcode").trim()
        val image = root.optString("qrcode_img_content").trim()
        if (qrcode.isEmpty() || image.isEmpty()) return ClawBotQrResult.Failure("二维码没准备好，请重新生成")
        return ClawBotQrResult.Ready(ClawBotQrCode(qrcode = qrcode, qrcodeImgContent = image))
    }

    /**
     * Step 2: long-poll QR status (`GET /ilink/bot/get_qrcode_status`).
     * Network failures map to [ClawBotLoginStatus.WAIT], matching the official client.
     */
    fun pollQrStatus(
        qrcode: String,
        verifyCode: String = "",
        pollBaseUrl: String = "",
    ): ClawBotLoginState {
        val base = pollBaseUrl.ifBlank { apiBaseUrl }
        val url = runCatching {
            val path = ClawBotProtocol.PATH_GET_QRCODE_STATUS +
                "?qrcode=${URLEncoder.encode(qrcode, "UTF-8")}" +
                if (verifyCode.isNotBlank()) "&verify_code=${URLEncoder.encode(verifyCode.trim(), "UTF-8")}" else ""
            headerFactory.endpointUrl(base, path)
        }.getOrElse {
            return ClawBotLoginState(ClawBotLoginStatus.ERROR, userMessage = "连接地址不安全，请重新生成二维码")
        }
        val response = runCatching {
            transport.request(
                ClawBotHttpRequest(
                    method = "GET",
                    url = url,
                    headers = headerFactory.appHeaders(),
                ),
            )
        }.getOrElse {
            return ClawBotLoginState(ClawBotLoginStatus.WAIT, userMessage = "还在等你扫码，扫完点确认就好")
        }
        if (response.statusCode !in 200..299) {
            return ClawBotLoginState(ClawBotLoginStatus.WAIT, userMessage = "还在等你扫码，扫完点确认就好")
        }
        val root = runCatching { JSONObject(response.body) }.getOrElse {
            return ClawBotLoginState(ClawBotLoginStatus.WAIT, userMessage = "还在等你扫码，扫完点确认就好")
        }
        val status = root.optString("status").trim().lowercase(Locale.ROOT)
        val redirectHost = root.optString("redirect_host").trim()
        return when {
            status == "confirmed" -> {
                val token = root.optString("bot_token").trim()
                if (token.isEmpty()) {
                    ClawBotLoginState(ClawBotLoginStatus.ERROR, userMessage = "这次没连上，点一下重新生成二维码")
                } else {
                    val serverBase = root.optString("baseurl").trim()
                    val safeBase = runCatching { ClawBotHeaderFactory.normalizeBaseUrl(serverBase) }
                        .getOrDefault(ClawBotProtocol.DEFAULT_API_BASE_URL)
                    ClawBotLoginState(
                        status = ClawBotLoginStatus.CONFIRMED,
                        botToken = token,
                        botId = root.optString("ilink_bot_id").trim(),
                        baseUrl = safeBase,
                        userId = root.optString("ilink_user_id").trim(),
                        userMessage = "微信助手连上了，以后可以直接把文件或聊天转发给它",
                    )
                }
            }
            status == "scaned" -> ClawBotLoginState(
                ClawBotLoginStatus.SCANNED,
                userMessage = "已经扫到了，稍等一下就好",
            )
            status == "wait" -> ClawBotLoginState(
                ClawBotLoginStatus.WAIT,
                userMessage = "还在等你扫码，扫完点确认就好",
            )
            status == "expired" -> ClawBotLoginState(
                ClawBotLoginStatus.EXPIRED,
                userMessage = "二维码过期了，点一下重新生成",
            )
            status.contains("need_verifycode") -> ClawBotLoginState(
                ClawBotLoginStatus.VERIFY_CODE_NEEDED,
                verifyCode = true,
                userMessage = "手机上出现了验证码，填一下再等一会",
            )
            status == "verify_code_blocked" -> ClawBotLoginState(
                ClawBotLoginStatus.ERROR,
                userMessage = "验证码输错太多次，点一下重新生成二维码",
            )
            status == "scaned_but_redirect" -> ClawBotLoginState(
                ClawBotLoginStatus.REDIRECT,
                redirectHost = redirectHost,
                userMessage = "正在换个入口连接，稍等一下",
            )
            status == "binded_redirect" -> ClawBotLoginState(
                ClawBotLoginStatus.ALREADY_BOUND,
                userMessage = "这个助手已经连上了，不用重复扫码",
            )
            else -> ClawBotLoginState(
                ClawBotLoginStatus.ERROR,
                userMessage = "这次没连上，点一下重新生成二维码",
            )
        }
    }

    /** Step 3: long-poll inbound messages (`POST /ilink/bot/getupdates`). */
    fun getUpdates(
        botToken: String,
        baseUrl: String = apiBaseUrl,
        cursor: String = "",
    ): ClawBotUpdatesResult {
        val url = runCatching { headerFactory.endpointUrl(baseUrl, ClawBotProtocol.PATH_GET_UPDATES) }
            .getOrElse { return ClawBotUpdatesResult(success = false, errorMessage = "微信助手连接地址不安全，请重新绑定") }
        val body = JSONObject().apply {
            put("get_updates_buf", cursor)
            put("base_info", headerFactory.baseInfo())
        }
        val response = runCatching {
            transport.request(
                ClawBotHttpRequest(
                    method = "POST",
                    url = url,
                    headers = headerFactory.jsonPostHeaders(botToken),
                    body = body.toString(),
                    readTimeoutMs = 40_000,
                ),
            )
        }.getOrElse {
            return ClawBotUpdatesResult(success = false, errorMessage = "微信助手暂时连不上，稍后再试")
        }
        if (response.statusCode !in 200..299) {
            return ClawBotUpdatesResult(success = false, errorMessage = "微信助手暂时连不上，稍后再试")
        }
        val root = runCatching { JSONObject(response.body) }.getOrElse {
            return ClawBotUpdatesResult(success = false, errorMessage = "微信助手这次没回明白，稍后再试")
        }
        val ret = root.optInt("ret", 0)
        val errcode = root.optInt("errcode", 0)
        val failure = listOf(ret, errcode).firstOrNull { it != 0 }
        if (failure != null) {
            val paused = failure == ClawBotProtocol.PAUSE_ERROR_CODE
            return ClawBotUpdatesResult(
                success = false,
                sessionPaused = paused,
                errorCode = failure,
                errorMessage = if (paused) "微信助手需要重新扫码，点一下重新连接就好" else "微信助手暂时歇一会，稍后再试",
            )
        }
        val messages = runCatching {
            val array = root.optJSONArray("msgs")
            val parsed = mutableListOf<ClawBotInboundMessage>()
            if (array != null) {
                for (i in 0 until array.length()) {
                    parseMessage(array.optJSONObject(i) ?: continue)?.let { parsed.add(it) }
                }
            }
            parsed
        }.getOrDefault(emptyList())
        return ClawBotUpdatesResult(
            success = true,
            messages = messages,
            cursor = root.optString("get_updates_buf").trim(),
            longPollingTimeoutMs = root.optLong("longpolling_timeout_ms", 0L),
        )
    }

    /** Step 4: send a reply, splitting long text into safe ≤3500-character segments. */
    fun sendMessage(
        botToken: String,
        baseUrl: String = apiBaseUrl,
        toUserId: String,
        contextToken: String = "",
        text: String,
        maxCharsPerSegment: Int = ClawBotProtocol.MAX_TEXT_CHARS,
    ): ClawBotSendResult {
        val target = toUserId.trim()
        if (target.isEmpty() || text.isBlank()) {
            return ClawBotSendResult(success = false, errorMessage = "这条消息还没写好，稍后再试")
        }
        val url = runCatching { headerFactory.endpointUrl(baseUrl, ClawBotProtocol.PATH_SEND_MESSAGE) }
            .getOrElse { return ClawBotSendResult(success = false, errorMessage = "微信助手连接地址不安全，请重新绑定") }
        val segments = splitText(text.trim(), maxCharsPerSegment.coerceIn(1, ClawBotProtocol.MAX_TEXT_CHARS))
        val headers = headerFactory.jsonPostHeaders(botToken)
        val sentIds = mutableListOf<String>()
        for (segment in segments) {
            val clientId = UUID.randomUUID().toString()
            val msg = JSONObject().apply {
                put("from_user_id", "")
                put("to_user_id", target)
                put("client_id", clientId)
                put("message_type", ClawBotProtocol.MESSAGE_TYPE_BOT)
                put("message_state", ClawBotProtocol.MESSAGE_STATE_FINISHED)
                if (contextToken.isNotBlank()) put("context_token", contextToken)
                put("item_list", JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", ClawBotProtocol.ITEM_TEXT)
                        put("text_item", JSONObject().apply { put("text", segment) })
                    })
                })
            }
            val body = JSONObject().apply {
                put("msg", msg)
                put("base_info", headerFactory.baseInfo())
            }
            val response = runCatching {
                transport.request(
                    ClawBotHttpRequest(method = "POST", url = url, headers = headers, body = body.toString()),
                )
            }.getOrElse { return ClawBotSendResult(success = false, segments = sentIds.size, errorMessage = "消息没发出去，稍后再试") }
            if (response.statusCode !in 200..299) {
                return ClawBotSendResult(success = false, segments = sentIds.size, errorMessage = "消息没发出去，稍后再试")
            }
            val root = runCatching { JSONObject(response.body) }.getOrElse {
                return ClawBotSendResult(success = false, segments = sentIds.size, errorMessage = "消息没发出去，稍后再试")
            }
            val ret = if (root.has("ret")) root.optInt("ret", 0) else 0
            if (ret != 0) {
                return ClawBotSendResult(success = false, segments = sentIds.size, errorMessage = "消息没发出去，稍后再试")
            }
            sentIds.add(clientId)
        }
        return ClawBotSendResult(success = true, segments = sentIds.size, clientIds = sentIds)
    }

    /** Mainline bridge: one forwarded WeChat message becomes one deduplicated proactive signal. */
    fun toProactiveSignal(
        message: ClawBotInboundMessage,
        nowMillis: Long = System.currentTimeMillis(),
        sourceLabel: String = ClawBotProtocol.SOURCE_LABEL,
    ): ProactiveSignal = message.toProactiveSignal(nowMillis, sourceLabel)

    companion object {
        /** Splits without breaking a UTF-16 surrogate pair at the segment boundary. */
        fun splitText(text: String, maxChars: Int = ClawBotProtocol.MAX_TEXT_CHARS): List<String> {
            val limit = maxChars.coerceIn(1, ClawBotProtocol.MAX_TEXT_CHARS)
            if (text.isEmpty()) return emptyList()
            val parts = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                var end = (start + limit).coerceAtMost(text.length)
                if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) {
                    end -= 1
                }
                if (end <= start) end = (start + 1).coerceAtMost(text.length)
                parts.add(text.substring(start, end))
                start = end
            }
            return parts
        }
    }
}

private fun parseMessage(obj: JSONObject): ClawBotInboundMessage? {
    if (obj.optInt("message_type", 0) == ClawBotProtocol.MESSAGE_TYPE_BOT) return null
    val msgId = obj.optString("message_id").trim()
        .ifBlank { obj.optString("client_id").trim() }
        .ifBlank { obj.optString("seq").trim() }
    if (msgId.isEmpty()) return null
    val items = obj.optJSONArray("item_list")
    val textParts = mutableListOf<String>()
    val rawTypes = mutableListOf<Int>()
    var bestKind = ClawBotMessageKind.UNSUPPORTED
    var bestMedia: ClawBotMedia? = null
    if (items != null) {
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val type = item.optInt("type", 0)
            rawTypes.add(type)
            when (type) {
                ClawBotProtocol.ITEM_TEXT -> {
                    val content = item.optJSONObject("text_item")?.optString("text").orBlank()
                    if (content.isNotEmpty()) textParts.add(content)
                    if (bestKind == ClawBotMessageKind.UNSUPPORTED) bestKind = ClawBotMessageKind.TEXT
                }
                ClawBotProtocol.ITEM_IMAGE -> {
                    val image = item.optJSONObject("image_item") ?: JSONObject()
                    val media = parseMedia(image.optJSONObject("media")).copy(
                        aesKeyHex = image.optString("aeskey").trim(),
                        midSize = image.optLong("mid_size", 0L),
                    )
                    if (bestRank(ClawBotMessageKind.IMAGE) > bestRank(bestKind)) {
                        bestKind = ClawBotMessageKind.IMAGE
                        bestMedia = media
                    }
                }
                ClawBotProtocol.ITEM_VOICE -> {
                    val voice = item.optJSONObject("voice_item") ?: JSONObject()
                    val transcript = voice.optString("text").trim()
                    if (transcript.isNotEmpty()) textParts.add(transcript)
                    val media = parseMedia(voice.optJSONObject("media")).copy(
                        transcript = transcript,
                        durationMs = voice.optLong("playtime", 0L),
                    )
                    if (bestRank(ClawBotMessageKind.VOICE) > bestRank(bestKind)) {
                        bestKind = ClawBotMessageKind.VOICE
                        bestMedia = media
                    }
                }
                ClawBotProtocol.ITEM_FILE -> {
                    val file = item.optJSONObject("file_item") ?: JSONObject()
                    val media = parseMedia(file.optJSONObject("media")).copy(
                        fileName = file.optString("file_name").trim(),
                        fileSizeText = file.optString("len").trim(),
                    )
                    if (bestRank(ClawBotMessageKind.FILE) > bestRank(bestKind)) {
                        bestKind = ClawBotMessageKind.FILE
                        bestMedia = media
                    }
                }
                ClawBotProtocol.ITEM_VIDEO -> {
                    val video = item.optJSONObject("video_item") ?: JSONObject()
                    val media = parseMedia(video.optJSONObject("media")).copy(
                        videoSize = video.optLong("video_size", 0L),
                    )
                    if (bestRank(ClawBotMessageKind.VIDEO) > bestRank(bestKind)) {
                        bestKind = ClawBotMessageKind.VIDEO
                        bestMedia = media
                    }
                }
            }
        }
    }
    return ClawBotInboundMessage(
        msgId = msgId,
        fromUserId = obj.optString("from_user_id").trim(),
        toUserId = obj.optString("to_user_id").trim(),
        contextToken = obj.optString("context_token").trim(),
        sessionId = obj.optString("session_id").trim(),
        groupId = obj.optString("group_id").trim(),
        createTimeMs = obj.optLong("create_time_ms", 0L),
        kind = bestKind,
        text = textParts.joinToString("\n").take(4000),
        media = bestMedia,
        rawTypes = rawTypes,
    )
}

private fun bestRank(kind: ClawBotMessageKind): Int = when (kind) {
    ClawBotMessageKind.UNSUPPORTED -> 0
    ClawBotMessageKind.TEXT -> 1
    ClawBotMessageKind.VOICE -> 2
    ClawBotMessageKind.VIDEO -> 3
    ClawBotMessageKind.IMAGE -> 4
    ClawBotMessageKind.FILE -> 5
}

private fun parseMedia(obj: JSONObject?): ClawBotMedia {
    if (obj == null) return ClawBotMedia()
    return ClawBotMedia(
        encryptQueryParam = obj.optString("encrypt_query_param").trim(),
        aesKey = obj.optString("aes_key").trim(),
        encryptType = obj.optInt("encrypt_type", 0),
        fullUrl = obj.optString("full_url").trim(),
    )
}
