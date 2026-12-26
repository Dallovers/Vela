package com.dallovers.phoneagent.autonomy

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

enum class ExpressStatus {
    PENDING_PICKUP, DELIVERING, SIGNED,
}

data class ExpressPickup(
    val id: String = UUID.randomUUID().toString(),
    val pickupCode: String = "",
    val station: String = "",
    val company: String = "",
    val trackingNumber: String = "",
    val status: ExpressStatus = ExpressStatus.PENDING_PICKUP,
    val rawHint: String = "",
    val detectedAt: Long = System.currentTimeMillis(),
    val pickedUpAt: Long = 0L,
)

data class ExpressParseResult(
    val pickup: ExpressPickup?,
    val reason: String = "",
)

/** Pure-JVM parser for domestic SMS and courier/locker notifications. */
class ExpressPickupExtractor {
    fun parse(text: String, nowMillis: Long = System.currentTimeMillis()): ExpressParseResult {
        val clean = text.trim()
        if (clean.isBlank()) return ExpressParseResult(null, "暂时没看出快递信息")
        val hasDeliveryContext = CONTEXT_WORDS.any { clean.contains(it, ignoreCase = true) }
        if (!hasDeliveryContext) return ExpressParseResult(null, "暂时没看出快递信息")

        val code = extractPickupCode(clean)
        val station = extractStation(clean)
        val company = extractCompany(clean)
        val tracking = extractTrackingNumber(clean)
        val status = detectStatus(clean, code)
        if (code.isEmpty() && company.isEmpty() && station.isEmpty() && status == ExpressStatus.SIGNED) {
            return ExpressParseResult(null, "暂时没看出快递信息")
        }
        return ExpressParseResult(
            ExpressPickup(
                pickupCode = code,
                station = station,
                company = company,
                trackingNumber = tracking,
                status = status,
                rawHint = clean.take(160),
                detectedAt = nowMillis,
                pickedUpAt = if (status == ExpressStatus.SIGNED) nowMillis else 0L,
            ),
        )
    }

    private fun extractPickupCode(text: String): String {
        EXPLICIT_CODE.find(text)?.groupValues?.get(1)?.trim()?.let { if (it.isNotBlank()) return it.uppercase(Locale.getDefault()) }
        DASH_CODE.find(text)?.groupValues?.get(1)?.let { return it }
        LETTER_CODE.find(text)?.groupValues?.get(1)?.let { return it.uppercase(Locale.getDefault()) }
        SHORT_CODE.find(text)?.groupValues?.get(1)?.let { return it }
        return ""
    }

    private fun extractStation(text: String): String {
        STATION_REGEX.find(text)?.groupValues?.get(1)?.trim()?.let { candidate ->
            val cleaned = candidate.trim('，', ',', '。', '；', ';', ' ', '（', '(', '）', ')')
            if (cleaned.isNotBlank()) return cleaned.take(40)
        }
        STATION_KEYWORDS.firstOrNull { text.contains(it, ignoreCase = true) }?.let { return it }
        return ""
    }

    private fun extractCompany(text: String): String =
        COMPANIES.firstOrNull { text.contains(it, ignoreCase = true) }.orEmpty()

    private fun extractTrackingNumber(text: String): String =
        TRACKING_REGEX.findAll(text)
            .map { it.value }
            .firstOrNull { candidate ->
                candidate.any { c -> c.isLetter() } && candidate.any { c -> c.isDigit() } &&
                    candidate !in COMPANIES && !candidate.equals("EMS", ignoreCase = true)
            }.orEmpty()

    private fun detectStatus(text: String, pickupCode: String): ExpressStatus = when {
        SIGNED_WORDS.any { text.contains(it, ignoreCase = true) } -> ExpressStatus.SIGNED
        PENDING_WORDS.any { text.contains(it, ignoreCase = true) } || pickupCode.isNotBlank() ->
            ExpressStatus.PENDING_PICKUP
        DELIVERING_WORDS.any { text.contains(it, ignoreCase = true) } -> ExpressStatus.DELIVERING
        else -> ExpressStatus.DELIVERING
    }

