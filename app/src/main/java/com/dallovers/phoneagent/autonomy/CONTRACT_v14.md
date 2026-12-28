# Vela autonomy v14 契约（给 B / D 薄胶水接线）

> 全部纯 JVM、零 Android 依赖、零新增第三方 Maven 依赖，位于 `com.dallovers.phoneagent.autonomy`。
> 基线 `origin/integration/v04-abc-sync @ 5bb5204`（含 v13，988 单测全绿、Lint 0 error），只改 `autonomy/` 与其测试目录。
> 离线验收：`./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain --no-daemon` → BUILD SUCCESSFUL，1035 tests 0 失败 / 0 错误 / 0 跳过，autonomy 509（新增 47），lint 0 error。

## 1. 多品牌安卓设置与防踩坑引导知识库（`OemSettingsGuideCatalog.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `OemGuideBundle` | `(id, displayName, aliases, developerModeSteps: List<String>, wirelessDebugSteps: List<String>, mustTogglePitfalls: List<String>, accessibilityAndKeepAliveSteps: List<String>, weChatSafetyTip: String)` |
| `OemSettingsGuideCatalog.resolve` | `fun resolve(manufacturer: String, brand: String = "", androidSdkInt: Int = 34): OemGuideBundle` |
| `OemSettingsGuideCatalog.allProfiles` | `fun allProfiles(): List<OemGuideBundle>` |

覆盖 6 类：`OPPO / 一加 / 真我 (ColorOS)`、`小米 / 红米 / POCO (HyperOS / MIUI)`、`vivo / iQOO (OriginOS)`、`华为 / 荣耀 (HarmonyOS / MagicOS)`、`三星 (One UI)`、`通用安卓`；别名匹配大小写不敏感，支持 `OnePlus / REDMI / POCO / iQOO / HONOR / realme` 等，`brand` 优先于 `manufacturer`，未知品牌回退通用安卓。

专属防踩坑：ColorOS「禁止权限监控」、HyperOS「USB 调试（安全设置）」、OriginOS「允许后台弹出界面」、HarmonyOS / MagicOS「USB 调试（安全设置）」与自动管理、One UI「不受限制的应用」。
`androidSdkInt < 33` 时 `wirelessDebugSteps` 自动改为「先 USB 配对」提示，避免给旧系统指错入口。
`weChatSafetyTip` 统一为「配对完可关闭 USB 调试，副屏在重启前依然有效，对微信更安全。」

**给 D 的薄胶水**：
```kotlin
val catalog = OemSettingsGuideCatalog()
val tabs = catalog.allProfiles()                        // 顶部品牌切换标签
val bundle = catalog.resolve(Build.MANUFACTURER, Build.BRAND, Build.VERSION.SDK_INT)
// 分步渲染 bundle.developerModeSteps / wirelessDebugSteps / mustTogglePitfalls
// accessibilityAndKeepAliveSteps / weChatSafetyTip；不再在 UI 硬编码机型路径
```

## 2. 中文自然语言提醒与日程 0-Token 解析器（`NaturalReminderParser.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `ParsedReminder` | `(title, triggerAtMillis, endAtMillis = 0L, location = "", leadMinutes = 0, isAllDay = false, confidence = 0.0, summaryText = "")` |
| `NaturalReminderParser.parse` | `fun parse(text: String, nowMillis: Long, zoneId: ZoneId = ZoneId.of("Asia/Shanghai")): ParsedReminder?` |

支持：
- 相对时间：`20分钟后`、`半小时后`、`2小时后`、`3天后`；
- 日期锚点：`今天`、`明天`、`后天`、`大后天`、`今晚`、`明早`、`明晚`、`本周五`、`下周二`、`12月30日`、`1月5号`、`2027-01-05`（月日已过自动顺延到下一年）；
- 时刻：`早8点`、`上午9点半`、`中午12点`、`下午3点15`、`晚上八点`、`明晚8点半`、`23:59前`，中文数字一到二十四与阿拉伯数字通用；
- 地点：`在B204`、`在求实楼302`、`到菜鸟驿站`；
- 标题清洗：剥离「提醒我 / 帮我记个提醒 / 记得」等前缀、时间词与地点，保留干净事项；支持 `提前15分钟`、`下午3点到4点`；
- 无效时刻（如「明天25点开会」）或识别不出有效时间时**安全返回 `null`**，绝不乱编时间。

