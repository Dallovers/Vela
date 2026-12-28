package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.7 static design-hygiene guard: pure-JVM file scan + owner-facing copy audit.
 * Keeps the current baseline green with a small, auditable legacy whitelist while
 * blocking every new raw AlertDialog, legacy green hex literal or wordy copy.
 */
class V07DesignHygieneGuardTest {
    private val now = 1_796_400_000_000L

    @Test
    fun noNewRawAlertDialogOutsideAuditedLegacyWhitelist() {
        val actual = allKotlinFiles()
            .map { it.relativeTo(sourceRoot()).invariantSeparatorsPath }
            .associateWith { path -> File(sourceRoot(), path).readText().countOccurrences(RAW_ALERT_DIALOG) }
            .filterValues { it > 0 }

        val unexpected = actual.filterKeys { it !in LEGACY_ALERT_DIALOG_COUNTS }
        assertTrue("新增了默认 AlertDialog：${unexpected.keys}", unexpected.isEmpty())

        LEGACY_ALERT_DIALOG_COUNTS.forEach { (path, baseline) ->
            val current = actual[path] ?: 0
            assertTrue("$path 基线 $baseline 处，现在 $current 处，禁止新增默认弹窗", current <= baseline)
        }
    }

    @Test
    fun pageComponentsNeverHardcodeLegacyGreenHex() {
        val actual = allKotlinFiles()
            .filter { it.relativeTo(sourceRoot()).invariantSeparatorsPath !in THEME_TOKEN_FILES }
            .associate { file ->
                file.relativeTo(sourceRoot()).invariantSeparatorsPath to LEGACY_GREEN_HEX.findAll(file.readText()).count()
            }
            .filterValues { it > 0 }

        val unexpected = actual.filterKeys { it !in LEGACY_GREEN_HEX_WHITELIST }
        assertTrue("新增页面旧绿硬编码：$unexpected", unexpected.isEmpty())
        LEGACY_GREEN_HEX_WHITELIST.forEach { (path, baseline) ->
            val current = actual[path] ?: 0
            assertTrue("$path 基线 $baseline 处旧绿，现在 $current 处，禁止新增", current <= baseline)
        }
    }

