package com.dallovers.phoneagent

import android.app.Application
import com.dallovers.phoneagent.autonomy.AttachmentMatcher
import com.dallovers.phoneagent.autonomy.MemoryPromptBridge
import com.dallovers.phoneagent.autonomy.RuntimeContext
import com.dallovers.phoneagent.autonomy.SignalToProposalEngine
import com.dallovers.phoneagent.autonomy.WorkspaceAttachmentIndex
import com.dallovers.phoneagent.memory.OwnerMemoryStore
import com.dallovers.phoneagent.proactive.ProactiveRuntime
import com.dallovers.phoneagent.proactive.ProactiveSignalHub
import com.dallovers.phoneagent.proactive.ProactiveSignalPolicy
import com.dallovers.phoneagent.proactive.ProactiveStore
import com.dallovers.phoneagent.proactive.SignalDedupLedger
import com.dallovers.phoneagent.proactive.SignalProposalEngine
import com.dallovers.phoneagent.proactive.SignalSource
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
    lateinit var autonomyEngine: SignalToProposalEngine
        private set

    override fun onCreate() {
        super.onCreate()
        proactiveStore = ProactiveStore(File(filesDir, "vela_proactive.json"))
        ownerMemoryStore = OwnerMemoryStore(File(filesDir, "vela_owner_memory.json"))
        MemoryPromptBridge.install { ownerMemoryStore.profile.value }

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

        autonomyEngine = SignalToProposalEngine(
            attachmentMatcher = AttachmentMatcher(WorkspaceAttachmentIndex(this)),
            store = proactiveStore,
        )
        proactiveHub = ProactiveSignalHub(
            store = proactiveStore,
            ledger = SignalDedupLedger(File(filesDir, "vela_proactive_dedup.json")),
            engine = SignalProposalEngine { signal, _ ->
                val runtime = RuntimeContext(
                    nowMillis = System.currentTimeMillis(),
                    secondaryReady = secondaryEngine.currentStatus().available,
                )
                val proposal = autonomyEngine.propose(signal, ownerMemoryStore.profile.value, runtime)
                val friendlySource = when (signal.source) {
                    SignalSource.NOTIFICATION -> "${ProactiveSignalPolicy.appLabel(signal.sourceApp)} · 通知"
                    SignalSource.SCREENSHOT -> "截屏识别"
                    SignalSource.SCHEDULE -> "定时巡检"
                    SignalSource.FILE_CHANGE -> "文件变动"
                    SignalSource.MANUAL -> signal.source.label
                }
                proposal.copy(sourceLabel = friendlySource)
            },
        )
        runCatching { ProactiveRuntime.start(this) }
    }
}
