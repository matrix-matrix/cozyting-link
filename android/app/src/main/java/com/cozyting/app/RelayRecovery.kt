package com.cozyting.app

/** Never convert an interrupted mix into a second direct sender. The Windows
 * peer also validates the room set before it accepts any resumed audio. */
internal enum class RelayRecovery {
    WAIT, REJOIN, DONE, END;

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
