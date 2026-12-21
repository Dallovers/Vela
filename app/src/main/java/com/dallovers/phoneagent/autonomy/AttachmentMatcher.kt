package com.dallovers.phoneagent.autonomy

/** Result of matching a signal against the owner's uploaded course materials. */
data class AttachmentMatch(
    val hint: String = "",
    val matchedNames: List<String> = emptyList(),
) {
    val hasMatch: Boolean get() = matchedNames.isNotEmpty()
}

/**
 * Local keyword matcher. Filename hits weigh more than body hits.
 * Thresholds are intentionally conservative: an unrelated file must not be
 * attached to a proposal.
 */
class AttachmentMatcher(private val index: AttachmentIndex) {
    fun match(keywords: List<String>, maxResults: Int = 3): AttachmentMatch {
        val terms = keywords
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 && it !in GENERIC_TERMS }
            .distinct()
        if (terms.isEmpty()) return AttachmentMatch()

        val scored = index.list().mapNotNull { document ->
            val name = document.name.lowercase()
            val body = document.textPreview.lowercase()
            val nameHits = terms.count { name.contains(it) }
            val bodyHits = terms.count { body.contains(it) }
            val score = nameHits * 3 + bodyHits
            if (score == 0) null else score to document.name
        }.sortedWith(compareByDescending<Pair<Int, String>> { it.first }.thenBy { it.second })

        val chosen = scored.take(maxResults.coerceAtLeast(0)).map { it.second }
        if (chosen.isEmpty()) return AttachmentMatch()
        return AttachmentMatch(
            hint = "已关联课件：${chosen.joinToString("、")}",
            matchedNames = chosen,
        )
    }

    private companion object {
        val GENERIC_TERMS = setOf("作业", "通知", "提醒", "课程", "学习通", "文件", "资料", "签到")
    }
}
