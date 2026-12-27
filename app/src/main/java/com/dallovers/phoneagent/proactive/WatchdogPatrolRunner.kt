package com.dallovers.phoneagent.proactive

import com.dallovers.phoneagent.autonomy.SensitiveAppShield
import com.dallovers.phoneagent.autonomy.WatchdogChannel
import com.dallovers.phoneagent.autonomy.WatchdogEngine
import com.dallovers.phoneagent.autonomy.WatchdogStore
import com.dallovers.phoneagent.autonomy.WatchdogTask

/** Summary of a single background watchdog patrol pass. */
data class WatchdogPatrolReport(
    val dueCount: Int = 0,
    val checkedCount: Int = 0,
    val baselineRecordedCount: Int = 0,
    val changedCount: Int = 0,
    val blockedByShieldCount: Int = 0,
    val skippedCount: Int = 0,
)

/**
 * Pure-JVM-testable scheduler/executor for delegated [WatchdogTask] background checks.
 *
 * Security invariants:
 * - Only safe read-only channels are polled: L1 public web URLs ([WatchdogChannel.WEB_URL])
 *   and L3 whitelisted secondary-display read-only recon ([WatchdogChannel.SECONDARY_SAFE_APP]).
 * - [SensitiveAppShield.isProtectedFromAutomation] is enforced before any active check so
 *   WeChat and financial apps are never touched.
 * - First successful fetch records a baseline digest without firing a spurious change alert.
 */
class WatchdogPatrolRunner(
    private val store: WatchdogStore,
    private val engine: WatchdogEngine,
    private val fetchWebDigest: suspend (url: String) -> String?,
    private val secondaryReady: () -> Boolean,
    private val allowedSecondaryPackages: () -> Set<String>,
    private val fetchSecondaryDigest: suspend (task: WatchdogTask) -> String?,
    private val onTaskChanged: (task: WatchdogTask, newDigest: String, nowMillis: Long) -> Unit,
) {
    suspend fun runDueTasks(nowMillis: Long = System.currentTimeMillis()): WatchdogPatrolReport {
        store.refreshExpirations(nowMillis)
        val dueTasks = store.active(nowMillis)
            .filter { isDue(it, nowMillis) }
            .take(MAX_TASKS_PER_PASS)

        var checked = 0
        var baselines = 0
        var changed = 0
        var blocked = 0
        var skipped = 0

        for (task in dueTasks) {
            if (task.targetPackage.isNotBlank() && SensitiveAppShield.isProtectedFromAutomation(task.targetPackage)) {
                blocked++
                continue
            }

            val fetchedDigest: String? = when (task.channel) {
                WatchdogChannel.WEB_URL -> {
                    val url = task.url.trim()
                    if (url.isBlank() || !WebSnippetPolicy.isSafePublicUrl(url)) {
                        skipped++
                        continue
                    }
                    runCatching { fetchWebDigest(url) }.getOrNull()?.trim()
                }

                WatchdogChannel.SECONDARY_SAFE_APP -> {
                    val pkg = task.targetPackage.trim()
                    val allowed = allowedSecondaryPackages()
                    if (pkg.isBlank() || !secondaryReady() || pkg !in allowed) {
                        skipped++
                        continue
                    }
                    runCatching { fetchSecondaryDigest(task) }.getOrNull()?.trim()
                }

                WatchdogChannel.NOTIFICATION_TOPIC -> {
                    // Passive notification watching is driven by the notification listener.
                    skipped++
                    continue
                }
            }

            if (fetchedDigest.isNullOrBlank()) {
                skipped++
                continue
            }

            checked++
            val hadBaseline = task.lastDigest.isNotBlank()
            val meaningfulChange = engine.recordDigest(task.id, fetchedDigest, nowMillis)
            if (!hadBaseline) {
                baselines++
            } else if (meaningfulChange) {
                changed++
                onTaskChanged(task, fetchedDigest, nowMillis)
            }
        }

        return WatchdogPatrolReport(
            dueCount = dueTasks.size,
            checkedCount = checked,
            baselineRecordedCount = baselines,
            changedCount = changed,
            blockedByShieldCount = blocked,
            skippedCount = skipped,
        )
    }

    companion object {
        const val MAX_TASKS_PER_PASS = 6

        fun isDue(task: WatchdogTask, nowMillis: Long): Boolean {
            if (task.lastCheckedAt <= 0L) return true
            val intervalMs = task.intervalMinutes.coerceAtLeast(5) * 60_000L
            return (nowMillis - task.lastCheckedAt) >= intervalMs
        }
    }
}