    private companion object {
        val CONTEXT_WORDS = listOf(
            "取件", "快递", "包裹", "驿站", "快递柜", "丰巢", "菜鸟", "派送",
            "物流", "签收", "自提", "配送", "骑手", "发货", "揽收", "顺丰", "中通",
            "圆通", "申通", "韵达", "极兔", "京东物流", "邮政", "德邦",
        )
        val EXPLICIT_CODE = Regex("""(?:取件码|提货码|取货码|柜号|开柜码)\s*[：:是为]?\s*([A-Za-z0-9-]{4,14})""")
        val DASH_CODE = Regex("""(?<!\d)(\d{1,3}-\d{1,3}-\d{3,6})(?!\d)""")
        val LETTER_CODE = Regex("""(?<![A-Za-z0-9])([A-Za-z]\d{2,4})(?![A-Za-z0-9])""")
        val SHORT_CODE = Regex("""(?:取件码|开柜码)\s*[：:]\s*(\d{4,8})""")
        val TRACKING_REGEX = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9]{10,20}(?![A-Za-z0-9])""")
        val STATION_REGEX = Regex(
            """((?:菜鸟驿站|丰巢[快递柜]*|快递柜|驿站|妈妈驿站|兔喜生活|熊猫快收|近邻宝|快递超市)[^，。；;\n]{0,16})""",
        )
        val STATION_KEYWORDS = listOf(
            "菜鸟驿站", "丰巢快递柜", "丰巢", "快递柜", "妈妈驿站", "兔喜生活",
            "熊猫快收", "近邻宝", "快递超市", "驿站",
        )
        val COMPANIES = listOf(
            "顺丰速运", "顺丰", "京东物流", "京东快递", "中通快递", "中通",
            "圆通速递", "圆通", "申通快递", "申通", "韵达快递", "韵达",
            "极兔速递", "极兔", "德邦快递", "德邦", "中国邮政", "邮政",
            "菜鸟裹裹", "菜鸟", "EMS", "美团买药", "美团", "拼多多", "丰巢",
        )
        val SIGNED_WORDS = listOf("已取件", "取件成功", "已签收", "签收完成", "已自提")
        val PENDING_WORDS = listOf(
            "取件码", "待取", "请取", "请尽快取", "到柜", "已到达", "待自提",
            "存放", "入柜", "代收", "请凭", "包裹已到",
        )
        val DELIVERING_WORDS = listOf(
            "派送中", "正在派送", "配送中", "运输中", "已揽收", "已发货",
            "在路上", "骑手", "即将送达", "正在投递",
        )
    }
}

/** Deduplicated local ledger of pickup codes and delivery states. */
class ExpressPickupStore(private val storageFile: File) {
    fun all(): List<ExpressPickup> {
        if (!storageFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            if (root.optInt("schemaVersion", -1) != SCHEMA_VERSION) return emptyList()
            val arr = root.optJSONArray("pickups") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val code = o.optString("pickupCode")
                    val tracking = o.optString("trackingNumber")
                    if (code.isBlank() && tracking.isBlank()) continue
                    add(
                        ExpressPickup(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            pickupCode = code,
                            station = o.optString("station"),
                            company = o.optString("company"),
                            trackingNumber = tracking,
                            status = runCatching {
                                ExpressStatus.valueOf(o.optString("status"))
                            }.getOrDefault(ExpressStatus.PENDING_PICKUP),
                            rawHint = o.optString("rawHint"),
                            detectedAt = o.optLong("detectedAt", System.currentTimeMillis()),
                            pickedUpAt = o.optLong("pickedUpAt", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Pending pickup list; signed / picked-up items are excluded. */
    fun pending(): List<ExpressPickup> = all().filter { it.status == ExpressStatus.PENDING_PICKUP }

    fun findByPickupCode(code: String): ExpressPickup? =
        code.takeIf { it.isNotBlank() }?.let { target ->
            all().firstOrNull { it.pickupCode.equals(target, ignoreCase = true) }
        }

    fun findByTrackingNumber(number: String): ExpressPickup? =
        number.takeIf { it.isNotBlank() }?.let { target ->
            all().firstOrNull { it.trackingNumber.equals(target, ignoreCase = true) }
        }

    /** Merges by pickup code first, then tracking number, keeping the earliest detection. */
    fun upsert(pickup: ExpressPickup): ExpressPickup {
        val existing = pickup.pickupCode.takeIf { it.isNotBlank() }?.let(::findByPickupCode)
            ?: pickup.trackingNumber.takeIf { it.isNotBlank() }?.let(::findByTrackingNumber)
        if (existing == null) {
            persist(all() + pickup)
            return pickup
        }
        val merged = existing.copy(
            pickupCode = pickup.pickupCode.ifBlank { existing.pickupCode },
            station = pickup.station.ifBlank { existing.station },
            company = pickup.company.ifBlank { existing.company },
            trackingNumber = pickup.trackingNumber.ifBlank { existing.trackingNumber },
            status = if (pickup.status == ExpressStatus.SIGNED) ExpressStatus.SIGNED else pickup.status,
            rawHint = pickup.rawHint.ifBlank { existing.rawHint },
            detectedAt = minOf(existing.detectedAt, pickup.detectedAt),
            pickedUpAt = if (pickup.status == ExpressStatus.SIGNED) {
                pickup.pickedUpAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            } else existing.pickedUpAt,
        )
        persist(all().map { if (it.id == existing.id) merged else it })
        return merged
    }

    fun updateStatusByCode(code: String, status: ExpressStatus, nowMillis: Long = System.currentTimeMillis()): Boolean =
        findByPickupCode(code)?.let { updateStatus(it.id, status, nowMillis) } ?: false

    fun updateStatusByTrackingNumber(
        number: String,
        status: ExpressStatus,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = findByTrackingNumber(number)?.let { updateStatus(it.id, status, nowMillis) } ?: false

    /** One-tap "already picked up": marks as signed and removes from the pending list. */
    fun markPickedUp(codeOrNumber: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val item = findByPickupCode(codeOrNumber) ?: findByTrackingNumber(codeOrNumber) ?: return false
        return updateStatus(item.id, ExpressStatus.SIGNED, nowMillis)
    }

    fun remove(id: String) = persist(all().filterNot { it.id == id })

    private fun updateStatus(id: String, status: ExpressStatus, nowMillis: Long): Boolean {
        val current = all().firstOrNull { it.id == id } ?: return false
        val next = current.copy(
            status = status,
            pickedUpAt = if (status == ExpressStatus.SIGNED) nowMillis else 0L,
        )
        persist(all().map { if (it.id == id) next else it })
        return true
    }

    private fun persist(items: List<ExpressPickup>) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("schemaVersion", SCHEMA_VERSION)
                put("pickups", JSONArray().apply {
                    items.take(100).forEach { p ->
                        put(JSONObject()
                            .put("id", p.id)
                            .put("pickupCode", p.pickupCode)
                            .put("station", p.station)
                            .put("company", p.company)
                            .put("trackingNumber", p.trackingNumber)
                            .put("status", p.status.name)
                            .put("rawHint", p.rawHint)
                            .put("detectedAt", p.detectedAt)
                            .put("pickedUpAt", p.pickedUpAt))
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
