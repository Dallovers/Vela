package com.dallovers.phoneagent.autonomy

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** v10: DeepSeek official browser OAuth + PKCE S256 client, pure JVM with injected transport. */
class DeepSeekAccountAuthClientTest {
    private class FakeTransport(
        private val handler: (DeepSeekHttpRequest) -> DeepSeekHttpResponse,
    ) : DeepSeekHttpTransport {
        val requests = mutableListOf<DeepSeekHttpRequest>()
        override fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse {
            requests.add(request)
            return handler(request)
        }
    }

    private class FixedRandom(private val seed: Byte) : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) {
            for (i in bytes.indices) bytes[i] = (seed + i).toByte()
        }
    }

    private fun clientOf(
        platformOrigin: String = DeepSeekAuthProtocol.PLATFORM_ORIGIN,
        timezoneOffsetSeconds: Int = 0,
        random: SecureRandom = FixedRandom(7),
        handler: (DeepSeekHttpRequest) -> DeepSeekHttpResponse,
    ): Pair<DeepSeekAccountAuthClient, FakeTransport> {
        val transport = FakeTransport(handler)
        val client = DeepSeekAccountAuthClient(
            transport = transport,
            platformOrigin = platformOrigin,
            clientVersion = "0.6.0",
            locale = "zh_CN",
            timezoneOffsetSeconds = timezoneOffsetSeconds,
            random = random,
            clock = { 1_800_000_000_000L },
        )
        return client to transport
    }

    private fun ok(bizData: String, bizCode: Int = 0) =
        DeepSeekHttpResponse(200, """{"code":0,"data":{"biz_code":$bizCode,"biz_data":$bizData}}""")

    private fun assertNaturalChinese(text: String) {
        assertFalse("对外文案出现英文/技术词：$text", Regex("""[A-Za-z0-9_]{3,}""").containsMatchIn(text))
    }

    private fun pkce() = DeepSeekPkceChallenge(
        codeVerifier = "verifier-abcdefghijklmnopqrstuvwxyz-0123456789",
        codeChallenge = "challenge-value",
        state = "state-value-123",
    )

    @Test
    fun generatePkceProduces32ByteBase64UrlVerifierStateAndS256Challenge() {
        val client = DeepSeekAccountAuthClient(random = FixedRandom(3))
        val pkce = client.generatePkce()
        val verifierBytes = Base64.getUrlDecoder().decode(pkce.codeVerifier)
        val stateBytes = Base64.getUrlDecoder().decode(pkce.state)
        assertEquals(32, verifierBytes.size)
        assertEquals(32, stateBytes.size)
        assertFalse(pkce.codeVerifier.contains("="))
        assertFalse(pkce.state.contains("="))
        val digest = MessageDigest.getInstance("SHA-256").digest(pkce.codeVerifier.toByteArray(Charsets.UTF_8))
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(digest), pkce.codeChallenge)
        assertFalse("PKCE 私密值不得出现在 toString", pkce.toString().contains(pkce.codeVerifier))
        assertFalse("state 不得出现在 toString", pkce.toString().contains(pkce.state))
    }

    @Test
    fun constantTimeStateComparisonHandlesLengthAndContent() {
        val client = DeepSeekAccountAuthClient()
        assertTrue(client.constantTimeEquals("abc123", "abc123"))
        assertFalse(client.constantTimeEquals("abc123", "abc124"))
        assertFalse(client.constantTimeEquals("abc123", "abc12"))
        assertFalse(client.constantTimeEquals("abc123", "abc1234"))
        assertFalse(client.constantTimeEquals("", "") == false)
    }

    @Test
    fun verifyCallbackStateRejectsMismatchDuplicatesAndMissingCode() {
        val client = DeepSeekAccountAuthClient()
        val expected = "state-abc-123"
        assertTrue(client.verifyCallbackState(expected, "http://127.0.0.1:8765/oauth/callback?code=one&state=state-abc-123"))
        assertTrue(client.verifyCallbackState("a+b/c", "http://127.0.0.1:8765/oauth/callback?code=one&state=a%2Bb%2Fc"))
        assertFalse(client.verifyCallbackState(expected, "http://127.0.0.1:8765/oauth/callback?code=one&state=wrong"))
        assertFalse(client.verifyCallbackState(expected, "http://127.0.0.1:8765/oauth/callback?state=state-abc-123"))
        assertFalse(client.verifyCallbackState(expected, "http://127.0.0.1:8765/oauth/callback?code=one&state=state-abc-123&state=state-abc-123"))
        assertFalse(client.verifyCallbackState(expected, "http://127.0.0.1:8765/oauth/callback?code=one&code=two&state=state-abc-123"))
    }

    @Test
    fun authInitSendsOfficialFieldsAndHeaders() {
        val (client, transport) = clientOf(timezoneOffsetSeconds = -28800) { ok("""{"authorize_url":"https://platform.deepseek.com/dsh/authorize?x=1","authorize_id":"auth-9","expires_in":600}""") }
        val result = client.authInit(pkce(), "http://127.0.0.1:8765/oauth/callback")
        assertTrue(result is DeepSeekAuthResult.Success)
        val req = transport.requests.single()
        assertEquals("POST", req.method)
        assertEquals("https://platform.deepseek.com/auth-api/v0/dsh/auth_init", req.url)
        assertEquals("application/json", req.headers["content-type"])
        assertEquals("web", req.headers["x-client-platform"])
        assertEquals("0.6.0", req.headers["x-client-version"])
        assertEquals("", req.headers["x-client-bundle-id"])
        assertEquals("zh_CN", req.headers["x-client-locale"])
        assertEquals("-28800", req.headers["x-client-timezone-offset"])
        assertFalse(req.headers.containsKey("x-dsh-auth-token"))
        val body = JSONObject(req.body!!)
        assertEquals("challenge-value", body.getString("code_challenge"))
        assertEquals("S256", body.getString("code_challenge_method"))
        assertEquals("state-value-123", body.getString("state"))
        assertEquals("http://127.0.0.1:8765/oauth/callback", body.getString("redirect_uri"))
        assertEquals("zh_CN", body.getString("locale"))
        assertEquals("web", body.getString("login_source"))
    }

    @Test
    fun authInitParsesAuthorizeUrlIdAndExpiry() {
        val (client, _) = clientOf { ok("""{"authorize_url":"https://platform.deepseek.com/dsh/authorize?x=1","authorize_id":"auth-9","expires_in":600}""") }
        val data = (client.authInit(pkce(), "http://127.0.0.1:8765/oauth/callback") as DeepSeekAuthResult.Success).data
        assertEquals("https://platform.deepseek.com/dsh/authorize?x=1", data.authorizeUrl)
        assertEquals("auth-9", data.authorizeId)
        assertEquals(600L, data.expiresInSeconds)
        assertEquals(1_800_000_000_000L + 600_000L, data.expiresAtMillis)
    }

    @Test
    fun authInitRejectsUnexpectedAuthorizeUrl() {
        val badUrls = listOf(
            "https://evil.example/dsh/authorize",
            "https://platform.deepseek.com/other/path",
            "https://platform.deepseek.com/dsh/authorize#frag",
            "http://platform.deepseek.com/dsh/authorize",
            "https://user@platform.deepseek.com/dsh/authorize",
            "",
        )
        badUrls.forEach { url ->
            val (client, _) = clientOf { ok("""{"authorize_url":"$url","authorize_id":"a","expires_in":60}""") }
            val result = client.authInit(pkce(), "http://127.0.0.1:8765/oauth/callback")
            assertTrue("should reject $url", result is DeepSeekAuthResult.Failure)
            assertNaturalChinese((result as DeepSeekAuthResult.Failure).reason)
        }
    }

    @Test
    fun authInitHandlesBizCodeHttpAndJsonFailures() {
        val (bizFail, _) = clientOf { ok("{}", bizCode = 9) }
        assertNaturalChinese((bizFail.authInit(pkce(), "http://127.0.0.1/oauth/callback") as DeepSeekAuthResult.Failure).reason)
        val (httpFail, _) = clientOf { DeepSeekHttpResponse(503, "SECRET_TOKEN") }
        val r = httpFail.authInit(pkce(), "http://127.0.0.1/oauth/callback") as DeepSeekAuthResult.Failure
        assertNaturalChinese(r.reason)
        assertFalse(r.reason.contains("SECRET_TOKEN"))
    }

    @Test
    fun authExchangeSendsOfficialFieldsAndParsesTokenUser() {
        val (client, transport) = clientOf {
            ok("""{"token":"dsh_live_token_ABC","authorized_url":"https://platform.deepseek.com/dsh/authorized?ok=1","user":{"id":"u1","name":"小明","id_profile":{"picture":"https://img.invalid/a.png"},"normal_wallets":{"CNY":"5.0000000000000000"}}}""")
        }
        val result = client.authExchange(
            DeepSeekAuthExchangeRequest("code-xyz", pkce().codeVerifier, "http://127.0.0.1:8765/oauth/callback", "device-uuid-1"),
        )
        assertTrue(result is DeepSeekAuthResult.Success)
        val data = (result as DeepSeekAuthResult.Success).data
        assertEquals("dsh_live_token_ABC", data.token)
        assertTrue(data.authorizedUrl.contains("login_source=web"))
        assertEquals("u1", data.user!!.id)
        assertEquals("小明", data.user.name)
        assertEquals("https://img.invalid/a.png", data.user.avatarUrl)
        assertEquals("5.0000000000000000", data.user.normalWallets["CNY"])
        assertFalse(data.toString().contains("dsh_live_token_ABC"))
        val body = JSONObject(transport.requests.single().body!!)
        assertEquals("https://platform.deepseek.com/auth-api/v0/dsh/auth_exchange", transport.requests.single().url)
        assertEquals("code-xyz", body.getString("code"))
        assertEquals(pkce().codeVerifier, body.getString("code_verifier"))
        assertEquals("http://127.0.0.1:8765/oauth/callback", body.getString("redirect_uri"))
        assertEquals("device-uuid-1", body.getString("device_id"))
        assertTrue(body.getString("device_model").isNotBlank())
        assertTrue(body.getString("os_version").isNotBlank())
    }

    @Test
    fun authExchangeRejectsMalformedTokenOrAuthorizedUrl() {
        val badPayloads = listOf(
            """{"token":"bad token with spaces","authorized_url":"https://platform.deepseek.com/dsh/authorized"}""",
            """{"token":"ok_token","authorized_url":"https://evil.example/dsh/authorized"}""",
            """{"token":"ok_token","authorized_url":"https://platform.deepseek.com/dsh/authorize"}""",
        )
        badPayloads.forEach { payload ->
            val (client, _) = clientOf { ok(payload) }
            val result = client.authExchange(DeepSeekAuthExchangeRequest("c", "v", "http://127.0.0.1/cb", "d"))
            assertTrue(result is DeepSeekAuthResult.Failure)
            assertNaturalChinese((result as DeepSeekAuthResult.Failure).reason)
        }
    }

    @Test
    fun authExchangeIgnoresInvalidOptionalUser() {
        val (client, _) = clientOf { ok("""{"token":"tok_ok","authorized_url":"https://platform.deepseek.com/dsh/authorized","user":"broken"}""") }
        val result = client.authExchange(DeepSeekAuthExchangeRequest("c", "v", "http://127.0.0.1/cb", "d"))
        assertTrue(result is DeepSeekAuthResult.Success)
        assertEquals(null, (result as DeepSeekAuthResult.Success).data.user)
    }

    @Test
    fun authCancelSendsAuthorizeIdAndVerifierWithoutLeakingOnFailure() {
        val (client, transport) = clientOf { throw IllegalStateException("verifier leaked") }
        assertFalse(client.authCancel("auth-9", pkce().codeVerifier))
        val req = transport.requests.single()
        assertEquals("https://platform.deepseek.com/auth-api/v0/dsh/auth_cancel", req.url)
        val body = JSONObject(req.body!!)
        assertEquals("auth-9", body.getString("authorize_id"))
        assertEquals(pkce().codeVerifier, body.getString("code_verifier"))

        val (okClient, _) = clientOf { ok("{}") }
        assertTrue(okClient.authCancel("auth-9", pkce().codeVerifier))
        assertFalse(okClient.authCancel("", pkce().codeVerifier))
    }

    @Test
    fun fetchProfileSendsAuthenticatedHeadersAndParsesNestedFields() {
        val (client, transport) = clientOf {
            ok("""{"id":"uid-7","name":"主人","masked_phone":"138****8888","id_profile":{"picture":"https://img.invalid/p.png"},"normal_wallets":{"CNY":"0E-16"}}""")
        }
        val result = client.fetchProfile("SECRET_TOKEN")
        assertTrue(result is DeepSeekAuthResult.Success)
        val profile = (result as DeepSeekAuthResult.Success).data
        assertEquals("uid-7", profile.id)
        assertEquals("主人", profile.name)
        assertEquals("138****8888", profile.phone)
        assertEquals("https://img.invalid/p.png", profile.avatarUrl)
        assertEquals("0E-16", profile.normalWallets["CNY"])
        val req = transport.requests.single()
        assertEquals("GET", req.method)
        assertEquals("https://platform.deepseek.com/auth-api/v0/users/current", req.url)
        assertEquals("SECRET_TOKEN", req.headers["x-dsh-auth-token"])
        assertEquals("zh_CN", req.headers["x-client-locale"])
        assertEquals("web", req.headers["x-client-platform"])
        assertFalse(req.headers.containsKey("content-type"))
    }

    @Test
    fun fetchBalanceKeepsDecimalStringsAndRejectsMalformedNumbers() {
        val (client, _) = clientOf {
            ok("""{"normal_wallets":{"CNY":"5.0000000000000000","USD":"0E-16","BAD":"NaN"},"bonus_wallets":{"CNY":"1.25"}}""")
        }
        val balance = (client.fetchBalance("tok") as DeepSeekAuthResult.Success).data
        assertEquals("5.0000000000000000", balance.normalWallets["CNY"])
        assertEquals("0E-16", balance.normalWallets["USD"])
        assertFalse(balance.normalWallets.containsKey("BAD"))
        assertEquals("1.25", balance.bonusWallets["CNY"])
    }

    @Test
    fun unauthorizedResponsesSetExpiredFlagFor401And40003() {
        val (http401, _) = clientOf { DeepSeekHttpResponse(401, "SECRET_TOKEN") }
        val r1 = http401.fetchProfile("SECRET_TOKEN") as DeepSeekAuthResult.Failure
        assertTrue(r1.unauthorized)
        assertNaturalChinese(r1.reason)
        assertFalse(r1.reason.contains("SECRET_TOKEN"))

        val (code40003, _) = clientOf { DeepSeekHttpResponse(200, """{"code":40003}""") }
        val r2 = code40003.fetchBalance("SECRET_TOKEN") as DeepSeekAuthResult.Failure
        assertTrue(r2.unauthorized)
        assertNaturalChinese(r2.reason)
    }

    @Test
    fun fetchProfileAndBalanceHandleEmptyTokenAndBadJson() {
        val (client, transport) = clientOf { ok("{}") }
        assertTrue((client.fetchProfile("") as DeepSeekAuthResult.Failure).unauthorized)
        assertTrue((client.fetchBalance("") as DeepSeekAuthResult.Failure).unauthorized)
        assertTrue(transport.requests.isEmpty())
        val (bad, _) = clientOf { DeepSeekHttpResponse(200, "{not-json") }
        assertNaturalChinese((bad.fetchBalance("tok") as DeepSeekAuthResult.Failure).reason)
    }

    @Test
    fun authHeadersForInferenceAndClientHeadersFollowContract() {
        val client = DeepSeekAccountAuthClient(timezoneOffsetSeconds = 480)
        assertEquals(mapOf("x-dsh-auth-token" to "tok-123"), client.authHeadersForInference("tok-123"))
        val headers = client.clientHeaders()
        assertEquals(5, headers.size)
        assertEquals("web", headers["x-client-platform"])
        assertEquals(DeepSeekAuthProtocol.DEFAULT_CLIENT_VERSION, headers["x-client-version"])
        assertEquals("", headers["x-client-bundle-id"])
        assertEquals("zh_CN", headers["x-client-locale"])
        assertEquals("480", headers["x-client-timezone-offset"])
    }

    @Test
    fun tokenAndVerifierNeverLeakInAnyFailureReasonOrStringRepresentation() {
        val token = "TOPLIVE_SECRET_TOKEN_999"
        val verifier = "SUPER_SECRET_VERIFIER_888"
        val (echo, _) = clientOf { ok("""{"err":"$token $verifier"}""", bizCode = 1) }
        assertFalse((echo.fetchProfile(token) as DeepSeekAuthResult.Failure).reason.contains(token))
        assertFalse((echo.authExchange(DeepSeekAuthExchangeRequest("c", verifier, "http://127.0.0.1/cb", "d")) as DeepSeekAuthResult.Failure).reason.contains(verifier))
        assertFalse(DeepSeekAuthExchangeResult(token, "https://platform.deepseek.com/dsh/authorized").toString().contains(token))
        assertEquals("***", DeepSeekPkceChallenge(verifier, "c", "s").let { it.toString().let { s -> if (!s.contains(verifier)) "***" else "LEAK" } })
    }

    @Test
    fun jdkTransportAndOriginValidationRejectPlainHttp() {
        val result = runCatching {
            JdkDeepSeekHttpTransport().request(DeepSeekHttpRequest("GET", "http://insecure.invalid"))
        }
        assertTrue(result.isFailure)
        val badOrigin = runCatching { DeepSeekAccountAuthClient(platformOrigin = "http://platform.deepseek.com") }
        assertTrue(badOrigin.isFailure)
        assertEquals("https://platform.deepseek.com", DeepSeekAccountAuthClient.originOf("https://platform.deepseek.com/auth-api/v0/dsh/auth_init"))
    }

    @Test
    fun authInitAndExchangeSurviveMalformedJsonWithoutThrowing() {
        val (client, _) = clientOf { DeepSeekHttpResponse(200, "{broken") }
        val init = client.authInit(pkce(), "http://127.0.0.1/cb") as DeepSeekAuthResult.Failure
        assertNotNull(init.reason)
        assertNaturalChinese(init.reason)
        val exchange = client.authExchange(DeepSeekAuthExchangeRequest("c", "v", "http://127.0.0.1/cb", "d")) as DeepSeekAuthResult.Failure
        assertNaturalChinese(exchange.reason)
    }
}
