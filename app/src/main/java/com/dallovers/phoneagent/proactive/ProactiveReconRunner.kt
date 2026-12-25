package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.ProactivePhoneOutcome
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap

/** Minimal description of a notification-derived proposal that may deserve a background recon. */
data class ReconInput(
    val packageName: String,
    val title: String,
    val body: String,
)

enum class ReconSkipReason(val label: String) {
    DISABLED("还没开启「后台帮看」总开关"),
    NOT_WHITELISTED("这个应用还没允许 Vela 先看一眼"),
    SECONDARY_NOT_READY("后台副屏还没准备好"),
    QUIET_HOURS("免打扰时段内"),
    LOW_BATTERY("电量低于 20%"),
    COOLDOWN("这个应用 30 分钟内刚看过"),
    NOTIFICATION_COMPLETE("通知里已经说清楚了，不用再看"),
    ALREADY_DONE("这条建议已经帮你看过了"),
}

sealed interface ReconDecision {
    data class Trigger(
        val appLabel: String,
        val goal: String,
        val maxSteps: Int = ReconPlanner.MAX_STEPS,
    ) : ReconDecision

    data class Skip(val reason: ReconSkipReason) : ReconDecision
}

/**
 * Pure trigger policy for the background "virtual secondary display read-only recon"
 * (Member B v5, task 4). All gates are deterministic so they can be unit-tested on the JVM:
 *
 *  - master switch must be on;
 *  - the source app must be in the owner's recon whitelist (default: 学习通 only; WeChat / QQ /
 *    DingTalk are off by default so a recon can never clear their origin unread badge);
 *  - the virtual secondary display must be ready (never grab the main screen);
 *  - not inside quiet hours;
 *  - battery at least 20% (an unknown battery level is treated as unknown, not low);
 *  - no other recon for the same app within 30 minutes;
 *  - the notification itself is incomplete (no explicit deadline and no real body text,
 *    e.g. "发布了新作业 / 点击查看详情").
 */
object ReconPlanner {
    const val MAX_STEPS = 8
    const val COOLDOWN_MS = 30L * 60L * 1000L
    const val MIN_BATTERY_PERCENT = 20

    /** Apps whose notifications are typically truncated; the owner can toggle each in the UI. */
    val KNOWN_RECON_APPS: List<Pair<String, String>> = listOf(
        ProactiveSignalPolicy.CHAOXING_PACKAGE to "学习通",
        "com.tencent.mm" to "微信",
        "com.tencent.mobileqq" to "QQ",
        "com.alibaba.android.rimet" to "钉钉",
    )

    private val TRUNCATED_HINTS = listOf(
        "点击查看", "点击进入", "查看详情", "点击打开", "点击这里", "展开全文", "查看全文",
        "请点击", "详见", "...", "……",
    )
    private val SUBSTANTIVE = Regex("[\\u4e00-\\u9fffA-Za-z0-9]")
    private val WHITESPACE = Regex("\\s+")

    fun decide(
        input: ReconInput,
        config: ReconConfig,
        secondaryReady: Boolean,
        batteryPercent: Int?,
        quietHours: Boolean,
        now: Long,
        lastAttemptAt: Long?,
        appLabel: (String) -> String = { ProactiveSignalPolicy.appLabel(it) },
    ): ReconDecision {
        if (!config.enabled) return ReconDecision.Skip(ReconSkipReason.DISABLED)
        val pkg = input.packageName.trim()
        if (pkg.isEmpty() || pkg !in config.reconApps) {
            return ReconDecision.Skip(ReconSkipReason.NOT_WHITELISTED)
        }
        if (!secondaryReady) return ReconDecision.Skip(ReconSkipReason.SECONDARY_NOT_READY)
        if (quietHours) return ReconDecision.Skip(ReconSkipReason.QUIET_HOURS)
        if (batteryPercent != null && batteryPercent < MIN_BATTERY_PERCENT) {
            return ReconDecision.Skip(ReconSkipReason.LOW_BATTERY)
        }
        if (lastAttemptAt != null && lastAttemptAt > 0L && now - lastAttemptAt < COOLDOWN_MS) {
            return ReconDecision.Skip(ReconSkipReason.COOLDOWN)
        }
        if (!isIncompleteNotification(input.title, input.body, now)) {
            return ReconDecision.Skip(ReconSkipReason.NOTIFICATION_COMPLETE)
        }
        val label = appLabel(pkg).takeIf { it.isNotBlank() && it != pkg } ?: pkg
        return ReconDecision.Trigger(
            appLabel = label,
            goal = buildGoal(label, input, MAX_STEPS),
            maxSteps = MAX_STEPS,
        )
    }

