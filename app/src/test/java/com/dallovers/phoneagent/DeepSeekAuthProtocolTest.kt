package com.dallovers.phoneagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket

class DeepSeekAuthProtocolTest {
    @Test fun pkceChallengeMatchesRfc7636Vector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", DeepSeekAuthProtocol.challengeFor(verifier))
    }

    @Test fun generatedPkceIsUrlSafeAndChallengeFollowsVerifier() {
        val pkce = DeepSeekAuthProtocol.newPkce()
        assertTrue(pkce.verifier.length in 43..128)
        assertTrue(pkce.verifier.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertEquals(43, pkce.challenge.length)
        assertTrue(pkce.challenge.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertEquals(DeepSeekAuthProtocol.challengeFor(pkce.verifier), pkce.challenge)
        assertTrue(pkce.verifier != DeepSeekAuthProtocol.newPkce().verifier)
    }

    @Test fun authorizeUrlCarriesPkceAndLoopbackRedirectOnly() {
        val url = DeepSeekAuthProtocol.buildAuthorizeUrl(
            redirectUri = "http://127.0.0.1:43123/oauth/callback",
            state = "st-123",
            codeChallenge = "abc_DEF-123",
        )
        assertTrue(url.startsWith("https://platform.deepseek.com/dsh/authorize?"))
        assertTrue(url.contains("response_type=code"))
        assertTrue(url.contains("client_id=vela-android"))
        assertTrue(url.contains("code_challenge=abc_DEF-123"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("state=st-123"))
        assertTrue(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A43123%2Foauth%2Fcallback"))
        assertFalse(url.contains("password"))
    }

    @Test fun authorizeUrlRejectsRemoteRedirectTargets() {
        val error = runCatching {
            DeepSeekAuthProtocol.buildAuthorizeUrl("https://evil.example/cb", "s", "c")
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test fun bodiesCarryVerifierAndCode() {
        val session = DeepSeekAuthSession(
            state = "st",
            codeVerifier = "verifier-value",
            codeChallenge = "challenge-value",
            redirectUri = "http://127.0.0.1:5555/oauth/callback",
            authorizeUrl = DeepSeekAuthProtocol.AUTHORIZE_URL,
            port = 5555,
        )
        val init = DeepSeekAuthProtocol.buildAuthInitBody(session)
        assertTrue(init.contains("\"code_challenge\":\"challenge-value\""))
        assertFalse(init.contains("verifier-value"))
        val exchange = DeepSeekAuthProtocol.buildAuthExchangeBody(session, "code-1")
        assertTrue(exchange.contains("\"code\":\"code-1\""))
        assertTrue(exchange.contains("\"code_verifier\":\"verifier-value\""))
    }

    @Test fun callbackParsesCodeAndVerifiesState() {
        val target = "/oauth/callback?code=abc%2B123&state=st-1"
        val ok = DeepSeekAuthProtocol.parseCallback(target, "st-1")
        assertTrue(ok is DeepSeekAuthProtocol.Callback.Code)
        assertEquals("abc+123", (ok as DeepSeekAuthProtocol.Callback.Code).code)
        assertEquals("st-1", ok.state)

        val mismatch = DeepSeekAuthProtocol.parseCallback(target, "other")
        assertTrue(mismatch is DeepSeekAuthProtocol.Callback.Failure)
        assertTrue((mismatch as DeepSeekAuthProtocol.Callback.Failure).message.contains("校验"))
    }

    @Test fun callbackReportsCancelledAndPending() {
        val denied = DeepSeekAuthProtocol.parseCallback(
            "/oauth/callback?error=access_denied&state=st", "st",
        )
        assertTrue(denied is DeepSeekAuthProtocol.Callback.Failure)
        assertTrue((denied as DeepSeekAuthProtocol.Callback.Failure).message.contains("取消"))
        assertEquals(DeepSeekAuthProtocol.Callback.Pending, DeepSeekAuthProtocol.parseCallback("/oauth/callback?state=st", "st"))
        assertEquals(DeepSeekAuthProtocol.Callback.Pending, DeepSeekAuthProtocol.parseCallback("/oauth/callback", "st"))
    }

    @Test fun tokenExtractionLooksIntoNestedPayloads() {
        assertEquals("tok-1", DeepSeekAuthProtocol.extractToken("""{"token":"tok-1"}"""))
        assertEquals("tok-2", DeepSeekAuthProtocol.extractToken("""{"data":{"access_token":"tok-2"}}"""))
        assertEquals("tok-3", DeepSeekAuthProtocol.extractToken("""{"result":{"auth_token":"tok-3"}}"""))
        assertNull(DeepSeekAuthProtocol.extractToken("""{"data":{"token":""}}"""))
        assertNull(DeepSeekAuthProtocol.extractToken("not json"))
    }

    @Test fun exchangeErrorsArePlainChinese() {
        assertTrue(DeepSeekAuthProtocol.exchangeError("""{"error":"invalid_grant"}""", 400).contains("DeepSeek 登录失败"))
        assertTrue(DeepSeekAuthProtocol.exchangeError("oops", 401).contains("重新试一次"))
        assertTrue(DeepSeekAuthProtocol.exchangeError("oops", 503).contains("稍后"))
        assertTrue(DeepSeekAuthProtocol.exchangeError(null, 400).contains("HTTP 400"))
        val desc = DeepSeekAuthProtocol.exchangeError("""{"error":"invalid_grant","error_description":"code expired"}""", 400)
        assertTrue(desc.contains("code expired"))
    }

    @Test fun balanceParsingFormatsEachCurrency() {
        val balance = DeepSeekAuthProtocol.parseBalance(
            """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"12.34"},{"currency":"USD","total_balance":"1.50"}]}""",
        )
        assertEquals(true, balance.available)
        assertEquals("¥12.34 / $1.50", balance.label)
        val unavailable = DeepSeekAuthProtocol.parseBalance("""{"is_available":false,"balance_infos":[]}""")
        assertEquals(false, unavailable.available)
        assertEquals("", unavailable.label)
        val noData = DeepSeekAuthProtocol.parseBalance("garbage")
        assertEquals(null, noData.available)
    }

    @Test fun authInitResponseCanOverrideStateAndAuthorizeUrl() {
        val fallback = DeepSeekAuthSession("s1", "v", "c", "http://127.0.0.1:1/oauth/callback", DeepSeekAuthProtocol.AUTHORIZE_URL)
        val parsed = DeepSeekAuthProtocol.parseAuthInit(
            """{"data":{"state":"s2","authorize_url":"https://platform.deepseek.com/dsh/authorize?x=1"}}""",
            fallback,
        )
        assertEquals("s2", parsed.state)
        assertEquals("https://platform.deepseek.com/dsh/authorize?x=1", parsed.authorizeUrl)
        assertEquals(fallback, DeepSeekAuthProtocol.parseAuthInit("bad", fallback))
    }

    @Test fun modelAuthSwitchesBetweenBearerKeyAndDeepSeekAccountToken() {
        val manualOnly = ModelAuth.headers("api.deepseek.com", "sk-manual", null)
        assertEquals(listOf("Authorization" to "Bearer sk-manual"), manualOnly)

        val accountOnly = ModelAuth.headers("api.deepseek.com", "", "dsh-token")
        assertEquals(listOf("x-dsh-auth-token" to "dsh-token"), accountOnly)

        val both = ModelAuth.headers("api.deepseek.com", "sk-manual", "dsh-token")
        assertEquals(
            listOf("x-dsh-auth-token" to "dsh-token", "Authorization" to "Bearer sk-manual"),
            both,
        )

        // Other providers never receive the DeepSeek account token.
        val other = ModelAuth.headers("api.openai.com", "sk-manual", "dsh-token")
        assertEquals(listOf("Authorization" to "Bearer sk-manual"), other)
        assertFalse(ModelAuth.hasCredential("api.openai.com", "", "dsh-token"))
        assertTrue(ModelAuth.hasCredential("api.deepseek.com", "", "dsh-token"))
        assertFalse(ModelAuth.hasCredential("api.deepseek.com", "", null))
    }

    @Test fun modelSettingsAllowsDeepSeekAccountModeWithoutManualKey() {
        // Only endpoint and model are required; DeepSeek account mode leaves apiKey blank.
        ModelSettings(endpoint = "https://api.deepseek.com", model = "deepseek-chat", apiKey = "").validate()
    }

    @Test fun loopbackServerAcceptsOneCallbackAndReturnsTarget() {
        val server = LoopbackCallbackServer()
        try {
            assertEquals(DeepSeekAuthProtocol.CALLBACK_PATH, "/oauth/callback")
            assertTrue(server.port in 1024..65535)
            val worker = Thread {
                runCatching {
                    Socket("127.0.0.1", server.port).use { socket ->
                        socket.soTimeout = 5_000
                        val request = "GET /oauth/callback?code=xyz&state=st HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
                        socket.getOutputStream().flush()
                        val response = socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                        assertTrue(response.contains("200 OK"))
                        assertTrue(response.contains("可以回到 Vela 继续了"))
                    }
                }
            }
            worker.start()
            val target = server.awaitCallback(5_000)
            worker.join(5_000)
            assertEquals("/oauth/callback?code=xyz&state=st", target)
        } finally {
            server.close()
        }
    }

    @Test fun loopbackServerTimesOutAndClosesCleanly() {
        val server = LoopbackCallbackServer()
        val started = System.currentTimeMillis()
        val target = server.awaitCallback(250)
        val elapsed = System.currentTimeMillis() - started
        assertNull(target)
        assertTrue(elapsed >= 150)
        server.close()
        // Closing an already-closed server must stay safe.
        server.close()
    }
}
