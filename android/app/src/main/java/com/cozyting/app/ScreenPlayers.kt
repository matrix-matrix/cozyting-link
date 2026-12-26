package com.cozyting.app

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.AudioAttributes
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

    // Keep the reference local. Rotate a short-lived serial if the selected
    // player, classification, or cast changes between a heartbeat and a press.
    private var advertised: MediaSession.Token? = null
    private var serial = 0
    private var advertisedKind = "none"
    private var advertisedRoute = ""

    private fun candidate(bluetooth: Boolean): Pair<MediaController, String>? {
        val choices = players(bluetooth).mapNotNull { player ->
            runCatching {
                if (player.playbackState?.state != PlaybackState.STATE_PLAYING) return@runCatching null
                val content = player.playbackInfo?.audioAttributes?.contentType
                val kind = ScreenTracks.kind(player.packageName,
                    content == AudioAttributes.CONTENT_TYPE_SPEECH,
                    content == AudioAttributes.CONTENT_TYPE_MUSIC,
                    player.metadata?.getString(MediaMetadata.METADATA_KEY_GENRE)
                        ?.contains(Regex("audiobook|audio book|有声书|有声小说|听书", RegexOption.IGNORE_CASE)) == true)
                player to kind
            }.getOrNull()
        }
        return ScreenTracks.index(choices.map { it.second })?.let { choices[it] }
    }

    fun trackState(current: String, bluetooth: Boolean): Pair<String,Int> {
        val pick = if (current.isBlank()) null else candidate(bluetooth)
        val kind = pick?.second ?: "none"
        if (advertised != pick?.first?.sessionToken || kind != advertisedKind || advertisedRoute != current) {
            advertised = pick?.first?.sessionToken
            advertisedKind = kind
            advertisedRoute = current
            serial = if (serial == Int.MAX_VALUE) 1 else serial + 1
        }
        return kind to serial
    }

    fun skip(key: Int, bluetooth: Boolean, skipBooks: Boolean, current: String, expected: Int): Boolean {
        if (key !in 3..4 || current.isBlank() || heldIn(current).isNotEmpty() ||
            context.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return false
        val (player, kind) = candidate(bluetooth) ?: return false
        if (expected != -1 && (expected != serial || current != advertisedRoute ||
                kind != advertisedKind || player.sessionToken != advertised)) return false
        if (!ScreenTracks.allowed(kind,skipBooks)) return false
        return runCatching {
            val state = player.playbackState ?: return false
            val mask = if (key == 4) PlaybackState.ACTION_SKIP_TO_NEXT else PlaybackState.ACTION_SKIP_TO_PREVIOUS
            if (state.state != PlaybackState.STATE_PLAYING || state.actions and mask == 0L) return false
            if (key == 4) player.transportControls.skipToNext() else player.transportControls.skipToPrevious()
            Log.i("LinkScreen","skip direction=$key kind=$kind")
            true
        }.getOrDefault(false)
    }

    // Some displays always send key-pause even on the second tap. Only a hold
    // we still own may turn that second edge into a play command.
    fun direct(key: Int, current: String) {
        val now = SystemClock.elapsedRealtime()
        if (key !in 1..4 || now-lastKey < 420) return
        lastKey = now
        if (key == 3 || key == 4) {
            // Direct casting has one endpoint. Dual-source preferences do not apply.
            skip(key, false, false, current, -1)
            return
        }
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
