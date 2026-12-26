package com.cozyting.app.capture.shell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.SystemClock
import com.cozyting.app.CaptureHealth.Input
import java.util.concurrent.atomic.AtomicBoolean

/** No package names, titles, policy text or audio leave this local probe. */
internal class PlaybackHint {
    private val busy = AtomicBoolean()
    @Volatile private var generation = 0L
    @Volatile private var effective = 0L to Input.UNKNOWN
    private var clients = emptySet<Int>()
    private var nextRead = 0L

    fun reset() {
        generation++
        clients = emptySet()
        nextRead = 0
        effective = generation to Input.UNKNOWN
    }

    // Called on the helper control thread only while input is quiet.
    fun read(context: Context, target: Int): Input = runCatching {
        val am = context.getSystemService(AudioManager::class.java)
        val active = am.activePlaybackConfigurations.filter { c ->
            val attr = c.audioAttributes
            attr.usage in setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN) &&
                c.javaClass.getMethod("getPlayerState").invoke(c) == 2 &&
                (target < 0 || c.javaClass.getMethod("getClientUid").invoke(c) == target)
        }
        val ids = active.map {
            runCatching { it.javaClass.getMethod("getPlayerInterfaceId").invoke(it) as Int }.getOrDefault(it.hashCode())
        }.toSet()
        if (clients != ids) {
            reset()
            clients = ids
        }
        if (active.isEmpty()) return Input.IDLE
        if (active.all { it.audioAttributes.allowedCapturePolicy != AudioAttributes.ALLOW_CAPTURE_BY_ALL })
            return Input.LIMITED
        // AAudio may omit the effective capture flag in its Java configuration.
        // Only inspect active port attributes on sustained silence. Never stall
        // a heartbeat or the PCM pump waiting on the system policy service.
        val now = SystemClock.elapsedRealtime()
        if (now >= nextRead && busy.compareAndSet(false, true)) {
            val gen = generation
            nextRead = now + 20_000L
            Thread({
                try {
                    val value = runCatching {
                        val proc = ProcessBuilder("/system/bin/dumpsys", "-t", "1", "media.audio_policy")
                            .redirectErrorStream(true).start()
                        try {
                            proc.inputStream.bufferedReader().useLines {
                                PlaybackPolicy.inspect(it.take(45_000), target)
                            }
                        } finally { proc.destroy() }
                    }.getOrDefault(Input.UNKNOWN)
                    if (generation == gen) effective = gen to value
                } finally { busy.set(false) }
            }, "playback-policy").start()
        }
        // Stale Java playback records alone do not imply active playback.
        effective.takeIf { it.first == generation }?.second ?: Input.UNKNOWN
    }.getOrDefault(Input.UNKNOWN)
}
