# CONTRACT_v15 · 成员 C 纯 JVM 工具链与真机修复交接契约

基线：`origin/integration/v04-abc-sync @ f83a73975db6edac71b9439ca8b2152ae7c2b328`
边界：仅 `app/src/main/java/com/dallovers/phoneagent/autonomy/` 与 `app/src/test/java/com/dallovers/phoneagent/autonomy/`；纯 JDK + `org.json`，零 Android 依赖、零新增第三方 Maven 依赖；未改 `MainActivity` / `ui/` / `proactive/` / `secondary/` / `AgentController.kt` / `PhoneAccessibilityService.kt` / `SensitiveAppShield.kt` 既有护盾逻辑。

---

## 1. `WorkspaceSearchEngine.kt` · 工作区文件检索与全文搜索

对标 DSH Go 的 `find_files` / `search_text`，纯 JVM。

```kotlin
data class FileSearchHit(val relativePath: String, val sizeBytes: Long, val lastModifiedMillis: Long)
data class FileSearchResult(
    val hits: List<FileSearchHit> = emptyList(),
    val truncated: Boolean = false,
    val errorMessage: String = "",
)
data class SearchMatch(val relativePath: String, val lineNumber: Int, val snippet: String)
data class TextSearchResult(
    val matches: List<SearchMatch> = emptyList(),
    val filesSearched: Int = 0,
    val truncated: Boolean = false,
    val errorMessage: String = "",
)

class WorkspaceSearchEngine(
    private val maxScanEntries: Int = 5_000,
    private val maxFileBytes: Long = 2L * 1024L * 1024L,
) {
    fun findFiles(rootDir: File, pattern: String, maxResults: Int = 50): FileSearchResult
    fun searchText(
        rootDir: File,
        query: String,
        fileGlob: String = "*",
        caseSensitive: Boolean = false,
        maxMatches: Int = 40,
    ): TextSearchResult
    fun toolSchemas(): JSONArray // DeepSeek Function Calling: find_files + search_text
    companion object {
        fun isInsideCanonicalRoot(rootCanonical: String, candidateCanonical: String): Boolean
    }
}
```

**安全与行为约束**
- `pattern` / `fileGlob` 支持 `*`、`**`、`?` 与子串模糊，大小写不敏感；路径分隔符统一 `/`。
- 跳过隐藏目录/隐藏文件；跳过符号链接与 Windows reparse point（junction）；每次进入都做 `canonicalPath` 严格包含校验，拦截 `..` 穿越与 `root2` 兄弟前缀欺骗。
- `searchText` 单文件上限 2 MB、最多扫描 5000 项；纯文本逐行返回 `lineNumber` 与上下文 `snippet`，`.docx`/`.xlsx`/`.pptx` 复用 `AttachmentContentExtractor` 抽取正文；空 query 与非法 root 返回人话 `errorMessage`，不抛异常。

**B / A 薄胶水接线示例（主对话工具箱）**

```kotlin
private val workspaceSearch = WorkspaceSearchEngine()

fun toolSchemasForDeepSeek(): JSONArray {
    val all = JSONArray()
    for (schema in workspaceSearch.toolSchemas()) all.put(schema)
    for (schema in publicWebReader.fetchUrlToolSchema().let { JSONArray().put(it) }) all.put(schema)
    return all
}

fun dispatchTool(name: String, args: JSONObject, ownerDir: File): String = when (name) {
    "find_files" -> {
        val r = workspaceSearch.findFiles(ownerDir, args.optString("pattern", "*"), args.optInt("max_results", 50))
        if (r.errorMessage.isNotEmpty()) r.errorMessage
        else r.hits.joinToString("\n") { "${it.relativePath} (${it.sizeBytes}B)" } +
            if (r.truncated) "\n（结果较多，只列前一部分）" else ""
    }
    "search_text" -> {
        val r = workspaceSearch.searchText(
            rootDir = ownerDir,
            query = args.optString("query", ""),
            fileGlob = args.optString("file_glob", "*"),
            caseSensitive = args.optBoolean("case_sensitive", false),
            maxMatches = args.optInt("max_matches", 40),
        )
        if (r.errorMessage.isNotEmpty()) r.errorMessage
        else r.matches.joinToString("\n") { "${it.relativePath}:${it.lineNumber} ${it.snippet}" }
    }
    else -> "这个工具暂时不支持"
}
```

