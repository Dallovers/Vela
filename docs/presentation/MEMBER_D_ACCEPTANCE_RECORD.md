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

---

## 2026-12-25 增量优化记录（UI 2.0 对齐与大字号 / 无障碍修补）

基线：本地分支 `feat/ui-polish-and-acceptance` 快进到 `origin/integration/v04-abc-sync` 最新提交 `29da6de`（已包含 12-22 之后队友合入的 UI 2.0 极净瓷白 / 黑曜深墨改版 `4b260db`）。版本号仍为 `0.3.8` / `vc 25`，未改动 `app/build.gradle.kts`。本轮无法连接真机，所有验收均为本机构建 + 纯 JVM 逻辑测试。

### 改动

1. **悬浮窗调色板改由主题派生（`QuestionOverlay.kt`、新增 `ui/theme/OverlayPalette.kt`）**：悬浮窗在 Compose 之外运行，原先把 v0.4 的「温润陶瓷 / 深海静夜」色值硬编码在 `QuestionOverlay` 内，UI 2.0 改版后与 App 内页面脱节。现新增 `overlayPalette(dark)` 从 `VelaExtendedColors` 直接镜像 ARGB，卡片底色、抬升面、文本、薄荷脉冲、边框描边全部随主题联动（浅色 `#FFFFFF` 卡面、深色 `#161B22` 卡面、薄荷 `#10B981`、品牌青 `#0F3D4C` / `#4FD1C5`），不再保留手写旧色值。
2. **对话 Markdown 调色板回到令牌（`MessageBody.kt`）**：正文 / 列表改用 `textPrimary`，行内加粗改为 `textPrimary + mintContainer`，去掉 `#C2CDD9` / `#334155` / `#1A302B` 等旧版硬编码。
3. **大字号下表格列宽自适应（新增 `ui/chat/MarkdownTableLayout.kt`、`MessageBody.kt`）**：表格列宽由 84 / 132 / 188 / 240 dp 四档改为随系统 `fontScale` 等比放大并封顶 1.75×，避免系统大字号下单元格被压成一列一字。
4. **代码块头部防挤压（`MessageBody.kt`）**：语言标签行加 `weight(1f)` 并单行省略，保证右侧「复制代码 / 已复制」胶囊在窄屏与大字号下不会被挤出卡片。
5. **标题导引条随行高伸展（`MessageBody.kt`）**：二级标题左侧薄荷绿竖条由固定 16dp 改为填满标题行高，大字号标题下不再短一截。
6. **可折叠步骤卡微动效与无障碍（`ui/chat/ExecutionTraceCard.kt`）**：
   - 摘要允许两行后省略（大字号下不再截成半句话）；`chevron` 由图标直接切换改为 `220ms FastOutSlowIn` 旋转；
   - 整行补充 `Role.Button` 与 `stateDescription`（「已展开 / 已折叠」），TalkBack 可读出折叠状态。
7. **折叠步骤卡 / 底部导航无障碍语义（`ui/components/VelaComponents.kt`、`SessionWorkspace.kt`）**：底部 4 栏由 `clickable + contentDescription` 改为 `selectable(selected, role = Role.Tab)`，读屏可识别当前选中栏；未读角标补充条数描述；空对话页快捷场景卡标题允许两行。

### 第二轮 · 全面扫尾（同日）

