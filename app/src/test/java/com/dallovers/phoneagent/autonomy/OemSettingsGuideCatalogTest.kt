package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v14: multi-brand OEM setup guide catalog, alias resolution and copy hygiene. */
class OemSettingsGuideCatalogTest {
    private val catalog = OemSettingsGuideCatalog()

    @Test
    fun sixProfilesCoverAllRequiredBrands() {
        val profiles = catalog.allProfiles()
        assertEquals(6, profiles.size)
        assertEquals(listOf("oppo", "xiaomi", "vivo", "huawei", "samsung", "generic"), profiles.map { it.id })
        assertTrue(profiles[0].displayName.contains("一加") && profiles[0].displayName.contains("真我"))
        assertTrue(profiles[1].displayName.contains("红米") && profiles[1].displayName.contains("POCO"))
        assertTrue(profiles[2].displayName.contains("iQOO"))
        assertTrue(profiles[3].displayName.contains("荣耀"))
        assertTrue(profiles[4].displayName.contains("三星"))
        assertTrue(profiles[5].displayName.contains("通用"))
    }

    @Test
    fun resolvesCaseInsensitiveSubBrands() {
        val samples = mapOf(
            "OnePlus" to "oppo",
            "realme" to "oppo",
            "REDMI" to "xiaomi",
            "POCO" to "xiaomi",
            "iQOO" to "vivo",
            "HONOR" to "huawei",
            "OPPO" to "oppo",
            "VIVO" to "vivo",
            "SAMSUNG" to "samsung",
        )
        samples.forEach { (input, expected) ->
            assertEquals("$input 应命中 $expected", expected, catalog.resolve(input).id)
        }
    }

    @Test
    fun resolvesChineseManufacturerNames() {
        mapOf("一加" to "oppo", "真我" to "oppo", "小米" to "xiaomi", "红米" to "xiaomi",
            "vivo" to "vivo", "华为" to "huawei", "荣耀" to "huawei", "三星" to "samsung",
        ).forEach { (input, expected) ->
            assertEquals("$input 应命中 $expected", expected, catalog.resolve(input).id)
        }
    }

    @Test
    fun brandParameterTakesPrecedenceOverManufacturer() {
        assertEquals("xiaomi", catalog.resolve("unknown", brand = "REDMI").id)
        assertEquals("oppo", catalog.resolve("OnePlus", brand = "OPPO").id)
    }

    @Test
    fun unknownManufacturerFallsBackToGeneric() {
        val bundle = catalog.resolve("联想", brand = "Motorola", androidSdkInt = 34)
        assertEquals("generic", bundle.id)
        assertTrue(bundle.developerModeSteps.isNotEmpty())
        assertTrue(bundle.wirelessDebugSteps.isNotEmpty())
        assertTrue(bundle.mustTogglePitfalls.isNotEmpty())
        assertTrue(bundle.accessibilityAndKeepAliveSteps.isNotEmpty())
    }

    @Test
    fun everyProfileHasStructuredStepsAndSafetyTip() {
        catalog.allProfiles().forEach { bundle ->
            assertTrue("${bundle.id} 开发者步骤缺失", bundle.developerModeSteps.isNotEmpty())
            assertTrue("${bundle.id} 无线调试步骤缺失", bundle.wirelessDebugSteps.isNotEmpty())
            assertTrue("${bundle.id} 防踩坑项缺失", bundle.mustTogglePitfalls.isNotEmpty())
            assertTrue("${bundle.id} 无障碍与保活步骤缺失", bundle.accessibilityAndKeepAliveSteps.isNotEmpty())
            assertTrue("${bundle.id} 微信安全提示缺失", bundle.weChatSafetyTip.isNotBlank())
        }
    }

    @Test
    fun stepsAreConcreteOwnerFriendlyChinese() {
        catalog.allProfiles().forEach { bundle ->
            val all = bundle.developerModeSteps + bundle.wirelessDebugSteps +
                bundle.mustTogglePitfalls + bundle.accessibilityAndKeepAliveSteps
            assertTrue("${bundle.id} 开发者模式应给出连点 7 次", all.any { it.contains("7 次") })
            assertTrue("${bundle.id} 应包含无障碍路径", all.any { it.contains("无障碍") })
            assertTrue("${bundle.id} 应包含配对码", all.any { it.contains("配对码") })
            all.forEach { step ->
                assertTrue("步骤过长：$step", step.length <= 70)
                assertFalse("步骤含包名：$step", Regex("""com\.[A-Za-z0-9_.]+""").containsMatchIn(step))
                assertFalse("步骤含英文枚举：$step", Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""").containsMatchIn(step))
                assertFalse("步骤含公文词：$step", Regex("""(性质|起因|背景|结论)：""").containsMatchIn(step))
            }
        }
    }

    @Test
    fun weChatSafetyTipIsShortAndMentionsUsbDebugAndReboot() {
        catalog.allProfiles().forEach { bundle ->
            val tip = bundle.weChatSafetyTip
            assertTrue("提示过短：$tip", tip.length >= 20)
            assertTrue("提示过长：$tip", tip.length <= 60)
            assertTrue("${bundle.id} 应提到关闭 USB 调试", tip.contains("USB 调试"))
            assertTrue("${bundle.id} 应提到重启", tip.contains("重启"))
            assertTrue("${bundle.id} 应提到微信更安全", tip.contains("微信更安全"))
        }
    }

    @Test
    fun olderAndroidSdkWarnsNoWirelessDebug() {
        val bundle = catalog.resolve("OPPO", androidSdkInt = 32)
        assertEquals(2, bundle.wirelessDebugSteps.size)
        assertTrue(bundle.wirelessDebugSteps[0].contains("没有无线调试"))
        assertTrue(bundle.wirelessDebugSteps[0].contains("USB 线"))
        assertTrue(bundle.wirelessDebugSteps[1].contains("同一个 Wi-Fi"))
    }

    @Test
    fun newerAndroidSdkKeepsBrandWirelessPairingSteps() {
        val bundle = catalog.resolve("OPPO", androidSdkInt = 34)
        assertTrue(bundle.wirelessDebugSteps.any { it.contains("使用配对码配对设备") })
        assertTrue(bundle.wirelessDebugSteps.size >= 3)
    }

    @Test
    fun colorOsHasPermissionMonitorPitfall() {
        assertTrue(catalog.resolve("OPPO").mustTogglePitfalls.any { it.contains("禁止权限监控") })
        assertTrue(catalog.resolve("OnePlus").mustTogglePitfalls.any { it.contains("禁止权限监控") })
    }

    @Test
    fun hyperOsHasUsbDebugSecurityAndOriginOsHasBackgroundPopup() {
        assertTrue(catalog.resolve("REDMI").mustTogglePitfalls.any { it.contains("USB 调试（安全设置）") })
        assertTrue(catalog.resolve("iQOO").mustTogglePitfalls.any { it.contains("允许后台弹出界面") })
    }
}
