package com.dallovers.phoneagent.autonomy

/**
 * Owner-facing, brand-specific setup path catalog for onboarding and the
 * "手机操控与副屏" guide. Pure JVM, no Android dependencies, no hardcoded UI.
 */
data class OemGuideBundle(
    val id: String,
    val displayName: String,
    val aliases: List<String>,
    val developerModeSteps: List<String>,
    val wirelessDebugSteps: List<String>,
    val mustTogglePitfalls: List<String>,
    val accessibilityAndKeepAliveSteps: List<String>,
    val weChatSafetyTip: String,
)

class OemSettingsGuideCatalog {
    fun resolve(manufacturer: String, brand: String = "", androidSdkInt: Int = 34): OemGuideBundle {
        val input = normalize("$brand $manufacturer")
        val matched = PROFILES.firstOrNull { profile ->
            profile.aliases.any { alias -> containsAlias(input, alias) }
        } ?: GENERIC
        return if (androidSdkInt < 33) {
            matched.copy(
                wirelessDebugSteps = listOf(
                    "这个安卓版本还没有无线调试入口，先用 USB 线连电脑配对一次。",
                    "配对成功后拔掉数据线，后续保持手机与副屏在同一个 Wi-Fi。",
                ),
            )
        } else {
            matched
        }
    }

    fun allProfiles(): List<OemGuideBundle> = PROFILES.toList()

    private fun normalize(raw: String): String =
        raw.lowercase().replace(Regex("""[\s_\-]+"""), "")

    private fun containsAlias(input: String, alias: String): Boolean =
        input == alias || input.contains(alias)

