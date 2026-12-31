package com.cozyting.app.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import java.lang.ref.WeakReference
import com.cozyting.app.CastService
import com.cozyting.app.MainActivity
import com.cozyting.app.R
import com.cozyting.app.PhoneReturn
import com.cozyting.app.link.RouteControls
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.ui.AppLocaleManager

/**
 * Both Android foreground services keep their declared types. They share one ongoing
 * notification ID and channel. A late update from an old service must not replace
 * the controls of a newer session. All mutations are serialized on the main looper.
 */
internal class SessionNotice {
    companion object {
        const val ID = 1
        const val CHANNEL = "cast"
        val shared = SessionNotice()
    }

    data class Cast(val copy: CastNotificationFormatter.NotificationCopy, val paused: Boolean, val network:String="", val input:String="")
    data class Desktop(
        val online: Boolean, val canControl: Boolean, val pcLive: Boolean,
        val mixing: Boolean, val suspended: Boolean, val recovering: Boolean,
        val invitation: String, val connectionStatus: String,
        val receiving: Boolean = mixing, val mixAllowed: Boolean = canControl,
        val busy: Boolean = false, val pcReady: Boolean = true,
        val roomNames: List<String> = emptyList(),
        val network: String = "",
        val routeStatus: String = "",
        val bluetooth: Boolean = false,
    )

    private var castOwner: WeakReference<Service>? = null
    private var deskOwner: WeakReference<Service>? = null
    private var cast: Cast? = null
    private var desk: Desktop? = null
    private var retainLocal = false
    private var displayedVolume: NoticeVolume? = null

    private fun volume(ctx: Context) = NoticeVolume.live(ctx, castOwner?.get() as? CastService)

    fun adjust(intent: Intent): Int? {
        onMain()
        val owner = castOwner?.get() ?: deskOwner?.get() ?: return R.string.notice_route_changed
        val current = volume(owner)
        val command = current?.command(intent)
        val feedback = if (command == null) R.string.notice_route_changed
            else current.apply(owner, castOwner?.get() as? CastService, command)
        DeskLink.volumeObservers.toList().forEach { it() }
        refresh(owner)
        return feedback
    }
    private class Hint(val cause: PhoneReturn) {
        val expires = SystemClock.elapsedRealtime() + 90_000L
        var read = false
    }
    private var hint: Hint? = null
    private var lastStamp = 0L

    private fun currentHint() = hint?.takeIf { SystemClock.elapsedRealtime() < it.expires }

    internal fun takeHomeHint(): PhoneReturn? {
        onMain()
        val current = currentHint() ?: return null
        if (current.read || cast != null || desk?.bluetooth == true) return null
        current.read = true
        return current.cause
    }

    /** Status only. The notification body opens the home screen, never system settings. */
    fun showHint(owner: Service, cause: PhoneReturn) {
        onMain()
        if (castOwner?.get() != null || currentHint() != null || desk?.bluetooth == true) return
        val notice = Hint(cause)
        hint = notice
        val deskService = deskOwner?.get()
        if (deskService == null) retainLocal = true
        runCatching { refresh(deskService ?: owner) }
        android.os.Handler(Looper.getMainLooper()).postDelayed({
            if (hint === notice) {
                hint = null
                deskOwner?.get()?.let { refresh(it) }
            }
        }, 90_000L)
    }
    private var nextCheck = 0L
    private val stampKey = "link.route.revision"

    private fun stamped(notification: Notification): Notification {
        lastStamp = maxOf(lastStamp + 1, SystemClock.elapsedRealtimeNanos())
        notification.extras.putLong(stampKey, lastStamp)
        return notification
    }

