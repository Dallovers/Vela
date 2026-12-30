package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

class NotificationTokenBudgetRouterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 27, 10, 0)
    }.timeInMillis

    private fun signal(
        title: String,
        content: String,
        app: String = "学习通",
        source: SignalSource = SignalSource.NOTIFICATION,
    ) = ProactiveSignal(
        source = source,
        sourceApp = app,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = title + content,
        createdAt = now,
    )

    private fun store(
        name: String = "token_budget.json",
        config: TokenBudgetConfig = TokenBudgetConfig(),
    ) = TokenBudgetStore(File(temp.root, name), config)

    @Test
    fun ordinaryNotificationUsesLocalTemplateWithoutLlm() {
        val budget = store()
        val router = NotificationTokenBudgetRouter(budget)
        val result = router.route(NotificationRouteInput(signal("课程通知", "高数作业更新了，有空看一下"), nowMillis = now))

        assertEquals(LlmRouteDecision.USE_LOCAL_TEMPLATE, result.decision)
        assertNotNull(result.card)
        assertFalse(result.llmUsedRecorded)
        assertTrue(result.estimatedTokensSaved > 0)
        assertEquals(0, budget.snapshot(now).usedToday)
        assertEquals(1, budget.snapshot(now).localTemplateCountToday)
    }

    @Test
    fun adAndSilentArchiveAreSilentLocalOnly() {
        val budget = store()
        val router = NotificationTokenBudgetRouter(budget)
        val s = signal("限时特惠", "点开领券")

        val ad = router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.AD_BLOCK))
        val silent = router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.SILENT_ARCHIVE))

        assertEquals(LlmRouteDecision.SILENT_LOCAL_ONLY, ad.decision)
        assertEquals(LlmRouteDecision.SILENT_LOCAL_ONLY, silent.decision)
        assertNull(ad.card)
        assertNull(silent.card)
        assertEquals(2, budget.snapshot(now).silentCountToday)
        assertEquals(0, budget.snapshot(now).usedToday)
    }

    @Test
    fun urgentNotificationUsesLlmWhenBudgetAvailable() {
        val budget = store()
        val router = NotificationTokenBudgetRouter(budget)
        val result = router.route(NotificationRouteInput(
            signal("验证码", "你的登录验证码是 482910，五分钟内有效"),
            nowMillis = now,
            decision = NotificationDecision.URGENT_NOTIFY,
        ))

        assertEquals(LlmRouteDecision.USE_LLM, result.decision)
        assertTrue(result.llmUsedRecorded)
        assertEquals(0, result.estimatedTokensSaved)
        assertEquals(1, budget.snapshot(now).usedThisHour)
        assertEquals(1, budget.snapshot(now).usedToday)
    }

    @Test
    fun userInitiatedCallsRespectHourlyQuotaThenDegradeToLocalCard() {
        val budget = store(config = TokenBudgetConfig(maxLlmPerHour = 2, maxLlmPerDay = 10))
        val router = NotificationTokenBudgetRouter(budget)
        val s = signal("帮我总结", "把今天这几条通知理一下")

        assertEquals(LlmRouteDecision.USE_LLM, router.route(NotificationRouteInput(s, nowMillis = now, userInitiated = true)).decision)
        assertEquals(LlmRouteDecision.USE_LLM, router.route(NotificationRouteInput(s, nowMillis = now + 60_000L, userInitiated = true)).decision)
        val third = router.route(NotificationRouteInput(s, nowMillis = now + 120_000L, userInitiated = true))

        assertEquals(LlmRouteDecision.USE_LOCAL_TEMPLATE, third.decision)
        assertNotNull(third.card)
        assertFalse(third.llmUsedRecorded)
        assertEquals(2, budget.snapshot(now).usedThisHour)
    }

    @Test
    fun hourlyQuotaResetsInNextHourWithoutTouchingDailyTotal() {
        val budget = store(config = TokenBudgetConfig(maxLlmPerHour = 1, maxLlmPerDay = 5))
        val router = NotificationTokenBudgetRouter(budget)
        val s = signal("面试提醒", "明天上午十点面试")
        assertEquals(LlmRouteDecision.USE_LLM, router.route(NotificationRouteInput(s, nowMillis = now, userInitiated = true)).decision)
        assertEquals(LlmRouteDecision.USE_LOCAL_TEMPLATE, router.route(NotificationRouteInput(s, nowMillis = now + 60_000L, userInitiated = true)).decision)
        assertEquals(LlmRouteDecision.USE_LLM, router.route(NotificationRouteInput(s, nowMillis = now + 3600_000L, userInitiated = true)).decision)
        assertEquals(2, budget.snapshot(now + 3600_000L).usedToday)
    }

    @Test
    fun urgentNeverSilencedWhenDailyQuotaExhausted() {
        val budget = store(config = TokenBudgetConfig(maxLlmPerHour = 10, maxLlmPerDay = 1))
        val router = NotificationTokenBudgetRouter(budget)
        val s = signal("考试提醒", "明天上午考高数")
        assertEquals(LlmRouteDecision.USE_LLM, router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.URGENT_NOTIFY)).decision)

        val degraded = router.route(NotificationRouteInput(s, nowMillis = now + 3600_000L, decision = NotificationDecision.URGENT_NOTIFY))
        assertEquals(LlmRouteDecision.USE_LOCAL_TEMPLATE, degraded.decision)
        assertNotNull(degraded.card)
        assertTrue(degraded.card!!.body.isNotBlank())
    }

    @Test
    fun countersPersistAcrossInstancesAndRollOverNextDay() {
        val file = File(temp.root, "persist.json")
        val first = TokenBudgetStore(file)
        first.recordLlmUsed(now)
        first.recordLocalTemplate(now)
        first.recordSilentLocal(now)

        val next = TokenBudgetStore(file)
        val snap = next.snapshot(now)
        assertEquals(1, snap.usedToday)
        assertEquals(1, snap.localTemplateCountToday)
        assertEquals(1, snap.silentCountToday)
        assertEquals(2, snap.savedCallsToday)
        assertEquals(2400, snap.estimatedSavedTokensToday)

        val tomorrow = now + 24L * 3600_000L
        val fresh = next.snapshot(tomorrow)
        assertEquals(0, fresh.usedToday)
        assertEquals(0, fresh.usedThisHour)
        assertEquals(0, fresh.savedCallsToday)
    }

    @Test
    fun corruptedBudgetJsonDegradesSafely() {
        val file = File(temp.root, "broken.json")
        file.writeText("{not valid json", Charsets.UTF_8)
        assertEquals(0, TokenBudgetStore(file).snapshot(now).usedToday)
        assertTrue(TokenBudgetStore(file).recordLlmUsed(now))

        val wrongVersion = File(temp.root, "wrong_version.json")
        wrongVersion.writeText("{\"schemaVersion\":99,\"usedToday\":500}", Charsets.UTF_8)
        assertEquals(0, TokenBudgetStore(wrongVersion).snapshot(now).usedToday)
    }

    @Test
    fun expressTemplateRendersPickupCodeAndStation() {
        val card = NotificationTemplateRenderer().render(
            signal("菜鸟驿站", "您的快递已到，取件码 12-3-4567，菜鸟驿站求实店"),
        )
        assertEquals(LocalTemplateKind.EXPRESS_PICKUP, card.kind)
        assertTrue(card.body.contains("12-3-4567"))
        assertTrue(card.body.contains("菜鸟驿站求实店"))
        assertCleanOwnerCopy(card.title, card.body, card.actionHint)
    }

    @Test
    fun courseTemplateUsesPresentTimeAndNeverFabricates() {
        val renderer = NotificationTemplateRenderer()
        val timed = renderer.render(signal("高数作业", "12月28日 23:59 前交第3章习题"))
        assertEquals(LocalTemplateKind.COURSE_ASSIGNMENT, timed.kind)
        assertTrue(timed.body.contains("12月28日"))
        assertCleanOwnerCopy(timed.title, timed.body, timed.actionHint)

        val untimed = renderer.render(signal("班级通知", "本周有班会，记得参加"))
        assertFalse(untimed.body.contains("要在null"))
        assertCleanOwnerCopy(untimed.title, untimed.body, untimed.actionHint)
    }

    @Test
    fun scheduleChatWatchdogAndGeneralTemplatesAreNaturalChinese() {
        val renderer = NotificationTemplateRenderer()
        val schedule = renderer.render(signal("面试通知", "明天下午两点面试"))
        assertEquals(LocalTemplateKind.SCHEDULE_REMINDER, schedule.kind)
        assertTrue(schedule.body.contains("明天下午两点"))

        val chat = renderer.render(signal("在吗", "在吗，晚上一起吃饭吗", app = "微信"))
        assertEquals(LocalTemplateKind.CHAT_DIGEST, chat.kind)
        assertTrue(chat.body.contains("在吗"))

        val watchdog = renderer.render(signal("价格有变化", "你盯的显卡有更新，降了两百"))
        assertEquals(LocalTemplateKind.WEB_WATCHDOG, watchdog.kind)

        val general = renderer.render(signal("图书馆", "明天开放时间调整为八点"))
        assertEquals(LocalTemplateKind.GENERAL, general.kind)
        listOf(schedule, chat, watchdog, general).forEach {
            assertCleanOwnerCopy(it.title, it.body, it.actionHint)
        }
    }

    @Test
    fun rendererStripsPackageNamesEnumWordsAndOfficialese() {
        val card = NotificationTemplateRenderer().render(
            signal(
                "NOTIFY_ONLY com.tencent.mm",
                "性质：结论：这里是正文，包含 BLOCK_AUTO 和 com.eg.android.AlipayGphone",
                app = "com.tencent.mm",
            ),
        )
        val all = card.title + card.body + card.actionHint
        assertFalse(all.contains("com.tencent.mm"))
        assertFalse(all.contains("NOTIFY_ONLY"))
        assertFalse(all.contains("BLOCK_AUTO"))
        assertFalse(all.contains("性质："))
        assertFalse(all.contains("结论："))
        assertCleanOwnerCopy(all)
    }

    private fun assertCleanOwnerCopy(vararg parts: String) {
        val text = parts.joinToString(" ")
        assertFalse("英文枚举泄露：$text", Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""").containsMatchIn(text))
        assertFalse("裸包名泄露：$text", Regex("""com\.[A-Za-z0-9_.]+""").containsMatchIn(text))
        assertFalse("公文前缀泄露：$text", Regex("""(性质：|起因：|背景：|结论：|摘要：|说明：)""").containsMatchIn(text))
    }
}
