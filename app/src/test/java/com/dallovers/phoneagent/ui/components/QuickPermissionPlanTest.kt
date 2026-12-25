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
}
