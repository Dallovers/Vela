package com.dallovers.phoneagent

import android.app.Application
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.NotificationHistoryStore
import com.dallovers.phoneagent.proactive.ProactiveFeedbackLedger
import com.dallovers.phoneagent.proactive.ProactiveNarrator
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveSignalHub
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalDedupLedger
import java.io.File

class AgentApplication : Application() {
    lateinit var controller: AgentController
        private set
    lateinit var proactiveStore: ProactiveStore
        private set
    lateinit var ownerMemoryStore: OwnerMemoryStore
        private set
    lateinit var notificationHistory: NotificationHistoryStore
        private set
    lateinit var feedbackLedger: ProactiveFeedbackLedger
        private set
    lateinit var proactiveHub: ProactiveSignalHub
        private set
    lateinit var proactiveNarrator: ProactiveNarrator
        private set

    override fun onCreate() {
        super.onCreate()
        controller = AgentController(this)
        proactiveStore = ProactiveStore(File(filesDir, "vela_proactive.json"))
        ownerMemoryStore = OwnerMemoryStore(File(filesDir, "vela_owner_memory.json"))
        notificationHistory = NotificationHistoryStore(File(filesDir, "vela_notification_history.json"))
        feedbackLedger = ProactiveFeedbackLedger(File(filesDir, "vela_proactive_feedback.json"))
        proactiveHub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(filesDir, "vela_proactive_dedup.json")),
        )
        proactiveNarrator = ProactiveNarrator()
        runCatching { ProactiveRuntime.start(this) }
    }
}
