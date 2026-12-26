package com.dallovers.phoneagent.overlay

import com.dallovers.phoneagent.proactive.ConservativeAdRules
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import com.dallovers.phoneagent.proactive.WebSnippetPolicy

/** What a "帮我盯着更新" request will actually watch. */
sealed interface MascotWatchTarget {
    /** Public web page: fetched directly in the background, never opens a browser tab. */
    data class WebPage(val url: String) : MascotWatchTarget

    /** Safe app (e.g. 学习通) looked at read-only on the background virtual display. */
    data class AppReadOnly(val packageName: String, val label: String) : MascotWatchTarget

    /** Chat apps / other apps: only future notifications are watched; the app itself is never opened. */
    data class NotificationsOnly(val packageName: String, val label: String) : MascotWatchTarget

    /** Nothing usable on screen. */
    data object None : MascotWatchTarget
}

data class MascotWatchPlan(
    val target: MascotWatchTarget,
    /** Plain-language confirmation shown before the watch starts. */
    val confirmation: String,
    /** Plain-language toast after the owner confirms. */
    val doneMessage: String,
)

/**
 * Pure decision logic behind the mascot's "帮我盯着更新" button.
 *
 * Order: a safe public URL on screen → direct web watch; 学习通 → read-only background look;
 * chat apps (WeChat / QQ / SMS …) → notifications only, never open the chat or clear its
 * unread badge; anything else → notifications only. No Android types, unit-testable.
 */
object MascotWatchPlanner {
    val CHAT_APPS: Set<String> = ConservativeAdRules.CHAT_PACKAGES + setOf(
        "com.tencent.qqlite",
        "com.tencent.tim",
        "com.eg.android.AlipayGphone",
    )

    val READ_ONLY_APPS: Set<String> = setOf(ProactiveSignalPolicy.CHAOXING_PACKAGE)

    fun plan(packageName: String, appLabel: String, text: String, urls: List<String>): MascotWatchPlan {
        val safeUrl = urls.firstOrNull { WebSnippetPolicy.isSafePublicUrl(it) }
        if (safeUrl != null) {
            return MascotWatchPlan(
                target = MascotWatchTarget.WebPage(safeUrl),
                confirmation = "我会在后台定时看一眼这个网页：\n$safeUrl\n有新的通知或更新就告诉你，不会动你的页面。要开始吗？",
                doneMessage = "记下了，每隔一阵我帮你看看这个网页",
            )
        }
        val pkg = packageName.trim()
        val name = appLabel.trim().ifBlank { "这个应用" }
        if (pkg.isBlank()) {
            return MascotWatchPlan(
                target = MascotWatchTarget.None,
                confirmation = "先打开想让我盯着的页面，再点我一下。",
                doneMessage = "",
            )
        }
        if (pkg in READ_ONLY_APPS) {
            return MascotWatchPlan(
                target = MascotWatchTarget.AppReadOnly(pkg, name),
                confirmation = "${name}的消息我会在后台悄悄看一眼（只读，不点不改）。有新的作业或通知就告诉你，要开始吗？",
                doneMessage = "记下了，我会在后台帮你看着${name}",
            )
        }
        if (pkg in CHAT_APPS) {
            return MascotWatchPlan(
                target = MascotWatchTarget.NotificationsOnly(pkg, name),
                confirmation = "${name}里的聊天我不会去翻，也不会点开消红点。之后收到相关的新通知，我再告诉你。要这样吗？",
                doneMessage = "好，之后有新通知我先帮你留意着",
            )
        }
        return MascotWatchPlan(
            target = MascotWatchTarget.NotificationsOnly(pkg, name),
            confirmation = "这个应用里的内容我读不全。我可以留意它之后发来的通知，有提到作业、截止这类要紧事就告诉你。要吗？",
            doneMessage = "好，之后有新通知我先帮你留意着",
        )
    }
}
