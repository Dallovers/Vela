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

---

## 2026-12-25 全应用文案自然化与亲和度改造（基于 integration/v04-abc-sync@2ef77da）

目标：把「程序员视角 / 工程术语」的用户可见文案统一改成自然、简短、温和的日常中文；不改任何协议与数据契约（JSON 字段、文件名、Prefs/Intent key、枚举名与 wireName、日志事件码），不改模型 System Prompt / 工具定义 / 权限意图正则，不改配色与布局。

### 主要改动对照（按页面）

| 页面 / 位置 | 修改前 → 修改后（节选） |
| --- | --- |
| 主动中心 · 规则与监听页（`ProactiveHubScreen.kt`） | 「规则由本地触发器消费（通知监听 / 截屏检测 / 定时调度 / 日历临近）…」→「开启后，Vela 会在手机本地留意通知、截屏、日程和定时变化；有事会先跟你商量，不会擅自动手。」；「主动感知与巡检规则」→「主动帮忙的规则」；「后台自主检索与预查」→「后台先帮你看看」；「开启后台自主检索」→「开启后台帮看」；「短信只读直查」→「帮你看短信」；「副屏只读预查白名单」→「可以先帮你看一眼的应用」；「立即巡检一次」→「现在帮我看一次」；「监听与授权状态」→「权限与运行状态」；「监听白名单 / 加入监听白名单」→「允许留意的应用 / 加入允许列表」；「自主行动账本（Why & What）」→「Vela 替你做过的事」；「直连已补全」→「已帮你查过」；「已后台预查 · N 步」→「已先帮你看过 · N 步」；「Vela 正在调用工具」→「Vela 正在翻看资料」；「已归档」解释改为「悄悄收进『已归档』，不再占着『全部』」 |
| 文件与主人记忆页（`FilesAndMemoryScreen.kt`、`OwnerMemoryBackupCodec.kt`、`ImapMailReader.kt`） | 「编辑长期画像」→「修改我的资料」；「导出记忆备份（复制 JSON）」→「导出记忆备份」；「从备份恢复（粘贴 JSON 导入）」→「从备份恢复」；导出说明改为「复制下面这段备份文字保存好，换手机时粘贴回来就能恢复…」；「恢复全部静默来源」→「重新开启被我静音的提醒」；「清空全部近期记忆」→「清空『近期在忙』」；「邮箱只读直连（不消红点）」→「连接邮箱（只看不消红点）」；「开启只读直连」→「开启邮箱提醒」；「测试只读连接」→「测试连接」；「收件服务器」→「收件服务器地址」；「邮箱授权码」→「邮箱授权码（不是登录密码）」；「备份里缺少长期画像」→「备份里缺少你的资料」；邮箱错误改为「连接邮箱超时/中断/失败，没有改动任何邮件状态」 |
| 对话页 · 悬浮窗 · 权限与错误提示（`AgentController.kt`、`QuestionOverlay.kt`、`SessionWorkspace.kt`、`ActionSafetyGate.kt`、`SafetyPolicyEvaluator.kt`、`VelaQuickPermissions.kt`、`AgentNotifications.kt`） | 「模型回复格式有误，请检查模型是否支持按 JSON 返回动作」→「AI 这次没按约定格式回复，可以重试一下，或在设置里换一个支持的模型」；「会话已删除」→「这条对话已删除」；「正在准备副屏通道 / 正在恢复会话」→「正在打开后台副屏 / 正在继续刚才的对话」；「待答会话 / 待答浮层 / 待答问题」→「等你回复的对话 / 确认浮层 / 等你回答的问题」；「安全闸门已拦截 · 等待你的确认」→「已拦下这一步 · 等你确认」；「已通过安全策略校验」→「已通过安全检查」；「执行器尚未输入或点击」→「还没动手输入或点击」；安全确认按钮：「确认执行这一步 / 允许本次执行 / 取消这一步 / 停止当前任务 / 我已手动完成，继续核对」→「确认，继续这一步 / 只允许这一次 / 不做这一步 / 停止这个任务 / 我手动做好了，继续核对」；确认弹窗：「高危操作确认…即将执行…」→「需要你确认…准备执行…要让它继续吗？」；快捷权限面板：「一键解锁」→「一键开启」、「权限已就绪」→「权限已开好」，并为 6 项权限各加一句人话说明（如无障碍操作服务 →「让 Vela 能看懂屏幕并帮你点按钮」、后台运行（忽略电池优化）→「防止手机锁屏后把 Vela 关掉」） |
| 手机操控 / 设置 / 模型 / 外观 / 日志（`PhoneControlScreen.kt`、`VelaSettingsScreen.kt`、`VelaAllFeaturesScreen.kt`、`VelaNavigationDrawer.kt`、`VelaDemoStudio.kt`、`MainActivity.kt`、`SecondaryControlPanel.kt`、`SecondaryDisplayContracts.kt`） | 「副屏后台通道 · 支持 Vela 内置无线调试副屏与 USB scrcpy」→「后台副屏 · 配对一次，就能脱离电脑在后台多一块自己的小屏」；「USB scrcpy 副屏 / 无线调试虚拟副屏」→「电脑连接副屏 / 内置无线副屏」；「副屏通道就绪」→「后台副屏已就绪」；「文件存储权限 · 支持后台直接读取 50MB 课件 PDF / Office 与文档工作区」→「所有文件访问权限 · 允许后可以直接帮你读课件、PDF 和 Word 文档（最大 50MB）」；「通知监听权限」→「通知使用权（读取通知）」；「开发者诊断与练习」→「高级功能与练习」；「副屏试运行（USB 原型）」→「副屏试运行（需要电脑）」；「模型与 API 配置」→「模型与接口配置」；「API 基础地址 / API key」→「接口地址 / 访问密钥（API Key）」；「操控与无线副屏」→「手机操控与副屏」；「运行日志与诊断 / 诊断日志已导出」→「运行记录与诊断 / 运行记录已导出」；外观说明与模型说明改为日常口吻；演示台脱敏演练提示改为「等你回复 / 确认浮窗」说法 |
| 主动信号与安全判定说明（`ProactiveStore.kt`、`ProactiveSignalHub.kt`、`ProactiveRuntime.kt`、`ProactiveBriefing.kt`、`ProactiveReconRunner.kt`、`ReconPolicyEngine.kt`、`SmsInboxReader.kt`、`PatrolPlanner.kt`、`ShizukuSecondaryBridge.kt`、`SecondaryDisplayEngine.kt` 等） | 「定时巡检 / 静默巡检」→「定时帮看 / 后台帮看」；「L1 静默 / L2 建议 / L3 授权自动」→「L1 悄悄收好 / L2 等你确认 / L3 授权后自动」；「活动/课表截屏自动抽 DDL」→「…自动找截止时间」；「我在后台预查」类跳过原因改为口语（如「这个应用刚查过，半小时内先不重复打开」「这个应用一点开就会消掉未读红点，默认不自动进去，需要你先允许」）；「短信只读直查 · 未改动原短信」→「已帮你看过短信 · 没动原消息」；「API key 中含有无效字符」→「访问密钥里有无法识别的字符，请检查后再填」；「其余已静默收好」→「其余都悄悄收好了」 |

