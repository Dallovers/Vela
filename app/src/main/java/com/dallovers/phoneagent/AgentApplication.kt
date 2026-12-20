package com.dallovers.phoneagent

import android.app.Application
import com.dallovers.phoneagent.memory.OwnerMemoryStore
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
    lateinit var proactiveHub: ProactiveSignalHub
        private set

    override fun onCreate() {
        super.onCreate()
        controller = AgentController(this)
        proactiveStore = ProactiveStore(File(filesDir, "vela_proactive.json"))
        ownerMemoryStore = OwnerMemoryStore(File(filesDir, "vela_owner_memory.json"))
        proactiveHub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(filesDir, "vela_proactive_dedup.json")),
        )
        runCatching { ProactiveRuntime.start(this) }
    }
}
