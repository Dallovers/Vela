package com.dallovers.phoneagent.v05

import android.content.Context
import android.content.SharedPreferences
import com.dallovers.phoneagent.PhoneAccessibilityService
import com.dallovers.phoneagent.autonomy.AdFeedbackStore
import com.dallovers.phoneagent.autonomy.ExpressPickup
import com.dallovers.phoneagent.autonomy.ExpressPickupExtractor
import com.dallovers.phoneagent.autonomy.ExpressPickupStore
import com.dallovers.phoneagent.autonomy.ExpressStatus
import com.dallovers.phoneagent.autonomy.WatchdogCreationResult
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.autonomy.WatchdogStatus
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask
import com.dallovers.phoneagent.overlay.MascotSkinStore
import com.dallovers.phoneagent.overlay.VelaMascotOverlay
import com.dallovers.phoneagent.proactive.AdBlockShieldSnapshot
import com.dallovers.phoneagent.proactive.AdBlockShieldStore
import com.dallovers.phoneagent.proactive.WebFetchResult
import com.dallovers.phoneagent.proactive.WebSnippetFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Lightweight local state shared by the v0.5 front-end surfaces:
 *  - 「委托盯梢」: wraps the Member C WatchdogStore/WatchdogEngine with a StateFlow list.
 *  - 「桌面悬浮萌宠」: switch, size, edge-hide and local custom-skin selection (SharedPreferences).
 *  - 「广告拦截盾」: auto-clean switch + 24h inbox + weekly counters, compatible with the
 *    v0.5 ad-shield JSON schema; "误拦了，放行并记住" writes into C's AdFeedbackStore.
 *  - 「今日待取快递」: wraps the Member C ExpressPickupStore.
 *
 * MainActivity creates one instance and hands it to the Proactive and Settings screens, so a
 * later backend wiring pass only needs to call the same record/sync methods from the listener.
 */