> `ownerDir` 必须由 App 层限定在用户授权的工作目录内；本引擎只防路径逃逸，不负责 Android 存储权限申请。

---

## 2. `PublicWebReader.kt` · 只读公开网页正文抓取

```kotlin
data class WebHttpResponse(
    val statusCode: Int = 0,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: ByteArray = ByteArray(0),
)
interface WebHttpTransport {
    fun open(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): WebHttpResponse
}
class JdkWebHttpTransport : WebHttpTransport // 纯 JDK HttpURLConnection

data class WebReadResult(
    val success: Boolean = false,
    val url: String = "",
    val title: String = "",
    val markdown: String = "",
    val encoding: String = "",
    val statusCode: Int = 0,
    val errorMessage: String = "",
)

class PublicWebReader(
    private val transport: WebHttpTransport = JdkWebHttpTransport(),
    private val maxRedirects: Int = 3,
    private val maxBytes: Int = 1_500_000,
    private val maxOutputChars: Int = 6_000,
) {
    fun fetch(url: String): WebReadResult
    fun fetchUrlToolSchema(): JSONObject
    companion object {
        fun isPublicHttpUrl(raw: String): Boolean
    }
}
```

**SSRF 护栏**
- 仅允许 `http` / `https` 公网域名；拒绝 `userInfo`、非标准端口、裸 IP、IPv6 literal、`localhost`、`127.*`、`10.*`、`172.16..31.*`、`192.168.*`、`169.254.*`、`0.0.0.0`、`.local`、`.internal`、`file://`、`content://`。
- 最多 3 次重定向且**每次都复检** `isPublicHttpUrl`，防公网跳私网劫持。
- 响应体上限 1.5 MB；BOM / `Content-Type` / `<meta charset>` 探测 + UTF-8 / GB18030 / GBK 严格解码与乱码率筛选；剥离 `<script>` / `<style>` / `<nav>` / `<footer>` / `<noscript>`，输出 ≤6000 字 Markdown；失败统一给人话原因。

**接线示例**

```kotlin
private val publicWebReader = PublicWebReader()

fun handleFetchUrl(args: JSONObject): String {
    val r = publicWebReader.fetch(args.optString("url", ""))
    return if (!r.success) r.errorMessage
    else "# ${r.title}\n\n${r.markdown}"
}
```

---

## 3. 微信附件解密兼容与编码容错加固（既有签名 100% 兼容）

### `WeChatClawBotClient.kt`
- `fetchAttachment` 在 `encryptType == 0 && aesKey.isBlank()` 且命中文件魔数（PDF / ZIP / PNG / JPEG / GIF）时原样返回密文字节，避免误解密把正常文件搞成乱码；无可识别魔数仍安全拒绝。
- 新增 companion 纯 JVM 工具：`resolvePlainBytes(cipherBytes, keyText, fileName)`、`keyCandidates(keyText)`、`detectFileMagic(bytes)`、`fileMagicForName(fileName)`、`decryptWithRawKey(cipherBytes, key)`。
- `keyCandidates` 兼容 32-hex、raw 16B base64、base64(32-hex ASCII)、嵌套 base64 与多候选（空白/逗号/分号分隔）；按文件名预期魔数或任意已识别魔数择优。

### `AttachmentContentExtractor.kt`
- `ExtractionStatus` 新增 `UNREADABLE`：高乱码率（`MAX_GARBLE_RATE = 0.12`）不再把二进制乱码当 `OK`，而是返回「这份文件内容读出来是乱码，暂时看不懂」。
- `decodeText` 改为严格 UTF-8 + 乱码守卫后回退 GB18030 / GBK。
- `extractPdf` 新增 `/FlateDecode` 压缩流基础解压（`PDF_FLATE_STREAM_REGEX` + `inflateBounded`，上限 16 流 / 1 MB 每流），并过滤 ISO-8859-1 污染的 `plainBody` 后再合并。

