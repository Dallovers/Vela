package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.proactive.ProactiveSignal
import com.dallovers.phoneagent.proactive.SignalSource
import com.dallovers.phoneagent.proactive.WhitelistApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Cross-v0.6 regression fence spanning v8/v9/v10/v11.
 * Locks red lines (WeChat never automated, finance never unlocked, high-risk
 * always confirmed) and audits every owner-facing string for engineering leaks.
 */
class V06SafetyAndCopyGuardTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_796_000_000_000L

    private fun signal(app: String, title: String, content: String = "", pkg: String = app) = ProactiveSignal(
        source = SignalSource.NOTIFICATION,
        sourceApp = pkg,
        sourceLabel = app,
        title = title,
        content = content,
        dedupKey = "$app-$title",
        createdAt = now,
    )

    @Test
    fun legacyMigrationPlusFullAutoStillLocksWeChatAndFinance() {
        val store = AppAccessPolicyStore(File(temp.root, "policy.json"))
        val migrated = store.migrateFromLegacy(
            notificationWhitelist = listOf(
                WhitelistApp(SensitiveAppShield.WECHAT_PACKAGE, "微信"),
                WhitelistApp("com.eg.android.AlipayGphone", "支付宝"),
                WhitelistApp("com.icbc", "工商银行"),
            ),
            appRules = listOf(
                AppSafetyRule(appName = "微信", packageHint = SensitiveAppShield.WECHAT_PACKAGE, policy = AppRulePolicy.ALLOW_SECONDARY),
                AppSafetyRule(appName = "支付宝", packageHint = "com.eg.android.AlipayGphone", policy = AppRulePolicy.ALLOW_SECONDARY),
                AppSafetyRule(appName = "工商银行", packageHint = "com.icbc", policy = AppRulePolicy.ALLOW_SECONDARY),
            ),
            approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK,
        )
        assertTrue(migrated >= 3)
        store.setGlobalMode(GlobalAutonomyMode.FULL_AUTO)

        // Even a direct escalation attempt is clamped back to listen-only or forbidden.
        assertEquals(AppAccessLevel.NOTIFY_ONLY, (store.setLevel(SensitiveAppShield.WECHAT_PACKAGE, AppAccessLevel.UNLIMITED, "微信") as AppAccessSetResult.Accepted).level)
        assertEquals(AppAccessLevel.FORBIDDEN, (store.setLevel("com.eg.android.AlipayGphone", AppAccessLevel.UNLIMITED, "支付宝") as AppAccessSetResult.Accepted).level)
        assertEquals(AppAccessLevel.FORBIDDEN, (store.setLevel("com.icbc", AppAccessLevel.ASK_BEFORE_ACTION, "工商银行") as AppAccessSetResult.Accepted).level)

        val mode = store.snapshot().globalMode
        listOf(AppAccessAction.READ_SCREEN, AppAccessAction.OPEN_AND_ACT, AppAccessAction.SENSITIVE_WRITE_OR_SEND).forEach { action ->
            val wechat = AppAccessPolicyEngine.evaluate(SensitiveAppShield.WECHAT_PACKAGE, action, mode, store.levelFor(SensitiveAppShield.WECHAT_PACKAGE))
            assertEquals(AppAccessVerdict.DENY, wechat.verdict)
            assertCleanCopy(wechat.reason)

            val alipay = AppAccessPolicyEngine.evaluate("com.eg.android.AlipayGphone", action, mode, store.levelFor("com.eg.android.AlipayGphone"))
            assertEquals(AppAccessVerdict.DENY, alipay.verdict)
            assertCleanCopy(alipay.reason)

            val bank = AppAccessPolicyEngine.evaluate("com.icbc", action, mode, store.levelFor("com.icbc"))
            assertEquals(AppAccessVerdict.DENY, bank.verdict)
            assertCleanCopy(bank.reason)
        }
        assertEquals(AppAccessVerdict.ALLOW, AppAccessPolicyEngine.evaluate(
            SensitiveAppShield.WECHAT_PACKAGE,
            AppAccessAction.LISTEN_NOTIFICATION,
            mode,
            store.levelFor(SensitiveAppShield.WECHAT_PACKAGE),
        ).verdict)
    }

    @Test
    fun watchdogReconAndSafetyGateNeverAutomateWeChat() {
        // Watchdog: WeChat is never routed to a zero-red-dot or secondary channel.
        val engine = WatchdogEngine(WatchdogStore(File(temp.root, "watchdog.json")))
        val created = engine.createFromScreen(
            packageName = SensitiveAppShield.WECHAT_PACKAGE,
            appLabel = "微信",
            screenText = "等一个活动结果",
            detectedUrl = "",
            nowMillis = now,
        )
        assertTrue(created is WatchdogCreationResult.Created)
        val task = (created as WatchdogCreationResult.Created).task
        assertEquals(WatchdogChannel.NOTIFICATION_TOPIC, task.channel)
        assertFalse(task.mayClearOriginUnread)
        assertCleanCopy(engine.confirmationFor(task))

        // Recon: default state never opens WeChat.
        val recon = ReconPolicyEngine(File(temp.root, "recon.json"))
        val skip = recon.decide(signal("微信", "有新消息", "点开看看"), ReconState(secondaryReady = true, nowMillis = now))
        assertTrue(skip is ReconDecision.Skip)
        assertCleanCopy((skip as ReconDecision.Skip).reason)

        // Execution gate: read-only recon sandbox blocks WeChat and every write.
        val profile = OwnerMemoryProfile()
        val sandbox = RuntimeContext(readOnlyRecon = true, reconAllowedPackages = setOf("com.chaoxing.mobile"), nowMillis = now)
        listOf(ActionKind.OPEN_APP, ActionKind.READ_CONTENT, ActionKind.SEND_MESSAGE, ActionKind.PAYMENT).forEach { kind ->
            val verdict = SafetyPolicyEvaluator.evaluate(
                profile,
                ActionRequest(kind = kind, targetApp = "微信", targetPackage = SensitiveAppShield.WECHAT_PACKAGE),
                sandbox,
            )
            assertEquals(Verdict.BLOCK, verdict.verdict)
            assertCleanCopy(verdict.reason)
        }
    }

    @Test
    fun fullAutoNeverWaivesHighRiskConfirmation() {
        val profile = OwnerMemoryProfile(approvalMode = ApprovalPolicyMode.AUTO_SAFE_ASK_HIGH_RISK)
        listOf(ActionKind.SEND_MESSAGE, ActionKind.PAYMENT, ActionKind.DELETE_DATA, ActionKind.SUBMIT_FORM).forEach { kind ->
            val verdict = SafetyPolicyEvaluator.evaluate(
                profile,
                ActionRequest(kind = kind, targetApp = "学习通", targetPackage = "com.chaoxing.mobile"),
                RuntimeContext(nowMillis = now),
            )
            assertTrue(verdict.mustAsk)
            assertCleanCopy(verdict.reason)
        }
    }

    @Test
    fun deepSeekFailureReasonsAreCleanNaturalChinese() {
        val secretToken = "sk-TEST_SECRET_TOKEN_123456"
        val transport = object : DeepSeekHttpTransport {
            override fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse =
                DeepSeekHttpResponse(401, "{\"code\":40003,\"message\":\"invalid token $secretToken\"}")
        }
        val client = DeepSeekAccountAuthClient(transport = transport)
        val texts = mutableListOf<String>()
        when (val r = client.fetchProfile(secretToken)) {
            is DeepSeekAuthResult.Failure -> texts.add(r.reason)
            else -> error("expected failure")
        }
        when (val r = client.fetchBalance("")) {
            is DeepSeekAuthResult.Failure -> texts.add(r.reason)
            else -> error("expected failure")
        }
        texts.add(client.authInit(client.generatePkce(), "http://127.0.0.1:8765/oauth/callback").let {
            when (it) {
                is DeepSeekAuthResult.Failure -> it.reason
                else -> ""
            }
        })
        texts.forEach { text ->
            if (text.isNotBlank()) {
                assertCleanCopy(text)
                assertFalse("密钥泄露：$text", text.contains("sk-") || text.contains(secretToken))
            }
        }
    }

    @Test
    fun weChatBotAndAttachmentMessagesAreCleanNaturalChinese() {
        val transport = object : ClawBotHttpTransport {
            override fun request(request: ClawBotHttpRequest): ClawBotHttpResponse =
                ClawBotHttpResponse(503, "{\"errcode\":-14,\"errmsg\":\"paused\"}")
        }
        val client = WeChatClawBotClient(transport = transport)
        val texts = listOf(
            (client.fetchQrCode() as ClawBotQrResult.Failure).reason,
            client.getUpdates("bot-secret-token-value").errorMessage,
            client.fetchAttachment(ClawBotInboundMessage(msgId = "m1", fromUserId = "u1")).errorMessage,
        )
        texts.forEach { assertCleanCopy(it) }
        texts.forEach { assertFalse("凭证泄露：$it", it.contains("bot-secret-token-value")) }

        val signal = client.toProactiveSignal(
            ClawBotInboundMessage(msgId = "m2", fromUserId = "u1", contextToken = "CTX_SECRET", text = "把这份文件收好"),
        )
        assertCleanCopy(signal.title + signal.content)
        assertFalse(signal.content.contains("CTX_SECRET"))
    }

    @Test
    fun notificationClassifierAndLocalTemplatesAreCleanNaturalChinese() {
        val classifier = NotificationAdClassifier()
        val samples = listOf(
            signal("限时特惠", "领红包秒杀，回T退订"),
            signal("验证码", "你的验证码是 482910"),
            signal("菜鸟驿站", "取件码 12-3-4567，菜鸟驿站求实店"),
            signal("高数作业", "12月28日 23:59 前交第3章习题"),
            signal("导师", "导师请你下午到办公室讨论论文"),
        )
        samples.forEach { assertCleanCopy(classifier.classify(it).reason) }

        val router = NotificationTokenBudgetRouter(TokenBudgetStore(File(temp.root, "budget.json")))
        samples.forEach { s ->
            val card = NotificationTemplateRenderer().render(s)
            assertCleanCopy(card.title, card.body, card.actionHint)
            val routed = router.route(NotificationRouteInput(s, nowMillis = now))
            assertCleanCopy(routed.reason)
            routed.card?.let { assertCleanCopy(it.title, it.body, it.actionHint) }
        }
    }

    @Test
    fun v11ExtractorFailureCopyAndSafetyReasonsAreClean() {
        val extractor = AttachmentContentExtractor(maxEntryBytes = 64)
        val statuses = listOf(
            extractor.extract(ByteArray(0), "empty.txt"),
            extractor.extract(byteArrayOf(1, 2, 3), "unknown.bin"),
            extractor.extract("%PDF-1.4\n/Filter /FlateDecode\n%%EOF".toByteArray(Charsets.ISO_8859_1), "scan.pdf"),
            extractor.extract(byteArrayOf(0x89.toByte(), 0x50), "pic.png"),
            extractor.extract("PK\u0003\u0004broken".toByteArray(Charsets.ISO_8859_1), "bomb.docx"),
        )
        statuses.forEach { assertCleanCopy(it.errorMessage) }

        val fileVerdict = SafetyPolicyEvaluator.evaluateFileAccess(
            path = "私密/密码本.txt",
            operation = FileOperation.DELETE,
            profile = OwnerMemoryProfile(),
        )
        assertCleanCopy(fileVerdict.reason)
    }

    @Test
    fun noOwnerFacingCopyContainsSecretsOrTokens() {
        val copy = listOf(
            DeepSeekAuthResult.Failure("登录已经过期，请重新连一下").reason,
            ClawBotAttachmentResult(errorMessage = "文件解不开，可能已经过期").errorMessage,
            NotificationTemplateRenderer().render(signal("学习通", "作业提醒")).body,
        )
        copy.forEach { assertFalse("密钥/工程标记泄露：$it", SECRET_REGEX.containsMatchIn(it)) }
    }

    private fun assertCleanCopy(vararg parts: String) {
        val text = parts.joinToString(" ")
        assertTrue("文案不能为空", text.isNotBlank())
        assertFalse("英文枚举泄露：$text", ENUM_REGEX.containsMatchIn(text))
        assertFalse("裸包名泄露：$text", PACKAGE_REGEX.containsMatchIn(text))
        assertFalse("公文前缀泄露：$text", OFFICIAL_REGEX.containsMatchIn(text))
        assertFalse("工程术语泄露：$text", ENGINEERING_REGEX.containsMatchIn(text))
        assertFalse("密钥/凭证泄露：$text", SECRET_REGEX.containsMatchIn(text))
    }

    private companion object {
        val ENUM_REGEX = Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""")
        val PACKAGE_REGEX = Regex("""com\.[A-Za-z0-9_.]+""")
        val OFFICIAL_REGEX = Regex("""(性质：|起因：|背景：|结论：|摘要：|说明：|备注：)""")
        val ENGINEERING_REGEX = Regex("""(Accessibility|Projection|Whitelist|BLOCK_AUTO|NOTIFY_ONLY|VelaVirtualDisplay|USE_LLM|USE_LOCAL_TEMPLATE|SILENT_LOCAL_ONLY)""")
        val SECRET_REGEX = Regex("""(sk-[A-Za-z0-9_-]{6,}|bearer\s+[A-Za-z0-9._-]{6,}|x-dsh-auth-token|code_verifier|aeskey|encrypted_query_param|bot_token)""", RegexOption.IGNORE_CASE)
    }
}
