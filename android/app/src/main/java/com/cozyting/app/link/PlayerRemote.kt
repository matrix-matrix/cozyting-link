package com.cozyting.app.link

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.cozyting.app.CastService
import com.cozyting.app.NowPlayingNotificationListener
import com.cozyting.app.capture.CaptureScopeMode
import org.json.JSONObject

// The cast and its source player have independent lifetimes. Never use the
// transport's paused flag, the mixer or the media title to paint these keys.
internal class PlayerTarget<T> {
    private var current: T? = null
    var serial = 0
        private set

    fun select(states: List<Pair<T, String>>): Pair<T, String>? {
        val choice = states.firstOrNull { it.second == "playing" }
            ?: states.firstOrNull { it.first == current && it.second == "paused" }
            ?: states.firstOrNull { it.second == "paused" }
        if (current != choice?.first) {
            current = choice?.first
            serial = if (serial == Int.MAX_VALUE) 1 else serial + 1
        }
        return choice
    }

    fun command(key: String, expected: Int, state: String): String? {
        if (current == null || (expected != 0 && expected != serial)) return null
        return when (key) {
            "toggle" -> if (state == "playing") "pause" else "play"
            "pause" -> key.takeIf { state == "playing" }
            "play" -> key.takeIf { state == "paused" }
            "prev", "next" -> key
            else -> null
        }
    }
}

internal class PlayerRemote(private val context: Context) {
    private val target = PlayerTarget<MediaSession.Token>()

    private fun resolve(): Pair<MediaController, String>? {
        val single = CastService.running.get() && !DeskLink.btLive &&
            CastService.activeScopeMode == CaptureScopeMode.SINGLE_APP
        val players = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, NowPlayingNotificationListener::class.java))
                .filter { it.packageName != context.packageName && (!single || it.packageName == CastService.targetPackage) }
        }.getOrDefault(emptyList())
        val states = players.mapNotNull { player ->
            runCatching {
                val state = when (player.playbackState?.state) {
                    PlaybackState.STATE_PLAYING -> "playing"
                    PlaybackState.STATE_PAUSED -> "paused"
                    else -> return@runCatching null
                }
                player.sessionToken to state
            }.getOrNull()
        }
        val (token, state) = target.select(states) ?: return null
        return players.firstOrNull { it.sessionToken == token }?.let { it to state }
    }

    fun fill(packet: JSONObject, authorized: Boolean) {
        if (!authorized) {
            target.select(emptyList())
            return
        }
        val result = resolve()
        packet.put("mediaState", result?.second ?: "idle").put("mediaSerial", target.serial)
    }

    fun perform(packet: JSONObject, beforeSend: () -> Unit) {
        val (player, state) = resolve() ?: return
        val action = target.command(packet.optString("key"), packet.optInt("mediaSerial"), state) ?: return
        runCatching {
            beforeSend()
            val keys = player.transportControls
            when (action) {
                "next" -> keys.skipToNext()
                "prev" -> keys.skipToPrevious()
                "pause" -> keys.pause()
                "play" -> keys.play()
            }
        }
    }
}
