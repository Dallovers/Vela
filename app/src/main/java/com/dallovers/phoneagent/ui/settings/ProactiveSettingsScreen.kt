package com.dallovers.phoneagent.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.dallovers.phoneagent.proactive.ProactiveFeedbackLedger
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.ui.proactive.ProactiveRulesContent

/**
 * Independent secondary page「主动提醒与通知」, reached from Settings without jumping to the
 * Proactive bottom tab. Renders the same rule, permission, mute and app-list controls in-page.
 */
@Composable
fun ProactiveSettingsScreen(
    store: ProactiveStore,
    onTestNotification: (() -> String)? = null,
    quietHours: String = "",
    feedback: ProactiveFeedbackLedger? = null,
    onRunRecon: (() -> Boolean)? = null,
    onOpenMascot: () -> Unit = {},
    onOpenAdShield: () -> Unit = {},
    onOpenNotifyApps: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    ProactiveRulesContent(
        store = store,
        onTestNotification = onTestNotification,
        quietHours = quietHours,
        feedback = feedback,
        onRunRecon = onRunRecon,
        onOpenMascot = onOpenMascot,
        onOpenAdShield = onOpenAdShield,
        onOpenNotifyApps = onOpenNotifyApps,
        modifier = modifier.fillMaxSize(),
        showHeading = false,
    )
}
