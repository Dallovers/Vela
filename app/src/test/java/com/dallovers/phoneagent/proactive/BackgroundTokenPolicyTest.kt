package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.InterpretationContext
import com.dallovers.phoneagent.autonomy.LlmSignalInterpreter
import com.dallovers.phoneagent.autonomy.LlmTextClient
import com.dallovers.phoneagent.autonomy.ProposalPriority
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundTokenPolicyTest {
    private val weChat = "com.tencent.mm"
    private val study = "com.chaoxing.mobile"
    private val shopping = "com.taobao.taobao"

    private fun proposal(
        sourceApp: String = study,
        source: SignalSource = SignalSource.NOTIFICATION,
        title: String = "作业提醒",
        situation: String = "",
        summary: String = "",
    ) = ProactiveProposal(
        source = source,
        sourceLabel = "测试",
        title = title,
        summary = summary,
        recommendedPrompt = "看看这条",
        sourceApp = sourceApp,
        situation = situation,
    )

    @Test fun ordinaryShoppingNotificationNeverCallsTheModel() {
        val decision = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            localUrgent = false,
            localPriority = ProposalPriority.ACTIONABLE,
            inCooldown = false,
        )
        assertEquals(BackgroundTokenPolicy.Decision.LocalOnly, decision)
    }

    @Test fun urgentLocalRuleAllowsModelCall() {
        val decision = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            localUrgent = true,
            localPriority = ProposalPriority.ACTIONABLE,
            inCooldown = false,
        )
        assertEquals(BackgroundTokenPolicy.Decision.AllowModel(BackgroundTokenPolicy.SpendReason.URGENT_RULE), decision)
    }

    @Test fun localUrgentPriorityAloneAllowsModelCall() {
        val decision = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            localUrgent = false,
            localPriority = ProposalPriority.URGENT,
            inCooldown = false,
        )
        assertTrue(decision is BackgroundTokenPolicy.Decision.AllowModel)
    }

    @Test fun focusAppAllowsModelCallOnlyOutsideCooldown() {
        val allowed = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = weChat,
            localUrgent = false,
            localPriority = ProposalPriority.ACTIONABLE,
            inCooldown = false,
        )
        assertEquals(BackgroundTokenPolicy.Decision.AllowModel(BackgroundTokenPolicy.SpendReason.FOCUS_APP), allowed)

        val cooled = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = weChat,
            localUrgent = true,
            localPriority = ProposalPriority.URGENT,
            inCooldown = true,
        )
        assertEquals(BackgroundTokenPolicy.Decision.LocalOnly, cooled)
    }

    @Test fun focusAppsOnlyApplyToNotifications() {
        val screenshot = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.SCREENSHOT,
            sourceApp = study,
            localUrgent = false,
            localPriority = ProposalPriority.ACTIONABLE,
            inCooldown = false,
        )
        assertEquals(BackgroundTokenPolicy.Decision.LocalOnly, screenshot)
        val customFocus = BackgroundTokenPolicy.decideSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            localUrgent = false,
            localPriority = ProposalPriority.ACTIONABLE,
            inCooldown = false,
            focusPackages = setOf(shopping),
        )
        assertEquals(BackgroundTokenPolicy.Decision.AllowModel(BackgroundTokenPolicy.SpendReason.FOCUS_APP), customFocus)
    }

    @Test fun textUrgencyDetectionMatchesLocalRules() {
        assertTrue(BackgroundTokenPolicy.textLooksUrgent("今晚 22:00 之前交实验报告"))
        assertTrue(BackgroundTokenPolicy.textLooksUrgent("紧急：马上确认"))
        assertFalse(BackgroundTokenPolicy.textLooksUrgent("这周有空一起吃饭吗"))
        assertFalse(BackgroundTokenPolicy.textLooksUrgent(""))
    }

    @Test fun threadNarrationIsLocalForOrdinaryCardsAndAllowedForUrgentOrFocus() {
        val ordinary = proposal(sourceApp = "", source = SignalSource.CALENDAR, title = "课程提醒")
        assertFalse(BackgroundTokenPolicy.shouldNarrateThread(ordinary, urgent = false, inCooldown = false))

        val urgent = proposal(title = "实验报告今晚截止", situation = "今晚截止")
        assertTrue(BackgroundTokenPolicy.proposalLooksUrgent(urgent))
        assertTrue(BackgroundTokenPolicy.shouldNarrateThread(urgent, urgent = true, inCooldown = false))

        val focus = proposal(sourceApp = study, title = "新作业发布")
        assertTrue(BackgroundTokenPolicy.shouldNarrateThread(focus, urgent = false, inCooldown = false))
        assertFalse(BackgroundTokenPolicy.shouldNarrateThread(focus, urgent = true, inCooldown = true))
        // Explicit owner request (追问 / 总结) always allowed, even in cooldown.
        assertTrue(BackgroundTokenPolicy.shouldNarrateThread(ordinary, urgent = false, inCooldown = true, explicitUserRequest = true))
    }

    @Test fun localOnlyShareShowsSavings() {
        assertEquals(0.8, BackgroundTokenPolicy.localOnlyShare(total = 10, modelCalls = 2), 0.0001)
        assertEquals(1.0, BackgroundTokenPolicy.localOnlyShare(total = 0, modelCalls = 0), 0.0001)
        assertEquals(0.0, BackgroundTokenPolicy.localOnlyShare(total = 5, modelCalls = 9), 0.0001)
    }

    @Test fun interpreterSkipsModelForOrdinaryNotification() {
        var calls = 0
        val client = object : LlmTextClient {
            override fun complete(prompt: String, timeoutMs: Long): String? {
                calls++
                return """{"title":"模型改写","summary":"模型总结","priority":"ACTIONABLE"}"""
            }
        }
        val interpreter = LlmSignalInterpreter(
            client = client,
            focusPackages = { emptySet() },
        )
        val signal = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            title = "店铺上新",
            content = "秋季新品上市，欢迎看看",
            dedupKey = "k1",
        )
        val result = interpreter.interpret(signal, OwnerMemoryProfile(), InterpretationContext())
        assertEquals(0, calls)
        assertFalse(result.title.contains("模型改写"))
    }

    @Test fun interpreterCallsModelForUrgentOrFocusSignal() {
        var calls = 0
        val client = object : LlmTextClient {
            override fun complete(prompt: String, timeoutMs: Long): String? {
                calls++
                return """{"title":"模型改写","summary":"模型总结","priority":"URGENT","urgent":true,"assistantPitch":"今晚要交"}"""
            }
        }
        val interpreter = LlmSignalInterpreter(
            client = client,
            focusPackages = { setOf(weChat) },
        )
        val urgent = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = shopping,
            title = "通知",
            content = "今晚 22:00 截止提交作业",
            dedupKey = "k2",
        )
        interpreter.interpret(urgent, OwnerMemoryProfile(), InterpretationContext())
        assertEquals(1, calls)

        val focus = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = weChat,
            title = "张老师",
            content = "明天上课的教室改到 302 了",
            dedupKey = "k3",
        )
        interpreter.interpret(focus, OwnerMemoryProfile(), InterpretationContext())
        assertEquals(2, calls)
    }

    @Test fun interpreterRespectsCooldownProbe() {
        var calls = 0
        val client = object : LlmTextClient {
            override fun complete(prompt: String, timeoutMs: Long): String? {
                calls++
                return """{"title":"模型改写","summary":"模型总结"}"""
            }
        }
        val interpreter = LlmSignalInterpreter(
            client = client,
            focusPackages = { setOf(weChat) },
            inCooldown = { true },
        )
        val signal = ProactiveSignal(
            source = SignalSource.NOTIFICATION,
            sourceApp = weChat,
            title = "通知",
            content = "今晚 22:00 截止提交作业",
            dedupKey = "k4",
        )
        interpreter.interpret(signal, OwnerMemoryProfile(), InterpretationContext())
        assertEquals(0, calls)
    }
}
