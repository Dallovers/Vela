# Vela autonomy v11 契约（给 B / D 薄胶水接线）

> 全部纯 JVM、零 Android 依赖、零新增第三方 Maven 依赖，位于 `com.dallovers.phoneagent.autonomy`。
> 基线 `origin/integration/v04-abc-sync @ a33b3ee`，只改 `autonomy/` 与其测试目录。
> 离线验收：`./gradlew assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL，891 tests 0 失败 / 0 错误 / 0 跳过，autonomy 401（新增 35），lint 0 error。

## 1. 后台通知「0-Token 本地优先」路由器与模板卡

| 类型 / 类 | 关键签名 |
|---|---|
| `LlmRouteDecision` | `USE_LLM` / `USE_LOCAL_TEMPLATE` / `SILENT_LOCAL_ONLY` |
| `TokenBudgetConfig` | `(maxLlmPerHour = 6, maxLlmPerDay = 30, estimatedTokensPerLlmCall = 1200)` |
| `TokenBudgetSnapshot` | `(dateKey, hourKey, usedThisHour, usedToday, localTemplateCountToday, silentCountToday, savedCallsToday, estimatedSavedTokensToday)` |
| `TokenBudgetStore` | `TokenBudgetStore(storageFile: File, config = TokenBudgetConfig())`；`snapshot(nowMillis)`, `canUseLlm(nowMillis)`, `recordLlmUsed(nowMillis): Boolean`, `recordLocalTemplate(nowMillis)`, `recordSilentLocal(nowMillis)`, `clear()`；`companion dateKey(nowMillis)` / `hourKey(nowMillis)` |
| `LocalTemplateKind` | `EXPRESS_PICKUP` / `COURSE_ASSIGNMENT` / `SCHEDULE_REMINDER` / `CHAT_DIGEST` / `WEB_WATCHDOG` / `GENERAL` |
| `LocalTemplateCard` | `(kind, title, body, actionHint)` |
| `NotificationRouteInput` | `(signal: ProactiveSignal, nowMillis = ..., decision: NotificationDecision? = null, userInitiated = false, estimatedTokens = 0)` |
| `TokenRouteResult` | `(decision, reason, card: LocalTemplateCard?, estimatedTokensSaved, llmUsedRecorded)` |
| `NotificationTokenBudgetRouter` | `NotificationTokenBudgetRouter(budgetStore: TokenBudgetStore? = null, config = TokenBudgetConfig(), classifier = NotificationAdClassifier(), renderer = NotificationTemplateRenderer())`；`route(input): TokenRouteResult` |
| `NotificationTemplateRenderer` | `render(signal: ProactiveSignal): LocalTemplateCard`；`internal cleanCopy(raw, maxChars)` |

**路由规则**：
1. `AD_BLOCK` 或 `SILENT_ARCHIVE` → `SILENT_LOCAL_ONLY`，`card = null`，记静默次数与估算省 Token。
2. `userInitiated`、上游 `URGENT_NOTIFY` 或命中高优先词（验证码 / 扣款 / 取件码 / 考试 / 截止 / 导师 / 紧急等）→ 小时与日配额均未超时 `USE_LLM` 并记账。
3. 配额耗尽时，高优先信号降级 `USE_LOCAL_TEMPLATE`（**绝不静默**）；普通通知直接 `USE_LOCAL_TEMPLATE`。
4. `budgetStore == null` 时视为不限制模型配额，仍执行本地优先判定。
5. 模板渲染器全部输出自然中文，剥离包名、英文枚举与公文前缀；时间只取通知原文已有表达，绝不编造。
6. 持久化仅记计数与日期键，不写通知正文、联系人或密钥；坏 JSON / 版本不符安全归零；原子写盘。

**给 B 的通知入站薄胶水**：
```kotlin
val budget = TokenBudgetStore(File(filesDir, "token_budget.json"))
val router = NotificationTokenBudgetRouter(budget)
val ad = NotificationAdClassifier().classify(signal, AdClassificationContext(nowMillis = now))
val route = router.route(NotificationRouteInput(signal, nowMillis = now, decision = ad.decision))
when (route.decision) {
    LlmRouteDecision.USE_LLM -> askModel(signal)                 // 记账已完成，仅在配额内发生
    LlmRouteDecision.USE_LOCAL_TEMPLATE -> showCard(route.card!!) // 0 Token
    LlmRouteDecision.SILENT_LOCAL_ONLY -> archiveQuietly(signal)  // 0 Token、不打扰
}
// 统计展示：budget.snapshot().savedCallsToday / estimatedSavedTokensToday
```

## 2. 零依赖附件正文提取与要点初筛器

| 类型 / 类 | 关键签名 |
|---|---|
| `AttachmentKind` | `DOCX` / `PPTX` / `XLSX` / `TXT` / `MD` / `CSV` / `JSON` / `HTML` / `PDF` / `IMAGE` / `UNSUPPORTED` |
| `ExtractionStatus` | `OK` / `NEEDS_OCR_OR_MODEL` / `IMAGE_NEEDS_VISION` / `UNSUPPORTED` / `REJECTED_UNSAFE` / `EMPTY` |
| `ContentClues` | `(dates, deadlines, amounts, pickupCodes)`，`isEmpty` |
| `AttachmentExtractionResult` | `(status, kind, text, truncated, clues, pageCount, errorMessage)`，`usable` |
| `AttachmentContentExtractor` | `AttachmentContentExtractor(maxInputBytes = 30MB, maxEntryBytes = 10MB, maxTotalBytes = 30MB, maxEntries = 500, maxOutputChars = 12000)`；`extract(bytes: ByteArray, fileName: String): AttachmentExtractionResult`、`extract(file: File): AttachmentExtractionResult` |

**格式与安全**：
- `.docx` 解析 `word/document.xml`（段落 / 表格）；`.pptx` 按幻灯片序号解析 `ppt/slides/slide*.xml`；`.xlsx` 解析 `xl/sharedStrings.xml` + `xl/worksheets/sheet*.xml`（前 200 行）。
- `.txt` / `.md` / `.csv` / `.json` / `.html` 支持 UTF-8 BOM、严格 UTF-8、UTF-16 与 GBK 回退；HTML 去脚本 / 样式 / 标签并解码实体。
- `.pdf` 探测页数与标题元信息，抽取明文文本流；扫描版或压缩流标记 `NEEDS_OCR_OR_MODEL`。图片标记 `IMAGE_NEEDS_VISION`。
- 防 Zip 炸弹：输入 / 单条目 / 总解压 / 条目数四重上限，拒绝 `..`、绝对路径与反斜杠穿越；防 XML XXE：禁用 DOCTYPE、外部实体与 XInclude；坏输入不抛异常，统一返回 `REJECTED_UNSAFE` 与自然中文提示。
- 输出截断至 `maxOutputChars` 并置 `truncated`；线索初筛提取日期、截止时间、金额、取件码；所有 `errorMessage` 为自然中文。

**给 B / D 的文件详情页薄胶水**：
```kotlin
val r = AttachmentContentExtractor().extract(bytes, fileName)
when (r.status) {
    ExtractionStatus.OK -> showSummary(r.text, r.clues, r.pageCount)
    ExtractionStatus.NEEDS_OCR_OR_MODEL -> showHint(r.errorMessage) // 再交给视觉模型或 OCR
    ExtractionStatus.IMAGE_NEEDS_VISION -> showHint(r.errorMessage)
    else -> showHint(r.errorMessage)
}
```

## 3. v0.6 跨模块安全红线与自然中文防回归套件

`V06SafetyAndCopyGuardTest.kt` 共 9 条回归，串起 v8 / v9 / v10 / v11：
- 旧白名单 / 旧应用规则迁移 + `FULL_AUTO` 后，微信写入仍夹紧「只监听消息」，支付宝与主流银行仍夹紧「禁止」，读屏 / 打开 / 敏感写发一律拒绝。
- 盯梢（`WatchdogEngine`）、只读侦察（`ReconPolicyEngine` + `SafetyPolicyEvaluator` 只读沙箱）永不放开微信自动化读屏或操作。
- `FULL_AUTO` 下高危动作仍必须确认。
- 审计 `DeepSeekAccountAuthClient`、`WeChatClawBotClient`、`NotificationAdClassifier`、`NotificationTokenBudgetRouter`、`NotificationTemplateRenderer`、`AttachmentContentExtractor` 与 `SafetyPolicyEvaluator` 的全部对外文案：零英文枚举、零裸包名、零公文前缀、零工程术语、零密钥 / token 泄露。

## 4. 边界与诚信声明
- 未修改 `MainActivity`、`ui/`、`proactive/`、`secondary/` 及任何 Android 运行时文件，未新增第三方 Maven 依赖；本地离线构建仅改 `gradle-wrapper.properties` 指向离线分发包，未纳入交付 zip。
- 通知入站、文件详情页与配额统计展示由 B / D 在应用层接线；本模块只负责路由、模板、提取与回归防线。
- 未做真机端到端演示；本地全绿仅代表「构建与单测通过」，不代表真机验收通过。
