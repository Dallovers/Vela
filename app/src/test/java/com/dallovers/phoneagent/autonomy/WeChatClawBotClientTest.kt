package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** v9: official iLink Bot protocol client — bind flow, long-poll, send, privacy, signal bridge. */
class WeChatClawBotClientTest {
    private class FakeTransport(
        private val handler: (ClawBotHttpRequest) -> ClawBotHttpResponse,
    ) : ClawBotHttpTransport {
        val requests = mutableListOf<ClawBotHttpRequest>()
        override fun request(request: ClawBotHttpRequest): ClawBotHttpResponse {
            requests.add(request)
            return handler(request)
        }
    }

    private fun clientOf(
        headerFactory: ClawBotHeaderFactory = ClawBotHeaderFactory(uinProvider = { 123456789L }),
        baseUrl: String = ClawBotProtocol.DEFAULT_API_BASE_URL,
        handler: (ClawBotHttpRequest) -> ClawBotHttpResponse,
    ): Pair<WeChatClawBotClient, FakeTransport> {
        val transport = FakeTransport(handler)
        return WeChatClawBotClient(transport, headerFactory, baseUrl) to transport
    }

    private fun ok(body: String) = ClawBotHttpResponse(200, body)

    private fun assertNaturalChinese(text: String) {
        assertFalse("对外文案出现英文枚举/包名/技术词：$text", Regex("""[A-Za-z_]{3,}""").containsMatchIn(text))
    }