    private companion object {
        const val WECHAT_SAFETY_TIP = "配对完可关闭 USB 调试，副屏在重启前依然有效，对微信更安全。"

        val OPPO = OemGuideBundle(
            id = "oppo",
            displayName = "OPPO / 一加 / 真我",
            aliases = listOf("oppo", "一加", "oneplus", "真我", "realme", "coloros"),
            developerModeSteps = listOf(
                "设置 → 关于本机 → 版本信息 → 连点版本号 7 次，输入锁屏密码。",
                "返回设置 → 其他设置 → 开发者选项，确认开关已打开。",
            ),
            wirelessDebugSteps = listOf(
                "其他设置 → 开发者选项 → 无线调试 → 打开。",
                "点「使用配对码配对设备」，记下 6 位配对码与端口。",
                "在副屏配对页填入配对码，连接成功即可拔掉数据线。",
            ),
            mustTogglePitfalls = listOf(
                "开发者选项里打开「禁止权限监控」，否则后台会被自动限制。",
                "关闭「自动优化电池用量」，并给 Vela 加上后台锁。",
                "保持手机与副屏在同一个 Wi-Fi，配对码一次有效。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 其他设置 → 无障碍 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 电池 → 更多电池设置 → 关闭睡眠待机优化，给 Vela 加锁。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val XIAOMI = OemGuideBundle(
            id = "xiaomi",
            displayName = "小米 / 红米 / POCO",
            aliases = listOf("xiaomi", "小米", "红米", "redmi", "poco", "hyperos", "miui"),
            developerModeSteps = listOf(
                "设置 → 我的设备 → 全部参数 → 连点「OS 版本」7 次，输入锁屏密码。",
                "返回设置 → 更多设置 → 开发者选项，确认开关已打开。",
            ),
            wirelessDebugSteps = listOf(
                "更多设置 → 开发者选项 → 无线调试 → 打开。",
                "点「使用配对码配对设备」，记下 6 位配对码与端口。",
                "在副屏配对页填入配对码，连接成功即可。",
            ),
            mustTogglePitfalls = listOf(
                "开发者选项里打开「USB 调试（安全设置）」，允许调试授权。",
                "打开「后台弹出界面」与「自启动」，副屏才不会突然断开。",
                "关闭系统对 Vela 的省电限制，并锁定后台任务。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 更多设置 → 无障碍 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 应用设置 → 授权管理 → 自启动管理 → 允许 Vela 自启动。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val VIVO = OemGuideBundle(
            id = "vivo",
            displayName = "vivo / iQOO",
            aliases = listOf("vivo", "iqoo", "originos", "funtouch"),
            developerModeSteps = listOf(
                "设置 → 系统管理 → 关于手机 → 版本信息 → 连点版本号 7 次。",
                "输入锁屏密码后，返回系统管理 → 开发者选项并打开。",
            ),
            wirelessDebugSteps = listOf(
                "系统管理 → 开发者选项 → 无线调试 → 打开。",
                "点「使用配对码配对设备」，记下 6 位配对码与端口。",
                "在副屏配对页填入配对码完成连接。",
            ),
            mustTogglePitfalls = listOf(
                "开发者选项里打开「允许后台弹出界面」，副屏才能稳定显示。",
                "把 Vela 加入后台高耗电白名单，避免被一键清理。",
                "打开「USB 调试（安全设置）」后再授权无障碍服务。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 系统管理 → 无障碍 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 电池 → 后台高耗电 → 允许 Vela 后台运行。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val HUAWEI = OemGuideBundle(
            id = "huawei",
            displayName = "华为 / 荣耀",
            aliases = listOf("huawei", "华为", "荣耀", "honor", "harmonyos", "magicos"),
            developerModeSteps = listOf(
                "设置 → 系统和更新 → 关于手机 → 连点版本号 7 次，输入锁屏密码。",
                "返回系统和更新 → 开发人员选项，确认开关已打开。",
            ),
            wirelessDebugSteps = listOf(
                "开发人员选项 → 无线调试 → 打开（部分机型需先用 USB 配对一次）。",
                "点「使用配对码配对设备」，记下配对码与端口。",
                "在副屏配对页填入配对码完成连接。",
            ),
            mustTogglePitfalls = listOf(
                "打开「USB 调试（安全设置）」，否则无法授予无障碍权限。",
                "应用启动管理里关闭 Vela 自动管理，手动允许后台活动。",
                "纯净模式提示时选择「仍要继续」，别把 Vela 拦在门外。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 辅助功能 → 无障碍 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 应用 → 应用启动管理 → 允许 Vela 后台运行与关联启动。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val SAMSUNG = OemGuideBundle(
            id = "samsung",
            displayName = "三星",
            aliases = listOf("samsung", "三星", "oneui"),
            developerModeSteps = listOf(
                "设置 → 关于手机 → 软件信息 → 连点「版本号」7 次，输入锁屏密码。",
                "返回设置 → 开发者选项，确认开关已打开。",
            ),
            wirelessDebugSteps = listOf(
                "设置 → 开发者选项 → 无线调试 → 打开。",
                "点「使用配对码配对设备」，记下配对码与端口。",
                "在副屏配对页填入配对码完成连接。",
            ),
            mustTogglePitfalls = listOf(
                "电池设置里把 Vela 加入「不受限制的应用」，防止后台休眠。",
                "开发者选项里关闭自动更新检查，避免配对途中重启。",
                "保持手机与副屏在同一个 Wi-Fi，配对码一次有效。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 辅助功能 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 电池和设备维护 → 后台使用限制 → 取消对 Vela 的限制。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val GENERIC = OemGuideBundle(
            id = "generic",
            displayName = "通用安卓",
            aliases = listOf("通用", "android", "aosp", "google", "pixel", "其他"),
            developerModeSteps = listOf(
                "设置 → 关于手机 → 连点「版本号」7 次，输入锁屏密码。",
                "返回设置 → 系统 → 开发者选项，确认开关已打开。",
            ),
            wirelessDebugSteps = listOf(
                "设置 → 系统 → 开发者选项 → 无线调试 → 打开。",
                "点「使用配对码配对设备」，记下配对码与端口。",
                "在副屏配对页填入配对码完成连接。",
            ),
            mustTogglePitfalls = listOf(
                "开发者选项里打开「USB 调试（安全设置）」（如果有这一项）。",
                "关闭电池优化对 Vela 的限制，允许后台运行。",
                "保持手机与副屏在同一个 Wi-Fi，配对码一次有效。",
            ),
            accessibilityAndKeepAliveSteps = listOf(
                "设置 → 无障碍 → 已安装服务 → 打开 Vela 无障碍服务。",
                "设置 → 电池 → 电池优化 → 选择 Vela 并设为不允许优化。",
            ),
            weChatSafetyTip = WECHAT_SAFETY_TIP,
        )

        val PROFILES = listOf(OPPO, XIAOMI, VIVO, HUAWEI, SAMSUNG, GENERIC)
    }
}
