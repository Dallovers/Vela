package com.dallovers.phoneagent.ui.chat

/**
 * Pure sizing rule for GFM table columns: base widths follow the longest cell's character count
 * and grow with the system font scale (capped) so large-font layouts keep readable cell widths
 * instead of forcing one-character wraps. Kept free of Compose types for JVM unit tests.
 */
internal object MarkdownTableLayout {
    const val MIN_FONT_SCALE = 1f
    const val MAX_FONT_SCALE = 1.75f

    fun columnWidthDp(maxChars: Int, fontScale: Float): Float {
        val base = when {
            maxChars <= 6 -> 84f
            maxChars <= 14 -> 132f
            maxChars <= 26 -> 188f
            else -> 240f
        }
        return base * fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
    }
}
