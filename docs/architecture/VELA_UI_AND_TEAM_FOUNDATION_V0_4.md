# Vela 0.4 底层 UI 骨架与 4 人并行开发契约

本文件记录 `feat/vela-ui-v04-foundation` 分支落地的视觉设计系统、页面导航骨架以及 4 人并行开发的模块边界与接口契约。

## 1. 视觉风格（Tactile Ceramic & Midnight Signal）

统一锚定 Vela 图标基因（温润陶瓷浅色 / 深海静夜深色 + 薄荷绿行动脉冲），集中定义在：
- [VelaTheme.kt](../../app/src/main/java/com/dallovers/phoneagent/ui/theme/VelaTheme.kt)
- [VelaComponents.kt](../../app/src/main/java/com/dallovers/phoneagent/ui/components/VelaComponents.kt)

## 2. 全局导航与核心页面（已真机验证）

- **底部 4 栏主导航（`VelaRoute`）**：**对话 · 主动 · 文件 · 设置**（弹键盘或进子页自动隐藏）。
- **对话页**（`SessionWorkspace.kt`）+ **DSH 风格侧栏**（`ui/drawer/VelaNavigationDrawer.kt`）：时间分组会话列表、顶部紧凑品牌与新对话胶囊、底部本机状态胶囊 + 九宫格（`VelaAllFeaturesScreen`）+ 齿轮（`VelaSettingsScreen`）。
- **主动中心**（`ui/proactive/ProactiveHubScreen.kt`）：今日主动简报、L2 待确认建议流、规则管理、自主行动账本。
- **文件与记忆**（`ui/files/FilesAndMemoryScreen.kt` + `WorkspaceFilesPage.kt`）：分段切换「我的文件」（只显示用户上传/新建的资料，支持 50 MB PDF/Office/图片/文本）与「主人记忆库」。
- **设置总览**（`ui/settings/VelaSettingsScreen.kt`）→ 下钻进入 **手机操控与安全**（`ui/control/PhoneControlScreen.kt`）、**模型设置**、**外观主题**、**运行日志**。

## 3. 4 人并行模块与接口边界

| 成员 | 负责目录 | 核心接口 / 持久层 | 尽量不要同时改动 |
|---|---|---|---|
| **成员 A（副屏与执行引擎）** | `secondary/` + `PhoneAccessibilityService.kt` | `ExecutionChannel`、`SecondaryDisplayStatus`、`SecondaryDisplayExecutor` | `ui/proactive/`、`ui/files/`、`memory/` |
| **成员 B（主动感知与触发）** | `proactive/`（新增监听服务与调度器） | `ProactiveSignal`、`ProactiveStore` | `PhoneAccessibilityService.kt`、`ui/theme/` |
| **成员 C（主人记忆与自主大脑）** | `memory/` + `autonomy/`（新建） | `OwnerMemoryProfile`、`OwnerMemoryStore`、`ApprovalPolicyMode` | `PhoneAccessibilityService.kt`、`ui/drawer/` |
| **成员 D（前端交互、跨机型验收与整合）** | `ui/` + `reports/acceptance/` | `VelaTheme`、`VelaComponents`、`VelaRoute` | `secondary/` 与 `proactive/` 底层服务 |
