# Vela autonomy v10 契约（给 A / B / D 联调）

> 全部纯 JVM、零 Android 依赖、零新增第三方 Maven 依赖，位于 `com.dallovers.phoneagent.autonomy`。
> 基线 `origin/integration/v04-abc-sync @ f998aba`（含 `b23c685`），只改 `autonomy/` 与其测试目录。
> 离线验收：`./gradlew assembleDebug testDebugUnitTest lintDebug` → BUILD SUCCESSFUL，852 tests 0 失败 / 0 错误 / 0 跳过，autonomy 366，lint 0 error。

## 1. 统一权限决策：4 档应用 × 3 档全局

| 类型 / 类 | 关键签名 |
|---|---|
| `AppAccessLevel` | `UNLIMITED("unlimited","无限制")` / `ASK_BEFORE_ACTION("ask_before_action","需要询问")` / `NOTIFY_ONLY("notify_only","只监听消息")` / `FORBIDDEN("forbidden","禁止")`；`fromWire(String?)` |
| `GlobalAutonomyMode` | `STRICT("strict","严格")` / `DEFAULT("default","默认")` / `FULL_AUTO("full_auto","完全")`；`fromWire(String?)` |
| `AppAccessAction` | `LISTEN_NOTIFICATION` / `READ_SCREEN` / `OPEN_AND_ACT` / `SENSITIVE_WRITE_OR_SEND` |
| `AppAccessVerdict` | `ALLOW` / `ASK_USER` / `DENY` |
| `AppAccessDecision` | `(verdict, reason, effectiveLevel, effectiveMode, shieldLocked)`，`allowed`、`mustAsk` |
| `AppAccessPolicyEngine` | `defaultLevelFor(packageName)`, `clampLevelFor(packageName, requested): Pair<AppAccessLevel, Boolean>`, `isWeChatIdentifier(id)`, `isProtectedIdentifier(id)`, `evaluate(packageName, actionKind, globalMode = DEFAULT, appLevel = null): AppAccessDecision` |
| `AppAccessSetResult` | `Accepted(level, message, clamped)` / `Rejected(reason)` |
| `AppAccessPolicySnapshot` | `(globalMode, levels, labels, migratedFromLegacy, globalModeExplicit)` |
| `AppAccessPolicyStore` | `snapshot()`, `levelFor(id)`, `labelFor(id)`, `setGlobalMode(mode)`, `setLevel(id, level, label=""): AppAccessSetResult`, `removeLevel(id)`, `migrateFromLegacy(notificationWhitelist, appRules, approvalMode): Int`, `clear()` |

**硬托底（`SensitiveAppShield`）**：微信（`com.tencent.mm`）默认 `NOTIFY_ONLY`，任何把微信改成 `UNLIMITED` / `ASK_BEFORE_ACTION` 的写入都会被夹紧为 `NOTIFY_ONLY`（用户可主动收紧为 `FORBIDDEN`）；支付宝 / 云闪付 / 主流银行默认并被夹紧为 `FORBIDDEN`。`LISTEN_NOTIFICATION` 为被动监听，微信允许且只读通知不消红点；读屏 / 打开操作 / 敏感写发一律 `DENY`。`STRICT` 全局模式禁止读屏、操作前必问；`FULL_AUTO` 对 `ASK_BEFORE_ACTION` 放行读屏与打开，但 `SENSITIVE_WRITE_OR_SEND` 仍必问。所有 `reason` 为纯自然中文，不含英文枚举、包名或工程术语。

**旧数据无损迁移**（给 D 在设置页首次升级时调用一次）：
```kotlin
val store = AppAccessPolicyStore(File(filesDir, "app_access_policy.json"))
store.migrateFromLegacy(
    notificationWhitelist = proactiveStore.snapshot().whitelist,
    appRules = ownerMemoryStore.profile.value.appRules,
    approvalMode = ownerMemoryStore.profile.value.approvalMode,
)
```
映射：旧通知白名单 → `NOTIFY_ONLY`；旧应用规则 `ALLOW_SECONDARY → UNLIMITED`、`ASK_BEFORE_ACTION → ASK_BEFORE_ACTION`、`BLOCK_AUTO → FORBIDDEN`（微信→`NOTIFY_ONLY`）；应用规则覆盖白名单默认档，已有显式设置与全局模式不被覆盖，重复调用幂等。

