package com.dallovers.phoneagent

import com.dallovers.phoneagent.autonomy.DeepSeekAccountAuthClient
import com.dallovers.phoneagent.autonomy.DeepSeekAuthProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * JVM tests for the v0.6 DeepSeek bridge: loopback callback server, callback validation
 * through C's v10 [DeepSeekAccountAuthClient], balance formatting and header switching.
 */
class DeepSeekAccountBridgeTest {
    private val auth = DeepSeekAccountAuthClient()

    @Test fun loopbackCallbackServesSolidPageAndReturnsTarget() {
        val server = LoopbackCallbackServer()
        try {
            val executor = Executors.newSingleThreadExecutor()
            val pending = executor.submit<String?> { server.awaitCallback(10_000L) }
            val url = URL("http://127.0.0.1:${server.port}/oauth/callback?code=abc&state=xyz")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.requestMethod = "GET"
            assertEquals(200, connection.responseCode)
            val body = connection.inputStream.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }
            assertTrue(body.contains("可以回到 Vela 继续了"))
            val target = pending.get(5, TimeUnit.SECONDS)
            assertTrue(target!!.startsWith("/oauth/callback?code=abc&state=xyz"))
            executor.shutdownNow()
        } finally {
            server.close()
        }
    }

    @Test fun loopbackTimesOutAndCanBeClosedRepeatedly() {
        val server = LoopbackCallbackServer()
        assertNull(server.awaitCallback(150L))
        server.close()
        server.close()
    }

    @Test fun callbackParsingAcceptsMatchingStateAndCode() {
        val pkce = auth.generatePkce()
        val outcome = parseDeepSeekCallback("/oauth/callback?code=one-time-code&state=${pkce.state}", pkce.state, auth)
        assertTrue(outcome is DeepSeekCallbackOutcome.Code)
        assertEquals("one-time-code", (outcome as DeepSeekCallbackOutcome.Code).code)
    }

    @Test fun callbackParsingRejectsMismatchedStateAndReportsCancel() {
        val pkce = auth.generatePkce()
        val mismatch = parseDeepSeekCallback("/oauth/callback?code=abc&state=forged", pkce.state, auth)
        assertTrue(mismatch is DeepSeekCallbackOutcome.Failure)
        assertTrue((mismatch as DeepSeekCallbackOutcome.Failure).message.contains("校验"))
        val denied = parseDeepSeekCallback("/oauth/callback?error=access_denied&state=${pkce.state}", pkce.state, auth)
        assertTrue(denied is DeepSeekCallbackOutcome.Failure)
        assertTrue((denied as DeepSeekCallbackOutcome.Failure).message.contains("取消"))
    }

    @Test fun callbackWithoutCodeStaysPending() {
        val pkce = auth.generatePkce()
        assertEquals(DeepSeekCallbackOutcome.Pending, parseDeepSeekCallback("/oauth/callback", pkce.state, auth))
        assertTrue(parseDeepSeekCallback("/oauth/callback?state=${pkce.state}", pkce.state, auth) is DeepSeekCallbackOutcome.Pending)
    }

    @Test fun modelAuthSwitchesBetweenAccountTokenAndApiKey() {
        val deepSeekHeader = auth.authHeadersForInference("account-token")
        assertEquals(mapOf(DeepSeekAuthProtocol.TOKEN_HEADER to "account-token"), deepSeekHeader)
        assertEquals("x-dsh-auth-token", DeepSeekAuthProtocol.TOKEN_HEADER)
        assertEquals(deepSeekHeader, ModelAuth.headers("api.deepseek.com", "sk-manual", "account-token"))
        assertEquals(mapOf("Authorization" to "Bearer sk-manual"), ModelAuth.headers("api.deepseek.com", "sk-manual", null))
        assertEquals(mapOf("Authorization" to "Bearer sk-manual"), ModelAuth.headers("api.deepseek.com", "sk-manual", "  "))
        assertEquals(mapOf("Authorization" to "Bearer sk-manual"), ModelAuth.headers("example.com", "sk-manual", "account-token"))
        assertTrue(ModelAuth.headers("example.com", "", "account-token").isEmpty())
        assertTrue(ModelAuth.isDeepSeekHost("api.deepseek.com"))
        assertTrue(ModelAuth.isDeepSeekHost("sub.deepseek.com"))
        assertFalse(ModelAuth.isDeepSeekHost("deepseek.com.evil.test"))
        assertTrue(ModelAuth.hasCredential("api.deepseek.com", "", "account-token"))
        assertFalse(ModelAuth.hasCredential("example.com", "", "account-token"))
        assertTrue(ModelAuth.hasCredential("example.com", "sk-manual", null))
        assertFalse(ModelAuth.hasCredential("api.deepseek.com", "", null))
    }

    @Test fun balanceFormattingKeepsCurrencyAndBonus() {
        assertEquals("¥12.34", formatDeepSeekBalance(mapOf("CNY" to "12.34")))
        assertEquals("$1.50 / 赠金 ¥2.00", formatDeepSeekBalance(mapOf("USD" to "1.50"), mapOf("CNY" to "2.00")))
        assertEquals("¥0.00", formatDeepSeekBalance(mapOf("RMB" to " 0.00 ")))
        assertEquals("", formatDeepSeekBalance(emptyMap()))
        assertFalse(deepSeekBalanceEmpty(mapOf("CNY" to "12.34")))
        assertTrue(deepSeekBalanceEmpty(mapOf("CNY" to "0.00"), mapOf("USD" to "0")))
        assertFalse(deepSeekBalanceEmpty(emptyMap()))
    }
}