    private fun msgJson(
        msgId: Any = 10086,
        fromUserId: String = "owner-wx-id",
        contextToken: String = "ctx-token-abc",
        items: JSONArray = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 1)
                put("text_item", JSONObject().apply { put("text", "高数第2章作业周五交") })
            })
        },
    ) = JSONObject().apply {
        put("message_id", msgId)
        put("from_user_id", fromUserId)
        put("to_user_id", "bot-id")
        put("context_token", contextToken)
        put("create_time_ms", 1_800_000_000_000L)
        put("message_type", 1)
        put("item_list", items)
    }

    @Test
    fun fetchQrCodeUsesOfficialPostEndpointAndHeaders() {
        val (client, transport) = clientOf {
            ok("""{"qrcode":"qr-123","qrcode_img_content":"https://example.invalid/qr.png"}""")
        }
        val result = client.fetchQrCode()
        assertTrue(result is ClawBotQrResult.Ready)
        val req = transport.requests.single()
        assertEquals("POST", req.method)
        assertTrue(req.url.startsWith("https://ilinkai.weixin.qq.com/ilink/bot/get_bot_qrcode?bot_type=3"))
        assertEquals("application/json", req.headers["Content-Type"])
        assertEquals("ilink_bot_token", req.headers["AuthorizationType"])
        assertEquals("bot", req.headers["iLink-App-Id"])
        assertEquals("196609", req.headers["iLink-App-ClientVersion"])
        assertEquals("MTIzNDU2Nzg5", req.headers["X-WECHAT-UIN"])
        assertFalse("二维码请求不得带 Authorization", req.headers.containsKey("Authorization"))
        val body = JSONObject(req.body!!)
        assertEquals(0, body.getJSONArray("local_token_list").length())
        assertFalse(body.has("base_info"))
    }

    @Test
    fun fetchQrCodeParsesQrcodeAndImageContent() {
        val (client, _) = clientOf {
            ok("""{"qrcode":"qr-value","qrcode_img_content":"https://cdn.invalid/qr.png"}""")
        }
        val result = client.fetchQrCode() as ClawBotQrResult.Ready
        assertEquals("qr-value", result.qrCode.qrcode)
        assertEquals("https://cdn.invalid/qr.png", result.qrCode.qrcodeImgContent)
        assertNaturalChinese(result.qrCode.hint)
        assertFalse("二维码值不得出现在 toString 中", result.qrCode.toString().contains("qr-value"))
    }

    @Test
    fun fetchQrCodeSupportsOtherOwnerBindTicketAndVerifyPin() {
        val (client, transport) = clientOf {
            ok("""{"qrcode":"qr-2","qrcode_img_content":"https://cdn.invalid/qr2.png"}""")
        }
        assertTrue(client.fetchQrCode("0123456789abcdef0123456789abcdef", verifyPin = true) is ClawBotQrResult.Ready)
        val body = JSONObject(transport.requests.single().body!!)
        assertEquals("0123456789abcdef0123456789abcdef", body.getString("bot_spam_ticket"))
        assertEquals("eyJ2ZXJpZnlfcGluIjoxfQ==", body.getString("bot_spam_business_data"))
    }

    @Test
    fun fetchQrCodeIgnoresInvalidTicketAndHandlesFailures() {
        val (client, transport) = clientOf { ok("""{"qrcode":"q","qrcode_img_content":"x"}""") }
        client.fetchQrCode("not-a-hex-ticket")
        assertFalse(JSONObject(transport.requests.single().body!!).has("bot_spam_ticket"))

        val (httpFail, _) = clientOf { ClawBotHttpResponse(503, "secret-token-in-body") }
        val failure = httpFail.fetchQrCode() as ClawBotQrResult.Failure
        assertNaturalChinese(failure.reason)
        assertFalse(failure.reason.contains("secret"))

        val (badJson, _) = clientOf { ok("{}") }
        assertNaturalChinese((badJson.fetchQrCode() as ClawBotQrResult.Failure).reason)
    }

    @Test
    fun fetchQrCodeRejectsNonHttpsBaseUrl() {
        val (client, transport) = clientOf(baseUrl = "http://insecure.invalid") { ok("{}") }
        val failure = client.fetchQrCode() as ClawBotQrResult.Failure
        assertNaturalChinese(failure.reason)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun qrStatusUsesAppHeadersOnlyAndCarriesVerifyCode() {
        val (client, transport) = clientOf { ok("""{"status":"wait"}""") }
        val state = client.pollQrStatus("qr+value/1", verifyCode = "4829")
        assertEquals(ClawBotLoginStatus.WAIT, state.status)
        assertNaturalChinese(state.userMessage)
        val req = transport.requests.single()
        assertEquals("GET", req.method)
        assertTrue(req.url.contains("qrcode=qr%2Bvalue%2F1"))
        assertTrue(req.url.contains("verify_code=4829"))
        assertEquals("bot", req.headers["iLink-App-Id"])
        assertFalse(req.headers.containsKey("Authorization"))
        assertFalse(req.headers.containsKey("AuthorizationType"))
        assertFalse(req.headers.containsKey("X-WECHAT-UIN"))
    }

    @Test
    fun qrStatusWaitOnNetworkErrorAndMalformedBody() {
        val (networkFail, _) = clientOf { throw java.io.IOException("timeout") }
        assertEquals(ClawBotLoginStatus.WAIT, networkFail.pollQrStatus("qr").status)
        val (badJson, _) = clientOf { ok("<html>") }
        assertEquals(ClawBotLoginStatus.WAIT, badJson.pollQrStatus("qr").status)
    }

    @Test
    fun qrStatusScannedAndExpiredAndConfirmed() {
        val (scanned, _) = clientOf { ok("""{"status":"scaned"}""") }
        assertEquals(ClawBotLoginStatus.SCANNED, scanned.pollQrStatus("qr").status)

        val (expired, _) = clientOf { ok("""{"status":"expired"}""") }
        val expiredState = expired.pollQrStatus("qr")
        assertEquals(ClawBotLoginStatus.EXPIRED, expiredState.status)
        assertEquals("二维码过期了，点一下重新生成", expiredState.userMessage)

        val token = "SUPER_SECRET_BOT_TOKEN_998877"
        val (confirmed, _) = clientOf {
            ok("""{"status":"confirmed","bot_token":"$token","ilink_bot_id":"bot-42","baseurl":"https://ilink.example.com","ilink_user_id":"user-7"}""")
        }
        val state = confirmed.pollQrStatus("qr")
        assertEquals(ClawBotLoginStatus.CONFIRMED, state.status)
        assertEquals(token, state.botToken)
        assertEquals("bot-42", state.botId)
        assertEquals("https://ilink.example.com", state.baseUrl)
        assertEquals("user-7", state.userId)
        assertNaturalChinese(state.userMessage)
        assertFalse("登录状态 toString 不得泄露 bot_token", state.toString().contains(token))
    }

    @Test
    fun qrStatusConfirmedFallsBackToSafeBaseUrlWhenServerReturnsPlainHttp() {
        val (client, _) = clientOf {
            ok("""{"status":"confirmed","bot_token":"tk","ilink_bot_id":"b1","baseurl":"http://downgrade.invalid"}""")
        }
        assertEquals(ClawBotProtocol.DEFAULT_API_BASE_URL, client.pollQrStatus("qr").baseUrl)
    }

    @Test
    fun qrStatusCoversVerifyCodeRedirectAndBindedAndError() {
        val (needPin, _) = clientOf { ok("""{"status":"confirmed_but_need_verifycode"}""") }
        assertTrue(needPin.pollQrStatus("qr").verifyCode)
        assertEquals(ClawBotLoginStatus.VERIFY_CODE_NEEDED, needPin.pollQrStatus("qr").status)

        val (blocked, _) = clientOf { ok("""{"status":"verify_code_blocked"}""") }
        assertEquals(ClawBotLoginStatus.ERROR, blocked.pollQrStatus("qr").status)

        val (redirect, _) = clientOf { ok("""{"status":"scaned_but_redirect","redirect_host":"new.ilink.invalid"}""") }
        val redirectState = redirect.pollQrStatus("qr")
        assertEquals(ClawBotLoginStatus.REDIRECT, redirectState.status)
        assertEquals("new.ilink.invalid", redirectState.redirectHost)

        val (bound, _) = clientOf { ok("""{"status":"binded_redirect"}""") }
        assertEquals(ClawBotLoginStatus.ALREADY_BOUND, bound.pollQrStatus("qr").status)

        val (unknown, _) = clientOf { ok("""{"status":"weird"}""") }
        assertNaturalChinese(unknown.pollQrStatus("qr").userMessage)
    }

    @Test
    fun qrStatusRedirectHostIsUsedForNextPoll() {
        val (client, transport) = clientOf { ok("""{"status":"wait"}""") }
        client.pollQrStatus("qr", pollBaseUrl = "https://redirect.ilink.invalid")
        assertTrue(transport.requests.single().url.startsWith("https://redirect.ilink.invalid/"))
    }

    @Test
    fun getUpdatesSendsCursorBaseInfoAndBotAuthorization() {
        val (client, transport) = clientOf { ok("""{"ret":0,"msgs":[],"get_updates_buf":"cursor-2"}""") }
        val result = client.getUpdates("BOT_SECRET_123", cursor = "cursor-1")
        assertTrue(result.success)
        assertEquals("cursor-2", result.cursor)
        val req = transport.requests.single()
        assertEquals("POST", req.method)
        assertEquals("https://ilinkai.weixin.qq.com/ilink/bot/getupdates", req.url)
        assertEquals("Bearer BOT_SECRET_123", req.headers["Authorization"])
        assertEquals("ilink_bot_token", req.headers["AuthorizationType"])
        val body = JSONObject(req.body!!)
        assertEquals("cursor-1", body.getString("get_updates_buf"))
        assertEquals("3.0.1", body.getJSONObject("base_info").getString("channel_version"))
        assertEquals("OpenClaw", body.getJSONObject("base_info").getString("bot_agent"))
    }

    @Test
    fun getUpdatesParsesTextMessageAndContextToken() {
        val (client, _) = clientOf {
            ok("""{"ret":0,"get_updates_buf":"c2","msgs":[${msgJson()}]}""")
        }
        val result = client.getUpdates("tk")
        assertEquals(1, result.messages.size)
        val msg = result.messages.single()
        assertEquals("10086", msg.msgId)
        assertEquals("owner-wx-id", msg.fromUserId)
        assertEquals("ctx-token-abc", msg.contextToken)
        assertEquals(ClawBotMessageKind.TEXT, msg.kind)
        assertEquals("高数第2章作业周五交", msg.text)
        assertEquals("wxbot-10086", msg.dedupKey)
        assertFalse(msg.toString().contains("ctx-token-abc"))
    }

    @Test
    fun getUpdatesParsesFileImageVoiceVideoItemsAndPrefersRichestMedia() {
        val items = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 1)
                put("text_item", JSONObject().apply { put("text", "课件发你") })
            })
            put(JSONObject().apply {
                put("type", 4)
                put("file_item", JSONObject().apply {
                    put("file_name", "高数第2章讲义.pdf")
                    put("len", "204800")
                    put("media", JSONObject().apply {
                        put("encrypt_query_param", "enc+param")
                        put("aes_key", "a2V5")
                        put("encrypt_type", 1)
                    })
                })
            })
        }
        val (client, _) = clientOf {
            ok("""{"ret":0,"msgs":[${msgJson(msgId = 77, items = items)}]}""")
        }
        val msg = client.getUpdates("tk").messages.single()
        assertEquals(ClawBotMessageKind.FILE, msg.kind)
        assertEquals("高数第2章讲义.pdf", msg.media!!.fileName)
        assertEquals("204800", msg.media.fileSizeText)
        assertEquals("课件发你", msg.text)
        assertTrue(msg.media.downloadUrl().contains("encrypted_query_param=enc%2Bparam"))
    }

    @Test
    fun getUpdatesParsesImageVoiceAndVideoMetadata() {
        val imageItems = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 2)
                put("image_item", JSONObject().apply {
                    put("aeskey", "00112233445566778899aabbccddeeff")
                    put("mid_size", 4096)
                    put("media", JSONObject().apply { put("full_url", "https://cdn.invalid/img") })
                })
            })
        }
        val voiceItems = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 3)
                put("voice_item", JSONObject().apply {
                    put("text", "提醒我周五交作业")
                    put("playtime", 3200)
                })
            })
        }
        val videoItems = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 5)
                put("video_item", JSONObject().apply {
                    put("video_size", 9000)
                    put("media", JSONObject().apply { put("encrypt_query_param", "vparam") })
                })
            })
        }
        val (client, _) = clientOf {
            ok("""{"ret":0,"msgs":[
                ${msgJson(msgId = 1, items = imageItems)},
                ${msgJson(msgId = 2, items = voiceItems)},
                ${msgJson(msgId = 3, items = videoItems)}
            ]}""")
        }
        val messages = client.getUpdates("tk").messages
        assertEquals(3, messages.size)
        assertEquals(ClawBotMessageKind.IMAGE, messages[0].kind)
        assertEquals("00112233445566778899aabbccddeeff", messages[0].media!!.aesKeyHex)
        assertEquals("https://cdn.invalid/img", messages[0].media!!.downloadUrl())
        assertEquals(ClawBotMessageKind.VOICE, messages[1].kind)
        assertEquals("提醒我周五交作业", messages[1].text)
        assertEquals(3200L, messages[1].media!!.durationMs)
        assertEquals(ClawBotMessageKind.VIDEO, messages[2].kind)
        assertEquals(9000L, messages[2].media!!.videoSize)
    }

    @Test
    fun getUpdatesHandlesEmptyListAndDoesNotAdvanceCursorWhenMissing() {
        val (client, _) = clientOf { ok("""{"ret":0,"msgs":[],"get_updates_buf":""}""") }
        val empty = client.getUpdates("tk", cursor = "old")
        assertTrue(empty.success)
        assertTrue(empty.messages.isEmpty())
        assertEquals("", empty.cursor)

        val (noCursor, _) = clientOf { ok("""{"ret":0,"msgs":[${msgJson()}]}""") }
        assertEquals("", noCursor.getUpdates("tk").cursor)
    }

    @Test
    fun getUpdatesHandlesMinus14PauseAndOtherErrorsGracefully() {
        val (pause, _) = clientOf { ok("""{"ret":-14,"errmsg":"secret token BOT_SECRET_123"}""") }
        val paused = pause.getUpdates("BOT_SECRET_123")
        assertFalse(paused.success)
        assertTrue(paused.sessionPaused)
        assertEquals(-14, paused.errorCode)
        assertNaturalChinese(paused.errorMessage)
        assertFalse(paused.errorMessage.contains("BOT_SECRET_123"))

        val (errcode, _) = clientOf { ok("""{"errcode":40001,"errmsg":"BOT_SECRET_123"}""") }
        assertFalse(errcode.getUpdates("BOT_SECRET_123").success)
    }

    @Test
    fun getUpdatesHandlesHttpFailureAndMalformedJson() {
        val (httpFail, _) = clientOf { ClawBotHttpResponse(500, "BOT_SECRET_123") }
        val r1 = httpFail.getUpdates("BOT_SECRET_123")
        assertFalse(r1.success)
        assertNaturalChinese(r1.errorMessage)
        assertFalse(r1.errorMessage.contains("BOT_SECRET_123"))

        val (badJson, _) = clientOf { ok("[not-json") }
        assertNaturalChinese(badJson.getUpdates("tk").errorMessage)
    }

    @Test
    fun getUpdatesFiltersBotOriginMessagesAndBlankIds() {
        val (client, _) = clientOf {
            ok("""{"ret":0,"msgs":[
                {"message_id":1,"message_type":2,"item_list":[]},
                {"message_type":1,"item_list":[]},
                ${msgJson(msgId = 55)}
            ]}""")
        }
        val messages = client.getUpdates("tk").messages
        assertEquals(1, messages.size)
        assertEquals("55", messages.single().msgId)
    }

    @Test
    fun sendMessageSplitsLongTextInto3500Segments() {
        val longText = "高数课件第2章要点".repeat(600)
        val (client, transport) = clientOf { ok("""{"ret":0,"errmsg":""}""") }
        val result = client.sendMessage("BOT_SECRET_123", toUserId = "owner-1", contextToken = "ctx-9", text = longText)
        assertTrue(result.success)
        assertTrue(result.segments >= 2)
        assertEquals(result.segments, result.clientIds.size)
        assertEquals(result.segments, transport.requests.size)
        val rejoined = StringBuilder()
        val ids = mutableSetOf<String>()
        transport.requests.forEach { req ->
            assertEquals("POST", req.method)
            assertEquals("Bearer BOT_SECRET_123", req.headers["Authorization"])
            val msg = JSONObject(req.body!!).getJSONObject("msg")
            assertEquals("owner-1", msg.getString("to_user_id"))
            assertEquals("ctx-9", msg.getString("context_token"))
            assertEquals(2, msg.getInt("message_type"))
            assertEquals(2, msg.getInt("message_state"))
            val item = msg.getJSONArray("item_list").getJSONObject(0)
            assertEquals(1, item.getInt("type"))
            val chunk = item.getJSONObject("text_item").getString("text")
            assertTrue(chunk.length <= ClawBotProtocol.MAX_TEXT_CHARS)
            rejoined.append(chunk)
            assertTrue("每段 client_id 必须唯一", ids.add(msg.getString("client_id")))
        }
        assertEquals(longText.trim(), rejoined.toString())
    }

    @Test
    fun splitTextDoesNotBreakSurrogatePairs() {
        val text = "a".repeat(3499) + "😀" + "b".repeat(10)
        val parts = WeChatClawBotClient.splitText(text, 3500)
        assertEquals(2, parts.size)
        assertEquals(3499, parts[0].length)
        assertEquals("😀", parts[1].take(2))
        assertEquals(text, parts.joinToString(""))
    }

    @Test
    fun sendMessageHandlesZeroRetAbsentRetAndFailure() {
        val (absentRet, _) = clientOf { ok("""{"errmsg":""}""") }
        assertTrue(absentRet.sendMessage("tk", toUserId = "u", text = "你好").success)

        val (failed, _) = clientOf { ok("""{"ret":-1,"errmsg":"BOT_SECRET_123"}""") }
        val failedResult = failed.sendMessage("BOT_SECRET_123", toUserId = "u", text = "你好")
        assertFalse(failedResult.success)
        assertNaturalChinese(failedResult.errorMessage)
        assertFalse(failedResult.errorMessage.contains("BOT_SECRET_123"))

        val (httpFail, _) = clientOf { ClawBotHttpResponse(502, "BOT_SECRET_123") }
        assertFalse(httpFail.sendMessage("BOT_SECRET_123", toUserId = "u", text = "你好").success)
    }

    @Test
    fun sendMessageRejectsBlankTargetOrTextWithoutNetworkCall() {
        val (client, transport) = clientOf { ok("""{"ret":0}""") }
        assertFalse(client.sendMessage("tk", toUserId = "", text = "你好").success)
        assertFalse(client.sendMessage("tk", toUserId = "u", text = "   ").success)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun clientVersionCodeAndUinEncodingMatchProtocol() {
        assertEquals("196609", ClawBotHeaderFactory.clientVersionCode("3.0.1"))
        assertEquals("132104", ClawBotHeaderFactory.clientVersionCode("v2.4.8-rc.1"))
        assertEquals("196609", ClawBotHeaderFactory.clientVersionCode("unknown"))
        val uin = ClawBotHeaderFactory.encodeUin(123456789L)
        assertEquals("123456789", String(Base64.getDecoder().decode(uin), Charsets.UTF_8))
    }

    @Test
    fun routeTagAddsHeaderAndCradleQueryParam() {
        val factory = ClawBotHeaderFactory(routeTag = "10086", uinProvider = { 5L })
        val (client, transport) = clientOf(headerFactory = factory) { ok("""{"ret":0,"msgs":[]}""") }
        client.getUpdates("BOT_SECRET_123")
        val req = transport.requests.single()
        assertEquals("10086", req.headers["SKRouteTag"])
        assertTrue(req.url.contains("_cradle_hostname=g10086"))
        assertFalse(req.body!!.contains("BOT_SECRET_123"))
    }

    @Test
    fun jdkTransportRejectsPlainHttp() {
        val result = runCatching {
            JdkClawBotHttpTransport().request(ClawBotHttpRequest("GET", "http://insecure.invalid"))
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun botTokenNeverLeaksInAnyClientErrorOrStringRepresentation() {
        val token = "TOP_SECRET_BOT_TOKEN_XYZ"
        val (qr, _) = clientOf { throw IllegalStateException("failed with $token") }
        assertFalse(qr.fetchQrCode().toString().contains(token))
        assertFalse(qr.pollQrStatus("q").toString().contains(token))
        val (updates, _) = clientOf { ok("""{"ret":-1,"errmsg":"$token"}""") }
        assertFalse(updates.getUpdates(token).toString().contains(token))
        val (send, _) = clientOf { ClawBotHttpResponse(500, token) }
        assertFalse(send.sendMessage(token, toUserId = "u", text = "hi").toString().contains(token))
        assertEquals("***", ClawBotPrivacy.redact(token, token))
        val state = ClawBotLoginState(ClawBotLoginStatus.CONFIRMED, botToken = token)
        assertFalse(state.toString().contains(token))
    }

    @Test
    fun toProactiveSignalMapsTextWithSourceLabelAndDedupKey() {
        val (client, _) = clientOf { ok("""{"ret":0}""") }
        val msg = ClawBotInboundMessage(
            msgId = "9001",
            fromUserId = "u1",
            contextToken = "ctx-private",
            kind = ClawBotMessageKind.TEXT,
            text = "攀登杯报名今晚截止",
        )
        val signal = client.toProactiveSignal(msg, nowMillis = 1_700_000_000_000L)
        assertEquals("微信助手", signal.sourceLabel)
        assertEquals("微信助手", signal.sourceApp)
        assertEquals("wxbot-9001", signal.dedupKey)
        assertEquals("微信里转发来的消息", signal.title)
        assertEquals("攀登杯报名今晚截止", signal.content)
        assertEquals(1_700_000_000_000L, signal.createdAt)
        assertFalse(signal.content.contains("ctx-private"))
    }

    @Test
    fun toProactiveSignalMapsFileVoiceImageVideoNaturally() {
        val signal = ClawBotInboundMessage(
            msgId = "9002", fromUserId = "u1", kind = ClawBotMessageKind.FILE,
            text = "这是课件",
            media = ClawBotMedia(fileName = "线性代数第3章.pdf", aesKey = "SECRET_MEDIA_KEY"),
        ).toProactiveSignal()
        assertEquals("转发来的文件：线性代数第3章.pdf", signal.title)
        assertTrue(signal.content.contains("线性代数第3章.pdf"))
        assertTrue(signal.content.contains("这是课件"))
        assertFalse(signal.content.contains("SECRET_MEDIA_KEY"))

        assertEquals("微信里转发来的语音", ClawBotInboundMessage(
            msgId = "9003", fromUserId = "u1", kind = ClawBotMessageKind.VOICE, text = "周五交实验报告",
        ).toProactiveSignal().title)
        assertEquals("微信里转发来的图片", ClawBotInboundMessage(
            msgId = "9004", fromUserId = "u1", kind = ClawBotMessageKind.IMAGE,
        ).toProactiveSignal().title)
        assertEquals("微信里转发来的视频", ClawBotInboundMessage(
            msgId = "9005", fromUserId = "u1", kind = ClawBotMessageKind.VIDEO,
        ).toProactiveSignal().title)
    }
}
