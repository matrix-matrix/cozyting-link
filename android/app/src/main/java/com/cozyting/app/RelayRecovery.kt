package com.cozyting.app

/** Never convert an interrupted mix into a second direct sender. The Windows
 * peer also validates the room set before it accepts any resumed audio. */
internal enum class RelayRecovery {
    WAIT, REJOIN, DONE, END;

    // A control-channel acknowledgement is not evidence that the capture
    // backend survived sleep. Check the input only after peer and room checks.
    inline fun withInputReady(ready: () -> Boolean): RelayRecovery = when (this) {
        REJOIN, DONE -> if (ready()) this else WAIT
        WAIT, END -> this
    }

    companion object {
        fun next(online: Boolean, samePeer:Boolean, permitted: Boolean, previous: String, current: String,
                 sameDevices: Boolean, receiving:Boolean, requestPending:Boolean, expired:Boolean): RelayRecovery = when {
            previous.isEmpty() || expired -> END
            !online -> WAIT
            !samePeer || !permitted || !sameDevices || previous!=current -> END
            receiving -> DONE
            requestPending -> WAIT
            else -> REJOIN
        }
    }
}