**运行前判定**（给 A / B 执行前调用）：
```kotlin
val decision = AppAccessPolicyEngine.evaluate(
    packageName = action.targetPackage,
    actionKind = AppAccessAction.OPEN_AND_ACT,
    globalMode = store.snapshot().globalMode,
    appLevel = store.levelFor(action.targetPackage),
)
when (decision.verdict) {
    AppAccessVerdict.ALLOW -> proceed()
    AppAccessVerdict.ASK_USER -> askUser(decision.reason)
    AppAccessVerdict.DENY -> block(decision.reason)
}
```

## 2. DeepSeek 官方账号浏览器 OAuth + PKCE S256

对标 `deepseek-ai/deepseek-harness`（`packages/account/deepseek-account/src/protocol.ts`），JDK `HttpURLConnection` + `MessageDigest` + `SecureRandom`。

| 类型 / 方法 | 关键签名 |
|---|---|
| `DeepSeekAuthProtocol` | `PLATFORM_ORIGIN = "https://platform.deepseek.com"`、`PATH_AUTH_INIT` / `PATH_AUTH_EXCHANGE` / `PATH_AUTH_CANCEL` / `PATH_PROFILE` / `PATH_BALANCE`、`AUTHORIZE_PATH = "/dsh/authorize"`、`AUTHORIZED_PATH = "/dsh/authorized"`、`TOKEN_HEADER = "x-dsh-auth-token"`、`INVALID_AUTHORIZATION_CODE = 40003` |
| `DeepSeekHttpTransport` / `JdkDeepSeekHttpTransport` | `fun request(request: DeepSeekHttpRequest): DeepSeekHttpResponse`；默认实现仅 HTTPS、禁用重定向 |
| `DeepSeekAccountAuthClient` | 构造参数 `(transport = JdkDeepSeekHttpTransport(), platformOrigin = PLATFORM_ORIGIN, clientVersion = "0.6.0", locale = "zh_CN", timezoneOffsetSeconds = 0, random = SecureRandom(), clock = { System.currentTimeMillis() })` |
| PKCE | `generatePkce(): DeepSeekPkceChallenge(codeVerifier, codeChallenge, state)`、`constantTimeEquals(expected, actual): Boolean`、`verifyCallbackState(expected, callbackUrl): Boolean` |
| 登录 | `authInit(pkce, redirectUri, loginSource = "web"): DeepSeekAuthResult<DeepSeekAuthInitResult>`、`authExchange(DeepSeekAuthExchangeRequest): DeepSeekAuthResult<DeepSeekAuthExchangeResult>`、`authCancel(authorizeId, codeVerifier): Boolean` |
| 账号信息 | `fetchProfile(token): DeepSeekAuthResult<DeepSeekUserProfile>`、`fetchBalance(token): DeepSeekAuthResult<DeepSeekBalance>` |
| 推理切换 | `authHeadersForInference(token): Map<String, String>` → 仅 `mapOf("x-dsh-auth-token" to token)`；`clientHeaders(): Map<String, String>` → 五个平台客户端头 |
| 结果 | `DeepSeekAuthResult.Success<T>(data)` / `Failure(reason, code, unauthorized)`；`unauthorized = true` 表示 HTTP 401 或业务码 `40003`，应清除本地 token |

- 响应信封统一为 `{"code":0,"data":{"biz_code":0,"biz_data":{...}}}`；`authorize_url` 与 `authorized_url` 严格校验 HTTPS + 平台同源 + 固定路径（`/dsh/authorize`、`/dsh/authorized`），拒绝 userinfo 与 fragment。
- 五个客户端头：`x-client-platform: web`、`x-client-version`、`x-client-bundle-id: ""`、`x-client-locale: zh_CN`、`x-client-timezone-offset`（UTC 偏移秒）。
- `token` 与 `code_verifier` 绝不进日志、异常或任何对外提示；`DeepSeekPkceChallenge.toString()` 与 `DeepSeekAuthExchangeResult.toString()` 均脱敏。

