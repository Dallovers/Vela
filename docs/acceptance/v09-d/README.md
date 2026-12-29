# Vela v0.9 · 成员 D 真机验收截图

- 机型：一加 PHK110（OnePlus，Android 16，1240×2772，560dpi，1.0x 字体）
- 基线：`origin/integration/v04-abc-sync @ 70dc332`
- 功能分支：`feat/v09-d-full-tour-settings-motion`
- 说明：全部截图已统一裁掉顶部 120px 状态栏（时间、电量、信号与动态岛），不含账号、聊天或密钥等隐私内容。

## ① 新手教程 · OpenClaw 微信官方助手详解
- `01-onboarding-openclaw-wechat.png`：7 步教程第 3 步，含「怎么用 / 能帮你做什么 / 为什么 0 风控」与「去扫码绑定微信助手」直达按钮（实测可打开微信官方助手绑定弹层）。

## ② 4 大 Tab 首次进入逐页导览
- 设置页：`02-tab-tour-settings-1-grid.png`（2×2 快捷宫格）、`03-tab-tour-settings-2-reset.png`（重置全部页面导览入口）
- 对话页：`04-tab-tour-chat-1-secondary-pill.png`（第 1 步聚光灯已精准框住「副屏 · 开」胶囊，修复 v0.8 偏低约 8–12dp 的问题）、`05-tab-tour-chat-2-attach-autonomy.png`（附件 + 全局权限）、`06-tab-tour-chat-3-drawer-newchat.png`（左上抽屉 + 右上新建）
- 主动页：`07-tab-tour-proactive-1-pills-agenda.png`、`08-tab-tour-proactive-2-cards.png`、`09-tab-tour-proactive-3-composer.png`
- 文件页：`10-tab-tour-files-1-my-files.png`、`11-tab-tour-files-2-owner-memory.png`

## ③ 设置首屏 2×2 核心能力快捷宫格（亮 / 暗）
- `12-settings-2x2-light.png`、`13-settings-2x2-dark.png`：微信助手（OpenClaw）/ 后台副屏 / 桌面奶龙 / 邮箱与网站监控四张等高卡片，均带实时状态点与 ≤8 字状态短语，点击直达对应页面（实测「微信助手」直达绑定弹层、「后台副屏」直达手机操控页）。

## ④ VelaMotionKit 旗舰微交互（真机）
- `16-model-jelly-switch-on.png`：模型页「深度思考」果冻弹性开关
- `17-model-morph-save-success.png`：「保存配置」形变加载 → 蓝色对勾「已保存」+ 微粒反馈
- `18-model-hold-1.5s-confirm.png`：「按住 1.5 秒重置模型配置」长按进度环 + 进度条（松手即取消）
- `14-control-morph-buttons-light.png`：「配对后台副屏」「一键补齐未开权限」形变提交按钮
- `15-control-jelly-switch-light.png`：「结果与询问通知」果冻开关

## 未覆盖 / 已知限制
- 副屏「配对成功」庆祝条 + `VelaParticleBurst` 代码已接入 `PhoneControlScreen`（由主界面检测 `available` 由 false→true 触发），本次未在真机上完成一次完整的无线调试配对，因此未截取该状态。
- 微信官方助手仅验证到绑定弹层可打开，未进行真实微信扫码绑定（未触碰微信账号）。
- 主动页导览第 2 步「干货通知卡片」区域为按内容区位置估算的聚光灯范围，当前账号无干货通知数据时框内为列表区域。