class VelaV05Controller(
    context: Context,
    sharedWatchdogStore: WatchdogStore? = null,
    sharedWatchdogEngine: WatchdogEngine? = null,
    sharedAdFeedbackStore: AdFeedbackStore? = null,
    sharedExpressStore: ExpressPickupStore? = null,
    sharedExpressExtractor: ExpressPickupExtractor? = null,
    private val sharedAdBlockShieldStore: AdBlockShieldStore? = null,
) {
    private val appContext = context.applicationContext
    private val filesDir: File = appContext.filesDir
    private val prefs: SharedPreferences = appContext.getSharedPreferences("vela_v05_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val watchdogStore = sharedWatchdogStore ?: WatchdogStore(File(filesDir, "vela_watchdogs.json"))
    val watchdogEngine = sharedWatchdogEngine ?: WatchdogEngine(watchdogStore)
    val adFeedbackStore = sharedAdFeedbackStore ?: AdFeedbackStore(File(filesDir, "vela_ad_feedback.json"))
    val expressStore = sharedExpressStore ?: ExpressPickupStore(File(filesDir, "vela_express_pickups.json"))
    private val expressExtractor = sharedExpressExtractor ?: ExpressPickupExtractor()
    private val adShieldFile = File(filesDir, "vela_ad_block_shield.json")

    private val _watchdogTasks = MutableStateFlow<List<WatchdogTask>>(emptyList())
    val watchdogTasks: StateFlow<List<WatchdogTask>> = _watchdogTasks.asStateFlow()

    private val _mascot = MutableStateFlow(MascotSettings())
    val mascot: StateFlow<MascotSettings> = _mascot.asStateFlow()

    private val _adShield = MutableStateFlow(AdShieldSnapshot())
    val adShield: StateFlow<AdShieldSnapshot> = _adShield.asStateFlow()

    private val _pickups = MutableStateFlow<List<ExpressPickup>>(emptyList())
    val pickups: StateFlow<List<ExpressPickup>> = _pickups.asStateFlow()

    private var adReleasedKeys: List<String> = emptyList()
    private var adMutedApps: List<Pair<String, String>> = emptyList()

    init {
        refreshWatchdogs()
        _mascot.value = loadMascot()
        val liveShield = sharedAdBlockShieldStore
        if (liveShield != null) {
            _adShield.value = liveShield.state.value.toV05Snapshot()
            scope.launch {
                liveShield.state.collect { snap ->
                    _adShield.value = snap.toV05Snapshot()
                }
            }
        } else {
            loadAdShield()
        }
        refreshPickups()
    }

    private fun AdBlockShieldSnapshot.toV05Snapshot(): AdShieldSnapshot = AdShieldSnapshot(
        autoCleanEnabled = autoCleanEnabled,
        blocked = blocked.map {
            AdShieldRecord(
                id = it.id,
                packageName = it.packageName,
                appLabel = it.appLabel,
                title = it.title,
                text = it.text,
                blockedAt = it.blockedAt,
            )
        },
        events = events.map { AdShieldEvent(it.packageName, it.appLabel, it.at) },
    )

    // ------------------------------------------------------------------
    // 委托盯梢
    // ------------------------------------------------------------------

    fun refreshWatchdogs(now: Long = System.currentTimeMillis()) {
        runCatching { watchdogStore.refreshExpirations(now) }
        val order = mapOf(
            WatchdogStatus.RUNNING to 0,
            WatchdogStatus.PAUSED to 1,
            WatchdogStatus.EXPIRED to 2,
            WatchdogStatus.COMPLETED to 3,
        )
        _watchdogTasks.value = watchdogStore.all().sortedWith(
            compareBy<WatchdogTask> { order[it.status] ?: 9 }.thenByDescending { it.createdAt },
        )
    }

    fun createWatchFromText(
        text: String,
        days: Int = 7,
        now: Long = System.currentTimeMillis(),
    ): WatchdogCreationResult {
        val request = V05UiLogic.normalizeWatchRequest(text, days)
        if (request.isBlank()) return WatchdogCreationResult.Rejected("先告诉我你想盯着什么事，或者贴一个网页链接")
        val result = watchdogEngine.createFromNaturalText(request, now)
        refreshWatchdogs(now)
        return result
    }

    fun createWatchFromFollowUp(
        title: String,
        sourceLabel: String,
        messageText: String,
        now: Long = System.currentTimeMillis(),
    ): WatchdogCreationResult {
        val prompt = V05UiLogic.buildFollowUpPrompt(title, sourceLabel, messageText)
        val result = watchdogEngine.createFromNaturalText(prompt, now)
        refreshWatchdogs(now)
        return result
    }

    fun setWatchdogDays(id: String, days: Int, now: Long = System.currentTimeMillis()): Boolean {
        val safeDays = days.coerceIn(1, 30)
        val updated = watchdogStore.update(id) { task ->
            task.copy(
                expiresAt = now + safeDays * V05UiLogic.DAY_MS,
                status = if (task.status == WatchdogStatus.EXPIRED || task.status == WatchdogStatus.COMPLETED) {
                    WatchdogStatus.RUNNING
                } else {
                    task.status
                },
            )
        }
        refreshWatchdogs(now)
        return updated != null
    }

    fun pauseWatchdog(id: String): Boolean {
        val ok = watchdogEngine.pause(id)
        refreshWatchdogs()
        return ok
    }

    fun resumeWatchdog(id: String, now: Long = System.currentTimeMillis()): Boolean {
        val ok = watchdogEngine.resume(id, now)
        refreshWatchdogs(now)
        return ok
    }

    fun deleteWatchdog(id: String) {
        watchdogStore.remove(id)
        refreshWatchdogs()
    }

    fun completeWatchdog(id: String) {
        watchdogEngine.complete(id)
        refreshWatchdogs()
    }

    /** 「现在看一次」: real one-shot check for public URL watches; timestamp note for others. */
    suspend fun checkWatchdogNow(id: String): WatchdogCheckResult {
        val now = System.currentTimeMillis()
        val task = watchdogStore.find(id) ?: return WatchdogCheckResult(false, message = "这条盯梢已经不在了")
        when (task.status) {
            WatchdogStatus.PAUSED -> return WatchdogCheckResult(false, message = "这条已暂停，先点「继续」再查看")
            WatchdogStatus.EXPIRED -> return WatchdogCheckResult(false, message = "这条已经到期了，改一下天数再试")
            WatchdogStatus.COMPLETED -> return WatchdogCheckResult(false, message = "这条盯梢已经完成了")
            WatchdogStatus.RUNNING -> Unit
        }
        if (task.expiresAt <= now) {
            refreshWatchdogs(now)
            return WatchdogCheckResult(false, message = "这条已经到期了，改一下天数再试")
        }
        if (task.channel == com.dallovers.phoneagent.autonomy.WatchdogChannel.WEB_URL && task.url.isNotBlank()) {
            val firstTime = task.lastDigest.isBlank()
            val fetched = withContext(Dispatchers.IO) { WebSnippetFetcher.fetch(task.url) }
            return when (fetched) {
                is WebFetchResult.Success -> {
                    val snippet = fetched.snippet
                    val digest = buildString {
                        if (snippet.title.isNotBlank()) append(snippet.title.trim()).append('\n')
                        append(snippet.text.trim())
                    }.trim().take(400)
                    val changed = watchdogEngine.recordDigest(id, digest, now)
                    refreshWatchdogs(now)
                    when {
                        changed -> WatchdogCheckResult(
                            ok = true,
                            changed = true,
                            message = "有新变化啦：${snippet.title.ifBlank { task.title }.take(28)}",
                        )
                        firstTime -> WatchdogCheckResult(true, false, "第一次看好了，已记下当前内容，有变化就叫你")
                        else -> WatchdogCheckResult(true, false, "看过了，暂时没有新变化")
                    }
                }
                is WebFetchResult.Rejected -> WatchdogCheckResult(false, message = "这个网址看不了：${fetched.reason.label}")
                is WebFetchResult.Failed -> WatchdogCheckResult(false, message = "暂时没看成：${fetched.message}")
            }
        }
        watchdogStore.update(id) { it.copy(lastCheckedAt = now) }
        refreshWatchdogs(now)
        return WatchdogCheckResult(true, false, "已记下这次查看；这类盯梢会在新通知来了时马上告诉你")
    }

    // ------------------------------------------------------------------
    // 桌面悬浮萌宠
    // ------------------------------------------------------------------

    private fun loadMascot(): MascotSettings = MascotSettings(
        enabled = prefs.getBoolean(KEY_MASCOT_ENABLED, false),
        size = MascotSize.fromKey(prefs.getString(KEY_MASCOT_SIZE, MascotSize.MEDIUM.key)),
        edgeHide = prefs.getBoolean(KEY_MASCOT_EDGE_HIDE, true),
        customSkinUri = prefs.getString(KEY_MASCOT_SKIN_URI, "").orEmpty(),
        customSkinName = prefs.getString(KEY_MASCOT_SKIN_NAME, "").orEmpty(),
        customSkinKind = prefs.getString(KEY_MASCOT_SKIN_KIND, "").orEmpty(),
    )

    private fun saveMascot(settings: MascotSettings) {
        prefs.edit()
            .putBoolean(KEY_MASCOT_ENABLED, settings.enabled)
            .putString(KEY_MASCOT_SIZE, settings.size.key)
            .putBoolean(KEY_MASCOT_EDGE_HIDE, settings.edgeHide)
            .putString(KEY_MASCOT_SKIN_URI, settings.customSkinUri)
            .putString(KEY_MASCOT_SKIN_NAME, settings.customSkinName)
            .putString(KEY_MASCOT_SKIN_KIND, settings.customSkinKind)
            .apply()
        _mascot.value = settings
    }

    fun setMascotEnabled(enabled: Boolean) {
        saveMascot(_mascot.value.copy(enabled = enabled))
        if (enabled) runCatching { PhoneAccessibilityService.recallMascot() }
    }

    fun setMascotSize(size: MascotSize) = saveMascot(_mascot.value.copy(size = size))

    fun setMascotEdgeHide(edgeHide: Boolean) = saveMascot(_mascot.value.copy(edgeHide = edgeHide))

    fun setMascotCustomSkin(uri: String, name: String, kind: String) =
        saveMascot(_mascot.value.copy(customSkinUri = uri, customSkinName = name, customSkinKind = kind))

    fun resetMascotSkin() {
        saveMascot(_mascot.value.copy(customSkinUri = "", customSkinName = "", customSkinKind = ""))
        runCatching {
            val skinStore = MascotSkinStore(appContext)
            skinStore.select(skinStore.defaultSkin)
            VelaMascotOverlay.reloadCurrentSkin()
        }
    }

    // ------------------------------------------------------------------
    // 广告拦截盾
    // ------------------------------------------------------------------

    private fun loadAdShield() {
        val snapshot = runCatching {
            if (!adShieldFile.isFile) return@runCatching AdShieldSnapshot()
            val root = JSONObject(adShieldFile.readText(Charsets.UTF_8))
            val blocked = mutableListOf<AdShieldRecord>()
            root.optJSONArray("blocked")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val pkg = o.optString("packageName")
                    if (id.isBlank() || pkg.isBlank()) continue
                    val app = o.optString("appLabel").ifBlank { pkg }
                    blocked += AdShieldRecord(
                        id = id,
                        packageName = pkg,
                        appLabel = app,
                        title = o.optString("title"),
                        text = o.optString("text"),
                        blockedAt = o.optLong("blockedAt", 0L),
                    )
                }
            }
            val events = mutableListOf<AdShieldEvent>()
            root.optJSONArray("events")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val pkg = o.optString("packageName")
                    if (pkg.isBlank()) continue
                    events += AdShieldEvent(pkg, o.optString("appLabel").ifBlank { pkg }, o.optLong("at", 0L))
                }
            }
            adReleasedKeys = root.optJSONArray("releasedKeys")?.let { arr ->
                buildList { for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) } }
            }.orEmpty()
            adMutedApps = emptyList()
            AdShieldSnapshot(
                autoCleanEnabled = root.optBoolean("autoCleanEnabled", true),
                blocked = blocked.sortedByDescending { it.blockedAt }.take(100),
                events = events.takeLast(2000),
            )
        }.getOrDefault(AdShieldSnapshot())
        _adShield.value = snapshot
    }

    private fun persistAdShield() {
        runCatching {
            val snapshot = _adShield.value
            val root = JSONObject().apply {
                put("schema", 1)
                put("autoCleanEnabled", snapshot.autoCleanEnabled)
                put("mutedApps", JSONArray().apply {
                    adMutedApps.forEach { (pkg, label) ->
                        put(JSONObject().put("packageName", pkg).put("label", label))
                    }
                })
                put("blocked", JSONArray().apply {
                    snapshot.blocked.forEach { record ->
                        put(
                            JSONObject()
                                .put("id", record.id)
                                .put("packageName", record.packageName)
                                .put("appLabel", record.appLabel)
                                .put("title", record.title)
                                .put("text", record.text)
                                .put("blockedAt", record.blockedAt),
                        )
                    }
                })
                put("releasedKeys", JSONArray().apply { adReleasedKeys.take(200).forEach { put(it) } })
                put("events", JSONArray().apply {
                    snapshot.events.takeLast(2000).forEach { event ->
                        put(JSONObject().put("packageName", event.packageName).put("appLabel", event.appLabel).put("at", event.at))
                    }
                })
            }
            val text = root.toString()
            val tmp = File(adShieldFile.parentFile, "${adShieldFile.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(adShieldFile)) {
                adShieldFile.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun setAdShieldAutoClean(enabled: Boolean) {
        val liveShield = sharedAdBlockShieldStore
        if (liveShield != null) {
            liveShield.setAutoCleanEnabled(enabled)
            _adShield.value = liveShield.state.value.toV05Snapshot()
            return
        }
        _adShield.value = _adShield.value.copy(autoCleanEnabled = enabled)
        persistAdShield()
    }

    /** Called by the notification listener (or the demo inspector) when an ad is silently cleared. */
    fun recordAdBlocked(
        packageName: String,
        appLabel: String,
        title: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): AdShieldRecord? {
        val liveShield = sharedAdBlockShieldStore
        if (liveShield != null) {
            val rec = liveShield.recordBlocked(packageName, appLabel, title, text, now) ?: return null
            _adShield.value = liveShield.state.value.toV05Snapshot()
            return AdShieldRecord(rec.id, rec.packageName, rec.appLabel, rec.title, rec.text, rec.blockedAt)
        }
        if (title.isBlank() && text.isBlank()) return null
        val id = contentKey(packageName, title, text)
        if (id in adReleasedKeys) return null
        val label = appLabel.trim().ifBlank { packageName }.take(40)
        val record = AdShieldRecord(
            id = id,
            packageName = packageName,
            appLabel = label,
            title = title.trim().take(120),
            text = text.trim().take(600),
            blockedAt = now,
        )
        val current = _adShield.value
        val reference = maxOf(now, current.blocked.firstOrNull()?.blockedAt ?: now, current.events.lastOrNull()?.at ?: now)
        val keepFrom = reference - V05UiLogic.DAY_MS
        val blocked = (listOf(record) + current.blocked.filterNot { it.id == id })
            .filter { it.blockedAt >= keepFrom && it.blockedAt <= reference + 5 * 60_000L }
            .sortedByDescending { it.blockedAt }
            .take(100)
        val events = (current.events + AdShieldEvent(packageName, label, now))
            .filter { it.at >= reference - 8 * V05UiLogic.DAY_MS && it.at <= reference + 5 * 60_000L }
            .takeLast(2000)
        _adShield.value = current.copy(blocked = blocked, events = events)
        persistAdShield()
        return record
    }

    /** 「误拦了，放行并记住」: removes from the 24h inbox and teaches C's classifier to always allow it. */
    fun releaseAdBlocked(recordId: String): Boolean {
        val record = _adShield.value.blocked.firstOrNull { it.id == recordId } ?: return false
        runCatching { adFeedbackStore.alwaysAllow(record.appLabel, record.title.take(40)) }
        val liveShield = sharedAdBlockShieldStore
        if (liveShield != null) {
            val ok = liveShield.release(recordId, remember = true)
            _adShield.value = liveShield.state.value.toV05Snapshot()
            return ok
        }
        adReleasedKeys = (listOf(record.id) + adReleasedKeys.filterNot { it == record.id }).take(200)
        _adShield.value = _adShield.value.copy(blocked = _adShield.value.blocked.filterNot { it.id == recordId })
        persistAdShield()
        return true
    }

    private fun contentKey(packageName: String, title: String, text: String): String {
        val canonical = "$packageName|${title.trim()}|${text.trim()}"
        val digest = MessageDigest.getInstance("SHA-1").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // ------------------------------------------------------------------
    // 今日待取快递
    // ------------------------------------------------------------------

    fun refreshPickups() {
        _pickups.value = expressStore.pending().sortedByDescending { it.detectedAt }
    }

    /** Pulls pickup codes out of recent notification texts; safe to call repeatedly (store dedupes). */
    fun syncPickupsFromTexts(texts: List<String>) {
        if (texts.isEmpty()) return
        var changed = false
        texts.forEach { raw ->
            val parsed = runCatching { expressExtractor.parse(raw) }.getOrNull()?.pickup ?: return@forEach
            if (parsed.status != ExpressStatus.PENDING_PICKUP) return@forEach
            if (parsed.pickupCode.isBlank() && parsed.trackingNumber.isBlank()) return@forEach
            expressStore.upsert(parsed)
            changed = true
        }
        if (changed) refreshPickups()
    }

    fun addPickupFromText(raw: String, now: Long = System.currentTimeMillis()): ExpressPickup? {
        val parsed = runCatching { expressExtractor.parse(raw, now) }.getOrNull()?.pickup ?: return null
        if (parsed.status != ExpressStatus.PENDING_PICKUP) return null
        if (parsed.pickupCode.isBlank() && parsed.trackingNumber.isBlank()) return null
        val saved = expressStore.upsert(parsed)
        refreshPickups()
        return saved
    }

    fun markPickupPickedUp(pickup: ExpressPickup, now: Long = System.currentTimeMillis()): Boolean {
        val key = pickup.pickupCode.ifBlank { pickup.trackingNumber }
        if (key.isBlank()) return false
        val ok = expressStore.markPickedUp(key, now)
        refreshPickups()
        return ok
    }

    companion object {
        private const val KEY_MASCOT_ENABLED = "mascot_enabled"
        private const val KEY_MASCOT_SIZE = "mascot_size"
        private const val KEY_MASCOT_EDGE_HIDE = "mascot_edge_hide"
        private const val KEY_MASCOT_SKIN_URI = "mascot_skin_uri"
        private const val KEY_MASCOT_SKIN_NAME = "mascot_skin_name"
        private const val KEY_MASCOT_SKIN_KIND = "mascot_skin_kind"

        fun newId(): String = UUID.randomUUID().toString()
    }
}
