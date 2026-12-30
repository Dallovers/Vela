package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

/** Where a watch is checked. Never opening a chat app is a hard red line. */
enum class WatchdogChannel {
    WEB_URL,
    SECONDARY_SAFE_APP,
    NOTIFICATION_TOPIC,
}

enum class WatchdogStatus {
    RUNNING, PAUSED, COMPLETED, EXPIRED,
}

data class WatchdogTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val targetContent: String,
    val channel: WatchdogChannel,
    val targetPackage: String = "",
    val url: String = "",
    val keyword: String = "",
    val intervalMinutes: Int = 60,
    val lastDigest: String = "",
    val lastCheckedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = createdAt + DEFAULT_TTL_DAYS * DAY_MS,
    val status: WatchdogStatus = WatchdogStatus.RUNNING,
    val mayClearOriginUnread: Boolean = false,
) {
    companion object {
        const val DEFAULT_TTL_DAYS = 7L
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}

sealed class WatchdogCreationResult {
    data class Created(val task: WatchdogTask, val confirmation: String) : WatchdogCreationResult()
    data class Rejected(val reason: String) : WatchdogCreationResult()
}

/** Local JSON persistence for delegations, atomic write with safe failure. */
class WatchdogStore(private val storageFile: File) {
    fun all(): List<WatchdogTask> {
        if (!storageFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return emptyList()
            val arr = root.optJSONArray("tasks") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").take(80)
                    if (title.isBlank()) continue
                    val created = o.optLong("createdAt", System.currentTimeMillis())
                    add(
                        WatchdogTask(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            title = title,
                            targetContent = o.optString("targetContent").take(200),
                            channel = runCatching {
                                WatchdogChannel.valueOf(o.optString("channel"))
                            }.getOrDefault(WatchdogChannel.NOTIFICATION_TOPIC),
                            targetPackage = o.optString("targetPackage").take(120),
                            url = o.optString("url").take(400),
                            keyword = o.optString("keyword").take(80),
                            intervalMinutes = o.optInt("intervalMinutes", 60).coerceIn(5, 24 * 60),
                            lastDigest = o.optString("lastDigest").take(400),
                            lastCheckedAt = o.optLong("lastCheckedAt", 0L),
                            createdAt = created,
                            expiresAt = o.optLong("expiresAt", created + WatchdogTask.DEFAULT_TTL_DAYS * WatchdogTask.DAY_MS),
                            status = runCatching {
                                WatchdogStatus.valueOf(o.optString("status"))
                            }.getOrDefault(WatchdogStatus.RUNNING),
                            mayClearOriginUnread = o.optBoolean("mayClearOriginUnread", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun active(nowMillis: Long = System.currentTimeMillis()): List<WatchdogTask> =
        all().filter { it.status == WatchdogStatus.RUNNING && it.expiresAt > nowMillis }

    fun save(task: WatchdogTask) {
        val next = all().filterNot { it.id == task.id } + task
        persist(next.take(50))
    }

    fun remove(id: String) = persist(all().filterNot { it.id == id })

    fun find(id: String): WatchdogTask? = all().firstOrNull { it.id == id }

    fun update(id: String, transform: (WatchdogTask) -> WatchdogTask): WatchdogTask? {
        val current = find(id) ?: return null
        val next = transform(current)
        save(next)
        return next
    }

    fun refreshExpirations(nowMillis: Long = System.currentTimeMillis()) {
        val next = all().map { task ->
            if (task.status == WatchdogStatus.RUNNING && task.expiresAt <= nowMillis) {
                task.copy(status = WatchdogStatus.EXPIRED)
            } else task
        }
        persist(next)
    }

    private fun persist(tasks: List<WatchdogTask>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("tasks", JSONArray().apply {
                    tasks.forEach { task ->
                        put(JSONObject()
                            .put("id", task.id)
                            .put("title", task.title)
                            .put("targetContent", task.targetContent)
                            .put("channel", task.channel.name)
                            .put("targetPackage", task.targetPackage)
                            .put("url", task.url)
                            .put("keyword", task.keyword)
                            .put("intervalMinutes", task.intervalMinutes)
                            .put("lastDigest", task.lastDigest)
                            .put("lastCheckedAt", task.lastCheckedAt)
                            .put("createdAt", task.createdAt)
                            .put("expiresAt", task.expiresAt)
                            .put("status", task.status.name)
                            .put("mayClearOriginUnread", task.mayClearOriginUnread))
                    }
                })
            }
            val text = root.toString()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/**
 * Delegated watch engine: "help me keep an eye on updates".
 *
 * Red-dot safety route is mandatory: a public URL always wins; SAFE_LIST apps may
 * use secondary read-only checks; read-receipt sensitive apps are forced down to
 * passive notification watching; finance/settings are refused outright.
 */
class WatchdogEngine(private val store: WatchdogStore) {
    fun createFromScreen(
        packageName: String,
        appLabel: String,
        screenText: String,
        detectedUrl: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WatchdogCreationResult {
        val pkg = packageName.trim()
        val app = appLabel.trim()
        val url = detectedUrl.trim()
        val route = route(pkg, app, url)
        if (route is RouteResult.Rejected) return WatchdogCreationResult.Rejected(route.reason)
        route as RouteResult.Allowed

        val title = inferTitleFromScreen(app, screenText, url, route.channel)
        val content = cleanSnippet(screenText)
        val keyword = inferKeyword(content, title)
        val task = WatchdogTask(
            title = title,
            targetContent = content,
            channel = route.channel,
            targetPackage = if (route.channel == WatchdogChannel.WEB_URL) "" else pkg,
            url = if (route.channel == WatchdogChannel.WEB_URL) url else "",
            keyword = keyword,
            createdAt = nowMillis,
            expiresAt = nowMillis + WatchdogTask.DEFAULT_TTL_DAYS * WatchdogTask.DAY_MS,
        )
        store.save(task)
        return WatchdogCreationResult.Created(task, confirmationFor(task))
    }

    fun createFromNaturalText(
        userText: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WatchdogCreationResult {
        val raw = userText.trim()
        if (raw.isBlank()) return WatchdogCreationResult.Rejected("没听清要盯什么，告诉我具体事项或网页就好")
        val url = URL_REGEX.find(raw)?.value.orEmpty()
        val intervalMinutes = parseInterval(raw)
        val ttlDays = parseTtlDays(raw)
        val cleaned = raw
            .replace(URL_REGEX, " ")
            .replace(CREATE_PREFIX, "")
            .replace(INTERVAL_PATTERN, "")
            .replace(TTL_PATTERN, "")
            .replace(Regex("""(的更新|更新|变化|消息|通知)+$"""), "")
            .trim(' ', '，', ',', '。', '：', ':', '「', '」', '“', '”')
        val title = cleaned.take(32).ifBlank { "关注的事项" }
        val appHint = detectAppFromText(raw)
        val route = route(appHint.packageName, appHint.appName, url)
        if (route is RouteResult.Rejected) return WatchdogCreationResult.Rejected(route.reason)
        route as RouteResult.Allowed

        val task = WatchdogTask(
            title = title,
            targetContent = cleaned,
            channel = route.channel,
            targetPackage = if (route.channel == WatchdogChannel.WEB_URL) "" else appHint.packageName,
            url = if (route.channel == WatchdogChannel.WEB_URL) url else "",
            keyword = inferKeyword(cleaned, title),
            intervalMinutes = intervalMinutes,
            createdAt = nowMillis,
            expiresAt = nowMillis + ttlDays * WatchdogTask.DAY_MS,
        )
        store.save(task)
        return WatchdogCreationResult.Created(task, confirmationFor(task))
    }

    /** Ignores timestamps, view counters and ad noise; only real content changes count. */
    fun hasMeaningfulChange(oldDigest: String, newDigest: String): Boolean {
        val a = normalizeDigest(oldDigest)
        val b = normalizeDigest(newDigest)
        if (a.isEmpty() || b.isEmpty()) return false
        return a != b
    }

    /** Updates the fingerprint after a check; returns true when something meaningful changed. */
    fun recordDigest(taskId: String, newDigest: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val task = store.find(taskId) ?: return false
        if (task.status != WatchdogStatus.RUNNING || task.expiresAt <= nowMillis) return false
        val changed = hasMeaningfulChange(task.lastDigest, newDigest)
        store.save(task.copy(lastDigest = newDigest.take(400), lastCheckedAt = nowMillis))
        return changed
    }

    fun pause(id: String): Boolean = store.update(id) {
        if (it.status == WatchdogStatus.RUNNING) it.copy(status = WatchdogStatus.PAUSED) else it
    } != null

    fun resume(id: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val task = store.find(id) ?: return false
        if (task.expiresAt <= nowMillis) return false
        store.save(task.copy(status = WatchdogStatus.RUNNING))
        return true
    }

    fun complete(id: String): Boolean = store.update(id) { it.copy(status = WatchdogStatus.COMPLETED) } != null

    fun confirmationFor(task: WatchdogTask): String {
        val days = ((task.expiresAt - task.createdAt) / WatchdogTask.DAY_MS).coerceIn(1, 30)
        val ttlText = if (days == WatchdogTask.DEFAULT_TTL_DAYS) "默认盯 7 天" else "盯 $days 天"
        return buildString {
            append("好，我帮你盯着「${task.title.take(24)}」的更新，")
            append(ttlText)
            if (task.channel == WatchdogChannel.NOTIFICATION_TOPIC) {
                append("，只盯新消息，不会打开应用消掉红点")
            }
            append("，有变化立刻叫你。")
        }
    }

    private fun route(packageName: String, appLabel: String, url: String): RouteResult {
        val tier = AppReadReceiptTier.of(appLabel, packageName)
        if (tier == AppReadReceiptTier.BLOCKED && url.isEmpty()) {
            return RouteResult.Rejected("这个应用涉及钱或系统设置，我不能替你盯着，免得误操作")
        }
        if (isPublicUrl(url)) {
            return RouteResult.Allowed(WatchdogChannel.WEB_URL)
        }
        if (tier == AppReadReceiptTier.BLOCKED) {
            return RouteResult.Rejected("这个应用涉及钱或系统设置，我不能替你盯着，免得误操作")
        }
        return when (tier) {
            AppReadReceiptTier.SAFE_LIST -> RouteResult.Allowed(WatchdogChannel.SECONDARY_SAFE_APP)
            AppReadReceiptTier.READ_RECEIPT_SENSITIVE ->
                // Hard downgrade: never open a chat mailbox to clear its unread badge.
                RouteResult.Allowed(WatchdogChannel.NOTIFICATION_TOPIC)
            AppReadReceiptTier.BLOCKED -> RouteResult.Rejected("这个应用涉及钱或系统设置，我不能替你盯着，免得误操作")
        }
    }

    private fun isPublicUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private sealed class RouteResult {
        data class Allowed(val channel: WatchdogChannel) : RouteResult()
        data class Rejected(val reason: String) : RouteResult()
    }

    private data class AppHint(val appName: String = "", val packageName: String = "")

    private fun detectAppFromText(text: String): AppHint {
        KNOWN_APPS.forEach { (name, pkg) ->
            if (text.contains(name, ignoreCase = true)) return AppHint(name, pkg)
        }
        return AppHint()
    }

    private fun inferTitleFromScreen(
        app: String,
        screenText: String,
        url: String,
        channel: WatchdogChannel,
    ): String {
        if (url.isNotBlank()) {
            val chineseTitle = screenText.lineSequence()
                .map { it.trim() }
                .firstOrNull { line ->
                    line.length in 3..40 && line.any { c -> c in '\u4e00'..'\u9fff' }
                }
            return chineseTitle?.take(32) ?: "这个网页"
        }
        val firstLine = screenText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length in 3..40 && !it.all { c -> c.isDigit() } }
        return when {
            !firstLine.isNullOrBlank() -> firstLine.take(32)
            app.isNotBlank() -> "${app}更新".take(32)
            channel == WatchdogChannel.NOTIFICATION_TOPIC -> "新消息更新"
            else -> "关注页面更新"
        }
    }

    private fun inferKeyword(content: String, title: String): String =
        when {
            content.contains("线代", ignoreCase = true) -> "线代"
            content.contains("攀登杯", ignoreCase = true) -> "攀登杯"
            title.contains("成绩", ignoreCase = true) -> "成绩"
            title.contains("公示", ignoreCase = true) -> "公示"
            title.contains("作业", ignoreCase = true) -> "作业"
            else -> title.replace(Regex("""(的更新|更新|页面|公示页)"""), "").take(16)
        }

    private fun cleanSnippet(raw: String): String =
        raw.replace(Regex("""\s+"""), " ").trim().take(200)

    private fun parseInterval(text: String): Int {
        val m = INTERVAL_PATTERN.find(text) ?: return 60
        val amount = m.groupValues[1].toIntOrNull() ?: return 60
        return when (m.groupValues[2]) {
            "分钟" -> amount.coerceIn(5, 24 * 60)
            "小时" -> (amount * 60).coerceIn(5, 24 * 60)
            "天" -> (amount * 24 * 60).coerceIn(5, 24 * 60)
            else -> 60
        }
    }

    private fun parseTtlDays(text: String): Int =
        TTL_PATTERN.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 30)
            ?: WatchdogTask.DEFAULT_TTL_DAYS.toInt()

    private fun normalizeDigest(raw: String): String {
        var s = raw.lowercase(Locale.getDefault())
        s = Regex("""(?is)<(script|style)[^>]*>.*?</\1>""").replace(s, " ")
        s = AD_NOISE_WORDS.fold(s) { acc, word -> acc.replace(word, " ") }
        s = TIME_NOISE_PATTERNS.fold(s) { acc, regex -> regex.replace(acc, " ") }
        s = Regex("""[^\u4e00-\u9fffA-Za-z0-9]""").replace(s, "")
        return s.trim()
    }

    private companion object {
        val URL_REGEX = Regex("""https?://[^\s，。；;）)""]+""")
        val CREATE_PREFIX = Regex("""^(?:帮我|请帮我|麻烦帮我)?(?:盯着|帮我看|关注一下|关注|监视|看一下|留意)\s*""")
        val INTERVAL_PATTERN = Regex("""每\s*(\d+)\s*(分钟|小时|天)""")
        val TTL_PATTERN = Regex("""(?:盯|持续|保留)\s*(\d+)\s*天""")
        val AD_NOISE_WORDS = listOf(
            "广告", "推广", "限时", "优惠", "点击查看详情", "查看更多", "查看详情",
            "退订", "秒杀", "红包", "抽奖", "最新", "刚刚更新",
        )
        val TIME_NOISE_PATTERNS = listOf(
            Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}日?"""),
            Regex("""\d{1,2}[:：]\d{2}(?::\d{2})?"""),
            Regex("""\d+\s*(?:分钟|小时|天)前"""),
            Regex("""(?:今天|昨天|明天|上午|下午|晚上|凌晨|刚刚|更新于|发布时间)"""),
            Regex("""(?:浏览量|阅读量|播放量|热度)\s*\d*"""),
        )
        val KNOWN_APPS = listOf(
            "学习通" to "com.chaoxing.mobile",
            "超星" to "com.chaoxing.mobile",
            "教务" to "com.edu.registrar",
            "日历" to "com.android.calendar",
            "快递" to "com.cainiao.wireless",
            "12306" to "com.mobile.MT12306",
            "微信" to "com.tencent.mm",
            "QQ" to "com.tencent.mobileqq",
            "TIM" to "com.tencent.tim",
            "钉钉" to "com.alibaba.android.rimet",
            "飞书" to "com.ss.android.lark",
            "邮箱" to "com.mail.client",
            "邮件" to "com.mail.client",
            "支付宝" to "com.eg.android.AlipayGphone",
            "银行" to "com.bank.client",
            "系统设置" to "com.android.settings",
        )
    }
}
