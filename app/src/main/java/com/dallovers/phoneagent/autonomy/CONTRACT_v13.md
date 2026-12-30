# Vela autonomy v13 契约（给 B / D 薄胶水接线）

> 全部纯 JVM、零 Android 依赖、零新增第三方 Maven 依赖，位于 `com.dallovers.phoneagent.autonomy`。
> 基线 `origin/integration/v04-abc-sync @ 8a2b658`（含 v12 极简文案与视觉门禁），只改 `autonomy/` 与其测试目录。
> 离线验收：`./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain --no-daemon` → BUILD SUCCESSFUL，988 tests 0 失败 / 0 错误 / 0 跳过，autonomy 462（新增 41），lint 0 error。

## 1. DeepSeek 账户余额查询修复与多格式解析（`DeepSeekAccountAuthClient.kt`）

公开签名 100% 兼容，仅加固内部实现：

| 类型 / 方法 | 签名 |
|---|---|
| `DeepSeekAuthProtocol` | 新增 `const val FALLBACK_BALANCE_URL = "https://api.deepseek.com/user/balance"`；保留 `PATH_BALANCE = "/api/v0/users/get_user_summary"`、`TOKEN_HEADER = "x-dsh-auth-token"`、`INVALID_AUTHORIZATION_CODE = 40003` |
| `DeepSeekBalance` | `(normalWallets: Map<String, String> = emptyMap(), bonusWallets: Map<String, String> = emptyMap())` |
| `DeepSeekAccountAuthClient.fetchBalance` | `fun fetchBalance(token: String): DeepSeekAuthResult<DeepSeekBalance>` |
| `DeepSeekAuthResult` | `Success<T>(data)` / `Failure(reason, code = 0, unauthorized = false)` |

行为契约：
1. 主通道 `GET https://platform.deepseek.com/api/v0/users/get_user_summary` 解析 `normal_wallets`、`bonus_wallets`、`wallets`（含 `normal`/`bonus` 嵌套或直接币种）、`user_info.*`、`summary`/`balance`/`result` wrapper 与 `balance_infos` 数组（`currency`、`total_balance`、`granted_balance`、`topped_up_balance`）；十进制字符串原样保留，拒绝 `NaN` 等非法值。
2. 主通道返回空钱包或非 200（且非登录过期）时，**自动兜底** `GET https://api.deepseek.com/user/balance` 并解析 `balance_infos`。
3. 失败按场景给人话原因，绝不静默返回空 Map：未登录「账号还没连上，请先登录」（`unauthorized = true`）；401 / `40003`「登录已经过期，请重新连一下」（`unauthorized = true`）；网络异常「暂时连不上账号服务，稍后再试」；空钱包或非 200「暂未返回余额，稍后再试」。
4. 任何对外原因均不回显 token 或响应原文。

**给 B / D 的薄胶水**：
```kotlin
when (val result = DeepSeekAccountAuthClient(transport).fetchBalance(token)) {
    is DeepSeekAuthResult.Success -> {
        val wallets = result.data.normalWallets + result.data.bonusWallets
        // 直接展示币种 → 余额字符串，不四舍五入
    }
    is DeepSeekAuthResult.Failure -> {
        if (result.unauthorized) showRelogin(result.reason) else showHint(result.reason)
    }
}
```

## 2. 通知干货原文摘录引擎（`NotificationExcerptFormatter.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `FormattedNotificationExcerpt` | `(headline: String, excerpt: String, keyFacts: List<String> = emptyList(), isCollapsedNotice: Boolean = false, canOfferSecondaryPeek: Boolean = false)` |
| `NotificationExcerptInput` | `(appName = "", packageName = "", title = "", content = "", sender = "")` |
| `NotificationExcerptFormatter.format` | `format(input: NotificationExcerptInput): FormattedNotificationExcerpt`<br>`format(appName: String, packageName: String, title: String, content: String, sender: String = ""): FormattedNotificationExcerpt` |

行为契约：
- 保留发件人（无发件人时退化为应用名）与正文核心句；去包名、英文枚举、公文前缀、URL、推广尾巴与「详见」等噪音；正文目标 45–80 字，超长截断并补 `…`，总长恒 ≤80；短通知不硬凑字数。
- `keyFacts` 结构化抽取「截止」「取件码」「验证码」「地点」；折叠通知不抽事实。
- `isCollapsedNotice` 识别 `[2条]`、`(3条)`、`有人@你`、`发来一条消息`、`3条未读消息`、`点击查看全部` 等空壳；折叠正文固定「这条通知内容被折叠了。」
- `canOfferSecondaryPeek = !SensitiveAppShield.isProtectedFromAutomation(packageName)`：微信 / 金融应用永远 `false`，只读护盾判定、绝不修改护盾逻辑。
- `NotificationTokenBudgetRouter.kt` 的 `NotificationTemplateRenderer.render(signal)` 已接入本引擎，模板卡正文**优先填入真实 `excerpt`**（≤60 字），折叠通知直接给「这条通知内容被折叠了。」，不再用空洞套话覆盖原文；高优先超配额降级本地卡、6 类模板与文案红线保持 v11/v12 行为。

**给 B / D 的薄胶水**：
```kotlin
val formatted = NotificationExcerptFormatter().format(
    appName = signal.sourceLabel.ifBlank { signal.sourceApp },
    packageName = signal.sourceApp,
    title = signal.title,
    content = signal.content,
    sender = notification.extras?.getString("android.title").orEmpty(),
)
// 通知卡片显示 formatted.headline + formatted.excerpt + formatted.keyFacts
// 只有 formatted.canOfferSecondaryPeek == true 才允许提供副屏预查入口
```

