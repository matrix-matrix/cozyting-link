package com.cozyting.app.cast

import java.util.UUID

/**
 * Applies only to the outgoing direct-cast stream, after capture metering.
 * The desktop owns the same setting when it is sending the mix. No phone
 * stream volume, receiver gain or persistent media mute receipt is touched.
 */
internal class SpeakerGate {
    @Volatile var id = ""
        private set
    @Volatile var muted = false
        private set
    private var silence = ByteArray(0)

    @Synchronized fun begin(silent: Boolean = false) {
        muted = silent
        id = UUID.randomUUID().toString()
    }

    @Synchronized fun set(session: String, value: Boolean): Boolean {
        if (session.isEmpty() || session != id) return false
        muted = value
        return true
    }

    @Synchronized fun end() {
        id = ""
        muted = false
    }

    fun output(samples: ByteArray, length: Int): ByteArray {
        if (!muted) return samples
        if (silence.size < length) silence = ByteArray(length)
        return silence
    }
}
