package com.dallovers.phoneagent

import android.app.Application
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveSignalHub
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalDedupLedger
import com.dallovers.phoneagent.secondary.SecondaryDisplayEngine
import com.dallovers.phoneagent.secondary.SecondaryDisplayExecutor
import java.io.File

class AgentApplication : Application() {
    lateinit var controller: AgentController
        private set
    lateinit var proactiveStore: ProactiveStore
        private set
    lateinit var ownerMemoryStore: OwnerMemoryStore
        private set
    lateinit var secondaryEngine: SecondaryDisplayEngine
        private set
    val secondaryExecutor: SecondaryDisplayExecutor
        get() = secondaryEngine
    lateinit var proactiveHub: ProactiveSignalHub
        private set

    override fun onCreate() {
        super.onCreate()
        proactiveStore = ProactiveStore(File(filesDir, "vela_proactive.json"))
        ownerMemoryStore = OwnerMemoryStore(File(filesDir, "vela_owner_memory.json"))
        secondaryEngine = SecondaryDisplayEngine(this)
        controller = AgentController(
            context = this,
            preferredChannelProvider = { ownerMemoryStore.profile.value.preferredChannel },
            secondaryEngine = secondaryEngine,
        )
        secondaryEngine.bindControllerHooks(
            onDisplayLost = { reason -> controller.interruptPhoneOperation(reason) },
            runner = { goal, targetPackage, onStep ->
                controller.executeSecondaryTask(goal, targetPackage, onStep)
            },
        )
        proactiveHub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(filesDir, "vela_proactive_dedup.json")),
        )
        runCatching { ProactiveRuntime.start(this) }
    }
}
