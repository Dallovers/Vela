# Vela 4 人团队并行开发任务分配单

目标：把 Vela 打造成 **「副屏不打扰执行 + 主动感知找活干 + 懂主人的自主式手机 AI」**，在现有底层 UI 与契约分支（`feat/vela-ui-v04-foundation`）之上 4 条线并行推进，避免互相合并冲突。

---

## 0. 开工前统一约定（全员必读）

1. **统一基线**：等 `feat/vela-ui-v04-foundation` 推送并合入统一基线后，每人从最新基线拉自己的功能分支开发。
2. **构建与检查命令**（每次提 PR 前必跑通过）：
   ```powershell
   .\gradlew.bat assembleDebug testDebugUnitTest lintDebug
   ```
3. **版本号规范**：功能分支开发期间**不要私自改 `versionName` / `versionCode`**；统一集成发布版本时再递增版本号并按 [CONTRIBUTING.md](../../CONTRIBUTING.md) 补对应验收报告。
4. **防冲突铁律**：每人只改自己负责包里的文件，跨模块一律通过 `secondary/`、`proactive/`、`memory/` 里的公开数据类与接口对接；**不要随意往 `AgentController.kt` 或 `MainActivity.kt` 堆大段业务逻辑**。
5. **诚实与隐私**：不提交 API Key、签名密钥、真实个人聊天截图或原始日志；未真机实测的功能不在文档中写成已通过。

---

## 1. 成员 A：副屏通用执行引擎与拔线通道（技术壁垒核心）

- **建议分支**：`feat/secondary-display-engine`
- **负责目录**：`secondary/`、`PhoneAccessibilityService.kt`、`SecondaryCalculatorPractice.kt`
- **当前基线**：`0.3.8` 已在 OPPO Android 16 上通过 USB `scrcpy` 跑通虚拟副屏的计算器读屏、点击和主屏并行滑动；`SecondaryDisplayContracts.kt` 已定义 `ExecutionChannel`、`SecondaryDisplayStatus`、`SecondaryDisplayExecutor`。
- **本期任务（按优先级）**：
  1. **通用 AI 接入副屏**：把 `PhoneAccessibilityService` 的 `capture()`、`execute()`（点击、滑动、控件点击、文字输入）参数化支持 `targetDisplayId`，让任意自然语言任务都能在虚拟副屏里执行（不再局限于计算器）。
  2. **副屏内启动与返回适配**：支持在指定 `displayId` 打开目标 App（`ActivityOptions.setLaunchDisplayId` 或 Shell 通道），处理副屏返回操作（避免误触发主屏 `GLOBAL_ACTION_BACK`）。
  3. **拔线无线化调研与接入**：接入 **Shizuku**（或无线调试自连 ADB），实现无电脑数据线时在手机本地创建并管理虚拟副屏，并把实时状态回传给 `SecondaryDisplayDetector`。
- **验收标准**：
  - 主屏正常刷其他 App / 系统设置的同时，Vela 在副屏完成至少 2 个真实 App 任务（例如：设置查存储 + 浏览器查天气/学习通查看待办），主屏焦点不被抢走；
  - 中途断开副屏或锁屏时任务安全暂停；
  - 新增对应 JVM 单元测试，`assembleDebug` / `testDebugUnitTest` / `lintDebug` 全通过。

---

## 2. 成员 B：主动感知与调度引擎（“自己找活干”的耳朵和闹钟）

- **建议分支**：`feat/proactive-triggers`
- **负责目录**：`proactive/`、`AndroidManifest.xml`（仅注册监听服务与权限声明）
- **当前基线**：`ProactiveStore.kt` 已落地 `ProactiveSignal`、`ProactiveProposal`、`ProactiveRule`、`ProactiveActionLog` 的持久化与 UI 联动，「设置 → 权限体检」已带通知监听权限直达入口。
- **本期任务（按优先级）**：
  1. **白名单通知监听（`NotificationListenerService`）**：捕获用户已开启规则的白名单 App 通知（重点：学习通作业/签到提醒、教务/比赛群重要通知），做本地关键词初筛、防刷屏冷却窗口与 `dedupKey` 去重，写入 `ProactiveSignal` 通道。
  2. **截屏即触发（`MediaStore` 监听）**：检测到相册新增截图时，读取并做本地 OCR / 视觉摘要初筛（如识别到“截止 / 报名 / 作业 / 会议”等时间信息），生成截屏触发信号。
  3. **定时巡检调度（`WorkManager`）**：按 `ProactiveRule` 中启用的定时规则（如每晚 20:00）触发一次低功耗巡检任务，防重复触发与离线延迟记录；联动系统日历/闹钟写入工具（将批准后的 DDL 一键写入系统日历）。
