package com.dallovers.phoneagent.proactive

import android.content.Context
import com.dallovers.phoneagent.AgentApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Wires the proactive triggers at process start. Called from [AgentApplication.onCreate],
 * [VelaNotificationListenerService.onListenerConnected] and [ProactivePatrolWorker.doWork];
 * idempotent and safe to call from any thread.
 */
object ProactiveRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var observing = false

    fun start(context: Context) {
        val app = context.applicationContext as? AgentApplication ?: return
        runCatching { ScreenshotWatcher.register(app) }
        runCatching { ProactiveScheduler.sync(app, app.proactiveStore.state.value) }
        if (observing) return
        synchronized(this) {
            if (observing) return
            observing = true
            scope.launch {
                app.proactiveStore.state.collect { snapshot ->
                    runCatching { ProactiveScheduler.sync(app, snapshot) }
                    runCatching { ScreenshotWatcher.register(app) }
                }
            }
        }
    }
}
