package com.cozyting.app.cast

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import android.app.KeyguardManager
import android.widget.Toast
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.R
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.link.RouteControls
import com.cozyting.app.link.DeskLink

/** Only immutable, explicit notification PendingIntents enter here. No activity
 * is started: consent/setup, if required, is initiated by tapping the notification body. */
class RouteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        fun message(id: Int) = Toast.makeText(context, AppLocaleManager.localizedContext(context).getString(id),
            Toast.LENGTH_SHORT).show()
        if (intent.action == NoticeVolume.ACTION) {
            SessionNotice.shared.adjust(intent)?.let { message(it) }
            return
        }
        if (intent.action != RouteControls.ACTION) return
        val state = RouteControls.live()
        val target = state.resolveButton(intent)
        if (target == null || !state.matches(intent)) DeskLink.service?.refreshNotice(force = true)
        if (target == null) {
            message(if (state.busy) R.string.route_wait else R.string.notice_route_changed)
            return
        }
        if (target == state.selected) return
        if ((state.startsPhone(target) || target == OutputChoice.BOTH) &&
            context.getSystemService(KeyguardManager::class.java).isDeviceLocked) {
            message(R.string.inline_cast_locked)
            return
        }
        try {
            RouteControls.choose(context, target, keepShortcut = true) { mix ->
                InlineCast.start(context.applicationContext, state, mix)?.let { message(it) }
            }
        } catch (_: IllegalStateException) {
            message(R.string.inline_cast_rejected)
        } catch (_: SecurityException) {
            message(R.string.inline_cast_rejected)
        }
    }
}

internal object NoticeRoutes {
    private val ids = intArrayOf(R.id.notice_phone, R.id.notice_second)

    internal fun shortcut(ctx: Context, controls: RouteControls, target: OutputChoice?): PendingIntent {
        val intent = Intent(ctx, RouteReceiver::class.java)
            .setAction(RouteControls.ACTION)
            .putExtra(RouteControls.TARGET, target?.name)
            .putExtra(RouteControls.EXPECT_FROM, controls.actionOrigin)
            .putExtra(RouteControls.EXPECT_PC, controls.linked)
        // Distinguish old cards even if System UI is still animating the previous state.
        val code = 320 + (if (controls.localExitOnly) 80 else if (controls.linked) 40 else 0) +
            (controls.selected?.ordinal ?: 4) * 5 + (target?.ordinal ?: 4)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getBroadcast(ctx, code, intent, flags)
    }

    fun view(ctx: Context, controls: RouteControls, home: PendingIntent, line: DeviceLine,
             speaker: NoticeVolume? = null): RemoteViews {
        val layout = if (speaker == null) R.layout.link_notice_routes else R.layout.link_notice_volume
        return RemoteViews(ctx.packageName, layout).apply {
            line.bind(ctx, this, home)
            if (speaker != null) bindVolume(ctx, speaker)
            setOnClickPendingIntent(R.id.notice_heading, home)
            if (Build.VERSION.SDK_INT >= 31) setColor(R.id.notice_heading, "setTextColor", R.color.notice_headline)
            else setTextColor(R.id.notice_heading, ctx.getColor(R.color.notice_headline))
            controls.keys.forEachIndexed { i, key ->
                val id = ids[i]
                val title = ctx.getString(key.title)
                val target = key.target
                val disabled = target == null || controls.block(target) != null
                setTextViewText(id, title)
                // Extra instructions are spoken by screen readers only.
                setContentDescription(id, title + " · " + ctx.getString(key.detail))
                setInt(id, "setBackgroundResource", if (key.active) R.drawable.notice_active else R.drawable.notice_choice)
                val color = when {
                    key.active -> android.R.color.white
                    disabled -> R.color.route_unavailable
                    else -> R.color.route_text
                }
                // System UI resolves this on every reapply, including night-mode changes.
                if (Build.VERSION.SDK_INT >= 31) setColor(id, "setTextColor", color)
                else setTextColor(id, ctx.getColor(color))
                // Even an unavailable or already-selected switch must consume its
                // own tap so it cannot inherit the notification row action.
                setOnClickPendingIntent(id, shortcut(ctx, controls, target))
            }
        }
    }

    private fun RemoteViews.bindVolume(ctx: Context, volume: NoticeVolume) {
        val label = ctx.getString(R.string.notice_speaker_level)
        val value = ctx.getString(R.string.notice_volume_value, volume.level)
        fun button(id: Int, code: Int, description: String) {
            setContentDescription(id, description)
            setOnClickPendingIntent(id, volume.shortcut(ctx, code))
        }
        setImageViewResource(R.id.notice_mute, if (volume.muted) R.drawable.ic_ui_muted else R.drawable.ic_ui_volume)
        button(R.id.notice_mute, if (volume.muted) NoticeVolume.UNMUTE else NoticeVolume.MUTE,
            ctx.getString(if (volume.muted) R.string.desk_unmute else R.string.desk_mute))
        button(R.id.notice_minus, NoticeVolume.DOWN, ctx.getString(R.string.speaker_step_down, label))
        button(R.id.notice_plus, NoticeVolume.UP, ctx.getString(R.string.speaker_step_up, label))
        setTextViewText(R.id.notice_percent, value)
        setContentDescription(R.id.notice_percent, "$label $value")
        setProgressBar(R.id.notice_progress, 100, volume.level, false)
        // Half-width endpoints give the same nearest 5% result as the home sliders.
        removeAllViews(R.id.notice_steps)
        for (level in SpeakerSteps.stops) {
            val edge = level == 0 || level == 100
            val step = RemoteViews(ctx.packageName, if (edge) R.layout.link_notice_endpoint else R.layout.link_notice_step)
            step.setContentDescription(R.id.notice_step, label + " " + ctx.getString(R.string.notice_volume_value, level))
            step.setOnClickPendingIntent(R.id.notice_step, volume.shortcut(ctx, level))
            addView(R.id.notice_steps, step)
        }
    }
}
