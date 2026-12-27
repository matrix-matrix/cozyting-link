package com.cozyting.app

import com.cozyting.app.capture.shell.ShellCaptureProtocol

/**
 * One policy per cast. Eligibility depends on the wireless switch, its owner
 * and the current Android restrictions. USB mode is not a wireless permission.
 * All calls are serialized by WirelessCaptureSession.
 */
internal class CaptureDebugPolicy {
    enum class Step { USE_ENABLED, REOPEN, REOPEN_AND_HOLD, WAIT_FOR_LAN, RETURN_LOCAL }
    enum class Block { SYSTEM, UNKNOWN_SWITCH, EXTERNAL_OFF, NEW_NETWORK, OPT_OUT, NO_PERMISSION, RETRY_LIMIT }
    data class Signals(
        val online: Boolean,
        val enabled: Boolean?,
        val optedIn: Boolean,
        val mayWrite: Boolean,
        val developerEnabled: Boolean,
        val systemAllowsDebug: Boolean,
    ) {
        val allowed get() = developerEnabled && systemAllowsDebug
    }

    private var lastRelease: Long? = null
    private var ordinaryUsed = false
    private var dependencyUsed = false
    private var sawEnabled = false
    private var inhibitWrites: Block? = null
    var block: Block? = null
        private set

    private fun inhibit(reason: Block) {
        if (inhibitWrites == null) inhibitWrites = reason
        lastRelease = null
    }

    /** Observe ownership for the entire session, including gaps between leases. */
    fun observe(s: Signals) {
        if (!s.online) networkTransition()
        when {
            !s.allowed -> inhibit(Block.SYSTEM)
            s.enabled == null -> inhibit(Block.UNKNOWN_SWITCH)
            sawEnabled && !s.enabled -> inhibit(Block.EXTERNAL_OFF)
        }
        sawEnabled = s.enabled == true
    }

    fun networkTransition() = inhibit(Block.NEW_NETWORK)

    /** Called only after a verified on -> off by this cast, before our own observer runs. */
    fun releasedByLink(now: Long, healthy: Boolean) {
        sawEnabled = false
        lastRelease = if (healthy && inhibitWrites == null) now else null
    }

    private fun stop(reason: Block): Step {
        block = reason
        return Step.RETURN_LOCAL
    }

    private fun barrier(s: Signals): Step? {
        block = null
        observe(s)
        if (!s.online) return Step.WAIT_FOR_LAN
        if (!s.allowed) return stop(Block.SYSTEM)
        if (s.enabled == null) return stop(Block.UNKNOWN_SWITCH)
        // Reuse needs no write privilege. A manual re-enable stays user-owned.
        if (s.enabled) return Step.USE_ENABLED
        inhibitWrites?.let { return stop(it) }
        if (!s.optedIn) return stop(Block.OPT_OUT)
        if (!s.mayWrite) return stop(Block.NO_PERMISSION)
        return null
    }

    fun onHelperExit(now: Long, s: Signals): Step {
        barrier(s)?.let { return it }
        val since = lastRelease?.let { now - it }
        lastRelease = null
        return when {
            dependencyUsed -> stop(Block.RETRY_LIMIT)
            since != null && since in 0..DEPENDENCY_WINDOW_MS -> {
                dependencyUsed = true
                Step.REOPEN_AND_HOLD
            }
            ordinaryUsed -> stop(Block.RETRY_LIMIT)
            else -> {
                ordinaryUsed = true
                Step.REOPEN
            }
        }
    }

    /** Re-arm only after a recovered helper has continued producing frames and
     * heartbeats beyond the transport's rate-limit window. Never re-arm a hold. */
    fun verifiedProgress(now: Long) {
        val release = lastRelease ?: return
        if (now - release >= STABLE_MS && !dependencyUsed) ordinaryUsed = false
    }

    fun confirm(planned: Step, s: Signals): Step {
        require(planned == Step.REOPEN || planned == Step.REOPEN_AND_HOLD)
        return barrier(s) ?: planned
    }

    fun canReuseAfterNetwork(s: Signals) = barrier(s) == Step.USE_ENABLED

    companion object {
        private const val DEPENDENCY_WINDOW_MS = 1500L
        const val STABLE_MS = ShellCaptureProtocol.AUTO_RESPAWN_WINDOW_MS
    }
}
