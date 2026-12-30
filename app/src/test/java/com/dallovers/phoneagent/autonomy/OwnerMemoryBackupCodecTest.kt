package com.dallovers.phoneagent.autonomy

import com.dallovers.phoneagent.memory.AppRulePolicy
import com.dallovers.phoneagent.memory.ApprovalPolicyMode
import com.dallovers.phoneagent.memory.OwnerMemoryProfile
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OwnerMemoryBackupCodecTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun sampleProfile() = OwnerMemoryProfile(
        identityNote = "叫我小陈",
        courses = listOf("线性代数", "模拟电路"),
        defaultStudyFolder = "Documents/Vela",
        quietHours = "22:30 - 07:30",
        approvalMode = ApprovalPolicyMode.ALWAYS_ASK,
        appRules = OwnerMemoryProfile.defaultAppRules().map {
            if (it.appName == "学习通") it.copy(policy = AppRulePolicy.ALLOW_SECONDARY) else it
        },
        habitRules = listOf(com.dallovers.phoneagent.memory.OwnerHabitRule(triggerText = "学习通发作业", actionText = "整理要点")),
    )

    @Test
    fun fullRoundTripPreservesProfileAndShortTerm() {
        val items = listOf(
            ShortTermMemoryItem("下周二考线性代数", "线性代数", now, now + 5 * 24 * 3600_000L, MemorySource.NOTIFICATION),
        )
        val json = OwnerMemoryBackupCodec.export(sampleProfile(), items, now)
        val result = OwnerMemoryBackupCodec.parse(json)
        assertTrue(result is BackupResult.Success)
        val payload = (result as BackupResult.Success).payload
        assertEquals("叫我小陈", payload.profile.identityNote)
        assertEquals(listOf("线性代数", "模拟电路"), payload.profile.courses)
        assertEquals("22:30 - 07:30", payload.profile.quietHours)
        assertEquals(ApprovalPolicyMode.ALWAYS_ASK, payload.profile.approvalMode)
        assertEquals(1, payload.profile.habitRules.size)
        assertEquals(1, payload.shortTermMemories.size)
        assertEquals(MemorySource.NOTIFICATION, payload.shortTermMemories.first().source)
    }

    @Test
    fun badJsonFailsSafely() {
        val result = OwnerMemoryBackupCodec.parse("{not-json")
        assertTrue(result is BackupResult.Invalid)
        assertTrue((result as BackupResult.Invalid).reason.contains("没有改动本机记忆"))
    }

    @Test
    fun emptyJsonFailsSafely() {
        assertTrue(OwnerMemoryBackupCodec.parse("") is BackupResult.Invalid)
    }

    @Test
    fun versionMismatchFailsSafely() {
        val json = JSONObject(OwnerMemoryBackupCodec.export(sampleProfile(), emptyList(), now))
            .put("schemaVersion", 99).toString()
        val result = OwnerMemoryBackupCodec.parse(json)
        assertTrue(result is BackupResult.Invalid)
        assertTrue((result as BackupResult.Invalid).reason.contains("版本"))
    }

    @Test
    fun wrongKindFailsSafely() {
        val json = JSONObject(OwnerMemoryBackupCodec.export(sampleProfile(), emptyList(), now))
            .put("kind", "random_export").toString()
        assertTrue(OwnerMemoryBackupCodec.parse(json) is BackupResult.Invalid)
    }

    @Test
    fun exportNeverContainsExtraFieldsOrSecrets() {
        val json = OwnerMemoryBackupCodec.export(sampleProfile(), emptyList(), now)
        assertFalse(json.contains("apiKey"))
        assertFalse(json.contains("chatHistory"))
        assertFalse(json.contains("notificationBody"))
        assertFalse(json.contains("sk-"))
        assertEquals(
            OwnerMemoryBackupCodec.SCHEMA_VERSION,
            JSONObject(json).optInt("schemaVersion"),
        )
    }

    @Test
    fun expiredShortTermItemsAreExcluded() {
        val expired = ShortTermMemoryItem("上周的事", "近况", now - 10 * 24 * 3600_000L, now - 3600_000L)
        val active = ShortTermMemoryItem("下周二考高数", "高等数学", now, now + 5 * 24 * 3600_000L)
        val json = OwnerMemoryBackupCodec.export(sampleProfile(), listOf(expired, active), now)
        val payload = (OwnerMemoryBackupCodec.parse(json) as BackupResult.Success).payload
        assertEquals(1, payload.shortTermMemories.size)
        assertEquals("下周二考高数", payload.shortTermMemories.first().content)
    }

    @Test
    fun restoredPayloadCanReplaceLocalStores() {
        val json = OwnerMemoryBackupCodec.export(
            sampleProfile(),
            listOf(ShortTermMemoryItem("在赶模电报告", "模拟电路", now, now + 5 * 24 * 3600_000L)),
            now,
        )
        val payload = (OwnerMemoryBackupCodec.parse(json) as BackupResult.Success).payload
        val memoryStore = OwnerMemoryStore(File(temp.root, "owner.json"))
        val shortStore = ShortTermMemoryStore(File(temp.root, "short.json"))
        memoryStore.replaceFromBackup(payload.profile)
        shortStore.replaceAll(payload.shortTermMemories, now)
        assertEquals(listOf("线性代数", "模拟电路"), memoryStore.profile.value.courses)
        assertEquals(1, shortStore.all(now).size)
    }
}
