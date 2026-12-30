package com.dallovers.phoneagent.autonomy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.8 release-readiness fuse: seven-layer WeChat shield symbols, zero
 * hardcoded secrets, tool-prompt safety and onboarding/mascot asset integrity.
 */
class V08ReleaseReadinessGuardTest {
    @Test
    fun sevenLayerWeChatShieldSymbolsRemainInEachRuntimeFile() {
        REQUIRED_SYMBOLS_BY_FILE.forEach { (relativePath, symbols) ->
            val file = File(projectRoot(), relativePath)
            assertTrue("缺少护盾文件：$relativePath", file.isFile)
            val content = file.readText()
            symbols.forEach { symbol ->
                assertTrue("$relativePath 必须保留护盾符号 $symbol", content.contains(symbol))
            }
        }
    }

    @Test
    fun coreShieldSymbolsRemainSomewhereInCodebase() {
        val allJava = allKotlinFiles().joinToString("\n") { it.readText() }
        CORE_SHIELD_SYMBOLS.forEach { symbol ->
            assertTrue("全仓库必须保留 $symbol", allJava.contains(symbol))
        }
    }

    @Test
    fun noHardcodedApiKeysOrBearerTokensInMainJava() {
        val offenders = allKotlinFiles().filter { file ->
            val text = file.readText()
            API_KEY_REGEX.containsMatchIn(text) || BEARER_TOKEN_REGEX.containsMatchIn(text)
        }.map { it.relativeTo(projectRoot()).invariantSeparatorsPath }
        assertTrue("禁止硬编码密钥或令牌：$offenders", offenders.isEmpty())
    }

    @Test
    fun noHardcodedPhoneNumbersOrPrivateKeyHeadersInMainJava() {
        val offenders = allKotlinFiles().filter { file ->
            val text = file.readText()
            PHONE_REGEX.containsMatchIn(text) || PRIVATE_KEY_REGEX.containsMatchIn(text)
        }.map { it.relativeTo(projectRoot()).invariantSeparatorsPath }
        assertTrue("禁止硬编码手机号或私钥头：$offenders", offenders.isEmpty())
    }

    @Test
    fun toolPromptsNeverCoachWeChatAutomation() {
        TOOL_PROMPT_FILES.forEach { relativePath ->
            val file = File(projectRoot(), relativePath)
            assertTrue("缺少提示词文件：$relativePath", file.isFile)
            val text = file.readText()
            assertFalse("$relativePath 禁止引导自动操控微信", text.contains("打开微信给"))
            assertFalse("$relativePath 禁止引导自动操控微信", WECHAT_TOOL_PROMPT_REGEX.containsMatchIn(text))
        }
    }

    @Test
    fun guideRealOppoImagesExistAndStayWithin250Kb() {
        GUIDE_IMAGE_PATHS.forEach { relativePath ->
            val file = File(projectRoot(), relativePath)
            assertTrue("缺少引导图：$relativePath", file.isFile)
            assertTrue("引导图超过 250 KB：$relativePath（${file.length()} 字节）", file.length() <= MAX_GUIDE_IMAGE_BYTES)
            assertTrue("引导图为空：$relativePath", file.length() > 0)
        }
    }

    @Test
    fun mascotSpritesheetAssetExists() {
        val file = File(projectRoot(), MASCOT_SPRITESHEET_PATH)
        assertTrue("缺少奶龙图集：$MASCOT_SPRITESHEET_PATH", file.isFile)
        assertTrue("奶龙图集为空", file.length() > 0)
    }

    @Test
    fun ownerFacingGuideAndReminderCopyStayClean() {
        val catalog = OemSettingsGuideCatalog()
        val allSteps = catalog.allProfiles().flatMap {
            it.developerModeSteps + it.wirelessDebugSteps + it.mustTogglePitfalls +
                it.accessibilityAndKeepAliveSteps + listOf(it.weChatSafetyTip)
        }
        assertTrue("机型引导至少覆盖 6 类", catalog.allProfiles().size == 6)
        allSteps.forEach { step ->
            assertTrue("引导步骤过长：$step", step.length <= 70)
            assertFalse("引导步骤含包名：$step", PACKAGE_REGEX.containsMatchIn(step))
            assertFalse("引导步骤含英文枚举：$step", ENUM_REGEX.containsMatchIn(step))
            assertFalse("引导步骤含公文词：$step", OFFICIAL_PREFIX.containsMatchIn(step))
        }
        val reminder = NaturalReminderParser().parse(
            "提醒我明天下午3点在B204开组会，提前15分钟",
            REFERENCE_NOW_MILLIS,
        )
        assertTrue("提醒解析应成功", reminder != null)
        assertFalse("提醒摘要含工程词", PACKAGE_REGEX.containsMatchIn(reminder!!.summaryText))
        assertFalse("提醒摘要含英文枚举", ENUM_REGEX.containsMatchIn(reminder.summaryText))
    }

