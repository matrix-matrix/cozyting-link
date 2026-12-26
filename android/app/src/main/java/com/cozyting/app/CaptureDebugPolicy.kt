package com.cozyting.app

/**
 * Cast-local decisions only. Only the owner of a confirmed temporary enable
 * can learn from a release. Losing a LAN is never evidence of an ADB problem.
 * All calls are serialized under CastService.debugLock.
 */
internal class CaptureDebugPolicy(knownDependency: Boolean = false) {
    enum class Restart { ALREADY_ON, REOPEN_ONCE, WAIT_FOR_NETWORK, ASK_USER }
    var keepUntilStop = knownDependency
        private set
    private var closedAt: Long? = null
    private var networkChanged = false
    private var automaticAttempt = false
    private var interrupted = false
    val canReopen get() = !networkChanged && !interrupted && automaticAttempt
    var learned = false
        private set

    fun releasedByLink(now: Long) {
        if (!networkChanged && !interrupted) closedAt = now
    }
    fun networkTransition() {
        networkChanged = true
        closedAt = null
    }
    fun externalOff() {
        interrupted = true
        closedAt = null
    }

    fun restart(now: Long, online: Boolean, enabled: Boolean, optedIn: Boolean, mayWrite: Boolean,
                disconnected: Boolean): Restart {
        if (!online) {
            networkTransition()
            return Restart.WAIT_FOR_NETWORK
        }
        if (enabled) return Restart.ALREADY_ON
        // A network change may require new system consent. Never open that
        // dialog in response to a reconnect or override a manual switch-off.
        if (!optedIn || !mayWrite || interrupted || networkChanged || automaticAttempt)
            return Restart.ASK_USER
        val since = closedAt?.let { now - it }
        closedAt = null
        automaticAttempt = true
        if (disconnected && since != null && since in 0L..1_500L) {
            learned = true
            keepUntilStop = true
        }
        return Restart.REOPEN_ONCE
    }

    companion object {
        const val PARK_AFTER_MS = 45_000L
        fun shouldPark(awayMs: Long, offline: Boolean, parked: Boolean) =
            offline && !parked && awayMs >= PARK_AFTER_MS
    }
}
