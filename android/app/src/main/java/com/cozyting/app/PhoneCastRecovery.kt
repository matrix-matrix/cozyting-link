package com.cozyting.app

/**
 * A session can complete once. Routing, mute restoration, diagnostics and the
 * two visible status surfaces all use the same decision. Never parse UI text.
 */
internal enum class PhoneReturn(
    val trigger: String, val detail: Int, val pauseFirst: Boolean = false,
) {
    SWITCH_RESTORE("debug_cleanup_failed", R.string.wifi_debug_restore_failed),
    START_BLOCKED("capture_start_blocked", R.string.cast_debug_retry_detail),
    PAIRING_REJECTED("pairing_rejected", R.string.adb_pairing_rejected),
    LAN_TIMEOUT("lan_offline_limit", R.string.net_phone_local_detail),
    INPUT_LOST("capture_lost", R.string.capture_return_detail),
    DEBUG_UNAVAILABLE("debug_unavailable", R.string.capture_debug_return_detail),
    RECEIVERS_GONE("network_timeout", R.string.net_local, pauseFirst = true),
    TAKEN_OVER("receiver_takeover", R.string.net_local, pauseFirst = true),
    RELAY_ENDED("relay_ended", R.string.net_local, pauseFirst = true),
}

/** Main-looper state for one direct or mixed phone cast. Transport retries run
 * independently and only report a terminal failure to this coordinator. */
internal class PhoneCastRecovery {
    private val outage = PhoneLanOutage()
    @Volatile private var missingInput: PhoneReturn? = null
    @Volatile var ending: PhoneReturn? = null
        private set
    val waitingForLan get() = outage.offline
    val inputMissing get() = missingInput != null
    val inputFailure get() = missingInput ?: PhoneReturn.INPUT_LOST

    fun network(now: Long, online: Boolean): PhoneLanOutage.Step = outage.observe(now, online)
    fun remaining(now: Long) = requireNotNull(outage.remaining(now))

    /** A brief LAN loss gets the original session's remaining grace period.
     * A control socket drop alone does not authorize a debug switch change. */
    fun inputEnded(cause: PhoneReturn, online: Boolean, awaitingRelay: Boolean): PhoneReturn? {
        if (ending != null) return null
        missingInput = cause
        return if (!online || waitingForLan || awaitingRelay) null else cause
    }

    fun inputReady() { missingInput = null }

    fun beginReturn(cause: PhoneReturn): PhoneReturn? {
        if (ending != null) return null
        // A concurrent loss of input must never send a player pause on behalf of the relay.
        val reason = if (cause.pauseFirst) missingInput ?: cause else cause
        ending = reason
        return reason
    }
}
