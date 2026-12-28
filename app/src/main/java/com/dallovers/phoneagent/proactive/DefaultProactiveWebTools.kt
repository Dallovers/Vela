package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ProactiveWebToolExecutor
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask
import org.json.JSONObject
import java.io.File

/**
 * Shared pure-HTTP webpage fetch & scheduled website-watch tool executor used by both
 * Main Chat (`AgentController.runChat`) and WeChat OpenClaw (`ProactiveRuntime`).
 */
internal class DefaultProactiveWebTools(
    private val filesDir: File,
    private val fetcher: suspend (String) -> WebFetchResult = { WebSnippetFetcher.fetch(it) },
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
}
