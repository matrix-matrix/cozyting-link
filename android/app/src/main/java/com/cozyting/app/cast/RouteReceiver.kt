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
        if (intent.action != RouteControls.ACTION) return
        val state = RouteControls.live()
        fun message(id: Int) = Toast.makeText(context, AppLocaleManager.localizedContext(context).getString(id),
            Toast.LENGTH_SHORT).show()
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
            .putExtra(RouteControls.EXPECT_FROM, controls.selected?.name)
            .putExtra(RouteControls.EXPECT_PC, controls.linked)
        // Distinguish old cards even if System UI is still animating the previous state.
        val code = 320 + (if (controls.linked) 40 else 0) +
            (controls.selected?.ordinal ?: 4) * 5 + (target?.ordinal ?: 4)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getBroadcast(ctx, code, intent, flags)
    }

    fun view(ctx: Context, controls: RouteControls, home: PendingIntent, heading: String): RemoteViews {
        return RemoteViews(ctx.packageName, R.layout.link_notice_routes).apply {
            setTextViewText(R.id.notice_heading, heading)
            setOnClickPendingIntent(R.id.notice_heading, home)
            if (Build.VERSION.SDK_INT >= 31) setColor(R.id.notice_heading, "setTextColor", R.color.notice_headline)
            else setTextColor(R.id.notice_heading, ctx.getColor(R.color.notice_headline))
            controls.keys.forEachIndexed { i, key ->
                val id = ids[i]
                val title = ctx.getString(key.title)
                val target = key.target
                val disabled = controls.busy || target == null || controls.block(target) != null
                setTextViewText(id, if (key.active) ctx.getString(R.string.route_selected, title) else title)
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
}