> 应用层无需改动即可享受加固；若消费 `status`，请显式处理 `UNREADABLE` 分支。

---

## 4. `DailyOwnerDigestEngine.kt` · 早安/晚安摘要防腰斩 + 微信完整版

**既有 API 保持兼容**
- `generateMorningPlan(context)` 与 `generateEveningWrapUp(context)` 仍按 120 字上限（118 字正文），`V07DesignHygieneGuardTest` 与 `DailyOwnerDigestEngineTest` 全绿。
- 截断改为按 `\n` / `。` / `；` / `！` / `，` / 空格边界收尾，兜底回退避开数字与日期字符（`- / : ： 月 日 号 年 点 半`），绝不腰斩「12月28日 10:00」；`closeOpenBrackets` 清理或补齐未闭合 `( （ 「 【 《`；`ensureBalancedBold` 保证 `**` 成对。

**新增 API**
```kotlin
fun generateWeChatDigest(context: DailyDigestContext, maxChars: Int = 260): String?
```
- 给微信推送的完整版，默认 260 字，空日程返回「今天日程比较轻松，暂时没有快截止的事项。」
- 清洗「微信里转发来的消息：」「微信转发消息」「来自微信的消息」「群消息」等冗长来源前缀与前置 emoji/符号，直接保留事项主体（如「期末考试：12月28日 10:00 思政」）。

**D / B 接线示例**

```kotlin
val text = digestEngine.generateWeChatDigest(context) // 默认 260 字
if (!text.isNullOrBlank()) pushToWeChat(text)
```

---

## 5. `OnboardingProgressStore.kt` · 4 大 Tab 逐页导览（向后兼容）

```kotlin
data class OnboardingProgress(
    val completedVersion: Int = 0,
    val lastStepIndex: Int = 0,
    val spotlightDone: Boolean = false,
    val skippedSecondaryGuide: Boolean = false,
    val dismissedAtMillis: Long = 0L,
    val chatTourDone: Boolean = false,
    val proactiveTourDone: Boolean = false,
    val filesTourDone: Boolean = false,
    val settingsTourDone: Boolean = false,
) {
    val allTabToursDone: Boolean
        get() = chatTourDone && proactiveTourDone && filesTourDone && settingsTourDone
}

fun markTabTourDone(tabKey: String, nowMillis: Long = System.currentTimeMillis()): OnboardingProgress
fun resetAllTours(nowMillis: Long = System.currentTimeMillis()): OnboardingProgress
```

- `tabKey` 支持 `chat / 对话 / 对话页`、`proactive / 主动 / 主动页`、`files / file / 文件 / 记忆 / 文件与记忆`、`settings / setting / 设置 / 设置页`；未知键安全忽略。
- `markStep(3)` 与 `markSpotlightDone()` 同步置 `chatTourDone = true`。
- 旧 JSON 若 `spotlightDone == true` 且四个新字段均不存在，默认迁移 `chatTourDone = true`；显式写入 `chatTourDone = false` 不会被覆盖。
- `ALLOWED_KEYS` 已同步扩充四个布尔键；`resetAllTours()` 清空全部导览状态并保留 `dismissedAtMillis`，供设置页「重置全部页面引导」一键重看。

**D 接线示例**

```kotlin
val store = OnboardingProgressStore(File(filesDir, "onboarding_progress.json"))
// 每个 Tab 导览完成时：
store.markTabTourDone("files")
// 设置页「重置全部页面引导」：
store.resetAllTours()
```

---

## 6. 单测与静态门禁

- 新增 55 条纯 JVM 单测：`WorkspaceSearchEngineTest`（15）、`PublicWebReaderTest`（14）、`WeChatAttachmentHardeningTest`（12）、`V15DigestAndTabTourFixTest`（14）。
- `V07DesignHygieneGuardTest` 与 `V08ReleaseReadinessGuardTest` 保持全绿，七层微信护盾与极简自然中文文案红线未松动。
- 验收命令：`./gradlew assembleDebug testDebugUnitTest lintDebug --console=plain --no-daemon`。
