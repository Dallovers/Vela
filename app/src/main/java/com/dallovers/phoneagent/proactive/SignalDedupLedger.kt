package com.dallovers.phoneagent.proactive

import org.json.JSONObject
import java.io.File

/**
 * Persistent dedup + cooldown memory for captured proactive signals.
 *
 * - [isDuplicate] / [remember] keyed by [ProactiveSignal.dedupKey]: identical content is
 *   never surfaced twice inside the dedup window, even across process restarts.
 * - [inCooldown] keyed by an arbitrary scope (e.g. one app): different notifications from
 *   the same app inside the cooldown window collapse into one card.
 *
 * Passing `file = null` keeps the ledger in memory only (used by unit tests and by
 * agents that explicitly want an ephemeral ledger).
 */
class SignalDedupLedger(private val file: File? = null) {
    private val seen = LinkedHashMap<String, Long>()
    private val cooldowns = HashMap<String, Long>()

    init {
        load()
    }

    @Synchronized
    fun isDuplicate(key: String, now: Long, windowMs: Long = ProactiveSignalPolicy.DEFAULT_DEDUP_WINDOW_MS): Boolean {
        val acceptedAt = seen[key] ?: return false
        val elapsed = now - acceptedAt
        return elapsed in 0 until windowMs
    }

    @Synchronized
    fun inCooldown(scope: String, now: Long, cooldownMs: Long): Boolean {
        val acceptedAt = cooldowns[scope] ?: return false
        val elapsed = now - acceptedAt
        return elapsed in 0 until cooldownMs
    }

    @Synchronized
    fun remember(key: String, scope: String, now: Long) {
        seen[key] = now
        cooldowns[scope] = now
        prune(now)
        save()
    }

    /** Drops entries older than the dedup window and caps the map at [MAX_ENTRIES]. */
    @Synchronized
    fun prune(now: Long, windowMs: Long = ProactiveSignalPolicy.DEFAULT_DEDUP_WINDOW_MS) {
        val iterator = seen.entries.iterator()
        while (iterator.hasNext()) {
            val (_, acceptedAt) = iterator.next()
            if (now - acceptedAt >= windowMs || now < acceptedAt) iterator.remove()
        }
        while (seen.size > MAX_ENTRIES) {
            seen.remove(seen.keys.first())
        }
        val staleScopes = cooldowns.filterValues { now - it >= windowMs || now < it }.keys
        staleScopes.forEach(cooldowns::remove)
    }

    @Synchronized
    fun size(): Int = seen.size

    @Synchronized
    fun clear() {
        seen.clear()
        cooldowns.clear()
        save()
    }

    private fun load() {
        val target = file ?: return
        if (!target.isFile) return
        runCatching {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            root.optJSONObject("seen")?.let { obj ->
                for (key in obj.keys()) {
                    val at = obj.optLong(key, -1L)
                    if (at > 0L) seen[key] = at
                }
            }
            root.optJSONObject("cooldowns")?.let { obj ->
                for (key in obj.keys()) {
                    val at = obj.optLong(key, -1L)
                    if (at > 0L) cooldowns[key] = at
                }
            }
        }
    }

    private fun save() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("seen", JSONObject().apply { seen.forEach { (key, at) -> put(key, at) } })
                put("cooldowns", JSONObject().apply { cooldowns.forEach { (key, at) -> put(key, at) } })
            }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 400
    }
}
