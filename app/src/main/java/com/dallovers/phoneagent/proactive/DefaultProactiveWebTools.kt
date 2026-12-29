package com.dallovers.phoneagent.proactive

import android.content.Context
import com.dallovers.phoneagent.ProactiveWebToolExecutor
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Shared pure-HTTP webpage fetch, scheduled website-watch & background system calendar writer
 * used by both Main Chat (`AgentController.runChat`) and WeChat OpenClaw (`ProactiveRuntime`).
 */
internal class DefaultProactiveWebTools(
    private val filesDir: File,
    private val context: Context? = null,
    private val fetcher: suspend (String) -> WebFetchResult = { WebSnippetFetcher.fetch(it) },
    private val calendarWriter: (CalendarDraft) -> CalendarWriteOutcome = { draft ->
        val ctx = context
        if (ctx == null) {
            CalendarWriteOutcome.Failed("当前环境未连接系统日历", android.content.Intent())
        } else {
            CalendarTool.write(ctx, draft)
        }
    },
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ProactiveWebToolExecutor {

    override suspend fun fetchUrl(url: String): JSONObject {
        val cleanUrl = url.trim()
        if (!WebSnippetPolicy.isSafePublicUrl(cleanUrl)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "只支持读取公开的 http:// 或 https:// 网址（不读取本机或局域网内网地址）")
        }
        return when (val result = fetcher(cleanUrl)) {
            is WebFetchResult.Success -> JSONObject()
                .put("ok", true)
                .put("url", cleanUrl)
                .put("title", result.snippet.title.take(120))
                .put("text", result.snippet.text.take(3500))
            is WebFetchResult.Rejected -> JSONObject()
                .put("ok", false)
                .put("url", cleanUrl)
                .put("error", result.reason.label)
            is WebFetchResult.Failed -> JSONObject()
                .put("ok", false)
                .put("url", cleanUrl)
                .put("error", result.message.ifBlank { "网页暂时抓不到正文，可能需要校内登录、VPN 或前端动态渲染" })
        }
    }

    override suspend fun watchWebsite(
        url: String,
        title: String,
        intervalMinutes: Int,
        keyword: String,
    ): JSONObject {
        val cleanUrl = url.trim()
        if (!WebSnippetPolicy.isSafePublicUrl(cleanUrl)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "只支持监控公开的 http:// 或 https:// 网址（内网/需登录页面请改用后台副屏查看）")
        }
        val safeInterval = intervalMinutes.coerceIn(5, 24 * 60)
        val cleanKeyword = keyword.trim().take(80)
        val now = clock()

        val initialFetch = fetcher(cleanUrl)
        val baselineDigest = when (initialFetch) {
            is WebFetchResult.Success ->
                "${initialFetch.snippet.title}\n${initialFetch.snippet.text.take(300)}".trim().take(400)
            is WebFetchResult.Rejected, is WebFetchResult.Failed -> ""
        }
        val resolvedTitle = title.trim().ifBlank {
            (initialFetch as? WebFetchResult.Success)?.snippet?.title?.trim().orEmpty()
                .ifBlank { runCatching { java.net.URI(cleanUrl).host.orEmpty() }.getOrDefault("网站更新") }
        }.take(80)

        val store = WatchdogStore(File(filesDir, "vela_watchdogs.json"))
        val existing = store.all().firstOrNull {
            it.channel == WatchdogChannel.WEB_URL && it.url.trim().equals(cleanUrl, ignoreCase = true)
        }
        val task = if (existing != null) {
            existing.copy(
                title = resolvedTitle,
                keyword = cleanKeyword.ifBlank { existing.keyword },
                intervalMinutes = safeInterval,
                lastDigest = baselineDigest.ifBlank { existing.lastDigest },
                lastCheckedAt = if (baselineDigest.isNotBlank()) now else existing.lastCheckedAt,
                expiresAt = now + WatchdogTask.DEFAULT_TTL_DAYS * WatchdogTask.DAY_MS,
                status = com.dallovers.phoneagent.autonomy.WatchdogStatus.RUNNING,
            )
        } else {
            WatchdogTask(
                title = resolvedTitle,
                targetContent = "监控网页 $cleanUrl 的公告与内容更新",
                channel = WatchdogChannel.WEB_URL,
                url = cleanUrl,
                keyword = cleanKeyword,
                intervalMinutes = safeInterval,
                lastDigest = baselineDigest,
                lastCheckedAt = if (baselineDigest.isNotBlank()) now else 0L,
                createdAt = now,
            )
        }
        store.save(task)

        return JSONObject()
            .put("ok", true)
            .put("task_id", task.id)
            .put("title", task.title)
            .put("url", task.url)
            .put("interval_minutes", task.intervalMinutes)
            .put("baseline_ok", baselineDigest.isNotBlank())
            .put("baseline_preview", baselineDigest.take(160))
            .put(
                "hint",
                if (baselineDigest.isNotBlank()) {
                    "已记录当前页面基线，后台每 ${task.intervalMinutes} 分钟静默抓取比对一次（默认持续 7 天），有新内容会立刻发通知提醒。"
                } else {
                    "已登记监控任务，但刚才首次抓取未能读到正文（可能该网站需要校园网登录、VPN 或纯 JS 动态加载），若持续抓不到建议改用后台副屏定期查看。"
                },
            )
    }

    override suspend fun addCalendarEvents(events: JSONArray): JSONObject {
        if (events.length() == 0) {
            return JSONObject().put("ok", false).put("error", "没有提供要写入的日程列表")
        }
        val now = clock()
        val zone = ZoneId.systemDefault()
        val added = JSONArray()
        val failed = JSONArray()
        var needPermission = false

        val limit = minOf(events.length(), 12)
        for (i in 0 until limit) {
            val item = events.optJSONObject(i) ?: continue
            val title = item.optString("title").trim().take(80)
            val startRaw = item.optString("start_time").trim()
            val endRaw = item.optString("end_time").trim()
            val location = item.optString("location").trim().take(80)
            val description = item.optString("description").trim().take(300)
            val reminderMinutes = item.optInt("reminder_minutes", 30).coerceIn(0, 24 * 60)

            val startMs = parseFlexibleDateTimeMillis(startRaw, now, zone)
            if (title.isEmpty() || startMs == null) {
                failed.put(JSONObject().put("title", title.ifBlank { "第 ${i + 1} 项" }).put("reason", "标题或开始时间格式无法解析（$startRaw）"))
                continue
            }
            val parsedEnd = if (endRaw.isNotBlank()) parseFlexibleDateTimeMillis(endRaw, now, zone) else null
            val endMs = (parsedEnd ?: (startMs + 60L * 60_000L)).coerceAtLeast(startMs + 15L * 60_000L)
            val draft = CalendarDraft(
                title = title,
                startAtMillis = startMs,
                endAtMillis = endMs,
                description = description,
                location = location,
                reminderMinutes = reminderMinutes,
            )
            when (val outcome = calendarWriter(draft)) {
                is CalendarWriteOutcome.Inserted -> {
                    added.put(JSONObject().put("title", title).put("start_time", startRaw).put("event_id", outcome.eventId))
                }
                is CalendarWriteOutcome.NeedPermission -> {
                    needPermission = true
                    break
                }
                is CalendarWriteOutcome.NoCalendar -> {
                    failed.put(JSONObject().put("title", title).put("reason", "手机上未找到可写入的系统日历账户"))
                }
                is CalendarWriteOutcome.Failed -> {
                    failed.put(JSONObject().put("title", title).put("reason", outcome.message.take(100)))
                }
            }
        }

        if (needPermission) {
            return JSONObject()
                .put("ok", false)
                .put("need_permission", true)
                .put("error", "手机上的 Vela 还没有拿到「日历读写权限」，请到手机系统设置 → 应用管理 → Vela → 权限里允许「日历」，再告诉我就能直接帮你写入。")
        }
        return JSONObject()
            .put("ok", added.length() > 0)
            .put("added_count", added.length())
            .put("added", added)
            .put("failed", failed)
    }

    companion object {
        private val FULL_FORMATTERS = listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-M-d HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd H:mm"),
            DateTimeFormatter.ofPattern("yyyy-M-d H:mm"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
        )
        private val SHORT_MD_HM = Regex("""^(\d{1,2})[/\-月](\d{1,2})日?\s+(\d{1,2}):(\d{2})$""")

        internal fun parseFlexibleDateTimeMillis(
            raw: String,
            nowMillis: Long,
            zone: ZoneId = ZoneId.systemDefault(),
        ): Long? {
            val clean = raw.trim().replace('：', ':')
            if (clean.isEmpty()) return null
            for (fmt in FULL_FORMATTERS) {
                val parsed = runCatching { LocalDateTime.parse(clean, fmt).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
                if (parsed != null) return parsed
            }
            val match = SHORT_MD_HM.matchEntire(clean) ?: return null
            val month = match.groupValues[1].toIntOrNull() ?: return null
            val day = match.groupValues[2].toIntOrNull() ?: return null
            val hour = match.groupValues[3].toIntOrNull() ?: return null
            val minute = match.groupValues[4].toIntOrNull() ?: return null
            val baseDate = Instant.ofEpochMilli(nowMillis).atZone(zone)
            val thisYear = runCatching {
                LocalDateTime.of(baseDate.year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
            }.getOrNull() ?: return null
            // If a month/day without year is more than 30 days in the past (e.g. Jan 4 mentioned in Dec 28), roll to next year.
            return if (thisYear < nowMillis - 30L * 24 * 60 * 60_000L) {
                runCatching {
                    LocalDateTime.of(baseDate.year + 1, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
                }.getOrDefault(thisYear)
            } else {
                thisYear
            }
        }
    }
}
