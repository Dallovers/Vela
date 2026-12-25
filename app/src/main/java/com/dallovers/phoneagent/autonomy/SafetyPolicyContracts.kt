package com.dallovers.phoneagent.autonomy

/**
 * Pure-JVM contracts for the execution-time safety gate.
 * No Android imports here: this file must compile and run in testDebugUnitTest.
 */
enum class ActionKind(val wireName: String) {
    SEND_MESSAGE("send_message"),
    PAYMENT("payment"),
    DELETE_DATA("delete_data"),
    SUBMIT_FORM("submit_form"),
    OPEN_APP("open_app"),
    READ_CONTENT("read_content"),
    OTHER("other"),
    ;

    companion object {
        val HIGH_RISK: Set<ActionKind> = setOf(SEND_MESSAGE, PAYMENT, DELETE_DATA, SUBMIT_FORM)
        fun fromWire(value: String?): ActionKind =
            entries.firstOrNull { it.wireName == value } ?: OTHER
    }
}

/** One concrete action about to be executed by Member A's executor. */
data class ActionRequest(
    val kind: ActionKind,
    val targetApp: String = "",
    val targetPackage: String = "",
    val summary: String = "",
    val urgent: Boolean = false,
    val onSecondary: Boolean = false,
    /** Originating tool key, optional and backward compatible; used by the read-only recon sandbox. */
    val toolName: String = "",
)

/** Runtime facts supplied by the caller (A / D). Kept data-only for JVM tests. */
data class RuntimeContext(
    val nowMillis: Long = System.currentTimeMillis(),
    val fullscreenMedia: Boolean = false,
    val secondaryReady: Boolean = false,
    /** Hard read-only recon sandbox: no writes, no inputs, no out-of-whitelist apps. */
    val readOnlyRecon: Boolean = false,
    /** Packages allowed to be opened/read while [readOnlyRecon] is active. */
    val reconAllowedPackages: Set<String> = emptySet(),
)

enum class Verdict(val wireName: String) {
    ALLOW_SILENT("allow_silent"),
    ALLOW("allow"),
    REQUIRE_CONFIRM("require_confirm"),
    BLOCK("block"),
    ;

    val mustAsk: Boolean get() = this == REQUIRE_CONFIRM || this == BLOCK
}

data class SafetyVerdict(
    val verdict: Verdict,
    val reason: String,
    val ruleId: String = "",
) {
    val mustAsk: Boolean get() = verdict.mustAsk
}

/** Disturbance decision for a proposal that has not been approved yet. */
enum class DisturbanceDecision {
    NORMAL,
    SILENT_ARCHIVE,
}

/** File operations gated by evaluateFileAccess. */
enum class FileOperation {
    READ, CREATE, MODIFY, DELETE,
}
