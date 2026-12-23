package com.cozyting.app.capture

/** Per-UID, per-selection probe. A quiet PCM block alone is never a failure.
 * A physical speaker route is direct evidence. If a ROM hides the device ID,
 * require both an active player and a playing session with no audio captured
 * since the current selection. Never retry in a loop. */
internal class SmartMuteProbe(val uid: Int, private val allowSessionHint: Boolean) {
    enum class Route { SPEAKER, REMOTE, ACTIVE, IDLE, UNKNOWN }
    @Volatile var heard = false
    private var last: Route? = null
    private var first = 0L
    private var lastAt = 0L
    private var sent = false

    fun shouldRetry(route: Route, sessionPlaying: Boolean?, nowMs: Long): Boolean {
        if (sent) return false
        val evidence = when {
            // Flyme can keep a retired AudioTrack marked "started" after a
            // chapter change. Don't retarget a paused session or a working mix.
            route == Route.SPEAKER && sessionPlaying != false && !heard -> route
            !heard && allowSessionHint && sessionPlaying == true &&
                (route == Route.ACTIVE || route == Route.UNKNOWN) -> route
            else -> null
        }
        if (last != evidence || nowMs - lastAt !in 0..1500) first = nowMs
        last = evidence
        lastAt = nowMs
        if (evidence == null) return false
        val threshold = if (evidence == Route.SPEAKER) 350L else 4000L
        sent = nowMs - first >= threshold
        return sent
    }
}
