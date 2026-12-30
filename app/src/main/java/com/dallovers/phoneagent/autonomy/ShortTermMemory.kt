package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Natural-Chinese source labels shown in the owner's memory panel. */
object MemorySource {
    const val CHAT = "从聊天记下"
    const val NOTIFICATION = "从通知留意"
    const val MANUAL = "手动添加"

    fun display(raw: String?): String = when (raw?.trim()?.lowercase(Locale.getDefault())) {
        null, "", CHAT, "chat", "llm" -> CHAT
        NOTIFICATION, "notification", "signal" -> NOTIFICATION
        MANUAL, "manual" -> MANUAL
        else -> raw.trim().take(16)
    }
}

/** A time-bounded fact about what the owner is busy with right now. Expires automatically. */
data class ShortTermMemoryItem(
    val content: String,
    val topic: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = 0L,
    val source: String = "",
) {
    fun isExpired(nowMillis: Long): Boolean = expiresAt > 0L && nowMillis >= expiresAt
}

/**
 * JSON-backed store for short-term memories. Pure JVM (java.io only), so unit
 * tests use TemporaryFolder. Expired items are purged on every write/read.
 */
class ShortTermMemoryStore(private val storageFile: File) {
    private var items: MutableList<ShortTermMemoryItem> = load()

    @Synchronized
    fun all(nowMillis: Long = System.currentTimeMillis()): List<ShortTermMemoryItem> {
        purgeExpired(nowMillis)
        return items.toList()
    }

    @Synchronized
    fun add(item: ShortTermMemoryItem, nowMillis: Long = System.currentTimeMillis()) {
        purgeExpired(nowMillis)
        if (item.content.isBlank()) return
        // Same topic + content replaces the older one instead of stacking duplicates.
        items.removeAll { it.topic.equals(item.topic, ignoreCase = true) && it.content.equals(item.content, ignoreCase = true) }
        items.add(0, item)
        persist()
    }

    @Synchronized
    fun remove(content: String) {
        items.removeAll { it.content == content }
        persist()
    }

    /** Replaces an existing item (e.g. edited wording or extended retention) in place. */
    @Synchronized
    fun update(originalContent: String, updated: ShortTermMemoryItem) {
        val index = items.indexOfFirst { it.content == originalContent }
        if (index < 0 || updated.content.isBlank()) return
        items[index] = updated.copy(source = updated.source.ifBlank { items[index].source })
        persist()
    }

    @Synchronized
    fun clear() {
        items.clear()
        persist()
    }

    /** Replaces all active short-term items from a local backup. */
    @Synchronized
    fun replaceAll(restored: List<ShortTermMemoryItem>, nowMillis: Long = System.currentTimeMillis()) {
        items = restored.filter { it.content.isNotBlank() && !it.isExpired(nowMillis) }.toMutableList()
        persist()
    }

    /** Compact lines for system-prompt injection; expired items never leak in. */
    @Synchronized
    fun promptLines(nowMillis: Long = System.currentTimeMillis(), maxItems: Int = 8): List<String> {
        purgeExpired(nowMillis)
        return items.take(maxItems).map { item ->
            val topic = item.topic.ifBlank { "近况" }
            "- $topic：${item.content}"
        }
    }

    private fun purgeExpired(nowMillis: Long) {
        val before = items.size
        items.removeAll { it.isExpired(nowMillis) }
        if (items.size != before) persist()
    }

    private fun load(): MutableList<ShortTermMemoryItem> {
        if (!storageFile.isFile) return mutableListOf()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("items") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val content = o.optString("content")
                    if (content.isBlank()) continue
                    add(ShortTermMemoryItem(
                        content = content,
                        topic = o.optString("topic"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        expiresAt = o.optLong("expiresAt", 0L),
                        source = o.optString("source"),
                    ))
                }
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun persist() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schema", 1)
                put("items", JSONArray().apply {
                    items.forEach { item ->
                        put(JSONObject().apply {
                            put("content", item.content)
                            put("topic", item.topic)
                            put("createdAt", item.createdAt)
                            put("expiresAt", item.expiresAt)
                            put("source", item.source)
                        })
                    }
                })
            }
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