## 3. OpenClaw 手机任务意图与主/副屏安全路由（`OpenClawPhoneIntentRouter.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `OpenClawIntent` | `CHAT_ONLY` / `EXECUTE_PHONE` / `BLOCKED_BY_SHIELD` |
| `OpenClawScreenPreference` | `PRIMARY` / `SECONDARY` |
| `OpenClawPhoneRouteDecision` | `(intent, screenPreference = SECONDARY, canExecuteNow = false, mustDeferUntilExitWeChat = false, confirmation = "", blockedReason = "", targetApp = "")` |
| `OpenClawPhoneIntentRouter.parse` | `fun parse(message: String, weChatInForeground: Boolean, secondaryReady: Boolean): OpenClawPhoneRouteDecision` |

行为契约：
- 纯聊天与纯提问（「怎么用」「什么意思」「帮我解释」等且无强动作动词）→ `CHAT_ONLY`，不触发手机操作。
- 含明确操作动词或「去/到/在 + 应用名」→ `EXECUTE_PHONE`；说「主屏」「主界面」「直接在手机上」「本机屏幕」「不用后台」→ `PRIMARY`，默认或说「副屏」→ `SECONDARY`；副屏未连时 `canExecuteNow = false` 并给「后台副屏还没连上，先等一下或改在主屏做。」
- 只要 `weChatInForeground == true`，**强制** `mustDeferUntilExitWeChat = true` 并给自然确认文案；纯聊天与手机操作分别有不同说法。
- 命中微信 / 金融护盾且是手机操作 → `BLOCKED_BY_SHIELD`，`canExecuteNow = false`，确认文案「微信不能自动操作，可以帮你写好内容自己发。」或「涉及钱的应用，需要你自己操作。」；退出微信后护盾仍硬拦；纯聊天提到微信不误拦。

**给 B / D 的薄胶水**：
```kotlin
val decision = OpenClawPhoneIntentRouter().parse(
    message = inboundText,
    weChatInForeground = accessibility.isWeChatForeground(),
    secondaryReady = secondaryLink.isConnected(),
)
if (decision.confirmation.isNotBlank()) sendOpenClawReply(decision.confirmation)
when (decision.intent) {
    OpenClawIntent.CHAT_ONLY -> chatOnly()
    OpenClawIntent.BLOCKED_BY_SHIELD -> refuse()
    OpenClawIntent.EXECUTE_PHONE -> if (decision.canExecuteNow) dispatch(decision.screenPreference, decision.targetApp)
}
```

## 4. 新手引导进度存储（`OnboardingProgressStore.kt`）

| 类型 / 方法 | 签名 |
|---|---|
| `OnboardingProgress` | `(completedVersion: Int = 0, lastStepIndex: Int = 0, spotlightDone: Boolean = false, skippedSecondaryGuide: Boolean = false, dismissedAtMillis: Long = 0L)`；`isCompleted`、`spotlightStepCount` |
| `OnboardingProgressStore` | `OnboardingProgressStore(storageFile: File)`；`state()`、`markStep(index, nowMillis = ...)`、`markSpotlightDone(nowMillis = ...)`、`skipSecondaryGuide(nowMillis = ...)`、`complete(version = CURRENT_VERSION, nowMillis = ...)`、`dismiss(nowMillis = ...)`、`reset()` |
| `companion object` | `SCHEMA_VERSION = 1`、`CURRENT_VERSION = 1`、`SPOTLIGHT_STEPS = 3`、`ALLOWED_KEYS` |

行为契约：
- 仅持久化 `schemaVersion`、`completedVersion`、`lastStepIndex`、`spotlightDone`、`skippedSecondaryGuide`、`dismissedAtMillis`、`updatedAt` 共 7 个纯数值 / 布尔键；**零敏感信息**（无通知正文、无账号、无位置）。
- `markStep` 步骤范围夹紧 `0..3` 且只增不回退，到达 3 自动置 `spotlightDone = true`。
- 原子写盘（先写 `.tmp` 再 `renameTo`），坏 JSON / 错 `schemaVersion` / 越界字段安全降级为初始态，不抛异常。

**给 D 的薄胶水**：
```kotlin
val store = OnboardingProgressStore(File(filesDir, "onboarding_progress.json"))
if (!store.state().isCompleted) showOnboarding(store.state())
// 3 步聚光灯每一步：store.markStep(stepIndex)
// 跳过副屏引导：store.skipSecondaryGuide()
// 完成引导：store.complete()
// 用户关闭引导弹层：store.dismiss()
```

## 5. 边界与诚信声明
- 未修改 `MainActivity`、`ui/`、`proactive/`、`secondary/`、`AgentController.kt`、`PhoneAccessibilityService.kt`、`SensitiveAppShield.kt` 既有护盾逻辑及任何 Android 运行时源码；未新增第三方 Maven 依赖；本地离线构建仅改 `gradle-wrapper.properties` 指向离线分发包，未纳入交付 zip。
- 余额兜底通道与 DeepSeek 实际服务端格式、微信 OpenClaw 入站、通知摘录副屏预查与新手引导 UI 渲染需由 B / D 接线后真机实测；本地全绿仅代表「构建与单测通过」，不代表真机端到端验收通过。