    // SystemUI may restore the old foreground-service card after its owner
    // detaches. Check its revision, not the audio data, on the existing heartbeat.
    private fun missingOrReplaced(owner: Service): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < nextCheck) return false
        nextCheck = now + 6000
        return runCatching {
            owner.getSystemService(NotificationManager::class.java).activeNotifications
                .firstOrNull { it.id == ID && it.tag == null }?.notification?.extras
                ?.getLong(stampKey) != lastStamp
        }.getOrDefault(false)
    }

    fun keepPhoneShortcut() {
        onMain()
        retainLocal = castOwner?.get() != null
    }

    fun startCast(owner: Service, type: Int, value: Cast) {
        onMain()
        retainLocal = false
        hint = null
        promote(owner, type, value, desk)
        castOwner = WeakReference(owner)
        cast = value
    }

    fun updateCast(owner: Service, value: Cast, force: Boolean = false) {
        onMain()
        if (castOwner?.get() !== owner || (!force && cast == value && displayedVolume == volume(owner))) return
        cast = value
        refresh(owner)
    }

    fun startDesktop(owner: Service, type: Int, value: Desktop) {
        onMain()
        retainLocal = false
        promote(owner, type, cast, value)
        deskOwner = WeakReference(owner)
        desk = value
    }

    fun updateDesktop(owner: Service, value: Desktop, force: Boolean = false, casting: Boolean? = null) {
        onMain()
        if (deskOwner?.get() !== owner) return
        val ghost = casting == false && cast != null
        if (ghost) {
            castOwner = null
            cast = null
        }
        if (!force && !ghost && desk == value && displayedVolume == volume(owner) && !missingOrReplaced(owner)) return
        if (value.bluetooth) hint = null
        desk = value
        refresh(owner)
    }

    fun finish(owner: Service) {
        onMain()
        if (castOwner?.get() === owner) {
            castOwner = null
            cast = null
        } else if (deskOwner?.get() === owner) {
            deskOwner = null
            desk = null
        } else return

        // Never cancel an active sibling's notification through NotificationManager.
        // Detach just this service, then publish the surviving owner's controls.
        val survivor = castOwner?.get() ?: deskOwner?.get()
        // Switching to phone-local from this card keeps a dismissible shortcut,
        // without a foreground service, audio session or PC connection.
        val shortcut = retainLocal && survivor == null
        retainLocal = false
        owner.stopForeground(if (survivor == null && !shortcut) Service.STOP_FOREGROUND_REMOVE else Service.STOP_FOREGROUND_DETACH)
        if (survivor != null) {
            refresh(survivor)
            android.os.Handler(Looper.getMainLooper()).postDelayed({
                if (deskOwner?.get() === survivor || castOwner?.get() === survivor) refresh(survivor)
            }, 650)
        } else if (shortcut) refresh(owner)
    }

    private fun onMain() = check(Looper.myLooper() == Looper.getMainLooper())

    private fun promote(owner: Service, type: Int, cast: Cast?, desk: Desktop?) {
        val ctx = AppLocaleManager.localizedContext(owner)
        owner.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.cast_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        displayedVolume = NoticeVolume.live(owner, owner as? CastService ?: castOwner?.get() as? CastService)
        owner.startForeground(ID, stamped(build(owner, cast, desk, displayedVolume)), type)
    }

    private fun refresh(owner: Service) {
        displayedVolume = volume(owner)
        owner.getSystemService(NotificationManager::class.java).notify(ID, stamped(build(owner, cast, desk, displayedVolume)))
    }

    internal fun heading(ctx: Context, cast: Cast?, desk: Desktop?): String =
        displayLine(ctx, cast, desk).title

    private fun displayLine(ctx: Context, cast: Cast?, desk: Desktop?): DeviceLine {
        com.cozyting.app.CastService.routeLabel(ctx,cast?.network ?: desk?.network.orEmpty())?.let { return DeviceLine(it) }
        if(cast?.input=="limited") return DeviceLine(ctx.getString(R.string.bt_offer_short,
            com.cozyting.app.CastService.limitedApp.ifBlank {ctx.getString(R.string.bt_player)}))
        val status = cast?.input?.takeIf { it in setOf("limited", "stalled", "quiet", "idle", "muted") }
            ?.let { com.cozyting.app.CastService.audioLabel(ctx, it) }
        val source = status ?: cast?.copy?.title ?: ctx.getString(when {
            desk == null -> R.string.notice_local_route
            desk.online && desk.pcLive -> R.string.notice_pc_source
            desk.online && !desk.mixing && !desk.receiving && !desk.busy && !desk.recovering ->
                R.string.link_notice_local_connected
            else -> R.string.link_notice_desktop
        })
        val phoneNames = cast?.copy?.receiverNames.orEmpty()
        val receivers = if (desk != null && desk.online && desk.pcLive && (desk.mixing || cast == null)) {
            desk.roomNames.ifEmpty { phoneNames }
        } else phoneNames
        return DeviceLine.compose(ctx, source, receivers)
    }

    internal fun build(context: Context, cast: Cast?, desk: Desktop?, speaker: NoticeVolume? = null): Notification {
        val ctx = AppLocaleManager.localizedContext(context)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val home = PendingIntent.getActivity(context, 9, MainActivity.homeIntent(context), flags)
        val controls = RouteControls.state(
            cast != null || desk?.bluetooth == true, cast?.paused == true, desk?.online == true, desk?.canControl == true,
            desk?.pcLive == true, desk?.mixing == true, desk?.receiving == true || desk?.bluetooth == true,
            desk?.busy == true || desk?.recovering == true, desk?.mixAllowed == true, desk?.pcReady != false,
            waitingForRelay = desk?.recovering == true || cast?.network == "wifi",
        )
        val help = currentHint()?.takeIf { cast == null && desk?.bluetooth != true }
        val line = when (help?.cause) {
            PhoneReturn.SWITCH_RESTORE -> DeviceLine(ctx.getString(R.string.wifi_debug_restore_failed))
            PhoneReturn.START_BLOCKED -> DeviceLine(ctx.getString(R.string.cast_debug_retry))
            PhoneReturn.LAN_TIMEOUT -> DeviceLine(ctx.getString(
                if (desk?.online == true && desk.pcLive) R.string.net_local_pc else R.string.net_phone_local))
            PhoneReturn.PAIRING_REJECTED -> DeviceLine(ctx.getString(R.string.adb_pairing_short))
            PhoneReturn.DEBUG_UNAVAILABLE -> DeviceLine(ctx.getString(R.string.capture_debug_return))
            PhoneReturn.INPUT_LOST -> DeviceLine(ctx.getString(R.string.capture_return))
            else -> desk?.routeStatus?.takeIf { it.isNotBlank() }?.let { DeviceLine(it) }
                ?: displayLine(ctx, cast, desk)
        }
        val title = line.title
        val status = when {
            desk?.recovering == true -> ctx.getString(R.string.link_notice_recovering)
            desk?.mixing == true && desk.suspended -> ctx.getString(R.string.link_notice_suspended)
            controls.selected == OutputChoice.BOTH -> ctx.getString(R.string.link_notice_mixing)
            else -> controls.selected?.let { ctx.getString(controls.label(it)) } ?: ctx.getString(R.string.route_wait)
        }
        val text = cast?.copy?.collapsedText ?: when {
            desk == null -> ctx.getString(R.string.notice_local_route)
            desk.pcLive -> ctx.getString(R.string.link_notice_pc_live)
            desk.online -> ctx.getString(R.string.link_notice_linked)
            else -> desk.connectionStatus.ifBlank { ctx.getString(R.string.link_notice_waiting) }
        }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(if (cast?.paused == true) android.R.drawable.ic_media_pause else R.drawable.ic_stat_miplay)
            .setOngoing(cast != null || desk != null)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            // Let SystemUI handle the whole row, including padding and its own
            // header. Each route switch still consumes its own broadcast tap.
            .setContentIntent(home)
            .setContentTitle(title)
            .setContentText(help?.let { ctx.getString(it.cause.detail) }
                ?: desk?.invitation?.takeIf { it.isNotBlank() } ?: text)
            .apply { if (help != null && desk == null) setTimeoutAfter((help.expires - SystemClock.elapsedRealtime()).coerceAtLeast(1L)) }
            .setSubText(if (cast?.paused == true) ctx.getString(R.string.notice_route_paused, status) else status)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(NoticeRoutes.view(ctx, controls, home, line, speaker))
            .setCustomBigContentView(NoticeRoutes.view(ctx, controls, home, line, speaker))
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }.build()
    }
}
