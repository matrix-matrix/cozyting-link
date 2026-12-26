package com.cozyting.app

internal object DebugWindow {
    /** Silent PCM is valid startup progress, even while the player is paused. */
    fun release(elapsed: Long, heartbeat: Boolean, frames: Boolean) =
        elapsed >= 8000 || (elapsed >= 2500 && heartbeat && frames)
}
