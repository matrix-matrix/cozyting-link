package com.cozyting.app

/** A reconnect may resume a previously authorized relay, never turn it into a direct cast. */
internal enum class RelayRecovery {
    WAIT, REJOIN, DONE, END;

    companion object {
        fun next(elapsed: Long, previous: String, host: Boolean, accepting: Boolean,
                 current: String, requested: Boolean): RelayRecovery = when {
            host && accepting && previous.isNotBlank() && previous == current -> DONE
            elapsed >= 15_000L -> END
            !host -> WAIT
            previous.isBlank() || current != previous -> END
            requested -> WAIT
            else -> REJOIN
        }
    }
}
