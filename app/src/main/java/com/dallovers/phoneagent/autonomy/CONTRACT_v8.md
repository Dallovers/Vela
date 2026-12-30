# Vela autonomy v8 契约（给 A / B / D 联调）

> 全部为纯 JVM、零 Android 依赖，位于 `com.dallovers.phoneagent.autonomy`；
> 基线 `origin/integration/v04-abc-sync @ a272d58`，只改 `autonomy/` 与其测试目录。

## 1. 智能广告拦截大脑 & 全应用四档分级

| 类 | 关键签名 |
|---|---|
| `NotificationDecision` | `URGENT_NOTIFY` / `TODAY_DIGEST` / `SILENT_ARCHIVE` / `AD_BLOCK` |
| `AdClassificationContext` | `(nowMillis, recentSignals, feedback, contactNames)` |
| `AdClassificationResult` | `(decision, reason, score)` |
| `NotificationAdClassifier` | `classify(signal: ProactiveSignal, ctx: AdClassificationContext = ...): AdClassificationResult` |
| `FeedbackVerdict` | `BLOCK_AD` / `ALWAYS_ALLOW` |
| `AdFeedbackStore` | `blockAdsFrom(appName, topic="")`, `alwaysAllow(appName, topic="")`, `ruleFor(appName, topic="")`, `rules()`, `remove(key)`, `clear()` |

- **给 B**：每条全应用通知先过 `classify(...)`；`URGENT_NOTIFY` 立即弹，`TODAY_DIGEST` 进今日要事，`SILENT_ARCHIVE` 静默收起，`AD_BLOCK` 建议自动清理；「这是广告，以后自动拦」和「误拦了，永远放行」直接写 `AdFeedbackStore`。
- **防误杀红线（单测逐条锁死）**：验证码/登录验证、银行动账/支付扣款、快递取件码/骑手/派送、作业/考试/课表/面试/日程会议/导师或真实联系人私聊，任何一条绝不返回 `AD_BLOCK`。
- `reason` 全部为自然温和简短大白话，无英文枚举、包名或技术词。

## 2. 委托盯梢（帮我盯着更新）

| 类 | 关键签名 |
|---|---|
| `WatchdogChannel` | `WEB_URL` / `SECONDARY_SAFE_APP` / `NOTIFICATION_TOPIC` |
| `WatchdogStatus` | `RUNNING` / `PAUSED` / `COMPLETED` / `EXPIRED` |
| `WatchdogTask` | `(id, title, targetContent, channel, targetPackage, url, keyword, intervalMinutes, lastDigest, lastCheckedAt, createdAt, expiresAt, status, mayClearOriginUnread)`，默认 7 天到期 |
| `WatchdogStore` | `all()`, `active(nowMillis)`, `save(task)`, `find(id)`, `update(id, transform)`, `remove(id)`, `refreshExpirations(nowMillis)` |
| `WatchdogCreationResult` | `Created(task, confirmation)` / `Rejected(reason)` |
| `WatchdogEngine` | `createFromScreen(packageName, appLabel, screenText, detectedUrl, nowMillis)`, `createFromNaturalText(userText, nowMillis)`, `hasMeaningfulChange(oldDigest, newDigest)`, `recordDigest(taskId, newDigest, nowMillis)`, `pause(id)`, `resume(id, nowMillis)`, `complete(id)`, `confirmationFor(task)` |

- **给 B 的悬浮萌宠**：`createFromScreen(...)` 返回 `Created` 时直接把 `confirmation` 显示给用户。
- **给主动页 / 对话页**：`createFromNaturalText(...)`，支持「帮我盯着学习通线代作业」「帮我盯着 https://... 的更新，每 2 小时，盯 3 天」。
- **红点安全路由硬规则**：
  1. 有公开网址 → `WEB_URL`（后台直连抓网页，零红点）；
  2. `AppReadReceiptTier.SAFE_LIST` → `SECONDARY_SAFE_APP`（定时副屏只读看一眼）；
  3. 微信 / QQ / TIM / 钉钉 / 飞书 / 邮箱等红点敏感应用 → 强制降级 `NOTIFICATION_TOPIC`，只盯后续匹配关键词的新通知或只读邮件，**绝不打开聊天消红点**；
  4. 金融 / 支付 / 银行 / 系统设置 → `Rejected(reason)`，原因大白话。
