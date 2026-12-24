package com.cozyting.app

/**
 * One per cast, never persisted. Only a confirmed off-to-on change made by
 * this session gives it permission to restore the switch at teardown.
 */
internal class WirelessDebugSession(
    private val read: () -> Boolean?,
    private val write: (Boolean) -> WirelessDebugControl.Result,
) {
    private var started = false
    private var ownsSwitch = false
    private var closed = false

    @Synchronized
    fun isTemporary(): Boolean = ownsSwitch && !closed

    @Synchronized
    fun begin(): WirelessDebugControl.Result {
        check(!closed)
        if (started) return WirelessDebugControl.Result.SUBMITTED
        started = true
        // Re-read after the activity-to-service handoff. A manual enable
        // during that interval must be treated as an already-enabled switch.
        when (read()) {
            true -> return WirelessDebugControl.Result.SUBMITTED
            null -> return WirelessDebugControl.Result.USE_SETTINGS
            false -> Unit
        }
        val result = write(true)
        ownsSwitch = result == WirelessDebugControl.Result.SUBMITTED && read() == true
        return result
    }

    /** The user or Android turned it off. A later enable belongs to them. */
    @Synchronized
    fun onSettingChanged() {
        if (ownsSwitch && read() != true) ownsSwitch = false
    }

    @Synchronized
    fun finish(): Boolean {
        if (closed) return true
        closed = true
        if (!ownsSwitch) return true
        ownsSwitch = false
        return when (read()) {
            false -> true
            null -> false
            true -> write(false) == WirelessDebugControl.Result.SUBMITTED && read() == false
        }
    }
}