### 红线自查

- 未改动：`ProactiveStore` / `SignalSource` 等枚举的 `wireName`，`ProactiveProposal` 等数据类字段名，JSON key，Prefs 文件名与 key，Intent extra，`journal.record` 事件码，`ActionSafetyGate` 选项常量符号名（测试仍按常量引用），`VelaQuickPermissions` 权限意图正则，`AgentController` 模型 System Prompt / 历史指令 / 工具定义与 `recordOutcome` 模型侧反馈。
- 同步调整了 7 个单测文件里与新文案直接绑定的断言：`SecondaryDisplayEngineTest`（后台副屏状态）、`ReadOnlyReconSafetyTest`（「拦下」措辞）、`ReconPolicyEngineTest`（完整通知跳过原因）、`SignalToProposalEngineTest`（「已归档」措辞）、`PatrolPlannerTest`（离线延迟说明）、`ProactiveStorePhaseTwoTest`（允许列表动作名）、`ProactiveUiTextTest`（通知被静音的提示）；其余 665 项单测逻辑未动。

### 验证

| 检查项 | 环境或操作 | 实测结果 |
| --- | --- | --- |
| 构建 + 单测 + lint | `D://WorkBuddy_workspace//Vela//repo//build.ps1 -Tasks @('assembleDebug','testDebugUnitTest','lintDebug')`（JDK 21.0.13 / Gradle 8.11.1 / Android SDK 35，基于 `origin/integration/v04-abc-sync@2ef77da`） | 通过；`BUILD SUCCESSFUL`，**81 个测试类 / 665 项 JVM 单元测试全部通过**（0 失败 / 0 错误 / 0 跳过，与基线 665 项一致），`lintDebug` **0 error** / 60 warning（与基线持平）；APK 383,083,424 字节，SHA-256 `0F5D477A3EAC5FDDD8753995A083CD828550B8FFFB6B7D30BF6E8A7B7693A85F` |

### 未验范围

- 真机双主题回归、系统字体缩放与 TalkBack 实际播报仍未连机验证；文案改动虽未触碰布局，但更长的自然语句（如权限说明、安全确认弹窗）在真机窄屏上的换行效果需连机复核。
- `ProactiveChatRunner`、`ExecutionContext`、`ChatClient` 等模型提示词与工具说明属红线范围，本轮未改；其中技术向措辞如未来需要调整，应与模型侧联调后单独评估。
