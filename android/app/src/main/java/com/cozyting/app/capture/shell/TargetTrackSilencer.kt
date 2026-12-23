package com.cozyting.app.capture.shell

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeShaper
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock

/** Only the UID already authorized for the secondary mix is eligible. */
internal object TargetTrackFilter {
    fun accepts(target: Int, owner: Int, usage: Int): Boolean =
        target >= 0 && target == owner && (usage == AudioAttributes.USAGE_MEDIA ||
            usage == AudioAttributes.USAGE_GAME || usage == AudioAttributes.USAGE_UNKNOWN)
}

/**
 * Apply an independent gain envelope to the local playback side of a secondary
 * mix. Do not change the app's volume, STREAM_MUSIC, or any other player's gain.
 * The curve returns to unity by itself if the helper disappears without cleanup.
 */
internal class TargetTrackSilencer(private val manager: AudioManager, private val uid: Int) {
    private val player = AudioPlaybackConfiguration::class.java
    private val owner = player.getMethod("getClientUid")
    private val playerId = player.getMethod("getPlayerInterfaceId")
    private val getProxy = player.getMethod("getPlayerProxy")
    private val apply = getProxy.returnType.getMethod(
        "applyVolumeShaper", VolumeShaper.Configuration::class.java, VolumeShaper.Operation::class.java
    )
    private val operation = Class.forName("android.media.VolumeShaper\$Operation\$Builder")
    private fun command(name: String): VolumeShaper.Operation {
        val builder = operation.getConstructor().newInstance()
        if (name == "terminate") operation.getMethod(name).invoke(builder)
        else operation.getMethod(name, Integer.TYPE, java.lang.Boolean.TYPE).invoke(builder, id, false)
        return operation.getMethod("build").invoke(builder) as VolumeShaper.Operation
    }

    // Keep clear of the small IDs used by Android for ducking and fade out.
    private val id = 0x43540000 or (android.os.Process.myPid() and 0xffff)
    private val terminate = command("terminate")
    private val renew = command("replace")
    private val reference = VolumeShaper.Configuration::class.java.getConstructor(Integer.TYPE).newInstance(id)
    private val curve = VolumeShaper.Configuration.Builder().also {
        it.javaClass.getMethod("setId", Integer.TYPE).invoke(it, id)
    }.setDuration(6000L).setCurve(floatArrayOf(0f, 0.99f, 1f), floatArrayOf(0f, 0f, 1f)).build()

    private data class Track(val proxy: Any, val at: Long)
    private val active = mutableMapOf<Int, Track>()
    private val thread = HandlerThread("cast-player-gain")
    private lateinit var handler: Handler
    private var closed = false
    private val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            if (configs != null) refresh(configs)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            runCatching { refresh(manager.activePlaybackConfigurations) }
            handler.postDelayed(this, 1500L)
        }
    }

    fun start() {
        require(uid >= 0)
        thread.start()
        handler = Handler(thread.looper)
        try {
            manager.registerAudioPlaybackCallback(callback, handler)
            refresh(manager.activePlaybackConfigurations)
            handler.postDelayed(tick, 1500L)
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    @Synchronized private fun refresh(list: List<AudioPlaybackConfiguration>) {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        val present = mutableSetOf<Int>()
        // Include paused tracks. Readers frequently resume an existing AudioTrack.
        for (config in list) {
            val client = runCatching { owner.invoke(config) as Int }.getOrNull() ?: continue
            if (!TargetTrackFilter.accepts(uid, client, config.audioAttributes.usage)) continue
            val key = runCatching { playerId.invoke(config) as Int }.getOrNull() ?: continue
            if (key < 0) continue
            present.add(key)
            val prior = active[key]
            if (prior != null && now - prior.at < 1400L) continue
            runCatching {
                val proxy = getProxy.invoke(config) ?: return@runCatching
                apply.invoke(proxy, curve, if (prior == null) VolumeShaper.Operation.PLAY else renew)
                active[key] = Track(proxy, now)
            }
        }
        (active.keys - present).forEach { key -> active.remove(key)?.let(::release) }
    }

    private fun release(track: Track) {
        runCatching { apply.invoke(track.proxy, reference, terminate) }
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        runCatching { manager.unregisterAudioPlaybackCallback(callback) }
        handler.removeCallbacksAndMessages(null)
        active.values.forEach(::release)
        active.clear()
        thread.quitSafely()
    }
}
