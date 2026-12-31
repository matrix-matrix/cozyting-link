package com.cozyting.app.cast

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.cozyting.app.CastService
import com.cozyting.app.R
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.packet
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.VolumeSafetyGuard

/** A speaker command belongs to one live route. It can never start casting or change STREAM_MUSIC. */
internal data class NoticeVolume(
    val owner: Owner,
    val session: String,
    val level: Int,
    val muted: Boolean,
) {
    enum class Owner { DIRECT, MIX, DESKTOP }
    private val key get() = "$owner/$session"

    fun shortcut(ctx: Context, command: Int): PendingIntent {
        // Intent identity includes the session. An already displayed old card cannot acquire a new target.
        val intent = Intent(ctx, RouteReceiver::class.java).setAction(ACTION)
            .setData(Uri.Builder().scheme("link-volume").authority(ctx.packageName)
                .appendPath(key).appendPath(command.toString()).build())
        return PendingIntent.getBroadcast(ctx, 700 + command, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    fun command(intent: Intent): Int? {
        if (intent.action != ACTION) return null
        val path = intent.data?.pathSegments ?: return null
        if (path.size != 2 || path[0] != key) return null
        return path[1].toIntOrNull()?.takeIf { it == DOWN || it == UP || it in SpeakerSteps.stops ||
            it == (if (muted) UNMUTE else MUTE) }
    }

    fun plan(command: Int, levels: Map<String, Int>, policy: VolumeSafetyGuard.Policy, basis: RoomBalance?): RoomBalance.Plan {
        val wanted = target(command)
        val limit = if (policy.enabled && level > policy.normalizedSafeLimit) minOf(wanted, level) else wanted
        return RoomBalance.safe(level, levels, limit, policy, basis)
    }

    fun target(command: Int) = when (command) {
        DOWN -> level - SpeakerSteps.INTERVAL
        UP -> level + SpeakerSteps.INTERVAL
        else -> command
    }.coerceIn(0, 100)

    /** Called on main, after re-reading ownership and the last accepted volume. */
    fun apply(ctx: Context, caster: CastService?, command: Int): Int? {
        val pc = owner != Owner.DIRECT
        if (command == MUTE || command == UNMUTE) {
            val accepted = if (pc) DeskLink.send(packet("castMute", "muteSession" to session, "on" to (command == MUTE)))
                else CastService.speakerGate.set(session, command == MUTE).also { if (it) DeskLink.service?.reportMute() }
            return if (accepted) null else R.string.desk_mute_fail
        }
        val prefs = PrefsCastSettingsStore(ctx)
        val saved = prefs.loadSpeakerVolumes()
        val acknowledged = pc && !DeskLink.waitingVolume
        val levels = if (acknowledged) DeskLink.desktopLevels().second else {
            val ids = if (pc) DeskLink.sharedRooms.orEmpty() else CastService.activeReceiverIps()
            ids.associateWith { saved[it] ?: level }
        }
        if (levels.isEmpty()) return R.string.notice_route_changed
        val plan = plan(command, levels, prefs.volumeGuardPolicy(),
            if (acknowledged) DeskLink.desktopBalance() else prefs.roomBalance)
        if (plan.volume != level) {
            if (pc) {
                if (!DeskLink.roomVolume("", plan.volume)) return R.string.notice_route_changed
                prefs.saveSpeakerVolumes(saved + plan.levels)
            } else if (caster?.applyNoticeLevels(session, plan.levels) != true) return R.string.notice_route_changed
            prefs.saveMasterVolume(plan.volume)
            prefs.roomBalance = plan.origin
            CastService.levelsChanged()
        }
        return if (plan.volume != target(command)) R.string.notice_volume_limit else null
    }

    companion object {
        const val ACTION = "io.github.matrixmatrix.cozyting.link.NOTICE_VOLUME"
        const val DOWN = 101
        const val UP = 102
        const val MUTE = 103
        const val UNMUTE = 104

        fun live(ctx: Context, caster: CastService?): NoticeVolume? {
            if (CastVolumeRoute.current() != CastVolumeRoute.SPEAKER_ROW ||
                DeskLink.preparing || DeskLink.recovering || DeskLink.awaitingResume) return null
            val phone = CastService.running.get()
            if (phone && (caster == null || CastService.paused)) return null
            if (phone && !DeskLink.relay) return caster?.directNoticeVolume()
            val state = DeskLink.state
            if (!DeskLink.pcLive || !DeskLink.canControl || state.optBoolean("busy") ||
                DeskLink.sharedRooms.isNullOrEmpty() || (phone && !DeskLink.acceptsAudio())) return null
            val session = state.optString("muteSession").takeIf { it.isNotBlank() } ?: return null
            // While a relative adjustment is in flight, continue from the local edit, not an older ACK.
            val reported = state.optInt("master", -1).takeIf { it in 0..100 } ?: return null
            val level = if (DeskLink.waitingVolume) PrefsCastSettingsStore(ctx).loadMasterVolume(reported) else reported
            return NoticeVolume(if (phone) Owner.MIX else Owner.DESKTOP, session, level, state.optBoolean("castMuted"))
        }
    }
}
