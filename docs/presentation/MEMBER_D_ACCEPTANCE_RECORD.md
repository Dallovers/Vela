# Vela 成员 D（前端打磨、跨机型整合与比赛验收）分支实测记录

记录日期：2026-12-22
分支：`feat/ui-polish-and-acceptance`（已合流 `origin/integration/v04-abc-sync` 成员 A/B/C 最新成果与 `origin/integration/all` 跨机型适配成果）
当前基线版本号：`versionName = "0.3.8"` / `versionCode = 25`（遵循团队功能分支规范未私自改版本号；最终四线正式发布升版 PR 时可直接迁入 `reports/acceptance/v<versionName>/验收报告.md` 并同步更新 `reports/acceptance/README.md`）。

---

## 本版改动

1. **对话体验精修与完整 Markdown / 表格渲染（`MessageBody.kt`、`ui/chat/VelaMarkdownParser.kt`）**：
   - 新增纯 Kotlin `VelaMarkdownParser` 与 Compose 分块渲染器，支持 `#`–`####` 多级标题（二级标题带薄荷绿侧边导引条）、GFM 表格（支持列对齐、转义竖线 `\|`、斑马纹与窄屏横向滚动防折字）、围栏代码块（语法标签与「复制代码 → 已复制」即时状态反馈）、有序/无序嵌套列表、任务自查清单（`- [x]` / `- [ ]`）、引用块与 GitHub 风格提示框（`[!NOTE]` / `[!TIP]` / `[!IMPORTANT]` / `[!WARNING]` / `[!CAUTION]`），以及行内 `**加粗**`、`*斜体*`、`` `行内代码` ``、`~~删除线~~`、`[链接](url)` 与裸 URL 自动识别。
   - 保持 `narrativeText()` 仅作展示层换行归一，原始会话文本、导出 Markdown 与保存文件字节零篡改。
2. **工具调用与副屏执行可折叠步骤卡（`ui/chat/ExecutionTraceCard.kt`、`SessionWorkspace.kt`）**：
   - 在每条含附件读取、文件工具调用（`read_file` / `read_text` / `list_directory` / `write_text` / `edit_text`）或手机/副屏操控轨迹的助手回复上方，渲染单行摘要可折叠步骤卡（如 `✦ 已读 1 份 PDF · 副屏执行 4 步 · 4.2s ⌄`）；任务运行中在对话流底部实时展示带呼吸灯脉冲的展开进度卡。
   - 点击卡片以 `220ms FastOutSlowIn` 展开引用的课件胶囊（点击可预览）与本地化动作步骤时间线。
3. **跨应用待答悬浮窗重塑与微动效（`QuestionOverlay.kt`、`VelaTheme.kt`、`VelaComponents.kt`）**：
   - 对齐深海静夜（Dark）与温润陶瓷（Light）设计稿重塑 `QuestionOverlay`：底部 `260ms` 柔和滑入、呼吸薄荷绿指示灯、上下文标题（如 `Vela 副屏询问 · 学习通`）、双短选项并排胶囊（大字号下自动降级为单列防截断）、内嵌圆角 `自己说…` 键盘输入舱（草稿实时落盘）与一键收起悬浮微胶囊，完整保留 `filterTouchesWhenObscured` 与 `350ms` 防劫持保护。
   - `VelaTheme` 新增 `220ms` 浅/深色平滑色彩过渡，`VelaSecondaryBanner` 接入运行态呼吸脉冲点并与成员 A 的「偷看副屏」面板联动。
4. **跨机型特性平滑整合（`origin/integration/all` + `origin/integration/v04-abc-sync` 四线联调）**：
   - 合入 iQOO 15 / OriginOS 6 原生 `ACTION_CLICK` 未确认时的坐标点击自动降级（`PhoneAccessibilityService.tapElement`，同时覆盖主屏与成员 A 的 `targetDisplayId` 副屏通道）及 `reports/acceptance/v0.3.7/iQOO15-机型补充验证.md`。
   - 合入 `ServiceAvailability`（区分操作服务「已连接 / 正在连接 / 被系统关闭」三态），接入顶部状态栏（含 `LiveRegionMode.Polite` 无障碍语义同步与空首页点击直达开启）、权限体检页无品牌绑定重开指引、侧栏与设置页。
   - 合入 `AgentNotifications` 与 `TaskNoticeRules`（后台任务完成/异常中断单槽位提醒 + 应用内通知总开关）、工作区改名与无损移除（`WorkspaceRules`）、以及带 SHA-256 清单与省略说明的完整任务证据包 `.zip` 导出（`EvidenceBundle`）。
5. **创意功能扩充：首次 3 步快速就绪引导 + 比赛 3 分钟核心闭环演示台（`ui/demo/VelaDemoStudio.kt`）**：
   - 空对话首页提供可一键关闭的「3 步快速就绪」轻引导卡（模型配置 / 权限体检 / 主人课程偏好实时打勾直达）。
   - 在空首页、全部功能页与设置页新增「比赛 3 分钟演示台」，一键驱动真实持久层（`WorkspaceFiles`、`OwnerMemoryStore`、`ProactiveStore`、`AgentController`）完成样例课件预置、双主动信号注入、跨应用悬浮窗演练、排版步骤卡样板对话及无损重置。

---

## 验证步骤与结果

| 检查项 | 环境或操作 | 实测结果 |
| --- | --- | --- |
| 构建 | Windows PowerShell，`.\build.ps1 -Tasks assembleDebug,testDebugUnitTest,lintDebug`（JDK 21.0.13、Gradle 8.11.1、Android SDK 35 / Build-Tools 35.0.0） | 通过，`BUILD SUCCESSFUL` |
| JVM 测试与 lint | 同次运行全量 `testDebugUnitTest`（含 A+B+C+D+跨机型全部测试）与 `lintDebug` | 55 个测试类 / **394 项 JVM 单元测试全部通过**（0 失败、0 错误、0 跳过）；`lintDebug` **0 error** / 49 warning |
| 真机 | 当前开发机 `adb devices -l` 未连接物理手机，真机回归步骤已沉淀至 `docs/presentation/HACKATHON_3MIN_DEMO_AND_DUAL_DEVICE_PLAYBOOK.md` | **待插线实测**（绝不将未跑真机的项目虚报为已通过） |
| APK | `app/build/outputs/apk/debug/app-debug.apk`（同步归档于 `artifacts/apk/current/PhoneAgent-0.3.8-debug.apk`） | 364,466,862 字节，SHA-256：`CC300ACE37027E96F27704834B5966627BAACE0E4336DA22993BCE528DFAF800` |

---

## 未验范围

- **OPPO（ColorOS / Android 16）与 iQOO 15（OriginOS 6 / Android 16）真机双主题回归**：当前本地构建主机未通过 USB/无线 ADB 接入两台物理测试机，故 U1–U8 真机视觉防遮挡、最大系统字号缩放、跨应用 `TYPE_ACCESSIBILITY_OVERLAY` 浮层键盘交互及 3 分钟比赛实机闭环有待连机后逐项勾选并填入正式升版验收报告。
- **外部大模型在线流式长表格回复**：本轮通过 `VelaUiPolishAndMarkdownTest` 与样板会话验证了 Markdown/表格/步骤卡解析与组装逻辑，尚未连接真实线上 API Key 做端到端流式渲染录屏。
