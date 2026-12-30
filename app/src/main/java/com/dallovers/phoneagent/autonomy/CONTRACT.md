# 成员 C · autonomy 模块对接契约（v3 · 自学习自主大脑）

## 0. v3 升级范围（最新）

v2 已合入 `origin/integration/v04-abc-sync`（0131472）并真机跑通。v3 新增四块，仍**只改 autonomy/ + 单测**，不改 UI / A / B 文件：

1. `LlmMemoryLearner` + `ShortTermMemoryStore` + `PassiveMemoryObserver`：LLM 优先记忆抽取（支持改称呼/作息、短期近况过期）、被动课件/通知/日历静默归纳。
2. `CrossSourcePlanner`：跨源关联推理——日程冲突预警 + 跨源隐含待办，无冲突不硬凑。
3. `SafetyPolicyEvaluator.evaluateFileAccess`：文件读写隐私闸门（敏感文件 READ 也确认、DELETE 永禁、phone/ 写入确认）。
4. `ProposalFeedbackTracker` 可选 JSON 持久化（向后兼容无参构造）。

## 0b. v2 升级范围（历史）

v1（信号理解/安全闸门/课件联动/记忆注入）已合入并联调通过。v2 在本目录新增四块能力，仍**只改 autonomy/ 及其单测**，不改 UI / A / B 的文件：

1. `LlmSignalInterpreter` + `LlmTextClient`：LLM 优先、规则兜底的对话式理解。
2. `AmbientBriefingSynthesizer`：把批量信号压成「最多 3 条聚焦 + 主题聚合简报」。
3. `MemoryAutoLearner` + `ProposalFeedbackTracker`：从对话学记忆、从忽略降噪。
4. `SafetyPolicyEvaluator.classifyActionFromTool`：工具调用一行转安全动作。

联调修复已并入本地基线：`AttachmentMatcher` 中文文件名分词反向匹配；`SignalToProposalEngine` 关键词改为 signal.content + 命中课程（不再塞入全部 courses），消除跨课程误匹配。

## 1. 公开入口（v1，保持不变）

| 类 | 方法 | 用途 |
|---|---|---|
| `SafetyPolicyEvaluator` | `evaluate(profile, action, runtime): SafetyVerdict` | 执行前安全闸门；`verdict.mustAsk == true` 时必须停下向主人确认 |
| `SafetyPolicyEvaluator` | `decideDisturbance(profile, urgent, runtime): DisturbanceDecision` | 免打扰/全屏媒体时非紧急建议降级静默 |
| `SignalToProposalEngine` | `propose(signal, profile, runtime): ProactiveProposal` | 信号 → 结构化建议（不写库） |
| `SignalToProposalEngine` | `proposeAndStore(...): ProactiveProposal?` | 去重后写入 `ProactiveStore`；重复返回 null |
| `MemoryPrompt` | `compose(baseSystemPrompt, ownerSummary, maxChars): String` | 记忆注入；summary 为空原样返回 |
| `MemoryPromptBridge` | `install(profileProvider)` / `inject(baseSystemPrompt)` | 聊天层一行接入记忆 |
| `WorkspaceAttachmentIndex` | `AttachmentIndex.list()` | 真实课件索引：只读用户上传文件 + `DocumentReader` |

## 2. v2 新增入口

| 类 | 方法 | 用途 |
|---|---|---|
| `SignalToProposalEngine` | `describe(signal, profile, runtime, recentSignals): ProposalDescription` | 一次拿到 proposal + `assistantPitch` + `suggestedOptions` + `priority` + `conversationSeed` + 命中课件 |
| `LlmSignalInterpreter` | 构造 `(client: LlmTextClient?, fallback, timeoutMs)` | LLM 优先；client 为 null / 超时 / JSON 失败一律回退 `LocalRuleInterpreter` |
| `LlmTextClient` | `complete(prompt, timeoutMs): String?` | 主线一行接 ChatClient；测试注入 fake；返回 null 即回退 |
| `AmbientBriefingSynthesizer` | `synthesize(signals, existingProposals, profile, runtime): AmbientBriefing` | B 的 v2 主入口：批量信号 → 聚焦建议 + 主题简报 + 追问 seed |
| `AmbientBriefingSynthesizer` | `ingestBatch(signals, profile, runtime): AmbientBriefing` | 巡检 Worker 的简写入口 |
| `MemoryAutoLearner` | `extract(userMessage): List<MemoryCandidate>` | 从用户对话抽取稳定事实/偏好候选 |
| `applyCandidate` | `applyCandidate(store, candidate): Boolean` | 安全写入现有 OwnerMemoryStore；重复/已有设定返回 false |
| `ProposalFeedbackTracker` | `record(sourceApp, topic, kind)` / `detectNoiseInsights()` | 隐式反馈；连续 3 次忽略产出降噪询问 |
| `SafetyPolicyEvaluator` | `classifyActionFromTool(toolName, argsJson, currentApp): ActionRequest` | A 在执行工具前一行的动作分类 |

