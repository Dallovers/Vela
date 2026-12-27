# Vela autonomy v9 契约（微信助手 · 官方 iLink Bot 纯 JVM 客户端）

> 全部为纯 JVM、零 Android 依赖，位于 `com.dallovers.phoneagent.autonomy`；
> 基线 `origin/integration/v04-abc-sync @ 8fa8872`，只新增 `autonomy/` 与其测试目录下的文件。
> 协议依据：`https://github.com/Tencent/openclaw-weixin/blob/main/docs/protocol.md`

## 0. 与官方协议的一处关键对齐
提示词写的是 `GET /ilink/bot/get_bot_qrcode`，但 `protocol.md` 第 4.5 节明确规定为 **`POST /ilink/bot/get_bot_qrcode?bot_type=3`**，请求体 `{"local_token_list": []}`，使用 JSON POST 请求头（含 `AuthorizationType`、`X-WECHAT-UIN`，**不含** `Authorization` 与 `base_info`）。本实现严格按官方协议走 POST，避免真机绑定失败。

## 1. 传输与请求头

| 类 | 关键签名 |
|---|---|
| `ClawBotHttpTransport` | `interface ClawBotHttpTransport { fun request(request: ClawBotHttpRequest): ClawBotHttpResponse }` |
| `JdkClawBotHttpTransport` | 默认实现，仅 JDK `HttpURLConnection` / TLS，**拒绝非 `https://` 地址** |
| `ClawBotHttpRequest` | `(method, url, headers, body, connectTimeoutMs, readTimeoutMs)` |
| `ClawBotHttpResponse` | `(statusCode, body)` |
| `ClawBotHeaderFactory` | `appHeaders()`, `jsonPostHeaders(botToken: String? = null)`, `baseInfo()`, `endpointUrl(baseUrl, path)` |
| `ClawBotHeaderFactory.Companion` | `clientVersionCode(version)`, `encodeUin(uin)`, `normalizeBaseUrl(baseUrl)` |
| `ClawBotProtocol` | `DEFAULT_API_BASE_URL = "https://ilinkai.weixin.qq.com"`、`APP_ID = "bot"`、`AUTHORIZATION_TYPE = "ilink_bot_token"`、`DEFAULT_CHANNEL_VERSION = "3.0.1"`、`MAX_TEXT_CHARS = 3500`、`PAUSE_ERROR_CODE = -14` |

- 认证请求头：`Content-Type: application/json`、`AuthorizationType: ilink_bot_token`、`Authorization: Bearer <bot_token>`、`X-WECHAT-UIN`（随机 uint32 十进制的 Base64）、`iLink-App-Id: bot`、`iLink-App-ClientVersion`（`0x00MMNNPP` 十进制，如 `3.0.1` → `196609`）；可选 `SKRouteTag` 与 `_cradle_hostname=g<tag>`。
- 扫码状态轮询仅发送应用头（`iLink-App-Id`、`iLink-App-ClientVersion`、可选 `SKRouteTag`），不发送 `Authorization`。
- `base_info`：`{"channel_version":"3.0.1","bot_agent":"OpenClaw"}`。

## 2. 绑定登录四步

| 类型 / 方法 | 用途 |
|---|---|
| `WeChatClawBotClient.fetchQrCode(botSpamTicket = "", verifyPin = false): ClawBotQrResult` | `POST /ilink/bot/get_bot_qrcode?bot_type=3`，返回 `Ready(ClawBotQrCode(qrcode, qrcodeImgContent, hint))` 或 `Failure(reason)` |
| `WeChatClawBotClient.pollQrStatus(qrcode, verifyCode = "", pollBaseUrl = ""): ClawBotLoginState` | `GET /ilink/bot/get_qrcode_status?qrcode=...`（长轮询，超时/网络错误按 `WAIT` 处理） |
| `ClawBotLoginStatus` | `WAIT` / `SCANNED` / `CONFIRMED(botToken, botId, baseUrl, userId)` / `EXPIRED` / `ERROR`，另含 `VERIFY_CODE_NEEDED` / `REDIRECT` / `ALREADY_BOUND` 兼容官方状态机 |
| `ClawBotPrivacy.redact(text, vararg secrets)` | 诊断字符串脱敏工具 |

- `CONFIRMED` 时 `baseurl` 非 `https://` 自动回退官方默认地址；`ClawBotLoginState.toString()`、`ClawBotQrCode.toString()` 均脱敏，绝不打印 token 或二维码值。
- 给 **B / A**：展示 `qrcodeImgContent` 生成二维码；轮询until `CONFIRMED`，把 `botToken` 交给 `WeChatBotAccountStore.saveBotToken(...)`，把 `botId`、`baseUrl` 写入 `saveConfig(...)`。

## 3. 收消息与发消息