- 巡检结果先用 `hasMeaningfulChange(task.lastDigest, newDigest)` 过滤时间戳与广告噪声，变化时才提醒，并调用 `recordDigest(...)` 更新指纹。

## 3. 全应用取件码 & 快递聚合器

| 类 | 关键签名 |
|---|---|
| `ExpressStatus` | `PENDING_PICKUP` / `DELIVERING` / `SIGNED` |
| `ExpressPickup` | `(id, pickupCode, station, company, trackingNumber, status, rawHint, detectedAt, pickedUpAt)` |
| `ExpressParseResult` | `(pickup: ExpressPickup?, reason: String)` |
| `ExpressPickupExtractor` | `parse(text: String, nowMillis: Long): ExpressParseResult` |
| `ExpressPickupStore` | `all()`, `pending()`, `findByPickupCode(code)`, `findByTrackingNumber(number)`, `upsert(pickup)`, `updateStatusByCode(code, status, now)`, `updateStatusByTrackingNumber(number, status, now)`, `markPickedUp(codeOrNumber, now)`, `remove(id)` |

- **给 B / D**：通知入站时调用 `parse(...)`，非 null 则 `upsert(...)`；待取清单读 `pending()`，用户点「已取件」调 `markPickedUp(...)`，条目自动从待取清单移除并保留历史。
- 支持 `12-3-4567`、`A108`、`8-3-209` 等国内取件码，识别菜鸟驿站/丰巢/快递柜/顺丰/京东/美团/拼多多等，状态覆盖待取 / 派送中 / 已签收。

## 4. 桌宠外部皮肤配置解析器

| 类 | 关键签名 |
|---|---|
| `MascotState` | `IDLE` / `THINKING` / `WORKING` / `HAPPY` / `SLEEPING` |
| `SkinKind` | `SINGLE_IMAGE` / `SPRITESHEET` |
| `StateAction` | `(row, frameCount, fps, loop)`，`frameAt(tick): FrameRect` |
| `MascotSkinManifest` | `(id, displayName, kind, assetPath, columns, rows, cellWidth, cellHeight, states, fallbackState, version)`，`actionFor(state)`, `frameFor(state, tick)`, `cellRectFor(state, tick): IntArray` |
| `SkinParseResult` | `Success(manifest)` / `Invalid(reason)` |
| `MascotSkinManifestParser` | `parse(manifestJson: String, assetBaseDir: String = ""): SkinParseResult`, `parseAssetPath(assetPath: String): SkinParseResult` |

- **标准默认格式**：以 `Tomorins/nailong-codex-pet` 的 `pet.json` + `spritesheet.webp` 为准 —— `8 × 11` 网格、每格 `192 × 208`、`spriteVersionNumber = 2`；缺省状态映射：`idle → 0`、`thinking → 6`、`working → 7`、`happy → 3`、`sleeping → 0`（无专用睡眠行，优雅回退待机）。
- **给 B 的渲染器**：`parse(json, "assets/mascot/nailong")` 后直接消费 `cellRectFor(state, tick)`（返回 `intArrayOf(left, top, width, height)`），行/列/帧全部已 clamp，绝不越界；未知状态自动回退 `idle`。
- 兼容单张 GIF/WebP（`parseAssetPath("pet.gif")` 或直接传入路径字符串），也兼容自定义 `grid` 与 `states`/`actions` 覆盖以及 `animation-triggers.json` 的 `waiting`/`running`/`waving`/`failed` 状态名。
- 畸形 JSON 与越界帧不会抛异常，返回 `Invalid` 或安全默认值。

## 5. 数据与联调边界

- 四个本地存储均使用「临时文件 + 原子重命名」写盘，坏 JSON 安全失败为空，不写入通知正文、授权码或 API Key：`AdFeedbackStore`、`WatchdogStore`、`ExpressPickupStore`（以及 v7 的 `MailAccountStore`）。
- 所有用户可见文案为自然中文，不含英文枚举、包名、JSON / 正则等技术词。
- 未做真机端到端验证；本地验收以 `testDebugUnitTest` / `lintDebug` / `assembleDebug` 三项全绿为准。