    /**
     * Heuristic for "the notification only says something new happened". A notification is
     * considered complete (no recon needed) when it contains a resolvable deadline or enough
     * substantive body text; short bodies / "点击查看详情" style teasers are incomplete.
     */
    fun isIncompleteNotification(
        title: String,
        body: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val merged = "${title.trim()}\n${body.trim()}".trim()
        if (merged.isBlank()) return false
        val zone = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault())
        if (DeadlineParser.find(merged, zone) != null) return false
        val compactBody = WHITESPACE.replace(body, "")
        val hasTruncatedHint = TRUNCATED_HINTS.any { compactBody.contains(it) }
        val stripped = TRUNCATED_HINTS.fold(compactBody) { acc, hint -> acc.replace(hint, "") }
        val substantive = SUBSTANTIVE.findAll(stripped).count()
        return if (hasTruncatedHint) substantive < 30 else substantive < 16
    }

    /** The read-only recon goal handed to the phone agent running on the secondary display. */
    fun buildGoal(appLabel: String, input: ReconInput, maxSteps: Int = MAX_STEPS): String = buildString {
        val headline = input.title.trim().take(40).ifBlank { "最新通知" }
        append("只读查看「").append(appLabel).append("」里刚收到的通知「").append(headline)
        append("」，打开详情页浏览，提取：具体事项 / 内容要求 / 截止时间 / 发布人。")
        append("本次为后台只读预查：只允许打开应用、点击查看、滚动、返回等只读操作，")
        append("严禁输入文字、发送消息、提交、付款、删除或修改任何设置；最多 ").append(maxSteps)
        append(" 步，看完直接用一段话总结详情。")
    }
}

/**
 * Orchestrates one background read-only recon on the virtual secondary display (Member B v5,
 * task 4). Pure dependencies are injected as lambdas so the whole flow can be exercised in a
 * JVM unit test; the Android wiring lives in [ProactiveRuntime].
 *
 * Only [ReconPlanner.decide] == Trigger is ever executed. The phone agent is started directly
 * on [com.dallovers.phoneagent.ExecutionChannel.SECONDARY_DISPLAY] with
 * `readOnlyRecon = true, maxSteps = 8` — it never taps the notification shade and never grabs
 * the main screen. A successful result stamps `reconSteps / reconSummary /
 * mayHaveClearedOriginUnread = true` on the still-pending proposal, keeps its bubble unread and
 * re-posts a high-priority system notification until the owner handles it.
 */
class ProactiveReconRunner(
    private val store: ProactiveStore,
    private val postNotification: (ProactiveProposal) -> Unit = {},
    private val secondaryReady: () -> Boolean = { false },
    private val batteryPercent: () -> Int? = { null },
    private val quietNow: () -> Boolean = { false },
    private val execute: suspend (goal: String, onStep: (Int, String) -> Unit) -> ProactivePhoneOutcome =
        { _, _ -> ProactivePhoneOutcome.Failed("后台帮看还没准备好") },
    private val clock: () -> Long = System::currentTimeMillis,
    private val appLabel: (String) -> String = { ProactiveSignalPolicy.appLabel(it) },
) {
    private val lastAttemptByApp = ConcurrentHashMap<String, Long>()
    private val attemptedProposalIds = ConcurrentHashMap.newKeySet<String>()

    /** Pure decision for [proposal] using the live store config and injected environment. */
    fun decide(proposal: ProactiveProposal, now: Long = clock()): ReconDecision = ReconPlanner.decide(
        input = ReconInput(
            packageName = proposal.sourceApp,
            title = proposal.title,
            body = proposal.contextSummary.ifBlank { proposal.summary },
        ),
        config = store.state.value.recon,
        secondaryReady = secondaryReady(),
        batteryPercent = batteryPercent(),
        quietHours = quietNow(),
        now = now,
        lastAttemptAt = lastAttemptByApp[proposal.sourceApp],
        appLabel = appLabel,
    )

    /**
     * Decides and, when all gates are open, runs the read-only recon and updates the proposal.
     * Returns the decision (Trigger when recon ran, Skip otherwise).
     */
    suspend fun consider(proposal: ProactiveProposal, now: Long = clock()): ReconDecision {
        if (proposal.status != ProposalStatus.PENDING ||
            proposal.reconSteps > 0 ||
            proposal.mayHaveClearedOriginUnread ||
            proposal.id in attemptedProposalIds
        ) {
            return ReconDecision.Skip(ReconSkipReason.ALREADY_DONE)
        }
        val decision = decide(proposal, now)
        if (decision !is ReconDecision.Trigger) return decision
        if (!attemptedProposalIds.add(proposal.id)) {
            return ReconDecision.Skip(ReconSkipReason.ALREADY_DONE)
        }
        lastAttemptByApp[proposal.sourceApp] = now
        var steps = 0
        val outcome = try {
            execute(decision.goal) { step, _ -> if (step > steps) steps = step }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ProactivePhoneOutcome.Failed(error.message ?: "后台帮看没成功")
        }
        if (outcome is ProactivePhoneOutcome.Done) {
            applyResult(proposal.id, maxOf(steps, 1), outcome.summary)
        }
        return decision
    }

    private fun applyResult(proposalId: String, steps: Int, summary: String) {
        var updated: ProactiveProposal? = null
        store.updateProposal(proposalId) { current ->
            if (current.status != ProposalStatus.PENDING) return@updateProposal current
            current.copy(
                reconSteps = steps,
                reconSummary = summary.trim().take(600),
                mayHaveClearedOriginUnread = true,
            ).also { updated = it }
        }
        updated?.let { postNotification(it) }
    }
}
