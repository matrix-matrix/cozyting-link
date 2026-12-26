package com.cozyting.app

/**
 * One instance per cast. Only the scoped Android adapter is allowed to write the
 * switch. An ordinary restart and a failure immediately after our own release
 * are different events. Neither grants an unbounded right to reopen debugging.
 */
internal class CaptureDebugPolicy {
    enum class Step { USE_ENABLED, REOPEN, REOPEN_AND_HOLD, WAIT_FOR_LAN, RETURN_LOCAL }
    data class Signals(
        val online: Boolean,
        val enabled: Boolean?,
        val optedIn: Boolean,
        val mayWrite: Boolean,
        val developerEnabled: Boolean,
        val usbAllowed: Boolean?,
    )

    private var lastRelease: Long? = null
    private var ordinaryUsed = false
    private var dependencyUsed = false
    private var usbWasAllowed = false
    private var sawEnabled = false
    private var externallyDisabled = false
    private var leftNetwork = false

    /** Observe ownership for the entire session, including gaps between leases. */
    fun observe(s: Signals) {
        if (!s.online) networkTransition()
        if (!s.developerEnabled || s.enabled == null ||
            (usbWasAllowed && s.usbAllowed != true) || (sawEnabled && s.enabled == false)) {
            externallyDisabled = true
            lastRelease = null
        }
        if (s.usbAllowed == true) usbWasAllowed = true
        sawEnabled = s.enabled == true
    }

    fun networkTransition() {
        leftNetwork = true
        lastRelease = null
    }

    /** Called under the same lock as observe(), after a verified on -> off. */
    fun releasedByLink(now: Long, healthy: Boolean) {
        sawEnabled = false
        lastRelease = if (healthy && !externallyDisabled && !leftNetwork) now else null
    }

    private fun barrier(s: Signals): Step? {
        observe(s)
        if (!s.online) return Step.WAIT_FOR_LAN
        if (externallyDisabled) return Step.RETURN_LOCAL
        if (s.enabled == true) return Step.USE_ENABLED
        if (leftNetwork || !s.optedIn || !s.mayWrite) return Step.RETURN_LOCAL
        return null
    }

    fun onHelperExit(now: Long, s: Signals): Step {
        barrier(s)?.let { return it }
        val since = lastRelease?.let { now - it }
        lastRelease = null
        return when {
            dependencyUsed -> Step.RETURN_LOCAL
            since != null && since in 0..DEPENDENCY_WINDOW_MS -> {
                dependencyUsed = true
                Step.REOPEN_AND_HOLD
            }
            ordinaryUsed -> Step.RETURN_LOCAL
            else -> {
                ordinaryUsed = true
                Step.REOPEN
            }
        }
    }

    /** Re-check external changes after the worker's delay. Do not spend a second attempt. */
    fun confirm(planned: Step, s: Signals): Step {
        require(planned == Step.REOPEN || planned == Step.REOPEN_AND_HOLD)
        return barrier(s) ?: planned
    }

    fun canReuseAfterNetwork(s: Signals) = barrier(s) == Step.USE_ENABLED

    private companion object { const val DEPENDENCY_WINDOW_MS = 1500L }
}