## 2b. v3 新增入口（一行接线）

| 类 | 一行接法 | 用途 |
|---|---|---|
| `LlmMemoryLearner` | `LlmMemoryLearner(client = chatClientAdapter).extract(userMsg, profile)` | 对话抽长期偏好 + 短期近况；失败回退 `MemoryAutoLearner` |
| `ShortTermMemoryStore` | `ShortTermMemoryStore(File(filesDir,"short_term_memory.json"))` | 短期记忆 JSON 持久化，过期自动清理；`promptLines()` 供注入 |
| `MemoryPromptBridge` | `installShortTerm { store.promptLines() }` | 把近期在忙事项一并注入 system prompt |
| `PassiveMemoryObserver` | `PassiveMemoryObserver().observe(uploadedNames, signals, calendarTitles, profile)` | 从课件/通知/日历静默归纳课程；`autoApplySafe=true` 可静默写入 |
| `CrossSourcePlanner` | `CrossSourcePlanner(textClient).plan(CrossSourceContext(...))` | 日程冲突 + 跨源隐含待办；无冲突返回空 |
| `SafetyPolicyEvaluator` | `evaluateFileAccess(path, FileOperation.READ, profile)` | 文件读写隐私闸门 |
| `ProposalFeedbackTracker` | `ProposalFeedbackTracker(storageFile = File(filesDir,"feedback.json"))` | 降噪学习持久化为 JSON，杀进程不重置 |

`MemoryCandidate.isUpdate`（默认 false，向后兼容）：为 true 时 `applyCandidate` 允许覆盖已有的称呼/免打扰旧值；用于「别叫我小陈了，改叫老王」。

## 2c. v3 接线契约（安全与隐私）

- **被动归纳写入**：`PassiveMemoryObserver.observe()` 产出 `PassiveMemoryCandidate`。`autoApplySafe=true` 的低风险课程类，主线可静默 `applyCandidate(...)` 并记来源（reason 已含"根据你上传的课件自动记住"）；`autoApplySafe=false` 的高敏感项（改称呼/屏蔽 App/改免打扰）必须弹确认卡片，用户点确认后才 `applyCandidate`。
- **短期记忆**：`LlmMemoryLearner.extract()` 的 `shortTermMemories` 交给 `ShortTermMemoryStore.add(...)`；过期项在 `promptLines()` 里自动过滤，不会注入过期近况。
- **文件工具闸门**：主线 DSH 同款 `read_file` / `write_text` / `edit_text` 调用前：`val v = SafetyPolicyEvaluator.evaluateFileAccess(path, op, profile); if (v.mustAsk) 停下确认; if (v.verdict == BLOCK) 拒绝执行`。敏感文件即使 READ 也确认；DELETE 直接拒绝。
- **反馈持久化**：给 `ProposalFeedbackTracker` 传 `storageFile` 即可，无参构造行为不变（纯内存）。

## 3. B ↔ C 新契约（重点）