**给 B / D 的薄胶水**：
```kotlin
val parsed = NaturalReminderParser().parse(voiceText, System.currentTimeMillis())
if (parsed != null) {
    createLocalReminder(
        title = parsed.title,
        triggerAtMillis = parsed.triggerAtMillis,
        endAtMillis = parsed.endAtMillis,
        location = parsed.location,
        leadMinutes = parsed.leadMinutes,
    )
} else {
    // 无有效时间，交给模型或追问具体时间，不猜
}
```

## 3. 语音口误纠偏与指令安全预检器（`VoiceAndChatIntentNormalizer.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `VoiceQuickAction` | `NONE` / `SET_REMINDER` / `CHECK_SCHEDULE` / `OPEN_APP` |
| `NormalizedUtterance` | `(cleanedText, corrections: List<String>, preferredChannel: OpenClawScreenPreference?, quickAction: VoiceQuickAction, shieldedReason: String)` |
| `VoiceAndChatIntentNormalizer.normalize` | `fun normalize(rawText: String): NormalizedUtterance` |

- ASR 纠偏：`学习同/学些通 → 学习通`、`副品/付屏 → 副屏`、`美团外买 → 美团外卖`、`小红舒 → 小红书`、`奶拢 → 奶龙`；去「嗯 / 那个 / 就是说」口头禅前缀；`corrections` 记录每处温和修正。
- 通道意图：`PRIMARY`（「用主屏」「直接在屏幕上」「别用副屏」）、`SECONDARY`（「用副屏」「后台帮我看」「别打扰我」），未提及返回 `null` 沿用当前选择；否定式优先于正向词。
- 0-Token 安全预检：明确要求自动操作微信或银行/支付宝转账付款时给温和 `shieldedReason`（「微信不能自动操作，可以帮你写好内容自己发。」/「涉及钱的应用，需要你自己操作。」），并清空 `quickAction`；只读 `SensitiveAppShield`，纯聊天提到微信不误拦。

**给 B / D 的薄胶水**：
```kotlin
val u = VoiceAndChatIntentNormalizer().normalize(asrText)
if (u.shieldedReason.isNotBlank()) {
    showGentleHint(u.shieldedReason)      // 不调模型、不碰屏幕
    return
}
u.preferredChannel?.let { secondaryRouter.select(it) }
when (u.quickAction) {
    VoiceQuickAction.SET_REMINDER -> NaturalReminderParser().parse(u.cleanedText, now)
    VoiceQuickAction.CHECK_SCHEDULE -> showTodayDigest()
    VoiceQuickAction.OPEN_APP -> dispatchOpenApp(u.cleanedText)
    VoiceQuickAction.NONE -> sendToModel(u.cleanedText)
}
```

## 4. v0.8 发布级安全与资产完整性门禁（`V08ReleaseReadinessGuardTest.kt`）

8 条纯 JVM 静态审计：
1. 七层微信防风控护盾锁死：`PhoneAccessibilityService.kt`、`SecondaryDisplayEngine.kt`、`VelaMascotOverlay.kt`、`VelaShellDaemonMain.kt`、`ScreenshotWatcher.kt` 逐文件核对真实护盾符号，并校验 5 个核心符号全仓库留存。
2. 零硬编码密钥与敏感信息：`sk-` 长密钥、`Bearer` 字面量、手机号、`BEGIN PRIVATE KEY` 全量扫描 `app/src/main/java/`。
3. 工具提示词安全：`ProactiveChatRunner.kt`、`ChatClient.kt` 禁止引导模型自动操控微信。
4. 资产完整性：3 张 OPPO 真机引导图均存在且单张 ≤250 KB，奶龙 `spritesheet.webp` 存在且非空。
5. 运行时文案审计：引导步骤 ≤70 字、零包名/英文枚举/公文前缀，提醒摘要保持干净。

## 5. 边界与诚信声明
- 未修改 `MainActivity`、`ui/`、`proactive/`、`secondary/`、`AgentController.kt`、`PhoneAccessibilityService.kt`、`SensitiveAppShield.kt` 既有护盾逻辑及任何 Android 运行时源码；未新增第三方 Maven 依赖；本地离线构建仅改 `gradle-wrapper.properties` 指向离线分发包，未纳入交付 zip。
- 机型菜单路径基于各厂商公开设置结构整理，真机系统版本差异需 D 在 iQOO / OPPO 双机实测；本地全绿仅代表「构建与单测通过」，不代表真机端到端验收通过。