| 类 / 方法 | 关键签名 |
|---|---|
| `WeChatClawBotClient.getUpdates(botToken, baseUrl, cursor): ClawBotUpdatesResult` | `POST /ilink/bot/getupdates`，带 `get_updates_buf` 与 `base_info`；返回 `messages`、`cursor`、`sessionPaused`、`errorMessage` |
| `WeChatClawBotClient.sendMessage(botToken, baseUrl, toUserId, contextToken, text, maxCharsPerSegment): ClawBotSendResult` | `POST /ilink/bot/sendmessage`；自动按 3500 字安全切分（不拆 UTF-16 代理对），每段独立 `client_id`；返回 `success`、`segments`、`clientIds` |
| `WeChatClawBotClient.splitText(text, maxChars)` | 纯函数长文切分 |
| `ClawBotMessageKind` | `TEXT` / `IMAGE` / `VOICE` / `FILE` / `VIDEO` / `UNSUPPORTED` |
| `ClawBotInboundMessage` | `(msgId, fromUserId, toUserId, contextToken, sessionId, groupId, createTimeMs, kind, text, media, rawTypes)`，`dedupKey = "wxbot-<msgId>"` |
| `ClawBotMedia` | `(encryptQueryParam, aesKey, encryptType, fullUrl, aesKeyHex, fileName, fileSizeText, transcript, durationMs, midSize, videoSize)`，`downloadUrl(cdnBaseUrl)` |
| `ClawBotUpdatesResult` | 空 `cursor` 表示服务端未给新游标，调用方保留旧游标；`ret` / `errcode` 为 `-14` 时 `sessionPaused = true`，提示用户重新扫码 |
| `ClawBotSendResult` | `(success, segments, errorMessage, clientIds)`；`ret` 缺省视为成功（对齐官方行为） |

- `item_list` 类型映射：`1` 文本、`2` 图片、`3` 语音（含转写 `text`）、`4` 文件（含 `file_name` / `len`）、`5` 视频；同一消息含多种内容时按 文件 > 图片 > 视频 > 语音 > 文本 取最丰富媒体，同时保留全部文本与图片说明。
- 忽略 `message_type == 2`（机器人自己发出的消息），避免自循环。
- 所有对外提示与错误原因均为温和自然中文；服务端 `errmsg` 不回显，避免泄露凭据。

## 4. 主线一键桥接

```kotlin
fun ClawBotInboundMessage.toProactiveSignal(
    nowMillis: Long = System.currentTimeMillis(),
    sourceLabel: String = "微信助手",
): ProactiveSignal
```
或 `client.toProactiveSignal(message, nowMillis)`：
- `source = SignalSource.NOTIFICATION`、`sourceApp = "微信助手"`、`sourceLabel = "微信助手"`、`dedupKey = "wxbot-<msgId>"`；
- 标题与正文按类型自然表述（如「转发来的文件：线性代数第3章.pdf」），**不含** `contextToken`、`botToken` 或媒体密钥。

示例接线（给 B）：
```kotlin
val updates = client.getUpdates(token, config.baseUrl, config.updatesCursor)
if (updates.sessionPaused) { /* 提示重新扫码 */ }
store.updateLastConversation(msg.fromUserId, msg.contextToken)
proactiveHub.submit(msg.toProactiveSignal())
store.updateCursor(updates.cursor)
```

## 5. 账号与游标存储（Token 强制外部加密）

| 类 | 关键签名 |
|---|---|
| `WeChatBotAccountConfig` | `(enabled, baseUrl, botId, lastUserId, lastContextToken, updatesCursor)` |
| `WeChatBotSecretStore` | `interface WeChatBotSecretStore { fun save(accountKey, botToken); fun load(accountKey): String?; fun clear(accountKey) }` |
| `WeChatBotAccountStore` | `config()`, `saveConfig(config)`, `saveBotToken(botToken): Boolean`, `loadBotToken()`, `clearBotToken()`, `updateCursor(cursor)`, `updateLastConversation(userId, contextToken)`, `clearSession()`, `clear()` |

- 明文 JSON 仅白名单字段 + `schemaVersion = 1`，临时文件 + 原子重命名，坏 JSON / 版本不匹配安全降级。
- **未注入 `WeChatBotSecretStore` 时 `saveBotToken` 直接返回 false**，绝不写明文；`bot_token` 不进日志、不进 `OwnerMemoryBackupCodec` 导出。
- 给 **A**：在 Application 层像邮箱授权码一样注入 Android Keystore AES-GCM 实现。

## 6. 边界与诚信声明
- 本轮只做协议客户端、账号游标存储与 `ProactiveSignal` 桥接；**未实现** CDN 媒体下载/TS-PKCS#7 解密、`getConfig` / `sendTyping` / `notifyStart` / `notifyStop`、`getUploadUrl`。`ClawBotMedia.downloadUrl(...)` 仅给出标准下载地址，媒体原文获取需后续扩展。
- 未做真机扫码绑定与微信后台长轮询端到端联调；本地验收以 `assembleDebug` / `testDebugUnitTest` / `lintDebug` 全绿为准，不得对外宣称真机验收通过。