- **输入**：B 全量本地信号（通知历史 / 截屏 / 剪贴板 / 日历临近 / 定时巡检）统一为 `List<ProactiveSignal>` 传给 `AmbientBriefingSynthesizer.synthesize(...)`。字段沿用 v1：`sourceApp` 填显示名，`content` 保留原文时间表述（截止时间抽取依赖它）。
- **输出**：`AmbientBriefing`
  - `focusProposals`：**最多 3 条**（`maxFocus` 可调），只含 URGENT / ACTIONABLE；同源同主题自动合并为 1 条。
  - `digestGroups`：其余非紧急按 `sourceLabel` 聚合，每条只给一句摘要，**不生成待确认卡片**。
  - `briefingChatSeed`：整份简报的对话上下文，传给聊天页做「哪个最急 / 帮我处理某条」。
- **对话式建议**：B 的新 UI 用 `engine.describe(...)` 拿 `assistantPitch` 与 `suggestedOptions`，让用户直接聊天细化，而不是清一色「副屏处理」按钮。用户点某分支 → 用该 option 的 `followUpPrompt` 开对话；点「和 AI 聊聊」→ 用 `conversationSeed`。
- **反馈回传**：用户对建议点批准/忽略/聊后修改时，B 调 `ProposalFeedbackTracker.record(sourceApp, topic, kind)`；`detectNoiseInsights()` 产出「连续忽略 N 次要不要只收简报」的主动询问，B 决定是否弹。持久化由 B 负责（tracker 本身在内存）。
- **L1 静默语义**：`IGNORE` / `DIGEST_ONLY` / 免打扰降级都会把 proposal.level 置为 `L1_SILENT`。B 的 UI 请**不要**把 `L1_SILENT` 建议塞进「待你确认」区，应归入简报或静默归档。

## 4. A / D 接线（调用点不变）

- **成员 A**：在每个工具真正下发前：
  ```kotlin
  val action = SafetyPolicyEvaluator.classifyActionFromTool(toolName, argsJson, currentApp)
  val verdict = SafetyPolicyEvaluator.evaluate(profile, action, runtime)
  if (verdict.mustAsk) { /* 停下走主屏确认 */ }
  ```
  A 只需在原有 `execute()` 前加这一段；`RuntimeContext.secondaryReady` 由 A 的副屏状态填入。
- **成员 D**：批准按钮回调里也调用一次 `evaluate(...)`；接 `WorkspaceAttachmentIndex` 做课件卡片展示。
- **记忆注入**：`MemoryPromptBridge.install { ownerMemoryStore.profile.value }` + `ChatClient` 里 `MemoryPromptBridge.inject(base)`。C 不跨目录改这些文件。

## 5. 兜底与边界（诚实记录）

- LLM 相关：`client == null`、超时（默认 7 秒）、抛异常、空输出、JSON 解析失败、字段缺失——全部静默回退 `LocalRuleInterpreter`，字段级 backfill，不会丢建议。
- `LocalRuleInterpreter` 离线可用，v2 文案已口语化（pitch / options / priority / seed 均有值）。
- `WorkspaceAttachmentIndex` 真机已验证（泛标题 + 正文精准关联本地课件）；解析失败的单文件跳过。
- `MemoryAutoLearner` 纯内存；`ProposalFeedbackTracker` v3 起可选 JSON 持久化（无参仍内存）；`ShortTermMemoryStore` 自持久化。
- 未做：v3 新能力的真机端到端（依赖主线接线）；本轮只做 JVM 单测与构建。

## 6. 验收记录

- 基线 v1：`assembleDebug` / `testDebugUnitTest` / `lintDebug` 三项全绿，195 单测 0 失败（联调后数据）。
- v2：见本目录测试与交付包说明；工具链 JDK 21 + Android SDK 35 + Gradle 8.11.1。
- v3：JDK 21 + Android SDK 35 + Gradle 8.11.1，`assembleDebug` / `testDebugUnitTest` / `lintDebug` 三项 `BUILD SUCCESSFUL`；全部 JVM 单测 218 个，0 失败 / 0 错误 / 0 跳过；`autonomy` 包 105 个，0 失败 / 0 错误 / 0 跳过。

## 7. 提交规范

- 源码：`app/src/main/java/com/dallovers/phoneagent/autonomy/`；单测：`app/src/test/java/com/dallovers/phoneagent/autonomy/`。
- 禁止把源码放到仓库根目录。推送 403 时打保持 `app/src/...` 相对结构的 zip 交队长合入，不用网页端上传。
