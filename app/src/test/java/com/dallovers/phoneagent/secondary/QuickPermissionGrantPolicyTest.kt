package com.dallovers.phoneagent.secondary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickPermissionGrantPolicyTest {
    private class ScriptedRunner(
        private val results: (List<String>) -> QuickPermissionCommandResult = { QuickPermissionCommandResult(0, "") },
    ) : QuickPermissionCommandRunner {
        val commands = mutableListOf<List<String>>()
        override fun run(command: List<String>): QuickPermissionCommandResult {
            commands += command
            return results(command)
        }
    }

    @Test
    fun runtimeGrantsEveryDeclaredRuntimePermissionWithPmGrant() {
        val runner = ScriptedRunner()
        val granted = QuickPermissionGrantPolicy.grant(
            QuickPermissionGrantPolicy.KIND_RUNTIME,
            QuickPermissionGrantPolicy.PACKAGE,
            runner,
        )
        assertTrue(granted)
        val expected = QuickPermissionGrantPolicy.RUNTIME_PERMISSIONS.map {
            listOf("pm", "grant", QuickPermissionGrantPolicy.PACKAGE, it)
        }
        assertEquals(expected, runner.commands)
        assertTrue(expected.any { "android.permission.POST_NOTIFICATIONS" in it })
        assertTrue(expected.any { "android.permission.RECORD_AUDIO" in it })
        assertTrue(expected.any { "android.permission.READ_CALENDAR" in it })
    }

    @Test
    fun smsGrantIsOneReadOnlyPmGrant() {
        val runner = ScriptedRunner()
        assertTrue(
            QuickPermissionGrantPolicy.grant(
                QuickPermissionGrantPolicy.KIND_SMS,
                QuickPermissionGrantPolicy.PACKAGE,
                runner,
            ),
        )
        assertEquals(
            listOf(listOf("pm", "grant", QuickPermissionGrantPolicy.PACKAGE, "android.permission.READ_SMS")),
            runner.commands,
        )
    }

    @Test
    fun allFilesAndBatteryUseAppOpsAndDeviceIdle() {
        val files = ScriptedRunner()
        assertTrue(QuickPermissionGrantPolicy.grant(QuickPermissionGrantPolicy.KIND_ALL_FILES, QuickPermissionGrantPolicy.PACKAGE, files))
        assertEquals(
            listOf(listOf("appops", "set", QuickPermissionGrantPolicy.PACKAGE, "MANAGE_EXTERNAL_STORAGE", "allow")),
            files.commands,
        )
        val battery = ScriptedRunner()
        assertTrue(QuickPermissionGrantPolicy.grant(QuickPermissionGrantPolicy.KIND_BATTERY, QuickPermissionGrantPolicy.PACKAGE, battery))
        assertEquals(
            listOf(listOf("cmd", "deviceidle", "whitelist", "+${QuickPermissionGrantPolicy.PACKAGE}")),
            battery.commands,
        )
    }

    @Test
    fun notificationListenerUsesAllowListenerWhenAvailable() {
        val runner = ScriptedRunner()
        assertTrue(
            QuickPermissionGrantPolicy.grant(
                QuickPermissionGrantPolicy.KIND_NOTIFICATION_LISTENER,
                QuickPermissionGrantPolicy.PACKAGE,
                runner,
            ),
        )
        assertEquals(
            listOf(
                listOf(
                    "cmd",
                    "notification",
                    "allow_listener",
                    QuickPermissionGrantPolicy.NOTIFICATION_LISTENER_COMPONENT,
                ),
            ),
            runner.commands,
        )
    }

    @Test
    fun notificationListenerFallsBackToSecureSettingsMerge() {
        val runner = ScriptedRunner { command ->
            when {
                command.first() == "cmd" -> QuickPermissionCommandResult(1, "Unknown command")
                command.take(2) == listOf("settings", "get") ->
                    QuickPermissionCommandResult(0, "com.example.other/com.example.other.Listener")
                else -> QuickPermissionCommandResult(0, "")
            }
        }
        assertTrue(
            QuickPermissionGrantPolicy.grant(
                QuickPermissionGrantPolicy.KIND_NOTIFICATION_LISTENER,
                QuickPermissionGrantPolicy.PACKAGE,
                runner,
            ),
        )
        val expectedMerged =
            "com.example.other/com.example.other.Listener:${QuickPermissionGrantPolicy.NOTIFICATION_LISTENER_COMPONENT}"
        assertEquals(
            listOf(
                "cmd", "notification", "allow_listener", QuickPermissionGrantPolicy.NOTIFICATION_LISTENER_COMPONENT,
            ),
            runner.commands[0],
        )
        assertEquals(
            listOf("settings", "get", "secure", "enabled_notification_listeners"),
            runner.commands[1],
        )
        assertEquals(
            listOf("settings", "put", "secure", "enabled_notification_listeners", expectedMerged),
            runner.commands[2],
        )
    }

    @Test
    fun accessibilityMergesExistingServicesAndEnablesAccessibility() {
        val runner = ScriptedRunner { command ->
            if (command.take(2) == listOf("settings", "get")) {
                QuickPermissionCommandResult(0, "com.other.app/com.other.app.Svc")
            } else {
                QuickPermissionCommandResult(0, "")
            }
        }
        assertTrue(
            QuickPermissionGrantPolicy.grant(
                QuickPermissionGrantPolicy.KIND_ACCESSIBILITY,
                QuickPermissionGrantPolicy.PACKAGE,
                runner,
            ),
        )
        val expectedMerged =
            "com.other.app/com.other.app.Svc:${QuickPermissionGrantPolicy.ACCESSIBILITY_COMPONENT}"
        assertEquals(
            listOf("settings", "get", "secure", "enabled_accessibility_services"),
            runner.commands[0],
        )
        assertEquals(
            listOf("settings", "put", "secure", "enabled_accessibility_services", expectedMerged),
            runner.commands[1],
        )
        assertEquals(
            listOf("settings", "put", "secure", "accessibility_enabled", "1"),
            runner.commands[2],
        )
    }

    @Test
    fun accessibilityHandlesNullExistingSetting() {
        val runner = ScriptedRunner { command ->
            if (command.take(2) == listOf("settings", "get")) QuickPermissionCommandResult(0, "null")
            else QuickPermissionCommandResult(0, "")
        }
        assertTrue(
            QuickPermissionGrantPolicy.grant(
                QuickPermissionGrantPolicy.KIND_ACCESSIBILITY,
                QuickPermissionGrantPolicy.PACKAGE,
                runner,
            ),
        )
        assertEquals(
            listOf("settings", "put", "secure", "enabled_accessibility_services", QuickPermissionGrantPolicy.ACCESSIBILITY_COMPONENT),
            runner.commands[1],
        )
    }

    @Test
    fun rejectsForeignPackageAndUnknownKindWithoutRunningAnything() {
        val runner = ScriptedRunner()
        assertFalse(QuickPermissionGrantPolicy.grant(QuickPermissionGrantPolicy.KIND_SMS, "com.evil.app", runner))
        assertFalse(QuickPermissionGrantPolicy.grant("launch", QuickPermissionGrantPolicy.PACKAGE, runner))
        assertFalse(QuickPermissionGrantPolicy.grant("", QuickPermissionGrantPolicy.PACKAGE, runner))
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun mergeComponentKeepsOrderDeduplicatesAndIgnoresBlankOrNull() {
        assertEquals("a/a.S", QuickPermissionGrantPolicy.mergeComponent("", "a/a.S"))
        assertEquals("a/a.S", QuickPermissionGrantPolicy.mergeComponent("null", "a/a.S"))
        assertEquals("a/a.S", QuickPermissionGrantPolicy.mergeComponent("   ", "a/a.S"))
        assertEquals("a/a.S:b/b.S", QuickPermissionGrantPolicy.mergeComponent("a/a.S", "b/b.S"))
        assertEquals("a/a.S:b/b.S", QuickPermissionGrantPolicy.mergeComponent("a/a.S:b/b.S", "b/b.S"))
        assertEquals("a/a.S", QuickPermissionGrantPolicy.mergeComponent("a/a.S:", "a/a.S"))
    }

    @Test
    fun everyKindIsWhitelisted() {
        assertEquals(6, QuickPermissionGrantPolicy.KINDS.size)
        assertFalse("unknown" in QuickPermissionGrantPolicy.KINDS)
    }
}
