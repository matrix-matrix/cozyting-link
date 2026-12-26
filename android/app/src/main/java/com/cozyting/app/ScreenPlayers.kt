package com.cozyting.app

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.cozyting.app.capture.CaptureScopeMode

/** Tracks only players this live group actually asked to pause. The token, item
 * identity and callbacks are local, never serialized or retained across casts. */
internal class ScreenPlayers(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val holds = linkedMapOf<MediaSession.Token,Held>()
    private var route = ""
    private var press = ""
    private var since = 0L
    private var lastKey = -1000L

    private fun MediaController.item(): String? = metadata?.let {
        it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf(String::isNotBlank)
            ?: it.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString()
    }
    private inner class Held(val player: MediaController, val item: String?) : MediaController.Callback() {
        var confirmed = false
        fun discard() {
            if (holds[player.sessionToken] === this) {
                holds.remove(player.sessionToken)
                runCatching { player.unregisterCallback(this) }
            }
        }
        override fun onSessionDestroyed() = discard()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            when (state?.state) {
                PlaybackState.STATE_PAUSED -> confirmed = true
                PlaybackState.STATE_PLAYING -> if (confirmed) discard()
                PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR, PlaybackState.STATE_NONE -> discard()
            }
        }
    }

    fun reset() {
        holds.values.toList().forEach { it.discard() }
        press = ""
        route = ""
    }
    fun heldIn(current: String): String {
        if (current.isBlank() || route != current || SystemClock.elapsedRealtime()-since > 30*60_000L) reset()
        return press.takeIf { holds.isNotEmpty() }.orEmpty()
    }

    private fun players(bluetooth: Boolean): List<MediaController> {
        val service = context.getSystemService(MediaSessionManager::class.java)
        val access = ComponentName(context,NowPlayingNotificationListener::class.java)
        val single = !bluetooth && CastService.activeScopeMode == CaptureScopeMode.SINGLE_APP
        return runCatching {
            service.getActiveSessions(access).filter {
                it.packageName != context.packageName && (!single || it.packageName == CastService.targetPackage) &&
                    it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
            }.distinctBy { it.sessionToken }
        }.getOrDefault(emptyList())
    }

    // Some displays always send key-pause even on the second tap. Only a hold
    // we still own may turn that second edge into a play command.
    fun direct(key: Int, current: String) {
        val now = SystemClock.elapsedRealtime()
        if (key !in 1..2 || now-lastKey < 420) return
        lastKey = now
        val held = heldIn(current)
        if (held.isNotEmpty()) apply(current,held,true,false)
        else if (key == 1) apply(current,now.toString(),false,false)
    }

    fun apply(current: String, id: String, resume: Boolean, bluetooth: Boolean): Int {
        if (current.isBlank() || id.isBlank()) return 0
        val held = heldIn(current)
        if (resume && held != id) return 0
        if (!resume && held == id) return holds.size
        val playing = players(bluetooth)
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.mode != AudioManager.MODE_NORMAL) { reset(); return 0 }
        if (resume) {
            val prior = holds.toMap()
            reset()
            var count = 0
            for (player in playing) {
                val old = prior[player.sessionToken] ?: continue
                runCatching {
                    if (player.playbackState?.state == PlaybackState.STATE_PAUSED && old.item == player.item()) {
                        player.transportControls.play()
                        count++
                    }
                }
            }
            Log.i("LinkScreen","resume requests=$count")
            return count
        }
        reset()
        route = current
        press = id
        since = SystemClock.elapsedRealtime()
        for (player in playing) {
            runCatching {
                val state = player.playbackState ?: return@runCatching
                if (state.state != PlaybackState.STATE_PLAYING ||
                    state.actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) == 0L) return@runCatching
                val entry = Held(player,player.item())
                holds[player.sessionToken] = entry
                player.registerCallback(entry,main)
                player.transportControls.pause()
                main.postDelayed({
                    if (holds[player.sessionToken] === entry &&
                        runCatching { player.playbackState?.state }.getOrNull() != PlaybackState.STATE_PAUSED) entry.discard()
                },1200)
            }.onFailure { holds[player.sessionToken]?.discard() }
        }
        Log.i("LinkScreen","pause requests=" + holds.size)
        return holds.size
    }
}
