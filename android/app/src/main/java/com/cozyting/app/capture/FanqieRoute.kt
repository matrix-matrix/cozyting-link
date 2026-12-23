package com.cozyting.app.capture

/** Fanqie reuses AudioTracks opened on the speaker before a policy change.
 * A secondary mix can follow those tracks. The capture filter always remains
 * the resolved UID. Only the local mute strategy changes. */
internal class FanqieRoute private constructor(
    val renderLocally: Boolean,
    val muteTargetTracks: Boolean,
    val watch: Boolean,
    val legacyTrack: Boolean,
) {
    enum class Mode { SMART, ISOLATED, COMPAT }

    companion object {
        const val PLAY = "com.dragon.read.oversea.gp"
        private val readers = setOf("com.dragon.read", PLAY)

        fun resolve(
            pkg: String, engine: CaptureEngineMode, scope: CaptureScopeMode, keep: Boolean,
            previous: String = "", alreadyPlaying: Boolean = false,
            mode: Mode = Mode.SMART,
        ): FanqieRoute {
            // When a player takes focus from a reader it can have already opened
            // its own track on the speaker before the session event was delivered.
            val returningToLiveTrack = previous in readers && alreadyPlaying && pkg.isNotBlank()
            val eligible = engine == CaptureEngineMode.WIRELESS_DEBUG &&
                scope == CaptureScopeMode.SINGLE_APP && !keep && pkg.isNotBlank()
            val mirror = eligible && mode == Mode.COMPAT
            return FanqieRoute(keep, mirror, eligible && mode == Mode.SMART,
                pkg in readers || returningToLiveTrack)
        }
    }
}
