package com.dallovers.phoneagent.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickPermissionPlanTest {
    @Test
    fun unlockOrderAsksRuntimeDialogsFirstThenSettingsPages() {
        assertEquals(
            listOf(
                QuickPermission.RUNTIME,
                QuickPermission.READ_SMS,
                QuickPermission.NOTIFICATION_LISTENER,
                QuickPermission.ACCESSIBILITY,
                QuickPermission.ALL_FILES,
                QuickPermission.BATTERY,
            ),
            QuickPermission.entries.toList(),
        )
        assertTrue(QuickPermission.RUNTIME.runtime)
        assertTrue(QuickPermission.entries.drop(1).none { it.runtime && it != QuickPermission.READ_SMS })
        // Optional READ_SMS is its own toggleable runtime dialog, not part of the grouped RUNTIME ask.
        assertTrue(QuickPermission.READ_SMS.runtime)
        assertTrue(QuickPermission.READ_SMS.optional)
        assertEquals(android.Manifest.permission.READ_SMS, QuickPermission.READ_SMS.permission)
        assertTrue(QuickPermission.entries.filter { it != QuickPermission.READ_SMS }.none { it.optional })
    }

    @Test
    fun pendingKeepsOnlyLockedGatesInUnlockOrder() {
        val ready = mapOf(
            QuickPermission.RUNTIME to true,
            QuickPermission.READ_SMS to true,
            QuickPermission.NOTIFICATION_LISTENER to false,
            QuickPermission.ACCESSIBILITY to true,
            QuickPermission.ALL_FILES to false,
            QuickPermission.BATTERY to false,
        )
        assertEquals(
            listOf(
                QuickPermission.NOTIFICATION_LISTENER,
                QuickPermission.ALL_FILES,
                QuickPermission.BATTERY,
            ),
            QuickPermissionPlan.pending(ready),
        )
        assertTrue(QuickPermissionPlan.pending(QuickPermission.entries.associateWith { true }).isEmpty())
        assertEquals(
            QuickPermission.entries.toList(),
            QuickPermissionPlan.pending(emptyMap()),
        )
    }

    @Test
    fun pendingTreatsMissingFlagsAsLockedNotGranted() {
        val partial = mapOf(
            QuickPermission.RUNTIME to true,
            QuickPermission.NOTIFICATION_LISTENER to true,
        )
        val left = QuickPermissionPlan.pending(partial)
        assertEquals(
            listOf(
                QuickPermission.READ_SMS,
                QuickPermission.ACCESSIBILITY,
                QuickPermission.ALL_FILES,
                QuickPermission.BATTERY,
            ),
            left,
        )
        assertFalse(left.contains(QuickPermission.RUNTIME))
    }

    @Test
    fun queueOnlyKeepsChosenLockedGatesInUnlockOrder() {
        val ready = mapOf(
            QuickPermission.RUNTIME to true,
            QuickPermission.READ_SMS to false,
            QuickPermission.NOTIFICATION_LISTENER to false,
            QuickPermission.ACCESSIBILITY to false,
            QuickPermission.ALL_FILES to true,
            QuickPermission.BATTERY to false,
        )
        // Owner unticked accessibility and battery: only the chosen locked gate stays queued.
        assertEquals(
            listOf(QuickPermission.NOTIFICATION_LISTENER),
            QuickPermissionPlan.queue(
                ready,
                setOf(QuickPermission.NOTIFICATION_LISTENER, QuickPermission.ALL_FILES),
            ),
        )
        // Chosen locked gates keep the standard unlock order regardless of selection order.
        assertEquals(
            listOf(QuickPermission.NOTIFICATION_LISTENER, QuickPermission.ACCESSIBILITY),
            QuickPermissionPlan.queue(
                ready,
                setOf(QuickPermission.ACCESSIBILITY, QuickPermission.NOTIFICATION_LISTENER),
            ),
        )
        // The optional SMS gate is queued only when explicitly selected.
        assertEquals(
            listOf(QuickPermission.READ_SMS),
            QuickPermissionPlan.queue(ready, setOf(QuickPermission.READ_SMS)),
        )
        // Choosing only gates that are already ready queues nothing.
        assertTrue(QuickPermissionPlan.queue(ready, setOf(QuickPermission.RUNTIME, QuickPermission.ALL_FILES)).isEmpty())
        // Empty selection never queues anything; selecting everything matches the full pending list.
        assertTrue(QuickPermissionPlan.queue(ready, emptySet()).isEmpty())
        assertEquals(
            QuickPermissionPlan.pending(ready),
            QuickPermissionPlan.queue(ready, QuickPermission.entries.toSet()),
        )
    }

    @Test
    fun everyGateHasAReadableLabel() {
        QuickPermission.entries.forEach { permission ->
            assertTrue(permission.name, permission.label.isNotBlank())
        }
    }

    @Test
    fun everyGateMapsToOneWhitelistedShellGrantKind() {
        val kinds = QuickPermission.entries.map { it.shellGrantKind() }
        assertEquals(
            listOf("runtime", "sms", "notification_listener", "accessibility", "all_files", "battery"),
            kinds,
        )
        assertEquals(QuickPermission.entries.size, kinds.distinct().size)
    }

    @Test
    fun chatSentenceUnlocksNamedGates() {
        assertEquals(setOf(QuickPermission.READ_SMS), parsePermissionRequest("帮我打开短信权限"))
        assertEquals(setOf(QuickPermission.READ_SMS), parsePermissionRequest("把短信权限开一下"))
        assertEquals(setOf(QuickPermission.NOTIFICATION_LISTENER), parsePermissionRequest("开启通知使用权"))
        assertEquals(setOf(QuickPermission.ACCESSIBILITY), parsePermissionRequest("打开无障碍服务"))
        assertEquals(setOf(QuickPermission.ALL_FILES), parsePermissionRequest("打开所有文件访问权限"))
        assertEquals(setOf(QuickPermission.BATTERY), parsePermissionRequest("电池优化帮我开一下"))
        assertEquals(setOf(QuickPermission.RUNTIME), parsePermissionRequest("打开通知、相册和日历权限"))
        assertEquals(
            setOf(QuickPermission.READ_SMS, QuickPermission.NOTIFICATION_LISTENER),
            parsePermissionRequest("把短信权限和通知使用权都打开"),
        )
    }

    @Test
    fun chatSentenceAskingForEverythingTargetsEveryGate() {
        val all = QuickPermission.entries.toSet()
        assertEquals(all, parsePermissionRequest("帮我开全部权限"))
        assertEquals(all, parsePermissionRequest("一键解锁默认权限"))
        assertEquals(all, parsePermissionRequest("把权限都打开"))
        assertEquals(all, parsePermissionRequest("开权限"))
        assertEquals(all, parsePermissionRequest("检查一下权限并帮我全部开启"))
    }

    @Test
    fun chatSentenceOnlyCheckingStatusReturnsEmptyTargets() {
        assertEquals(emptySet<QuickPermission>(), parsePermissionRequest("检查一下权限"))
        assertEquals(emptySet<QuickPermission>(), parsePermissionRequest("看看还有哪些权限没开"))
        assertEquals(emptySet<QuickPermission>(), parsePermissionRequest("权限开了吗？"))
        assertEquals(emptySet<QuickPermission>(), parsePermissionRequest("权限状态怎么样"))
    }

    @Test
    fun unrelatedOrClosingSentencesAreNotPermissionRequests() {
        assertEquals(null, parsePermissionRequest("今天天气怎么样"))
        assertEquals(null, parsePermissionRequest("帮我把短信权限关掉"))
        assertEquals(null, parsePermissionRequest("帮我关闭权限"))
        assertEquals(null, parsePermissionRequest("我还没有读取日历的权限"))
        assertEquals(null, parsePermissionRequest("发给张敬哲的消息里提一下权限"))
    }
}
