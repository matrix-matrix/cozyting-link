package com.cozyting.app

/**
 * Duration of a continuous absence of a usable local network. Wall-clock changes,
 * silence, a missing receiver and a disconnected desktop never start this timer.
 * Check the old deadline before clearing it, including on the first callback
 * after deep sleep. All calls are serialized on CastService's main handler.
 */
internal class PhoneLanOutage {
    companion object { const val LIMIT_MS = 45_000L }
    enum class Step { ONLINE, WAIT, RETURN_LOCAL }
    private var lostAt: Long? = null
    val offline get() = lostAt != null
    fun clear() { lostAt = null }
    fun remaining(now: Long) = lostAt?.let { (LIMIT_MS - (now - it)).coerceIn(0L, LIMIT_MS) }
    fun observe(now: Long, connected: Boolean): Step {
        if (remaining(now) == 0L) return Step.RETURN_LOCAL
        if (connected) {
            clear()
            return Step.ONLINE
        }
        if (lostAt == null) lostAt = now
        return Step.WAIT
    }
}
