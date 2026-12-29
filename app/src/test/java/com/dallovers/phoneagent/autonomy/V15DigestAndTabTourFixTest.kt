package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

/** v15: morning/weChat digest truncation fix + 4-tab onboarding tour progress. */
class V15DigestAndTabTourFixTest {
    @get:Rule val temp = TemporaryFolder()
    private val engine = DailyOwnerDigestEngine()
    private val now = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 28, 8, 0) }.timeInMillis

    private fun sig(title: String, content: String) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = "学习通",
        title = title,
        content = content,
        dedupKey = title + content,
    )

    private fun ctx(vararg signals: ProactiveSignal) = DailyDigestContext(
        profile = OwnerMemoryProfile(),
        signals = signals.toList(),
        nowMillis = now,
    )

    private fun assertBalancedBrackets(text: String) {
        val stack = ArrayDeque<Char>()
        val pairs = mapOf('(' to ')', '（' to '）', '「' to '」', '【' to '】', '《' to '》')
        for (ch in text) {
            when {
                ch in pairs -> stack.addLast(ch)
                pairs.values.contains(ch) && stack.isNotEmpty() && pairs[stack.last()] == ch -> stack.removeLast()
            }
        }
        assertTrue("残留未闭合括号：$text", stack.isEmpty())
    }

    @Test
    fun weChatDigestAllowsUpTo260CharsAndKeepsCompleteDates() {
        val longContent = "微信里转发来的消息：📢 期末考试时间安排：1. 12月28日 10:00 思政，" +
            "2. 12月29日 14:00 高等数学，3. 12月30日 09:00 大学英语，请带好学生证与准考证，提前十五分钟到场签到。"
        val result = engine.generateWeChatDigest(ctx(sig("教务通知", longContent)), maxChars = 260)
        assertNotNullText(result)
        assertTrue("微信完整版应超过 120 字：${result!!.length}", result.length <= 260)
        assertTrue(result.contains("12月28日 10:00"))
        assertBalancedBrackets(result)
    }

    @Test
    fun longDetailNeverLeavesHalfOpenBracket() {
        val content = "期末安排（含补考与缓考说明：12月28日 10:00 思政考试，12月29日 14:00 高等数学，" +
            "12月30日 09:00 大学英语，地点在教学楼 B204 与求实楼 302，务必携带学生证）请互相转告。"
        val weChat = engine.generateWeChatDigest(ctx(sig("考试安排", content)), maxChars = 200)
        assertNotNullText(weChat)
        assertBalancedBrackets(weChat!!)
        assertFalse(weChat.trimEnd().endsWith("（"))
        assertFalse(weChat.trimEnd().endsWith("("))
        val morning = engine.generateMorningPlan(ctx(sig("考试安排", content)))
        assertNotNullText(morning)
        assertBalancedBrackets(morning!!)
    }

    @Test
    fun morningPlanStaysWithin120CompatibilityLimit() {
        val content = "微信里转发来的消息：📢 期末考试时间安排：1. 12月28日 10:00 思政，2. 12月29日 14:00 高等数学，请提前到场"
        val plan = engine.generateMorningPlan(ctx(sig("考试通知", content)))
        assertNotNullText(plan)
        assertTrue("早安规划不能超过 120 字：${plan!!.length}", plan.length <= 120)
        assertTrue(plan.lines().size <= 3)
        assertBalancedBrackets(plan)
    }

    @Test
    fun stripsVerboseForwardingSourcePrefix() {
        val content = "微信里转发来的消息：📢 期末考试时间安排：1. 12月28日 10:00 思政"
        val plan = engine.generateMorningPlan(ctx(sig("微信里转发来的消息：期末考试时间安排", content)))
        assertNotNullText(plan)
        assertFalse("不应保留冗长来源前缀：$plan", plan!!.contains("微信里转发来的消息"))
        assertFalse(plan.contains("📢"))
        assertTrue(plan.contains("12月28日 10:00"))
    }

    @Test
    fun weChatDigestCleansSourcePrefixAndKeepsMainItem() {
        val digest = engine.generateWeChatDigest(
            ctx(sig("转发消息：期末安排", "微信转发消息：📢 期末考试：12月28日 10:00 思政")),
        )
        assertNotNullText(digest)
        assertFalse(digest!!.contains("微信转发消息"))
        assertTrue(digest.contains("期末考试"))
        assertTrue(digest.contains("12月28日 10:00"))
    }

    @Test
    fun truncationNeverSplitsNumericDateOrClock() {
        val content = "请于12月28日10点30分前提交高等数学第2章习题与实验报告（详见教务处通知），" +
            "地点在求实楼302教室，务必带上学生证和校园卡，别迟到。"
        (120..260 step 20).forEach { max ->
            val digest = engine.generateWeChatDigest(ctx(sig("提交提醒", content)), maxChars = max)
            assertNotNullText(digest)
            assertBalancedBrackets(digest!!)
            assertTrue("截断超长：$digest", digest.length <= max)
            val danglingDate = Regex("""(?:12月\d{0,1}|\d{1,2}[:：]\d{0,1})$""").containsMatchIn(digest.trimEnd('。', '，', ' ', '\n'))
            assertFalse("出现半个日期或时刻：$digest", danglingDate)
        }
    }

    @Test
    fun weChatDigestEmptyContextReturnsCleanCopy() {
        assertEquals("今天日程比较轻松，暂时没有快截止的事项。", engine.generateWeChatDigest(ctx()))
    }

    @Test
    fun freshStateHasAllFourTabToursFalse() {
        val state = OnboardingProgressStore(File(temp.root, "onboarding.json")).state()
        assertFalse(state.chatTourDone)
        assertFalse(state.proactiveTourDone)
        assertFalse(state.filesTourDone)
        assertFalse(state.settingsTourDone)
        assertFalse(state.allTabToursDone)
    }

    @Test
    fun markTabTourDoneSupportsEnglishAndChineseKeys() {
        val file = File(temp.root, "tabs.json")
        val store = OnboardingProgressStore(file)
        store.markTabTourDone("chat", now)
        store.markTabTourDone("主动页", now + 1)
        store.markTabTourDone("FILES", now + 2)
        store.markTabTourDone("设置", now + 3)
        assertTrue(store.state().allTabToursDone)
        val json = JSONObject(file.readText())
        assertTrue(json.getBoolean("chatTourDone"))
        assertTrue(json.getBoolean("proactiveTourDone"))
        assertTrue(json.getBoolean("filesTourDone"))
        assertTrue(json.getBoolean("settingsTourDone"))
    }

    @Test
    fun unknownTabKeyIsIgnoredWithoutThrowing() {
        val store = OnboardingProgressStore(File(temp.root, "unknown.json"))
        val before = store.state()
        assertEquals(before, store.markTabTourDone("unknown_tab", now))
    }

    @Test
    fun legacySpotlightDoneMigratesToChatTourDone() {
        val file = File(temp.root, "legacy.json")
        file.writeText(JSONObject().put("schemaVersion", 1).put("spotlightDone", true).toString())
        val state = OnboardingProgressStore(file).state()
        assertTrue(state.spotlightDone)
        assertTrue("旧 spotlightDone 应迁移为 chatTourDone", state.chatTourDone)
        assertFalse(state.proactiveTourDone)
    }

    @Test
    fun explicitFalseChatTourIsNotOverriddenByMigration() {
        val file = File(temp.root, "explicit.json")
        file.writeText(JSONObject().put("schemaVersion", 1)
            .put("spotlightDone", true).put("chatTourDone", false).toString())
        assertFalse(OnboardingProgressStore(file).state().chatTourDone)
    }

    @Test
    fun resetAllToursClearsEverythingAndPersists() {
        val store = OnboardingProgressStore(File(temp.root, "reset.json"))
        store.complete(1, now)
        store.skipSecondaryGuide(now)
        store.markTabTourDone("chat", now)
        store.markTabTourDone("proactive", now)
        store.markTabTourDone("files", now)
        store.markTabTourDone("settings", now)
        val reset = store.resetAllTours(now + 1000L)
        assertFalse(reset.allTabToursDone)
        assertFalse(reset.spotlightDone)
        assertFalse(reset.skippedSecondaryGuide)
        assertFalse(reset.isCompleted)
        assertEquals(0, reset.lastStepIndex)
        assertEquals(now + 1000L, reset.dismissedAtMillis)
    }

    @Test
    fun allowedKeysWhitelistCoversAllFourNewFields() {
        val keys = OnboardingProgressStore.ALLOWED_KEYS
        assertTrue(keys.containsAll(listOf(
            "chatTourDone", "proactiveTourDone", "filesTourDone", "settingsTourDone",
        )))
        assertTrue(keys.all { it in setOf(
            "schemaVersion", "completedVersion", "lastStepIndex", "spotlightDone",
            "skippedSecondaryGuide", "dismissedAtMillis", "chatTourDone",
            "proactiveTourDone", "filesTourDone", "settingsTourDone", "updatedAt",
        ) })
    }

    private fun assertNotNullText(value: String?) {
        assertTrue("结果不应为空", value != null && value.isNotBlank())
    }
}
