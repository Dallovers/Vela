package com.dallovers.phoneagent.proactive

/**
 * Owner settings for the v5 "dual-engine autonomous lookup" (Member B).
 *
 * [enabled] is the master switch for background autonomous lookup: scheduled web-announcement
 * fetching, read-only SMS inbox scanning and the secondary-display read-only recon all stay
 * quiet while it is off. [webLookupEnabled] and [reconApps] decide what is allowed once the
 * master switch is on; WeChat / QQ / DingTalk stay off by default so the recon can never clear
 * their origin unread badges.
 */
data class ReconConfig(
    val enabled: Boolean = false,
    val smsEnabled: Boolean = false,
    val webLookupEnabled: Boolean = true,
    val webSources: List<String> = emptyList(),
    val reconApps: Set<String> = DEFAULT_RECON_APPS,
) {
    companion object {
        /** The owner may pin at most five announcement pages to patrol. */
        const val MAX_WEB_SOURCES = 5

        /** Only 学习通 is allowed for background read-only recon by default. */
        val DEFAULT_RECON_APPS: Set<String> = setOf(ProactiveSignalPolicy.CHAOXING_PACKAGE)
    }
}
