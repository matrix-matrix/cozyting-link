package com.cozyting.app.cast

/** One user-started cast. Its right to restore the helper is never persisted. */
internal class VolumeKeyCastSession(
    private val read: () -> Boolean?,
    private val write: (Boolean) -> Change,
    private val manualAction: () -> Long,
) {
    enum class Change { UNCHANGED, WRITTEN, FAILED }
    private enum class Phase { WAITING, TEMPORARY, LEAVE_ALONE, CLOSED }
    private val revision = manualAction()
    private var phase = if (read() == false) Phase.WAITING else Phase.LEAVE_ALONE

    /** Observe the component, not the global flag shared by all accessibility services. */
    @Synchronized fun onSettingChanged() {
        if (phase == Phase.CLOSED || phase == Phase.LEAVE_ALONE) return
        if (manualAction() != revision || read() != (phase == Phase.TEMPORARY)) {
            phase = Phase.LEAVE_ALONE
        }
    }

    @Synchronized fun isTemporary() = phase == Phase.TEMPORARY && manualAction() == revision

    /** Run once, when a real receiver starts streaming. Never retry on a later tick. */
    @Synchronized fun onStreaming(stillRequested: Boolean): Boolean {
        if (phase != Phase.WAITING) return true
        phase = Phase.LEAVE_ALONE
        if (!stillRequested || revision != manualAction() || read() != false) return true
        return when (write(true)) {
            Change.UNCHANGED -> true
            Change.FAILED -> false
            Change.WRITTEN -> {
                if (read() == true) {
                    phase = Phase.TEMPORARY
                    true
                } else false
            }
        }
    }

    @Synchronized fun finish(): Boolean {
        val restore = phase == Phase.TEMPORARY && manualAction() == revision
        phase = Phase.CLOSED
        if (!restore) return true
        return when (read()) {
            false -> true
            null -> false
            true -> write(false) != Change.FAILED && read() == false
        }
    }
}
