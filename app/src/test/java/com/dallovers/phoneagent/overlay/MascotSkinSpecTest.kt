package com.dallovers.phoneagent.overlay

import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MascotSkinSpecTest {
    @Test
    fun builtInNailongPetJsonUsesStandardGridAndActionRows() {
        val json = """{
            "id": "nailong",
            "displayName": "奶龙",
            "description": "会走路、捂肚爆笑、托腮思考，也会穿西装认真敲代码的奶龙桌宠。",
            "spriteVersionNumber": 2,
            "spritesheetPath": "spritesheet.webp"
        }"""
        val spec = PetSpecParser.parse(json)!!
        assertEquals("nailong", spec.id)
        assertEquals("奶龙", spec.displayName)
        assertEquals(8, spec.columns)
        assertEquals(11, spec.rows)
        assertEquals("spritesheet.webp", spec.spriteFile)
        // Row map documented by the nailong pack (9 standard actions, rest on row 9).
        assertEquals(MascotAction(row = 0, frames = 8, fps = 6f), spec.action("idle"))
        assertEquals(1, spec.action("walkRight").row)
        assertEquals(2, spec.action("walkLeft").row)
        assertEquals(4, spec.action("happy").row)
        assertEquals(6, spec.action("thinking").row)
        assertEquals(7, spec.action("working").row)
        assertEquals(9, spec.action("rest").row)
        assertEquals(0f, spec.action("rest").fps)
        // Unknown action falls back to idle instead of crashing.
        assertEquals(0, spec.action("missing-action").row)
    }

    @Test
    fun customPetJsonCanOverrideColumnsRowsAndActions() {
        val json = """{
            "id": "mint",
            "displayName": "小薄荷",
            "columns": 4,
            "rows": 3,
            "spritesheetPath": "images/sheet.png",
            "actions": {
                "idle": {"row": 0, "frames": 4, "fps": 5},
                "thinking": {"row": 1, "frames": 99, "fps": 100},
                "broken": {"row": 9, "frames": 2},
                "working": {"row": 2, "frames": 2, "fps": 12}
            }
        }"""
        val spec = PetSpecParser.parse(json)!!
        assertEquals("小薄荷", spec.displayName)
        assertEquals(4, spec.columns)
        assertEquals(3, spec.rows)
        assertEquals("sheet.png", spec.spriteFile)
        assertEquals(3, spec.actions.size)
        assertEquals(MascotAction(0, 4, 5f), spec.action("idle"))
        // Frames and fps are clamped to sane bounds; out-of-range rows are ignored.
        assertEquals(MascotAction(1, 4, 30f), spec.action("thinking"))
        assertEquals(MascotAction(2, 2, 12f), spec.action("working"))
        assertTrue("broken" !in spec.actions)
    }

    @Test
    fun arrayStyleActionsAreSupportedAndMissingActionsUseDefaults() {
        val arrayJson = """{
            "id": "arr",
            "displayName": "测试款",
            "columns": 2,
            "rows": 2,
            "actions": [
                {"name": "idle", "row": 0, "frames": 2, "fps": 4},
                {"name": "happy", "row": 1, "frames": 2, "fps": 8}
            ]
        }"""
        val arr = PetSpecParser.parse(arrayJson)!!
        assertEquals(MascotAction(0, 2, 4f), arr.action("idle"))
        assertEquals(MascotAction(1, 2, 8f), arr.action("happy"))

        val minimal = PetSpecParser.parse("""{"id":"tiny","columns":2,"rows":2}""")!!
        assertEquals("tiny", minimal.displayName)
        // Defaults filtered to the 2-row grid: idle stays on row 0, out-of-range rows are dropped.
        assertEquals(0, minimal.action("idle").row)
        assertEquals(2, minimal.action("idle").frames)
        assertTrue("working" !in minimal.actions)
    }

    @Test
    fun malformedAndOutOfRangeValuesAreHandled() {
        assertNull(PetSpecParser.parse("not json"))
        val weird = PetSpecParser.parse("""{"id":"x","columns":999,"rows":0,"spritesheetPath":"../../etc/passwd"}""")!!
        assertEquals(MascotPetSpec.DEFAULT_COLUMNS, weird.columns)
        assertEquals(MascotPetSpec.DEFAULT_ROWS, weird.rows)
        assertEquals("passwd", weird.spriteFile)
    }

    @Test
    fun watchPlannerPrefersPublicWebPageOverApp() {
        val plan = MascotWatchPlanner.plan(
            packageName = "com.android.chrome",
            appLabel = "浏览器",
            text = "活动通知",
            urls = listOf("http://127.0.0.1/private", "https://example.com/notice"),
        )
        assertEquals(MascotWatchTarget.WebPage("https://example.com/notice"), plan.target)
        assertTrue(plan.confirmation.contains("https://example.com/notice"))
        assertTrue(plan.doneMessage.isNotBlank())
    }

    @Test
    fun watchPlannerUsesReadOnlyReconOnlyForSafeApps() {
        val chaoxing = MascotWatchPlanner.plan(
            packageName = ProactiveSignalPolicy.CHAOXING_PACKAGE,
            appLabel = "学习通",
            text = "作业提醒",
            urls = emptyList(),
        )
        assertEquals(MascotWatchTarget.AppReadOnly(ProactiveSignalPolicy.CHAOXING_PACKAGE, "学习通"), chaoxing.target)
        assertTrue(chaoxing.confirmation.contains("只读"))
    }

    @Test
    fun watchPlannerNeverOpensChatAppsAndOnlyWatchesFutureNotifications() {
        listOf("com.tencent.mm" to "微信", "com.tencent.mobileqq" to "QQ", "com.android.mms" to "短信").forEach { (pkg, label) ->
            val plan = MascotWatchPlanner.plan(pkg, label, "群聊：限时秒杀 https://example.com/ad", urls = emptyList())
            assertEquals(MascotWatchTarget.NotificationsOnly(pkg, label), plan.target)
            assertTrue(plan.confirmation.contains("不会去翻"))
            assertTrue(plan.confirmation.contains("消红点"))
        }
    }

    @Test
    fun watchPlannerFallsBackToNotificationsForOtherAppsOrNothing() {
        val other = MascotWatchPlanner.plan("com.example.shop", "某商城", "限时秒杀", emptyList())
        assertEquals(MascotWatchTarget.NotificationsOnly("com.example.shop", "某商城"), other.target)
        assertTrue(other.confirmation.contains("留意它之后发来的通知"))

        val blank = MascotWatchPlanner.plan("", "", "", emptyList())
        assertEquals(MascotWatchTarget.None, blank.target)
        assertTrue(blank.confirmation.contains("先打开"))
    }
}