8. **侧栏（`ui/drawer/VelaNavigationDrawer.kt`）**：「开启新对话」按钮与搜索胶囊由固定 `46dp` / `40dp` 高改为 `heightIn(min = 46dp / 44dp)` 并加内边距，大字号下文字不再被定高裁切；按钮配色改用 `userBubble` / `onUserBubble` 令牌，去掉 `Color.White` 与 `#164354` 硬编码；搜索、筛选、清空搜索、行操作图标补充 `Role.Button` 与「清空搜索」描述。
9. **设置总览（`ui/settings/VelaSettingsScreen.kt`）**：设置行标题允许两行省略；顶部深色状态卡的指标值允许两行，窄屏大字号下不再把「未连接 / 7.8 MB」截成半行。
10. **全部功能页（`ui/settings/VelaAllFeaturesScreen.kt`）**：当前会话横幅标题允许两行；双列功能卡标题允许两行、副标题最多三行（最少两行保持同排卡片底部齐平）。
11. **手机操控页（`ui/control/PhoneControlScreen.kt`）**：「偷看/连接副屏」主按钮与「通道设置」按钮由定高 `44dp` 改为 `heightIn(min = 44dp)` 并加内边距。
12. **通用组件（`ui/components/VelaComponents.kt`）**：品牌标记左翼改用 `brandPrimary` 令牌；`VelaSegmentedControl` 改为 `selectable(selected, role = Role.Tab)`；`VelaPermissionRow` 补 `Role.Button`；`VelaSecondaryBanner` 状态文字允许两行。
13. **步骤卡与演示台**：`ExecutionTraceCard.kt` 附件胶囊加 `widthIn(max = 220dp)` + 省略号，防止超长文件名把展开面板撑爆；`VelaDemoStudio.kt` 就绪清单标题允许两行。
14. **文件与记忆页（`ui/files/FilesAndMemoryScreen.kt`）**：课程「×」、删除近期事项、删除习惯规则等纯图标操作补充 `contentDescription`（含课程名/动作名），读屏不再只念「×」。
15. **合并最新集成线 `origin/integration/v04-abc-sync@04c8f34`**（PR #12 收尾、成员 C v6 每日摘要等）：解决 `ui/settings/VelaAllFeaturesScreen.kt` 冲突——采用上游重构后的「快捷工具」页结构，保留两行标题 / 三行副标题策略，并把新增的紧凑功能行标题、副标题也放宽为两行；侧栏纯色底部工具坞、文件与记忆页、操控页的上游新改动均自动合入后复跑全量检查。

### 验证

| 检查项 | 环境或操作 | 实测结果 |
| --- | --- | --- |
| 构建 | 本工作区 `repo/`：JDK 21.0.13、Gradle 8.11.1、Android SDK 35 / Build-Tools 35.0.0，`./gradlew --console=plain assembleDebug testDebugUnitTest lintDebug` | 通过：首轮 `BUILD SUCCESSFUL in 45s`；第二轮扫尾 `1m 11s`；合并 `04c8f34` 后 `1m 34s` |
| 基线对照（改动前） | 同一命令在 `29da6de` 干净工作区 | 通过；65 个测试类 / 535 项 JVM 单元测试通过；lint 0 error / 57 warning |
| 改动后测试与 lint | 同一命令 | 合并前 67 个测试类 / 539 项通过；合并 `04c8f34` 后 **72 个测试类 / 578 项 JVM 单元测试全部通过**（0 失败 / 0 错误 / 0 跳过，其中新增 `MarkdownTableLayoutTest`、`OverlayPaletteTest` 共 4 项）；`lintDebug` **0 error** / 58 warning（比合并前多 1 条来自上游新代码） |
| APK | `app/build/outputs/apk/debug/app-debug.apk`（合并 `04c8f34` 后最终产物） | 381,137,240 字节，SHA-256：`A291E02F10E35B45649DC002F18A2BD9B5CA7CFC4E26C3387FA6072992A1C9BF`（仅记录哈希，不入库） |

### 本轮未验范围

- **真机视觉回归**：本轮开发机未连接 OPPO（ColorOS / Android 16）与 iQOO 15（OriginOS 6），悬浮窗新配色、Markdown 大字号表格列宽、步骤卡两行摘要与 chevron 旋转均只经过代码审查 + JVM 逻辑单测，未在实体屏幕核对；连机后需沿用 `docs/presentation/HACKATHON_3MIN_DEMO_AND_DUAL_DEVICE_PLAYBOOK.md` 逐项勾选。
- **系统字体缩放实测**：`MarkdownTableLayoutTest` 只验证列宽随 `fontScale` 的取值规则（1.0 / 1.35 / 1.75 / 2.4），未在系统设置为 1.3× / 1.5× / 2.0× 的真实渲染环境截图比对。
- **TalkBack 朗读**：`Role.Tab`、`stateDescription` 语义已接入，但未在开启 TalkBack 的设备上核听实际播报顺序。
- **截图/录屏与正式升版报告**：本轮未产出新的去敏截图；四线正式发布升版 PR 时仍需按 `reports/acceptance/验收报告模板.md` 迁入正式 `reports/acceptance/v<versionName>/验收报告.md` 并更新 `reports/acceptance/README.md`。