**给 B 的 `ModelClient` 切换示例**：
```kotlin
val auth = DeepSeekAccountAuthClient()
val headers = if (accountToken != null) auth.authHeadersForInference(accountToken)
              else mapOf("Authorization" to "Bearer $apiKey")
```
**给 B / D 的登录流程示例**：
```kotlin
val pkce = auth.generatePkce()
val init = auth.authInit(pkce, "http://127.0.0.1:8765/oauth/callback")
// 用 (init as Success).data.authorizeUrl 打开系统浏览器；回调后：
if (!auth.verifyCallbackState(pkce.state, callbackUrl)) return // 拒绝 CSRF
val exchanged = auth.authExchange(
    DeepSeekAuthExchangeRequest(code, pkce.codeVerifier, redirectUri, deviceId),
)
// 把 token 交给 A 的 Keystore 加密存储；取消时 auth.authCancel(authorizeId, pkce.codeVerifier)
```

## 3. 微信助手 CDN 附件下载与解密

在 v9 `WeChatClawBotClient.kt` 上扩展，保持全部旧签名向后兼容：

| 类型 / 方法 | 关键签名 |
|---|---|
| `ClawBotBinaryTransport` / `ClawBotBinaryResponse` | `fun download(request: ClawBotHttpRequest): ClawBotBinaryResponse(statusCode, bytes)` |
| `JdkClawBotHttpTransport` | 同时实现 `ClawBotHttpTransport` 与 `ClawBotBinaryTransport`，拒绝非 HTTPS |
| `WeChatClawBotClient` | 新增可选构造参数 `binaryTransport: ClawBotBinaryTransport = ...` |
| `fetchAttachment` | `fun fetchAttachment(message: ClawBotInboundMessage, cdnBaseUrl = DEFAULT_CDN_BASE_URL, maxBytes = DEFAULT_MAX_ATTACHMENT_BYTES): ClawBotAttachmentResult` |
| 结果 | `ClawBotAttachment(bytes, fileName, mimeType, kind, sizeBytes)`、`ClawBotAttachmentResult(success, attachment, errorMessage)` |
| 加解密工具 | `decodeAesKey(keyText)`, `decryptAesEcbPkcs5(cipherBytes, keyText)`, `encryptAesEcbPkcs5(plainBytes, keyText)`, `safeFileName(raw)`, `mimeTypeFor(fileName)`, `defaultFileName(kind)` |

- 优先 `media.fullUrl`，否则 `<cdnBaseUrl>/download?encrypted_query_param=...`；AES 密钥优先 `image_item.aeskey`（32 位十六进制），再取 `media.aes_key`（16 原始字节的 Base64 或 32 位十六进制的 Base64）。
- 解密固定 `AES/ECB/PKCS5Padding`（128-bit key，即 PKCS#7）；按官方协议，无密钥的图片按明文字节回退，文件 / 语音 / 视频无密钥直接拒绝；单文件上限 50MB，文件名清洗路径与换行符，按扩展名给出 MIME（`application/pdf`、`image/png`、`image/jpeg`、Office 等）。
- 单测含 NIST SP 800-38A ECB-AES128 标准向量校验（key `2b7e15...f3c`、明文 `6bc1be...172a`、首块密文 `3ad77b...ef97`）。

**给 B / D 的附件示例**：
```kotlin
val result = clawBotClient.fetchAttachment(message)
if (result.success) {
    val attachment = result.attachment!! // bytes + fileName + mimeType
    attachmentIndex.save(attachment.fileName, attachment.bytes, attachment.mimeType)
} else showToast(result.errorMessage)
```

## 4. 边界与诚信声明
- 未修改 `MainActivity`、`ui/`、`secondary/`、`proactive/` 及任何 Android 运行时文件，未新增第三方 Maven 依赖；本地离线构建仅改 `gradle-wrapper.properties` 指向离线分发包，未纳入交付 zip。
- DeepSeek OAuth 浏览器回调路由（`/oauth/callback`）与 Android Keystore token 存储由 B / A 在应用层提供；本模块只负责协议、PKCE、状态校验与请求头。
- 未做真机扫码登录、DeepSeek 账号推理、微信 CDN 真机附件端到端联调；本地全绿仅代表「构建与单测通过」。