    private fun projectRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        for (i in 0 until 8) {
            val current = dir ?: break
            val candidate = File(current, "app/src/main/java/com/dallovers/phoneagent")
            if (candidate.isDirectory) return current
            dir = current.parentFile
        }
        error("找不到项目根目录，请从项目根目录运行测试")
    }

    private fun allKotlinFiles(): List<File> =
        walkKotlin(File(projectRoot(), "app/src/main/java"))

    private fun walkKotlin(dir: File): List<File> = dir.listFiles().orEmpty().flatMap { child ->
        when {
            child.isDirectory -> walkKotlin(child)
            child.name.endsWith(".kt") -> listOf(child)
            else -> emptyList()
        }
    }

    private companion object {
        const val MAX_GUIDE_IMAGE_BYTES = 250L * 1024L
        const val REFERENCE_NOW_MILLIS = 1798423200000L // 2026-12-28 10:00 Asia/Shanghai

        val CORE_SHIELD_SYMBOLS = listOf(
            "isProtectedFromAutomation",
            "suppressedByProtectedApp",
            "onSensitiveForegroundAppEntered",
            "onProtectedForegroundExited",
            "shouldAutoHideOverlay",
        )
        val REQUIRED_SYMBOLS_BY_FILE = mapOf(
            "app/src/main/java/com/dallovers/phoneagent/PhoneAccessibilityService.kt" to listOf(
                "isProtectedFromAutomation", "onSensitiveForegroundAppEntered",
                "onProtectedForegroundExited", "shouldAutoHideOverlay",
            ),
            "app/src/main/java/com/dallovers/phoneagent/secondary/SecondaryDisplayEngine.kt" to listOf(
                "isProtectedFromAutomation", "onSensitiveForegroundAppEntered",
            ),
            "app/src/main/java/com/dallovers/phoneagent/overlay/VelaMascotOverlay.kt" to listOf(
                "isProtectedFromAutomation", "suppressedByProtectedApp",
            ),
            "app/src/main/java/com/dallovers/phoneagent/secondary/VelaShellDaemonMain.kt" to listOf(
                "SecondaryShellCommandPolicy", "runAllowlistedCommand",
            ),
            "app/src/main/java/com/dallovers/phoneagent/proactive/ScreenshotWatcher.kt" to listOf(
                "SensitiveAppShield.isProtectedScreenshotFilename",
            ),
        )
        val TOOL_PROMPT_FILES = listOf(
            "app/src/main/java/com/dallovers/phoneagent/ProactiveChatRunner.kt",
            "app/src/main/java/com/dallovers/phoneagent/ChatClient.kt",
        )
        val GUIDE_IMAGE_PATHS = listOf(
            "app/src/main/res/drawable-nodpi/guide_real_oppo_accessibility.jpg",
            "app/src/main/res/drawable-nodpi/guide_real_oppo_notification.jpg",
            "app/src/main/res/drawable-nodpi/guide_real_oppo_wireless_debug.jpg",
        )
        const val MASCOT_SPRITESHEET_PATH = "app/src/main/assets/mascot/nailong/spritesheet.webp"

        val API_KEY_REGEX = Regex("""sk-[A-Za-z0-9]{20,}""")
        val BEARER_TOKEN_REGEX = Regex("""Bearer\s+[A-Za-z0-9._\-]{20,}""")
        val PHONE_REGEX = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
        val PRIVATE_KEY_REGEX = Regex("""BEGIN PRIVATE KEY""")
        val WECHAT_TOOL_PROMPT_REGEX = Regex("""(?:自动|帮|替)[^\s，。；;]{0,6}微信[^\s，。；;]{0,6}(?:发消息|回复|转账|付款)""")
        val PACKAGE_REGEX = Regex("""com\.[A-Za-z0-9_.]+""")
        val ENUM_REGEX = Regex("""\b[A-Z][A-Z0-9]{2,}_[A-Z0-9_]+\b""")
        val OFFICIAL_PREFIX = Regex("""(性质|起因|背景|结论|说明)：""")
    }
}
