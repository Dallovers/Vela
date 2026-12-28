package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v13: multi-format balance parsing + api.deepseek.com fallback channel. */
class DeepSeekBalanceFormatsTest {
    private class FakeTransport(
        private val handler: (DeepSeekHttpRequest) -> DeepSeekHttpResponse,
    ) : DeepSeekHttpTransport {
        val requests = mutableListOf<DeepSeekHttpRequest>()
        override fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse {
            requests.add(request)
            return handler(request)
        }
    }

    private fun clientOf(handler: (DeepSeekHttpRequest) -> DeepSeekHttpResponse): Pair<DeepSeekAccountAuthClient, FakeTransport> {
        val transport = FakeTransport(handler)
        return DeepSeekAccountAuthClient(transport = transport) to transport
    }

    private fun envelope(bizData: String): DeepSeekHttpResponse =
        DeepSeekHttpResponse(200, """{"code":0,"data":{"biz_code":0,"biz_data":$bizData}}""")

    private fun raw(body: String): DeepSeekHttpResponse = DeepSeekHttpResponse(200, body)

    private fun assertNaturalChinese(text: String) {
        assertFalse("人话原因含英文/包名：$text", Regex("""[A-Za-z0-9_]{3,}|com\.[A-Za-z0-9_.]+""").containsMatchIn(text))
        assertFalse("人话原因含公文词：$text", Regex("""(性质|起因|背景|结论)：""").containsMatchIn(text))
    }

    @Test
    fun normalAndBonusWalletsEnvelopeStillWorks() {
        val (client, transport) = clientOf {
            envelope("""{"normal_wallets":{"CNY":"5.0000000000000000"},"bonus_wallets":{"CNY":"1.25"}}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("5.0000000000000000", r.data.normalWallets["CNY"])
        assertEquals("1.25", r.data.bonusWallets["CNY"])
        assertEquals(1, transport.requests.size)
        assertTrue(transport.requests[0].url.endsWith(DeepSeekAuthProtocol.PATH_BALANCE))
    }

    @Test
    fun genericWalletsObjectWithCurrencyValuesIsParsed() {
        val (client, _) = clientOf {
            envelope("""{"wallets":{"CNY":"8.40","USD":"1.20","BAD":"NaN"}}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("8.40", r.data.normalWallets["CNY"])
        assertEquals("1.20", r.data.normalWallets["USD"])
        assertFalse(r.data.normalWallets.containsKey("BAD"))
    }

    @Test
    fun walletsObjectWithNestedNormalAndBonusBucketsIsParsed() {
        val (client, _) = clientOf {
            envelope("""{"wallets":{"normal":{"CNY":"20.00"},"bonus":{"CNY":"3.00"}}}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("20.00", r.data.normalWallets["CNY"])
        assertEquals("3.00", r.data.bonusWallets["CNY"])
    }

    @Test
    fun userInfoNestedWalletsAreParsed() {
        val (client, _) = clientOf {
            envelope("""{"user_info":{"normal_wallets":{"CNY":"7.5"},"bonus_wallets":{"CNY":"0.5"}}}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("7.5", r.data.normalWallets["CNY"])
        assertEquals("0.5", r.data.bonusWallets["CNY"])
    }

    @Test
    fun balanceInfosArrayMapsToppedUpTotalAndGranted() {
        val (client, _) = clientOf {
            envelope("""{"balance_infos":[{"currency":"CNY","total_balance":"12.50","granted_balance":"2.00","topped_up_balance":"10.50"},{"currency":"USD","total_balance":"3.10","granted_balance":"0.10","topped_up_balance":"3.00"}]}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("10.50", r.data.normalWallets["CNY"])
        assertEquals("2.00", r.data.bonusWallets["CNY"])
        assertEquals("3.00", r.data.normalWallets["USD"])
        assertEquals("0.10", r.data.bonusWallets["USD"])
    }

    @Test
    fun balanceInfosWithoutToppedUpFallsBackToTotalBalance() {
        val (client, _) = clientOf {
            raw("""{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"4.25"}]}""")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("4.25", r.data.normalWallets["USD"])
        assertTrue(r.data.bonusWallets.isEmpty())
    }

    @Test
    fun emptySummaryAutomaticallyFallsBackToApiDeepSeekBalance() {
        val (client, transport) = clientOf { request ->
            if (request.url == DeepSeekAuthProtocol.FALLBACK_BALANCE_URL) {
                raw("""{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"12.50","granted_balance":"2.00","topped_up_balance":"10.50"}]}""")
            } else {
                envelope("{}")
            }
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("10.50", r.data.normalWallets["CNY"])
        assertEquals("2.00", r.data.bonusWallets["CNY"])
        assertEquals(2, transport.requests.size)
        assertEquals(DeepSeekAuthProtocol.FALLBACK_BALANCE_URL, transport.requests[1].url)
        assertEquals("tok", transport.requests[1].headers[DeepSeekAuthProtocol.TOKEN_HEADER])
        assertFalse(transport.requests[1].headers.containsKey("content-type"))
    }

    @Test
    fun non200SummaryFallsBackToApiEndpoint() {
        val (client, transport) = clientOf { request ->
            if (request.url == DeepSeekAuthProtocol.FALLBACK_BALANCE_URL) {
                raw("""{"balance_infos":[{"currency":"CNY","total_balance":"9.90"}]}""")
            } else {
                DeepSeekHttpResponse(503, "unavailable")
            }
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Success
        assertEquals("9.90", r.data.normalWallets["CNY"])
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun bothChannelsEmptyReturnsClearNotReturnedReason() {
        val (client, _) = clientOf { DeepSeekHttpResponse(200, "{}") }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Failure
        assertTrue(r.reason.contains("暂未返回余额"))
        assertFalse(r.unauthorized)
        assertNaturalChinese(r.reason)
    }

    @Test
    fun networkExceptionReturnsNetworkFailureReason() {
        val (client, _) = clientOf { throw java.net.SocketTimeoutException("timeout") }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Failure
        assertTrue(r.reason.contains("连不上"))
        assertFalse(r.unauthorized)
        assertNaturalChinese(r.reason)
    }

    @Test
    fun unauthorizedOnFallbackStillSetsExpiredFlag() {
        val (client, _) = clientOf { request ->
            if (request.url == DeepSeekAuthProtocol.FALLBACK_BALANCE_URL) DeepSeekHttpResponse(401, "SECRET_TOKEN")
            else DeepSeekHttpResponse(503, "")
        }
        val r = client.fetchBalance("SECRET_TOKEN") as DeepSeekAuthResult.Failure
        assertTrue(r.unauthorized)
        assertTrue(r.reason.contains("过期"))
        assertFalse(r.reason.contains("SECRET_TOKEN"))
        assertNaturalChinese(r.reason)
    }

    @Test
    fun invalidAuthorizationCodeOnFallbackSetsExpiredFlag() {
        val (client, _) = clientOf { request ->
            if (request.url == DeepSeekAuthProtocol.FALLBACK_BALANCE_URL) raw("""{"code":40003}""")
            else envelope("{}")
        }
        val r = client.fetchBalance("tok") as DeepSeekAuthResult.Failure
        assertTrue(r.unauthorized)
        assertNaturalChinese(r.reason)
    }
}
