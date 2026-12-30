package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.AppSafetyRule
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.proactive.WhitelistApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v10: atomic persistence, shield-clamped writes, lossless legacy migration. */
class AppAccessPolicyStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun store(file: File = temp.newFile()) = AppAccessPolicyStore(file)

    @Test
    fun defaultsComeFromEngineWithoutPersistedEntries() {
        val s = store()
        assertEquals(AppAccessLevel.NOTIFY_ONLY, s.levelFor("com.tencent.mm"))
        assertEquals(AppAccessLevel.FORBIDDEN, s.levelFor("com.eg.android.AlipayGphone"))
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, s.levelFor("com.chaoxing.mobile"))
        assertEquals(GlobalAutonomyMode.DEFAULT, s.snapshot().globalMode)
    }

    @Test
    fun setLevelAndGlobalModeRoundTripAtomically() {
        val file = temp.newFile("roundtrip.json")
        val s = store(file)
        val result = s.setLevel("com.chaoxing.mobile", AppAccessLevel.UNLIMITED, "学习通")
        assertTrue(result is AppAccessSetResult.Accepted)
        assertEquals(AppAccessLevel.UNLIMITED, (result as AppAccessSetResult.Accepted).level)
        assertFalse(result.clamped)
        assertFalse(result.message.contains("com.chaoxing"))
        s.setGlobalMode(GlobalAutonomyMode.STRICT)

        val reloaded = store(file)
        assertEquals(AppAccessLevel.UNLIMITED, reloaded.levelFor("com.chaoxing.mobile"))
        assertEquals("学习通", reloaded.labelFor("com.chaoxing.mobile"))
        assertEquals(GlobalAutonomyMode.STRICT, reloaded.snapshot().globalMode)
        assertFalse(temp.root.listFiles()!!.any { it.name == "roundtrip.json.tmp" })
    }

    @Test
    fun weChatEscalationIsClampedAndPersistedAsNotifyOnly() {
        val s = store()
        for (requested in listOf(AppAccessLevel.UNLIMITED, AppAccessLevel.ASK_BEFORE_ACTION)) {
            val result = s.setLevel("com.tencent.mm", requested)
            assertTrue(result is AppAccessSetResult.Accepted)
            val accepted = result as AppAccessSetResult.Accepted
            assertEquals(AppAccessLevel.NOTIFY_ONLY, accepted.level)
            assertTrue(accepted.clamped)
            assertFalse("提示中不得出现包名", accepted.message.contains("com.tencent"))
        }
        val decision = AppAccessPolicyEngine.evaluate(
            "com.tencent.mm", AppAccessAction.OPEN_AND_ACT,
            GlobalAutonomyMode.FULL_AUTO, s.levelFor("com.tencent.mm"),
        )
        assertEquals(AppAccessVerdict.DENY, decision.verdict)
    }

    @Test
    fun financeEscalationIsClampedToForbidden() {
        val s = store()
        val result = s.setLevel("com.icbc", AppAccessLevel.UNLIMITED)
        assertTrue(result is AppAccessSetResult.Accepted)
        assertEquals(AppAccessLevel.FORBIDDEN, (result as AppAccessSetResult.Accepted).level)
        assertTrue(result.clamped)
        assertEquals(AppAccessLevel.FORBIDDEN, s.levelFor("com.icbc"))
    }

    @Test
    fun ownerCanTightenWeChatToForbidden() {
        val s = store()
        val result = s.setLevel("com.tencent.mm", AppAccessLevel.FORBIDDEN)
        assertEquals(AppAccessLevel.FORBIDDEN, (result as AppAccessSetResult.Accepted).level)
        assertEquals(AppAccessVerdict.DENY, AppAccessPolicyEngine.evaluate(
            "com.tencent.mm", AppAccessAction.LISTEN_NOTIFICATION,
            GlobalAutonomyMode.DEFAULT, s.levelFor("com.tencent.mm"),
        ).verdict)
    }

    @Test
    fun removeLevelRestoresEngineDefault() {
        val s = store()
        s.setLevel("com.chaoxing.mobile", AppAccessLevel.UNLIMITED)
        assertTrue(s.removeLevel("com.chaoxing.mobile"))
        assertFalse(s.removeLevel("com.chaoxing.mobile"))
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, s.levelFor("com.chaoxing.mobile"))
    }

    @Test
    fun migrationMapsWhitelistAndAppRulesWithoutLoss() {
        val s = store()
        val count = s.migrateFromLegacy(
            notificationWhitelist = listOf(
                WhitelistApp("com.chaoxing.mobile", "学习通"),
                WhitelistApp("com.tencent.mm", "微信"),
                WhitelistApp("com.sports.app", "运动助手"),
            ),
            appRules = listOf(
                AppSafetyRule(id = "1", appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY),
                AppSafetyRule(id = "2", appName = "微信", packageHint = "com.tencent.mm", policy = AppRulePolicy.BLOCK_AUTO),
                AppSafetyRule(id = "3", appName = "支付宝 / 银行支付类", packageHint = "payment", policy = AppRulePolicy.BLOCK_AUTO),
            ),
            approvalMode = ApprovalPolicyMode.ALWAYS_ASK,
        )
        assertEquals(4, count)
        assertEquals(AppAccessLevel.UNLIMITED, s.levelFor("com.chaoxing.mobile"))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, s.levelFor("com.tencent.mm"))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, s.levelFor("com.sports.app"))
        assertEquals(AppAccessLevel.FORBIDDEN, s.levelFor("payment"))
        assertEquals(GlobalAutonomyMode.STRICT, s.snapshot().globalMode)
        assertTrue(s.snapshot().migratedFromLegacy)
        assertEquals("学习通", s.labelFor("com.chaoxing.mobile"))
    }

    @Test
    fun migrationIsNonDestructiveAndIdempotent() {
        val s = store()
        s.setLevel("com.chaoxing.mobile", AppAccessLevel.FORBIDDEN)
        s.setGlobalMode(GlobalAutonomyMode.FULL_AUTO)
        s.migrateFromLegacy(
            notificationWhitelist = listOf(WhitelistApp("com.chaoxing.mobile", "学习通")),
            appRules = listOf(AppSafetyRule(appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY)),
            approvalMode = ApprovalPolicyMode.ALWAYS_ASK,
        )
        assertEquals(AppAccessLevel.FORBIDDEN, s.levelFor("com.chaoxing.mobile"))
        assertEquals(GlobalAutonomyMode.FULL_AUTO, s.snapshot().globalMode)
        val before = s.snapshot().levels.size
        assertEquals(0, s.migrateFromLegacy(
            notificationWhitelist = listOf(WhitelistApp("com.chaoxing.mobile", "学习通")),
            appRules = listOf(AppSafetyRule(appName = "学习通", packageHint = "com.chaoxing.mobile", policy = AppRulePolicy.ALLOW_SECONDARY)),
            approvalMode = ApprovalPolicyMode.ALWAYS_ASK,
        ))
        assertEquals(before, s.snapshot().levels.size)
        assertEquals(GlobalAutonomyMode.FULL_AUTO, s.snapshot().globalMode)
        assertEquals(1, s.migrateFromLegacy(notificationWhitelist = listOf(WhitelistApp("com.new.app", "新应用"))))
        assertEquals(AppAccessLevel.NOTIFY_ONLY, s.levelFor("com.new.app"))
    }

    @Test
    fun corruptedJsonAndWrongSchemaFallBackToDefaults() {
        val file = temp.newFile("broken.json")
        file.writeText("{not-json", Charsets.UTF_8)
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, store(file).levelFor("com.chaoxing.mobile"))
        file.writeText("""{"schemaVersion":999,"levels":{"com.tencent.mm":"unlimited"}}""", Charsets.UTF_8)
        assertEquals(AppAccessLevel.NOTIFY_ONLY, store(file).levelFor("com.tencent.mm"))
    }

    @Test
    fun injectedShieldEscalationInJsonIsClampedOnLoad() {
        val file = temp.newFile("intruder.json")
        file.writeText("""{"schemaVersion":1,"globalMode":"full_auto","levels":{"com.tencent.mm":"unlimited","com.icbc":"ask_before_action"},"labels":{}}""", Charsets.UTF_8)
        val s = store(file)
        assertEquals(AppAccessLevel.NOTIFY_ONLY, s.levelFor("com.tencent.mm"))
        assertEquals(AppAccessLevel.FORBIDDEN, s.levelFor("com.icbc"))
    }

    @Test
    fun blankIdentifierIsRejected() {
        val result = store().setLevel("   ", AppAccessLevel.UNLIMITED)
        assertTrue(result is AppAccessSetResult.Rejected)
    }

    @Test
    fun clearRemovesPersistedFile() {
        val file = temp.newFile("clear.json")
        val s = store(file)
        s.setLevel("com.chaoxing.mobile", AppAccessLevel.UNLIMITED)
        s.clear()
        assertFalse(file.isFile)
        assertEquals(AppAccessLevel.ASK_BEFORE_ACTION, s.levelFor("com.chaoxing.mobile"))
    }
}