    @Test
    fun slimmedAutonomySourceHasNoOfficialeseEnumsPackagesOrWordyLiteral() {
        val violations = mutableListOf<String>()
        SLIMMED_COPY_FILES.forEach { name ->
            val text = File(File(sourceRoot(), "autonomy"), name).readText()
            STRING_LITERAL.findAll(text).forEach { match ->
                val literal = match.groupValues[1]
                if (literal.length < 6 || !literal.any { it in '\u4e00'..'\u9fff' }) return@forEach
                if (PROMPT_WHITELIST.any { literal.contains(it) }) return@forEach
                if (literal.contains("\\d") || literal.contains("\\s") || literal.contains('[') ||
                    literal.contains('(') || literal.contains('|')
                ) return@forEach
                if (OFFICIAL_PREFIX.containsMatchIn(literal)) violations += "$name 公文词：$literal"
                if (ENUM_REGEX.containsMatchIn(literal)) violations += "$name 英文枚举：$literal"
                if (PACKAGE_REGEX.containsMatchIn(literal)) violations += "$name 裸包名：$literal"
                if (literal.length > MAX_OWNER_FACING_LITERAL) violations += "$name 超长文案(${literal.length}字)：$literal"
            }
        }
        assertTrue("对外文案违规：\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun templateCardsAreUltraShortAndDirect() {
        val renderer = NotificationTemplateRenderer()
        val samples = listOf(
            signal("菜鸟驿站", "您的快递已到，取件码 12-3-4567，菜鸟驿站求实店"),
            signal("高数作业", "12月28日 23:59 前交第3章习题"),
            signal("面试通知", "明天下午两点面试"),
            signal(title = "在吗", content = "在吗，晚上一起吃饭吗", app = "微信"),
            signal("价格有变化", "你盯的显卡有更新，降了两百"),
            signal("图书馆", "明天开放时间调整为八点"),
        )
        samples.forEach { s ->
            val card = renderer.render(s)
            assertTrue("标题过长：${card.title}", card.title.length <= 8)
            assertTrue("正文过长：${card.body}", card.body.length <= 60)
            assertTrue("按钮过长：${card.actionHint}", card.actionHint.length <= 6)
            assertNoWordyOrEngineeringLeak(card.title, card.body, card.actionHint)
        }
    }

    @Test
    fun routerReasonsAreShortAndClean() {
        val budget = TokenBudgetStore(File.createTempFile("v07_budget", ".json").apply { delete() })
        val router = NotificationTokenBudgetRouter(budget)
        val s = signal("验证码", "你的验证码是 482910")
        val reasons = listOf(
            router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.AD_BLOCK)).reason,
            router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.SILENT_ARCHIVE)).reason,
            router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.URGENT_NOTIFY)).reason,
            router.route(NotificationRouteInput(s, nowMillis = now, decision = NotificationDecision.TODAY_DIGEST)).reason,
        )
        reasons.forEach { reason ->
            assertTrue("路由说明过长：$reason", reason.length <= 10)
            assertNoWordyOrEngineeringLeak(reason)
        }
        budget.clear()
    }

    @Test
    fun dailyDigestDropsPreachySentences() {
        val engine = DailyOwnerDigestEngine()
        val emptyContext = DailyDigestContext(profile = OwnerMemoryProfile(), nowMillis = now)
        val morning = engine.generateMorningPlan(emptyContext)!!
        val evening = engine.generateEveningWrapUp(emptyContext)!!
        listOf(morning, evening).forEach { text ->
            assertTrue(text.length <= 120)
            assertTrue(text.lines().size <= 3)
            assertFalse("残留说教句：$text", PREACHY_PHRASES.any { text.contains(it) })
            assertNoWordyOrEngineeringLeak(text)
        }
        assertTrue(morning.contains("今天日程比较轻松"))
        assertTrue(evening.contains("晚安"))
    }

    @Test
    fun accessReasonsAreShortWithoutWeakeningShield() {
        val pairs = listOf(
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.FORBIDDEN),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.LISTEN_NOTIFICATION, GlobalAutonomyMode.DEFAULT, AppAccessLevel.NOTIFY_ONLY),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.NOTIFY_ONLY),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.READ_SCREEN, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.STRICT, AppAccessLevel.UNLIMITED),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.OPEN_AND_ACT, GlobalAutonomyMode.DEFAULT, AppAccessLevel.UNLIMITED),
            AppAccessPolicyEngine.evaluate("com.chaoxing.mobile", AppAccessAction.SENSITIVE_WRITE_OR_SEND, GlobalAutonomyMode.FULL_AUTO, AppAccessLevel.ASK_BEFORE_ACTION),
        )
        pairs.forEach { decision ->
            assertTrue("权限说明过长：${decision.reason}", decision.reason.length <= 16)
            assertNoWordyOrEngineeringLeak(decision.reason)
        }
        // Shield reasons are audited transitionally: still natural Chinese, never an enum or package.
        val wechat = AppAccessPolicyEngine.evaluate(SensitiveAppShield.WECHAT_PACKAGE, AppAccessAction.OPEN_AND_ACT)
        assertEquals(AppAccessVerdict.DENY, wechat.verdict)
        assertEquals(AppAccessLevel.NOTIFY_ONLY, wechat.effectiveLevel)
        assertNoWordyOrEngineeringLeak(wechat.reason)
        val escalated = AppAccessPolicyEngine.evaluate(
            SensitiveAppShield.WECHAT_PACKAGE,
            AppAccessAction.OPEN_AND_ACT,
            GlobalAutonomyMode.FULL_AUTO,
            AppAccessLevel.UNLIMITED,
        )
        assertEquals(AppAccessVerdict.DENY, escalated.verdict)
        assertTrue(escalated.shieldLocked)
        assertNoWordyOrEngineeringLeak(escalated.reason)
    }

    @Test
    fun overviewLabelsAreTwoToFiveCharsWithExactNumbersAndNoSubtitle() {
        val overview = OwnerOverviewMetrics.fromCounts(
            OwnerOverviewCounts(
                fileCount = 30,
                shortTermMemoryCount = 12,
                autoRememberedCount = 5,
                savedCallsToday = 18,
                estimatedSavedTokensToday = 21600,
                activeWatchdogs = 2,
                adsBlockedToday = 7,
                pendingPickups = 3,
            ),
        )
        assertEquals(7, overview.metrics.size)
        assertEquals("全部记忆 42", overview.headline.cardText)
        assertEquals("今日省调用 18", overview.byKey(OverviewMetricKey.SAVED_CALLS)!!.cardText)
        assertEquals("省额度 21600", overview.byKey(OverviewMetricKey.SAVED_TOKENS)!!.cardText)
        overview.metrics.forEach { metric ->
            assertTrue("标签过短：${metric.label}", metric.label.length in 2..5)
            assertFalse("标签含副标题或工程词：${metric.label}", Regex("""[A-Za-z0-9_：:，。；\s]""").containsMatchIn(metric.label))
            assertEquals(metric.value.toString(), metric.cardText.removePrefix(metric.label).trim())
        }
    }

    @Test
    fun extractorAndShieldCopyStayCleanUnderLegacyWhitelist() {
        val extractor = AttachmentContentExtractor()
        val messages = listOf(
            extractor.extract(ByteArray(0), "empty.txt").errorMessage,
            extractor.extract(byteArrayOf(1, 2, 3), "bin.zip").errorMessage,
            extractor.extract(byteArrayOf(0x89.toByte(), 0x50), "pic.png").errorMessage,
            SensitiveAppShield.blockReasonFor(SensitiveAppShield.WECHAT_PACKAGE),
            SensitiveAppShield.blockReasonFor("com.eg.android.AlipayGphone"),
        )
        messages.forEach { assertNoWordyOrEngineeringLeak(it) }
    }

    private fun signal(title: String, content: String = "", app: String = "学习通") = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = app,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = app + title,
        createdAt = now,
    )

    private fun assertNoWordyOrEngineeringLeak(vararg parts: String) {
        val text = parts.joinToString(" ")
        assertFalse("英文枚举：$text", ENUM_REGEX.containsMatchIn(text))
        assertFalse("裸包名：$text", PACKAGE_REGEX.containsMatchIn(text))
        assertFalse("公文前缀：$text", OFFICIAL_PREFIX.containsMatchIn(text))
        assertFalse("说教废话：$text", PREACHY_PHRASES.any { text.contains(it) })
    }

    private fun sourceRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        for (i in 0 until 6) {
            val current = dir ?: break
            val candidate = File(current, "app/src/main/java/com/dallovers/phoneagent")
            if (candidate.isDirectory) return candidate
            dir = current.parentFile
        }
        error("找不到 app/src/main/java/com/dallovers/phoneagent，请从项目根目录运行测试")
    }

    private fun allKotlinFiles(): List<File> = walkKotlin(sourceRoot())

    private fun walkKotlin(dir: File): List<File> = dir.listFiles().orEmpty().flatMap { child ->
        when {
            child.isDirectory -> walkKotlin(child)
            child.name.endsWith(".kt") -> listOf(child)
            else -> emptyList()
        }
    }

    private fun String.countOccurrences(needle: String): Int {
        var count = 0
        var idx = indexOf(needle)
        while (idx >= 0) {
            count++
            idx = indexOf(needle, idx + needle.length)
        }
        return count
    }

    private companion object {
        const val RAW_ALERT_DIALOG = "AlertDialog("
        const val MAX_OWNER_FACING_LITERAL = 40

        /** Auditable legacy whitelist from baseline bc6e2b7; exact per-file counts, never allowed to grow. */
        val LEGACY_ALERT_DIALOG_COUNTS = mapOf(
            "FileConversationUi.kt" to 2,
            "MainActivity.kt" to 1,
            "SessionWorkspace.kt" to 3,
            "WorkspaceFilesPage.kt" to 2,
            "ui/control/PhoneControlScreen.kt" to 1,
            "ui/files/FilesAndMemoryScreen.kt" to 13,
            "ui/proactive/ProactiveHubScreen.kt" to 1,
        )
        /** Auditable legacy green hex in baseline bc6e2b7 page components; exact per-file counts. */
        val LEGACY_GREEN_HEX_WHITELIST = mapOf(
            "ui/files/FilesAndMemoryScreen.kt" to 1,
        )
        val THEME_TOKEN_FILES = setOf(
            "ui/theme/VelaTheme.kt",
            "ui/theme/VelaThemeTokens.kt",
            "ui/design/VelaThemeTokens.kt",
        )
        val SLIMMED_COPY_FILES = listOf(
            "NotificationTokenBudgetRouter.kt",
            "DailyOwnerDigestEngine.kt",
            "AppAccessPolicyEngine.kt",
            "AttachmentContentExtractor.kt",
            "OwnerOverviewMetrics.kt",
        )
        /** Internal LLM rewrite instructions, not owner-facing strings. */
        val PROMPT_WHITELIST = listOf("请把它改得", "1. 说清楚", "2. 保留草稿", "3. 最多 3 行")

        val PREACHY_PHRASES = listOf(
            "按自己的节奏来就好", "建议早点休息", "忙完就", "想先提醒你",
            "有空顺路取一下", "记得留点时间", "有空看一眼", "不会打断你",
        )
        val OFFICIAL_PREFIX = Regex("""(性质|起因|背景|结论|摘要|说明|备注)：""")
        val ENUM_REGEX = Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""")
        val PACKAGE_REGEX = Regex("""com\.[A-Za-z0-9_.]+""")
        val LEGACY_GREEN_HEX = Regex(
            """0x(?:FF)?(?:10B981|0F3D4C|065F46|059669|34D399|4FD1C5|A7F3D0|D1FAE5|ECFDF5)""",
            RegexOption.IGNORE_CASE,
        )
        val STRING_LITERAL = Regex("\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"")
    }
}
