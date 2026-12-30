# v0.9 成员 B 真机验收截图（iQOO 15 / vivo V2505A，Android 16，1440×3168，360dp 宽屏）

构建：`feat/v09-b-menu-cleanup-motion`（v0.9-B），APK：`artifacts/apk/current/PhoneAgent-0.3.8-debug.apk`（debug，versionName 0.3.8）。
所有截图均为真机直拍；仅裁掉顶部状态栏（固定裁掉顶部 152px）；未对界面做任何后期修改。右侧边缘可见的 Vela 奶龙悬浮窗是设备上的浮动窗，不属于页面内容。

| 文件 | 验收点 |
|---|---|
| `01-proactive-home-attach.png` | ① 主动页（浅色）：输入条独立「附件」按钮在输入框左侧，`+` 圆钮紧随其后，卡片流保留 |
| `02-proactive-more-popover.png` | ① 精简 `+` 弹层（浅色）：两组共 5 项——分组「权限与执行通道」：全局权限 · 完全 / 执行通道（徽标「副屏不打扰」）；分隔线后分组「主动消息工具」：通知历史 / 广告通知清理 / 整理已处理消息。原「发一条测试通知」及 5 项设置类入口已全部移出 |
| `03-proactive-channel-options.png` | ① 「执行通道」展开（`VelaExpandablePill`）：副屏不打扰 ✓ / 主屏执行 / 关闭操控 三选一，各带一句说明 |
| `04-proactive-attach-picker.png` | ① 主动页点「附件」直接打开「添加图片或文件」（相册 / 拍照 / 文件 / 听写 + 引用我的文件 / 更多操作） |
| `05-notification-history-morph-hold.png` | ② 通知历史弹层：`VelaMorphSubmitButton`「让 Vela 总结今天全部通知」+ `VelaHoldConfirmButton`「按住清空全部通知历史」（长按确认，无二次弹窗） |
| `06-hold-confirm-progress.png` | ② `VelaHoldConfirmButton` 按住进行中（1.3 秒处截图）：文案变「继续按住清空…」、胶囊出现进度填充 |
| `07-hold-confirm-released.png` | ② 提前松手（<1.5 秒）：按钮回弹为「按住清空全部通知历史」，12 条通知原样保留，未触发清空 |
| `08-history-cleared.png` | ② 长按 ≥1.5 秒后实际清空：列表变为空态「还没有记录到通知」，`+` 弹层里的「通知历史」不再带条数徽标 |
| `09-jelly-switch-rules-off.png` | ② 主动提醒规则弹层：`VelaJellySwitch` 替换原 `Switch`（免打扰时段、后台看短信、规则开关均为果冻开关，截图为关态） |
| `10-jelly-switch-on.png` | ② 同页点按「后台看短信」后切换为开（`VelaJellySwitch` on 态，蓝色轨道 + 白色滑块；测试后已恢复为关） |
| `11-chat-organize-pin-switch.png` | ② 对话页「命名与整理」：「置顶」用 `VelaJellySwitch`，切换为开（蓝色轨道）；测试后已恢复为关 |
| `12-chat-memory-saved-morph.png` | ② 对话页「记住的信息」：`VelaMorphSubmitButton` 点按后形变为「✓ 已保存」态（随后已用「按住清空记忆」把测试文本清空，恢复原样） |
| `13-chat-composer-light.png` | ③ 对话页输入条（浅色，360dp 宽）：`+ 附件`、`全局权限 · 完全`、`副屏 · 开` 三枚胶囊与右侧 `···` 全部完整显示，无省略号裁切、不被语音按钮挤压 |
| `14-chat-composer-dark.png` | ③ 同上（深色）：胶囊文字同样完整（`全局权限 · 完全` / `副屏 · 开`），深色 token 下对比清晰 |
| `15-proactive-popover-dark.png` | ① 主动页 `+` 弹层（深色）：分组标题、`VelaExpandablePill` 执行通道、三项主动消息工具在深色玻璃底上完整可读 |
| `16-chat-attach-picker.png` | ① 对话页 `+ 附件` 同样直接打开附件选择器（不再先经过「更多操作」） |

说明：
- 真机在测试前有 12 条历史通知（12 月 26 日）；验收时按「按住清空」实际清空了通知历史（08），并已恢复测试中改动过的开关（10、11）与记忆文本（12）。
- 交付 3 的第二项（网页摘要与干货摘录去重）在本次清理后列表里没有新的网页/通知提案卡片可截，改为单测覆盖：`ProactiveBubbleTextTest`（7 条，覆盖「标题」前缀剥离、仅标题时保留原文、正文与干货摘录完全相同判重、正文补充摘要时不判重、空值处理）。
- 未验项：无。除上述去重项的视觉呈现由单测 + 代码走查覆盖外，其余交付均已在真机点按验证。