- **验收标准**：
  - 模拟或真实触发学习通通知 / 新增一张活动海报截图后，30 秒内能在「主动中心」看到去重后的待确认建议卡片；
  - 同一条通知重复弹出不会刷屏重复生成卡片；
  - 开关对应规则能实时生效或停止捕获，附带防重复/冷却逻辑的 JVM 单元测试。

---

## 3. 成员 C：主人记忆与自主决策大脑（“懂主人、不乱打扰”）

- **建议分支**：`feat/owner-memory-brain`
- **负责目录**：`memory/`、新建 `autonomy/` 包、`DocumentReader.kt`（只读复用）
- **当前基线**：`OwnerMemoryStore.kt` 已落地主人画像、关注课程、默认资料目录、免打扰时段、全屏静默、习惯规则、三级安全确认策略（`ApprovalPolicyMode`）与应用黑白名单（`AppSafetyRule`）。
- **本期任务（按优先级）**：
  1. **信号理解与结构化决策（`SignalToProposalEngine`）**：接收成员 B 产出的 `ProactiveSignal`，结合 `OwnerMemoryProfile`（课程、习惯、免打扰时段），用大模型或本地规则抽取「标题 + 截止时间 + 风险级别 L1/L2/L3 + 推荐执行 Prompt」，产出 `ProactiveProposal` 写入 `ProactiveStore`。
  2. **自动联动本机上传课件**：收到某门课程（如高数/数据结构）的作业信号时，自动检索用户上传的文件列表与 `DocumentReader`（支持 50 MB PDF/Office），在建议卡片的 `relatedAttachmentHint` 中自动关联对应课件。
  3. **安全红线与打扰预算（`SafetyPolicyEvaluator`）**：把 `ApprovalPolicyMode` 与 `AppSafetyRule` 接到真实执行前校验——发消息、支付、删除、提交表单一律强制走确认弹窗；在免打扰时段或全屏游戏/视频时降级为 L1 静默入库，不弹主屏打扰。
  4. **把 `OwnerMemoryProfile.toPromptSummary()` 优雅注入常规对话系统提示词**，让 Vela 日常对话也记住主人的课程、目录和习惯。
- **验收标准**：
  - 给定学习通作业信号 + 本地样例 PDF，能稳定生成结构化 `ProactiveProposal` 并自动匹配到对应课件；
  - 安全策略单测覆盖：白名单副屏允许、支付类拦截、高危动作强制询问、免打扰时段降级静默。

---

## 4. 成员 D：前端打磨、跨机型适配与比赛交付（体验与验收总控）

- **建议分支**：`feat/ui-polish-and-acceptance`（并统筹把现有队友分支如 `feat/iqoo15-acceptance-and-tap-fallback`、`feat/service-status-guidance`、`feat/task-evidence-export`、`feat/task-completion-notice` 逐步整合）
- **负责目录**：`ui/`、`MessageBody.kt`、`QuestionOverlay.kt`、`reports/acceptance/`、`docs/presentation/`
- **当前基线**：已完成 Vela 新版温润陶瓷/深海静夜设计系统、DSH 风格侧栏、底部 4 栏（对话/主动/文件/设置）、设置总览页、全部功能页与精简文件上传页。
- **本期任务（按优先级）**：
  1. **对话体验精修**：优化长回复 Markdown/表格排版、把工具调用/副屏执行步骤做成可折叠卡片（对齐设计图效果）、打磨浅色与深色模式在窄屏与字体缩放下的视觉一致性。
  2. **跨机型整合与兼容验收**：将此前 `integration/all` 中已验证的 iQOO 15 / OriginOS 6 适配（如点击失败坐标回退、无障碍状态区分、任务完成通知与证据包导出）平滑整合进新架构，在 OPPO 与 iQOO 双机回归验证。
  3. **比赛演示脚本与验收报告**：联动 A/B/C 跑通黑客马拉松核心演示主线（「主屏刷手机 → 捕获学习通通知/截屏 → 匹配课件 → 主屏悬浮窗一键确认 → 副屏执行并写行动账本」），输出去敏截图与正式版本验收报告。
- **验收标准**：
  - 浅色 / 深色双主题在 OPPO（Android 16）与 iQOO 15（OriginOS 6）上均无遮挡、截断或崩溃；
  - 整合发布 PR 通过 GitHub `Version acceptance report` 检查，并准备好 3 分钟现场演示流程。
