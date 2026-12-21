# 成员 C · autonomy 模块对接契约

## 1. 公开入口

| 类 | 方法 | 用途 |
|---|---|---|
| `SafetyPolicyEvaluator` | `evaluate(profile, action: ActionRequest, runtime: RuntimeContext): SafetyVerdict` | 执行前安全闸门；`verdict.mustAsk == true` 时必须停下向主人确认 |
| `SafetyPolicyEvaluator` | `decideDisturbance(profile, urgent, runtime): DisturbanceDecision` | 免打扰/全屏媒体时非紧急建议降级静默 |
| `SignalToProposalEngine` | `propose(signal, profile, runtime): ProactiveProposal` | 信号 → 结构化建议（不写库） |
| `SignalToProposalEngine` | `proposeAndStore(signal, profile, runtime): ProactiveProposal?` | 去重后写入 `ProactiveStore`；重复返回 null |
| `MemoryPrompt` | `compose(baseSystemPrompt, ownerSummary, maxChars): String` | 记忆注入；summary 为空原样返回 |
| `MemoryPromptBridge` | `install(profileProvider)` / `inject(baseSystemPrompt)` | 聊天层一行接入记忆，无需改 `ChatClient.kt` |
| `WorkspaceAttachmentIndex` | `AttachmentIndex.list()` | 真实课件索引：只读用户上传文件 + `DocumentReader` |

## 2. 需要成员 B 确认（信号字段约定）

- `ProactiveSignal.sourceApp`：填应用显示名（如「学习通」）还是包名？**当前实现两者都兼容**，但请统一，便于去重。
- `ProactiveSignal.content`：是否保留通知原文里的时间表述（如「10月24日18:00前」）？**当前截止时间抽取依赖原文**，请不要在写库前把时间抹掉。
- `ProactiveSignal.dedupKey`：B 侧已做信号级去重；C 侧在 `ProposalDeduper` 做建议级二次去重（10 分钟窗口，按标题 + 来源）。两者不冲突。

## 3. 需要成员 A / D 确认（调用点）

- **成员 A**：在 `execute()` 真正下发每个动作前调用 `SafetyPolicyEvaluator.evaluate(profile, action, runtime)`；若 `verdict.mustAsk`，不得执行，走主屏确认流程。
  - `ActionKind` 映射：点击/滑动/输入/打开 App → `OPEN_APP` 或 `OTHER`；发消息 → `SEND_MESSAGE`；支付 → `PAYMENT`；删除 → `DELETE_DATA`；提交表单/作业 → `SUBMIT_FORM`。
  - `RuntimeContext.secondaryReady` 由 A 的 `SecondaryDisplayStatus.available` 填入。
- **成员 D**：在 `ProactiveHubScreen` 的「批准」按钮回调里也调用一次 `evaluate(...)`，因为批准后的动作同样可能触红线。
- **记忆注入接线**（二选一，由聊天层负责人执行）：
  1. 在 `AgentApplication.onCreate()` 加一行 `MemoryPromptBridge.install { ownerMemoryStore.profile.value }`
  2. 在 `ChatClient.kt` 的 `ChatProtocol.messages()` 里把 system content 包一层 `MemoryPromptBridge.inject(base)`
  - C 不跨目录改 `ChatClient.kt` / `AgentController.kt`，只提供纯函数与桥接。

## 4. 课件联动

- `AttachmentMatcher` 为纯 JVM 匹配器，测试用 `StaticAttachmentIndex` / `EmptyAttachmentIndex`。
- `WorkspaceAttachmentIndex`（真实适配器）从 `UserUploadedFilesRegistry.list("local")` 取用户显式上传的文件，经 `DocumentReader.read()` 抽取正文前 4000 字生成 `IndexedAttachment`。
- **只读复用 `DocumentReader`，不修改它**；50 MB 上限沿用现有校验；单个文件解析失败时跳过，不影响建议生成。
- 未命中时 `relatedAttachmentHint` 留空，不伪造关联。

## 5. 验收记录（2026-12-21 实测）

- `assembleDebug` ✅ 通过，APK 346 MB
- `testDebugUnitTest` ✅ 138 个 JVM 单测，0 失败 / 0 错误 / 0 跳过；其中 `autonomy` 包 25 个（5 个测试类）
- `lintDebug` ✅ 0 错误（28 条 issue 均为 warning 级）
- 基线对比：相对 `feat/vela-ui-v04-foundation` 快照，仅新增 `autonomy/` 目录，未改任何现有文件（wrapper / gradle.properties 已还原）
- 工具链：JDK 21 (Corretto 21.0.13.1) / Android SDK 35 + Build Tools 35.0.0 / Gradle 8.11.1

## 6. 未验范围与已知限制（诚实记录）

- 尚未接真实 LLM 解释器：`SignalInterpreter` 目前只有 `LocalRuleInterpreter`，接口已预留，可注入模型版实现。
- `WorkspaceAttachmentIndex` 已在 `assembleDebug` 编译通过，但**未在真机实测**：PDF/Office 解析依赖 `DocumentReader` 的现有真机能力，本轮未做设备验证。
- `MemoryPromptBridge` 需聊天层负责人按第 3 节接线后才生效；未接线前常规对话不会注入记忆。
- 尚未做真机端到端联调：依赖 B 的信号实现、A/D 的调用点接线。
- 未提交 GitHub：连接器账号 `Li666337` 写权限返回 `403 Resource not accessible by integration`，改由人工上传本交付包。
