# Vela autonomy v12 契约（给 B / D 薄胶水接线）

> 全部纯 JVM、零 Android 依赖、零新增第三方 Maven 依赖，位于 `com.dallovers.phoneagent.autonomy`。
> 基线 `origin/integration/v04-abc-sync @ bc6e2b7`（含设计规范 v2.0 与 v10/v11），只改 `autonomy/` 与其测试目录。
> 离线验收：`./gradlew assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL，943 tests 0 失败 / 0 错误 / 0 跳过，autonomy 418（新增 17），lint 0 error。

## 1. 数据头卡极简汇总引擎 `OwnerOverviewMetrics.kt`

| 类型 / 方法 | 关键签名 |
|---|---|
| `OverviewMetricKey` | `ALL_MEMORIES("全部记忆")`、`AUTO_REMEMBERED("自动记住")`、`SAVED_CALLS("今日省调用")`、`SAVED_TOKENS("省额度")`、`ACTIVE_WATCHDOGS("盯梢中")`、`ADS_BLOCKED("拦广告")`、`PENDING_PICKUPS("待取件")` |
| `OverviewMetric` | `(key, value)`；`label`、`displayValue`、`cardText`（`"$label $value"`） |
| `OwnerOverviewCounts` | `(fileCount, shortTermMemoryCount, autoRememberedCount, savedCallsToday, estimatedSavedTokensToday, activeWatchdogs, adsBlockedToday, pendingPickups, nowMillis)` |
| `OwnerOverview` | `(metrics: List<OverviewMetric>, headline: OverviewMetric)`；`byKey(key)` |
| `OwnerOverviewMetrics` | `fromCounts(counts): OwnerOverview`、`fromSnapshots(attachments, shortTermMemories, budget, watchdogTasks, pendingPickups, adsBlockedToday, nowMillis): OwnerOverview`、`fromJvmStores(shortTermStore, budgetStore, watchdogStore, expressStore, attachments, adsBlockedToday, nowMillis): OwnerOverview`、`countAdsBlockedToday(signals, classifier, ctx): Int` |

口径：
- 「全部记忆」= 文件数 + 未过期短期记忆数；「自动记住」= 未过期且来源非手动添加的短期记忆数。
- 「今日省调用」「省额度」直接取自 `TokenBudgetStore.snapshot()` 的 `savedCallsToday` / `estimatedSavedTokensToday`（精确数字，不缩写）。
- 「盯梢中」= `RUNNING` 且未过期；「待取件」= `PENDING_PICKUP`。
- 所有数值 `coerceAtLeast(0)`；标签 2–5 字，只输出「标签 + 精确数字」，**零副标题、零工程词**。

**给 B / D 的顶部头卡薄胶水**：
```kotlin
val overview = OwnerOverviewMetrics.fromJvmStores(
    shortTermStore = ShortTermMemoryStore(File(filesDir, "short_term.json")),
    budgetStore = TokenBudgetStore(File(filesDir, "token_budget.json")),
    watchdogStore = WatchdogStore(File(filesDir, "watchdog.json")),
    expressStore = ExpressPickupStore(File(filesDir, "express.json")),
    attachments = attachmentIndex.list(),
    adsBlockedToday = OwnerOverviewMetrics.countAdsBlockedToday(todaySignals),
)
// 大号数字头卡：overview.headline.cardText  →  "全部记忆 42"
// 其余指标：overview.metrics.forEach { Text(it.cardText) }
```

## 2. 纯 JVM 文案极致瘦身（签名 100% 兼容）

| 文件 | 瘦身内容 | 护盾 / 红线 |
|---|---|---|
| `NotificationTokenBudgetRouter.kt` | 模板卡标题压至 2–4 字、正文一句直击、按钮 2–3 字；路由说明压至 4–5 字；删去「有空顺路取一下」「记得留点时间」「想先提醒你」等说教句 | 高优先超配额仍降级本地卡、绝不静默；6 类模板覆盖不变；清洗包名/枚举/公文词不变 |
| `DailyOwnerDigestEngine.kt` | 早安头改为「早安，今天 N 件事：」；无待办改为「今天日程比较轻松，暂时没有快截止的事项。」；晚安删「建议早点休息」「忙完就」 | ≤120 字、≤3 行、加粗成对、无公文词与口水话；所有原有单测断言保持通过 |
| `AppAccessPolicyEngine.kt` | 非护盾权限说明压至 ≤16 字（「已设为禁止」「只留意消息」「严格模式，不读屏」等） | `SensitiveAppShield` 微信/金融护盾文案与 `clampLevelFor` 硬夹紧完全保留，微信仍 `NOTIFY_ONLY`、金融仍 `FORBIDDEN` |

## 3. v0.7 静态反「AI 味」与视觉规范守护测试

`V07DesignHygieneGuardTest.kt` 共 9 条，纯 JVM 文件读取 + 运行时文案审计：
1. 扫描 `app/src/main/java/com/dallovers/phoneagent/` 全部 `.kt`，白名单外 0 处裸 `AlertDialog(`；7 个遗留文件按基线 `bc6e2b7` 精确计数（2/1/3/2/1/13/1）**只允许减少、禁止新增**，逼迫统一使用 A 的 `VelaFormSheet` / `VelaActionSheet`。
2. 页面组件禁止硬编码旧翡翠绿/墨青绿十六进制（`0xFF10B981`/`0xFF0F3D4C`/`0xFF065F46`/`0xFF059669`/`0xFF34D399`/`0xFF4FD1C5` 等）；`ui/theme/` 令牌定义文件豁免；基线遗留 `FilesAndMemoryScreen.kt` 1 处 `0xFFA7F3D0` 列入可审计白名单并锁死数量。
3. 静态扫描瘦身后的对外文案字面量：零公文前缀、零英文枚举、零裸包名、零超长解释（≤40 字；内部 LLM 改写提示词与正则词表按白名单豁免）。
4. 运行时审计模板卡（标题 ≤8、正文 ≤60、按钮 ≤6）、路由说明（≤10）、早晚报（无说教短语）、权限说明（非护盾 ≤16）、头卡标签（2–5 字无副标题）、附件失败与安全护盾文案。

## 4. 边界与诚信声明
- 未修改 `MainActivity`、`ui/`、`proactive/`、`secondary/`、`AgentController.kt`、`MessageBody.kt` 及任何 Android 运行时文件，未新增第三方 Maven 依赖；本地离线构建仅改 `gradle-wrapper.properties` 指向离线分发包，未纳入交付 zip。
- 顶部大号数字头卡渲染、文件/记忆/广告计数入站由 B / D 在应用层接线；本模块只提供纯 JVM 聚合与门禁。
- 未做真机视觉验收；本地全绿仅代表「构建与单测通过」，不代表 iOS 26 Liquid Glass 视觉还原度已验收。
