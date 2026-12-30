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
 *
 * v1.1 (field fix): Chinese file names are tokenized both ways — a long signal
 * term is split into 2-4 char fragments, and a long file name is split the same
 * way, so a generic title plus body text can still find the right courseware.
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
            // Match meaningful filename segments (e.g. "高等数学", "中值定理") inside longer
            // unsegmented Chinese titles/content without emitting noisy 2-char CJK n-grams.
            val docSegments = filenameSegments(name)
            val reverseHits = docSegments.count { seg -> terms.any { term -> term.length > seg.length && term.contains(seg) } }
            val score = nameHits * 3 + reverseHits * 2 + bodyHits
            if (score == 0) null else score to document.name
        }.sortedWith(compareByDescending<Pair<Int, String>> { it.first }.thenBy { it.second })

        val chosen = scored.take(maxResults.coerceAtLeast(0)).map { it.second }
        if (chosen.isEmpty()) return AttachmentMatch()
        return AttachmentMatch(
            hint = "已关联课件：${chosen.joinToString("、")}",
            matchedNames = chosen,
        )
    }

    private fun filenameSegments(lowerFilename: String): List<String> {
        val stem = lowerFilename.substringBeforeLast('.')
        return stem
            .replace(CHAPTER_NOISE, " ")
            .split(SEGMENT_SPLIT)
            .map { it.trim() }
            .filter { it.length >= 2 && it !in GENERIC_TERMS }
            .distinct()
    }

    private companion object {
        val GENERIC_TERMS = setOf(
            "作业", "通知", "提醒", "课程", "学习通", "文件", "资料", "签到",
            "课件", "讲义", "笔记", "实验", "报告", "提交", "请于", "前提交",
        )
        val CHAPTER_NOISE = Regex("第[0-9一二三四五六七八九十百]+[章节讲课次]")
        val SEGMENT_SPLIT = Regex("[\\s\\-_—·,，。:：/\\\\()（）【】\\[\\]]+")
    }
}
