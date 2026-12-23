package com.cozyting.app.cast

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.cozyting.app.R
import com.cozyting.app.ui.HardwareVolumeKeyController
import com.cozyting.app.ui.VolumeSafetyGuard
import org.json.JSONObject

internal object CastLevels {
    fun adjust(current: Int, direction: Int, step: Int = HardwareVolumeKeyController.DEFAULT_STEP_PERCENT): Int {
        val delta = when (direction) {
            AudioManager.ADJUST_RAISE -> step
            AudioManager.ADJUST_LOWER -> -step
            else -> 0
        }
        return (current + delta).coerceIn(0,100)
    }

    fun safe(current: Int, levels: Collection<Int>, request: Int, policy: VolumeSafetyGuard.Policy): Int {
        // Background keys cannot display the foreground high-volume confirmation.
        val wanted = request.coerceIn(0,100)
        if (!policy.enabled) return wanted
        val limit = policy.normalizedSafeLimit
        if (wanted > limit && (current <= limit || levels.any { it <= limit })) return limit
        return if (current > limit) minOf(wanted,current) else wanted
    }
}

/** Only active while an actual MiPlay receiver is streaming. No audio focus,
 * no transport controls, no capture of phone keys outside the cast session. */
internal class CastVolumeSession(
    private val context: Context,
    private val enabledForCast: () -> Boolean,
    private val commit: (Int,Int,Map<String,Int>) -> Int?,
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var session: MediaSession? = null
    private var provider: VolumeProvider? = null
    private var levels = emptyMap<String,Int>()
    private var lastRequest = 0L
    private var current = 0
    private var currentTrack: String? = null

    fun sync(stats: JSONObject, enabled: Boolean, fallback: Int) {
        val receivers=stats.optJSONArray("receivers")
        val fresh=linkedMapOf<String,Int>()
        if (enabled && receivers!=null) for (index in 0 until receivers.length()) {
            val r=receivers.optJSONObject(index) ?: continue
            val ip=r.optString("ip")
            if (ip.isBlank() || r.optString("phase")!="streaming") continue
            fresh[ip]=r.optInt("volume_now",-1).takeIf { it in 0..100 } ?: levels[ip] ?: fallback
        }
        if (fresh.isEmpty() || audio.mode != AudioManager.MODE_NORMAL) {
            release()
            return
        }
        if (session != null && levels.keys == fresh.keys && SystemClock.elapsedRealtime()-lastRequest < 1600) return
        levels=fresh
        val value=fallback.coerceIn(0,100)
        if (session == null) open(value) else publish(value)
    }

    private fun open(value: Int) {
        current=value
        val remote=object: VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE,100,value) {
            override fun onAdjustVolume(direction: Int) {
                main.post { if (provider===this) request(CastLevels.adjust(current,direction)) }
            }
            override fun onSetVolumeTo(volume: Int) {
                main.post { if (provider===this) request(volume.coerceIn(0,100)) }
            }
        }
        provider=remote
        val output=MediaSession(context,"CozyTingCast")
        session=output
        // Android delivers VolumeProvider events on the session callback's
        // handler. No transport actions are advertised by this session.
        output.setCallback(object : MediaSession.Callback() {},main)
        output.setPlaybackToRemote(remote)
        output.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE,context.getString(R.string.cast_remote_title)).build())
        output.setSessionActivity(android.app.PendingIntent.getActivity(context,83,
            android.content.Intent(context,com.cozyting.app.MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        output.isActive=true
        playback(PlaybackState.STATE_PLAYING)
        VolumeKeyAccessibilityService.attach(this)
    }

    private fun playback(state:Int) {
        session?.setPlaybackState(PlaybackState.Builder().setActions(0L)
            .setState(state,PlaybackState.PLAYBACK_POSITION_UNKNOWN,1f).build())
    }

    fun onSourcePlaying(token:String?) {
        if (currentTrack == token) return
        currentTrack=token
        if (token!=null && session!=null) {
            // A source resumed, or a different app took over the cast.
            // Buffering and playing are in the same Android priority group.
            playback(PlaybackState.STATE_PAUSED)
            playback(PlaybackState.STATE_PLAYING)
        }
    }

    val keyLevel get() = current

    fun acceptsKeys() = session != null && levels.isNotEmpty() && enabledForCast() &&
        audio.mode == AudioManager.MODE_NORMAL

    fun setFromKey(level: Int) = request(level.coerceIn(0, 100))

    private fun request(wanted: Int) {
        if (wanted == current || !acceptsKeys()) return
        val applied=commit(current,wanted,levels) ?: return
        localChange("",applied)
    }

    fun localChange(ip:String,level:Int,updated:Map<String,Int>?=null) {
        if (session==null) return
        lastRequest=SystemClock.elapsedRealtime()
        levels=if(ip.isEmpty()) updated ?: RoomBalance.plan(current,levels,level,
            com.cozyting.app.ui.PrefsCastSettingsStore(context).roomBalance).levels
        else levels.mapValues { (id, v) -> if (id==ip) level else v }
        if(ip.isEmpty()) publish(level)
    }

    private fun publish(value:Int) {
        if (current != value) {
            current=value
            provider?.setCurrentVolume(value)
        }
    }

    fun release() {
        VolumeKeyAccessibilityService.detach(this)
        val prior=session
        provider=null
        session=null
        levels=emptyMap()
        currentTrack=null
        lastRequest=0
        prior?.release()
    }
}
