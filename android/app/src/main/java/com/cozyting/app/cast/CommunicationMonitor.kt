package com.cozyting.app.cast

import android.media.AudioManager
import android.os.Build
import android.os.Handler

/** Observes only the system audio mode. No call, microphone or app data. */
internal class CommunicationMonitor(
    private val audio: AudioManager,
    private val main: Handler,
    private val enabled: () -> Boolean,
    private val observe: (Boolean) -> Unit,
) {
    private var detach: (() -> Unit)? = null
    private var inCall = false
    private val settle = Runnable { sample() }

    // The existing one-second service tick also covers API 29/30 and ROMs
    // that don't deliver a mode-change callback after the player has paused.
    fun tick() {
        if (!enabled()) { close(); return }
        if (detach == null && Build.VERSION.SDK_INT >= 31) {
            detach = runCatching { listen() }.getOrNull()
        }
        sample()
    }

    @androidx.annotation.RequiresApi(31)
    private fun listen(): () -> Unit {
        val listener = AudioManager.OnModeChangedListener { mode ->
            if (detach != null && enabled()) modeChanged(mode)
        }
        audio.addOnModeChangedListener({ main.post(it) }, listener)
        return { audio.removeOnModeChangedListener(listener) }
    }

    private fun sample() {
        if (enabled()) runCatching { audio.mode }.getOrNull()?.let { modeChanged(it) }
    }

    private fun modeChanged(mode: Int) {
        when (mode) {
            AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> {
                if (!inCall) main.removeCallbacks(settle)
                inCall = true
                observe(true)
            }
            AudioManager.MODE_NORMAL -> {
                val returning = inCall
                inCall = false
                observe(false)
                if (returning) {
                    main.postDelayed(settle, 100L)
                    main.postDelayed(settle, 450L)
                }
            }
        }
    }

    fun close() {
        main.removeCallbacks(settle)
        inCall = false
        val remove = detach
        detach = null
        if (remove != null) runCatching { remove() }
    }
}
