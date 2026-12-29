package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.isHardStopPhoneError
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeStabilityAndAttachmentGuardTest {
    @Test
    fun fileSignatureCheckValidatesPdfDocxAndRejectsCorruptDecrypt() {
        val goodPdf = "%PDF-1.7\n1 0 obj".toByteArray(Charsets.ISO_8859_1)
        val badPdf = byteArrayOf(0x12, 0x34, 0x56, 0x78, 0x9A.toByte(), 0xBC.toByte())
        val goodDocx = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        val badDocx = "not-a-zip-file".toByteArray(Charsets.UTF_8)

        assertTrue(matchesExpectedFileSignature(goodPdf, "大创中期表.pdf"))
        assertFalse(matchesExpectedFileSignature(badPdf, "大创中期表.pdf"))
        assertTrue(matchesExpectedFileSignature(goodDocx, "汇报.docx"))
        assertFalse(matchesExpectedFileSignature(badDocx, "汇报.docx"))
        assertTrue(matchesExpectedFileSignature("纯文本笔记内容".toByteArray(Charsets.UTF_8), "notes.txt"))
    }

    @Test
    fun garbledTextDetectorCatchesReplacementFloodAndPdfBinaryButAllowsChinese() {
        assertFalse(isLikelyGarbledText("请大家在12月28日23:59前提交软件国大创项目中期检查表。"))
        assertFalse(isLikelyGarbledText("Hello Vela! Meeting at B204 at 15:30."))
        assertTrue(isLikelyGarbledText(""))
        assertTrue(isLikelyGarbledText("\u0001\u0002乱码测试"))
        assertTrue(isLikelyGarbledText("§¤¥¦¨©ª«¬®¯°±²³´µ¶·¸¹º»¼½¾¿ÀÁÂÃÄÅÆÇÈÉÊË"))
    }

    @Test
    fun notificationThrottleDedupsAndRateLimitsNonUrgentWhileAllowingUrgent() {
        val throttle = ProactiveNotificationThrottle(
            dedupWindowMs = 30L * 60_000L,
            nonUrgentCooldownMs = 3L * 60_000L,
            maxNonUrgentPerHour = 2,
        )
        val t0 = 1_800_000_000_000L

        assertTrue(throttle.allow("p1", "普通提醒A", urgent = false, nowMillis = t0))
        // Exact same ID within 30 minutes is suppressed
        assertFalse(throttle.allow("p1", "普通提醒A", urgent = false, nowMillis = t0 + 60_000L))
        // Different non-urgent within 3 minutes is throttled
        assertFalse(throttle.allow("p2", "普通提醒B", urgent = false, nowMillis = t0 + 60_000L))
        // Urgent item bypasses 3-minute cooldown
        assertTrue(throttle.allow("u1", "今晚23:59截止提交作业", urgent = true, nowMillis = t0 + 60_000L))
        // Same urgent item still deduped within 30 minutes
        assertFalse(throttle.allow("u1", "今晚23:59截止提交作业", urgent = true, nowMillis = t0 + 120_000L))
        // After 3 minutes, second non-urgent passes; third hits maxNonUrgentPerHour=2
        assertTrue(throttle.allow("p2", "普通提醒B", urgent = false, nowMillis = t0 + 4L * 60_000L))
        assertFalse(throttle.allow("p3", "普通提醒C", urgent = false, nowMillis = t0 + 10L * 60_000L))
    }

    @Test
    fun hardStopPhoneErrorNeverAutoRetriesShieldOrLockscreenButAllowsTransientGlitches() {
        assertTrue(isHardStopPhoneError("为防微信风控，Vela 不会自动操作微信"))
        assertTrue(isHardStopPhoneError("手机已锁屏，请解锁后重新开始"))
        assertTrue(isHardStopPhoneError("副屏已断开，任务已安全暂停"))
        assertTrue(isHardStopPhoneError("请到系统设置里开启 Vela 操作服务"))
        assertFalse(isHardStopPhoneError("截图期间屏幕方向发生变化，请重新开始"))
        assertFalse(isHardStopPhoneError("回复未完整结束，请重试"))
    }

    @Test
    fun watchWebsiteToolCreatesBaselineAndRejectsPrivateUrls() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("vela_watch_tool").toFile()
        try {
            val tools = DefaultProactiveWebTools(
                filesDir = dir,
                fetcher = { url ->
                    WebFetchResult.Success(
                        WebSnippet(
                            url = url,
                            title = "教务处通知公告",
                            text = "关于2026年秋季学期期末考试安排的通知：各学院请注意时间节点。",
                        ),
                    )
                },
                clock = { 1_800_000_000_000L },
            )

            val blocked = tools.watchWebsite("http://127.0.0.1:8080/admin", "内网", 10, "")
            assertFalse(blocked.getBoolean("ok"))

            val created = tools.watchWebsite("https://jwc.example.edu.cn/notice", "学校教务处通知", 15, "考试")
            assertTrue(created.getBoolean("ok"))
            assertTrue(created.getBoolean("baseline_ok"))
            org.junit.Assert.assertEquals(15, created.getInt("interval_minutes"))

            val saved = com.dallovers.phoneagent.autonomy.WatchdogStore(java.io.File(dir, "vela_watchdogs.json")).active(1_800_000_001_000L)
            org.junit.Assert.assertEquals(1, saved.size)
            org.junit.Assert.assertEquals("https://jwc.example.edu.cn/notice", saved.first().url)
            assertTrue(saved.first().lastDigest.contains("期末考试安排"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun webSnippetFetcherPrefersArticleBodyAndStripsVitePressNavbarNoise() {
        val html = """
            <html>
              <head><title>选课指南 | DUTManual</title></head>
              <body>
                <header><nav>跳转到内容 DUTManual 搜索 Ctrl K 取消 GitHub NAOSI 选择主题 深色 浅色 自动</nav></header>
                <aside>生活指南 课程攻略 飞跃手册 序 选课指南</aside>
                <main><article>
                  <h1>选课指南</h1>
                  <p>每学期选课分为预选、正选和补退选三个阶段，建议提前把必修课加入收藏夹，避免系统开放时拥堵漏选。</p>
                  <p>通识选修课建议优先关注学分上限与时间冲突检查。</p>
                </article></main>
              </body>
            </html>
        """.trimIndent()
        val snippet = WebSnippetFetcher.parseHtml("https://dutmanual.example.edu.cn/course", html)
        assertFalse(snippet.text.contains("Ctrl K"))
        assertFalse(snippet.text.contains("选择主题"))
        assertTrue(snippet.text.contains("预选、正选和补退选"))
        val summary = WebSnippetFetcher.extractHumanSummary(snippet.text, 120)
        assertTrue(summary.contains("预选、正选和补退选"))
    }

    @Test
    fun addCalendarEventsToolBatchImportsExamsWithYearRollover() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("vela_cal_tool").toFile()
        val inserted = mutableListOf<CalendarDraft>()
        try {
            val dec28 = java.time.LocalDateTime.of(2026, 12, 28, 9, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val tools = DefaultProactiveWebTools(
                filesDir = dir,
                calendarWriter = { draft ->
                    inserted += draft
                    CalendarWriteOutcome.Inserted(inserted.size.toLong())
                },
                clock = { dec28 },
            )
            val payload = org.json.JSONArray()
                .put(org.json.JSONObject().put("title", "微积分 1").put("start_time", "1/4 10:05").put("end_time", "1/4 11:45"))
                .put(org.json.JSONObject().put("title", "大学英语 1").put("start_time", "2027-01-06 13:30").put("end_time", "2027-01-06 15:10"))
            val res = tools.addCalendarEvents(payload)
            assertTrue(res.getBoolean("ok"))
            org.junit.Assert.assertEquals(2, res.getInt("added_count"))
            org.junit.Assert.assertEquals(2, inserted.size)
            val firstYear = java.time.Instant.ofEpochMilli(inserted[0].startAtMillis)
                .atZone(java.time.ZoneId.systemDefault()).year
            org.junit.Assert.assertEquals(2027, firstYear)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun openClawRoutingKeepsRetryAndCalendarInLlmLoopAndPersistsTurns() {
        val retryDecision = com.dallovers.phoneagent.autonomy.OpenClawPhoneRouteDecision(
            intent = com.dallovers.phoneagent.autonomy.OpenClawIntent.EXECUTE_PHONE,
            targetApp = "",
        )
        assertTrue(shouldRouteOpenClawThroughLlmTools("再试一次", retryDecision))
        assertTrue(shouldRouteOpenClawThroughLlmTools("帮我导入日历", retryDecision))

        val explicitAppDecision = com.dallovers.phoneagent.autonomy.OpenClawPhoneRouteDecision(
            intent = com.dallovers.phoneagent.autonomy.OpenClawIntent.EXECUTE_PHONE,
            targetApp = "学习通",
        )
        assertFalse(shouldRouteOpenClawThroughLlmTools("去学习通看看有没有作业", explicitAppDecision))

        val blockedDecision = com.dallovers.phoneagent.autonomy.OpenClawPhoneRouteDecision(
            intent = com.dallovers.phoneagent.autonomy.OpenClawIntent.BLOCKED_BY_SHIELD,
            targetApp = "微信",
        )
        assertFalse(shouldRouteOpenClawThroughLlmTools("打开微信发消息", blockedDecision))

        val encoded = encodeWeChatTurnsJson(
            mapOf("u1" to listOf("user" to "1月4日微积分考试", "assistant" to "已记下")),
        )
        val decoded = decodeWeChatTurnsJson(encoded)
        org.junit.Assert.assertEquals(2, decoded["u1"]?.size)
        org.junit.Assert.assertEquals("1月4日微积分考试", decoded["u1"]?.get(0)?.second)
    }
}
