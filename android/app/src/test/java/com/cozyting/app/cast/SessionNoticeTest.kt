package com.cozyting.app.cast

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.cozyting.app.MainActivity
import com.cozyting.app.PhoneReturn
import android.view.View
import android.widget.TextView
import android.widget.FrameLayout
import com.cozyting.app.R
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.link.RouteControls
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionNoticeTest {
    class Owner : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
    }

    private val hub = SessionNotice()
    private val phone by lazy { Robolectric.buildService(Owner::class.java).create().get() }
    private val pc by lazy { Robolectric.buildService(Owner::class.java).create().get() }
    private val manager by lazy { phone.getSystemService(NotificationManager::class.java) }
    private val playing = SessionNotice.Cast(
        CastNotificationFormatter.NotificationCopy("Reader", "Room", "Room A\nRoom B"), false,
    )
    private val linked = SessionNotice.Desktop(
        online = true, canControl = true, pcLive = true, mixing = true, suspended = false,
        recovering = false, invitation = "", connectionStatus = "Connected",
    )

    private fun one(): Notification {
        val items = manager.activeNotifications
        assertEquals(1, items.size)
        assertEquals(SessionNotice.ID, items.single().id)
        return items.single().notification
    }

    @Test fun passiveReturnIsOneQuietNoticeWithNoWirelessSettingsAction() {
        startLink()
        startCast()
        hub.finish(phone)
        hub.showHint(phone, PhoneReturn.LAN_TIMEOUT)
        val first=one()
        assertTrue(first.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertHomeAction(first)
        val ctx=com.cozyting.app.ui.AppLocaleManager.localizedContext(phone)
        assertEquals(ctx.getString(R.string.net_local_pc),first.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(PhoneReturn.LAN_TIMEOUT, hub.takeHomeHint())
        assertNull(hub.takeHomeHint())
        hub.updateDesktop(pc,linked.copy(online=false,pcLive=false,mixing=false,receiving=false))
        assertEquals(ctx.getString(R.string.net_phone_local),one().extras.getCharSequence(Notification.EXTRA_TITLE))
        startCast()
        assertNull(hub.takeHomeHint())
        assertNotEquals(ctx.getString(R.string.net_phone_local),one().extras.getCharSequence(Notification.EXTRA_TITLE))
        hub.finish(phone)
        hub.finish(pc)
    }

    @Test fun debugFailureUsesExistingCardAndDoesNotOverrideNewCast() {
        startLink()
        startCast()
        hub.finish(phone)
        hub.showHint(phone, PhoneReturn.START_BLOCKED)
        val first=one()
        assertHomeAction(first)
        val helpTitle=first.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        hub.showHint(phone, PhoneReturn.START_BLOCKED)
        assertEquals(helpTitle,one().extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        startCast()
        assertFalse(helpTitle==one().extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        hub.finish(phone)
        hub.finish(pc)
    }

    @Test fun captureFailureIsQuietAndConsumedOnceEvenWithDesktopOnline() {
        startLink()
        for (failure in listOf(PhoneReturn.DEBUG_UNAVAILABLE, PhoneReturn.INPUT_LOST)) {
            startCast()
            hub.finish(phone)
            hub.showHint(phone, failure)
            val card = one()
            assertTrue(card.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
            assertHomeAction(card)
            val ctx = com.cozyting.app.ui.AppLocaleManager.localizedContext(phone)
            assertEquals(ctx.getString(failure.detail), card.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertEquals(failure, hub.takeHomeHint())
            assertNull(hub.takeHomeHint())
        }
        hub.finish(pc)
    }

    private fun startCast() = hub.startCast(phone, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, playing)
    private fun startLink() = hub.startDesktop(pc, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, linked)
    private val ids = listOf(R.id.notice_phone, R.id.notice_second)
    private fun assertHomeAction(n: Notification) {
        val body = requireNotNull(n.contentIntent)
        assertTrue(body.isActivity)
        assertTrue(body.isImmutable)
        val intent = shadowOf(body).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(MainActivity.homeIntent(phone).flags, intent.flags)
        assertNull(RouteControls.read(intent))
    }

    private fun assertRoutes(n: Notification, linked: Boolean, phoneOn: Boolean?, pcOn: Boolean?) {
        assertTrue(n.actions.isNullOrEmpty())
        assertHomeAction(n)
        @Suppress("DEPRECATION")
        for (rv in listOf(n.contentView, n.bigContentView)) {
            val root = requireNotNull(rv).apply(phone, FrameLayout(phone))
            val visible = ids.map { root.findViewById<TextView>(it) }.filter { it.visibility == View.VISIBLE }
            assertEquals(2, visible.size)
            assertEquals(2, (root as android.widget.LinearLayout).childCount)
            val heading = root.findViewById<TextView>(R.id.notice_heading)
            assertEquals(n.extras.getCharSequence(Notification.EXTRA_TITLE).toString(), heading.text.toString())
            assertTrue(heading.isClickable)
            assertEquals(2, root.findViewById<android.widget.LinearLayout>(R.id.notice_switches).childCount)
            val context = com.cozyting.app.ui.AppLocaleManager.localizedContext(phone)
            val labels = if (!linked) listOf(R.string.notice_phone_route, R.string.notice_local_route)
                else listOf(when (phoneOn) { true -> R.string.route_phone_on; false -> R.string.route_phone_off; null -> R.string.route_phone_pending },
                            when (pcOn) { true -> R.string.route_pc_on; false -> R.string.route_pc_off; null -> R.string.route_pc_pending })
            assertEquals(labels.map { context.getString(it) }, visible.map { it.contentDescription.toString().substringBeforeLast(" · ") })
            assertTrue(visible.all { it.isClickable && !it.contentDescription.isNullOrBlank() })
            assertEquals(labels.map { context.getString(it) }, visible.map { it.text.toString() })
            assertTrue(visible.none { it.text.contains("✓") })
            val chosen = visible.filter { it.currentTextColor == android.graphics.Color.WHITE }
            assertEquals(listOfNotNull(
                if (phoneOn == true) R.id.notice_phone else null,
                if (pcOn == true || (!linked && phoneOn == false)) R.id.notice_second else null
            ), chosen.map { it.id })
            root.measure(View.MeasureSpec.makeMeasureSpec(236, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            assertTrue(visible.all { it.width > 0 && it.height > 0 })
        }
    }

    @Test fun deskThenCastAndBackToRemote() {
        val pcOnly = linked.copy(mixing = false, receiving = false)
        hub.startDesktop(pc, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, pcOnly)
        assertRoutes(one(), true, false, true)
        startCast()
        hub.updateDesktop(pc, linked)
        assertRoutes(one(), true, true, true)
        hub.finish(phone)
        hub.updateDesktop(pc, pcOnly)
        hub.updateCast(phone, playing.copy(paused = true))
        assertRoutes(one(), true, false, true)
        hub.finish(pc)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun castThenDeskAndBackToCast() {
        startCast()
        assertRoutes(one(), false, true, false)
        startLink()
        assertRoutes(one(), true, true, true)
        hub.updateCast(phone, playing.copy(paused = true))
        hub.finish(pc)
        hub.updateDesktop(pc, linked.copy(pcLive = false))
        assertRoutes(one(), false, true, false)
        hub.finish(phone)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun invitationAndBusyHandoffsDoNotCreateExtraCards() {
        startLink()
        startCast()
        hub.updateDesktop(pc, linked.copy(suspended = true))
        assertRoutes(one(), true, true, true)
        hub.updateDesktop(pc, linked.copy(receiving = false, invitation = "Request"))
        val n = one()
        assertRoutes(n, true, null, null)
        assertEquals("Request", n.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals("Reader", n.extras.getCharSequence(Notification.EXTRA_TITLE))
        hub.finish(pc)
        hub.finish(phone)
        hub.finish(phone)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun notificationOwnerReplacementIgnoresLateStop() {
        startCast()
        val next = Robolectric.buildService(Owner::class.java).create().get()
        hub.startCast(next, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, playing.copy(paused = true))
        hub.finish(phone)
        hub.updateCast(phone, playing)
        assertRoutes(one(), false, true, false)
        assertFalse(one().extras.getCharSequence(Notification.EXTRA_SUB_TEXT).isNullOrBlank())
        hub.finish(next)
    }

    @Test fun offlineDeskAndReconnectionReuseSameNotification() {
        val idle = linked.copy(pcLive = false, mixing = false, receiving = false)
        hub.startDesktop(pc, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, idle)
        assertRoutes(one(), true, false, false)
        hub.updateDesktop(pc, idle.copy(online = false))
        assertRoutes(one(), false, false, false)
        startCast()
        assertRoutes(one(), false, true, false)
        hub.updateDesktop(pc, idle)
        assertRoutes(one(), true, true, false)
        hub.updateDesktop(pc, idle.copy(canControl = false))
        assertRoutes(one(), false, true, false)
        hub.finish(pc)
        hub.finish(phone)
    }

    @Test fun offlineLocalShortcutCanBeDismissedAndReused() {
        startCast()
        hub.keepPhoneShortcut()
        hub.finish(phone)
        assertRoutes(one(), false, false, false)
        assertEquals(0, one().flags and Notification.FLAG_ONGOING_EVENT)
        startCast()
        assertRoutes(one(), false, true, false)
        hub.finish(phone)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun notificationBodyOpensHomeButSwitchesNeverLaunchActivities() {
        startLink()
        val n = one()
        assertHomeAction(n)
        n.contentIntent.send()
        val app = shadowOf(phone.application)
        assertEquals(MainActivity::class.java.name, app.nextStartedActivity.component?.className)
        @Suppress("DEPRECATION")
        for (layout in listOf(n.contentView, n.bigContentView)) {
            val row = layout.apply(phone, FrameLayout(phone))
            for (id in ids) {
                assertTrue(row.findViewById<View>(id).performClick())
                assertNull(app.nextStartedActivity)
            }
        }
        hub.finish(pc)
    }

    @Test fun everyOutputTapIsABroadcastAndTheHeaderAlsoOpensHome() {
        for (route in OutputChoice.entries) {
            val state = RouteControls(true, route, false, true, true, false, route.pc)
            for (key in state.keys) {
                val pending = NoticeRoutes.shortcut(phone, state, key.target)
                assertTrue(pending.isBroadcast)
                assertTrue(pending.isImmutable)
                val action = shadowOf(pending).savedIntent
                assertTrue(state.acceptsButton(action, requireNotNull(key.target)))
                assertFalse(state.acceptsButton(action, route))
                assertEquals(RouteReceiver::class.java.name, action.component?.className)
            }
        }
        startCast()
        val n = one()
        @Suppress("DEPRECATION")
        val layouts = listOf(n.contentView, n.bigContentView)
        assertHomeAction(n)
        for (layout in layouts) {
            val row = layout.apply(phone, FrameLayout(phone))
            assertTrue(row.findViewById<View>(R.id.notice_heading).performClick())
            val intent = shadowOf(phone.application).nextStartedActivity
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            assertEquals(MainActivity.homeIntent(phone).flags, intent.flags)
            assertNull(RouteControls.read(intent))
        }
        hub.finish(phone)
    }

    @Test fun staleComputerSwitchKeepsLivePhoneLocalAndNeverRetriesThePhoneSwitch() {
        val previous = RouteControls(true, OutputChoice.PHONE, false, true, true, false, false)
        val current = previous.copy(selected = OutputChoice.LOCAL)
        fun action(source: RouteControls, target: OutputChoice) =
            shadowOf(NoticeRoutes.shortcut(phone, source, target)).savedIntent
        val pc = action(previous, OutputChoice.BOTH)
        assertFalse(current.acceptsButton(pc, OutputChoice.BOTH))
        assertEquals(OutputChoice.PC, current.resolveButton(pc))
        assertNull(current.copy(selected = OutputChoice.PC).resolveButton(pc))
        assertNull(current.copy(linked = false).resolveButton(pc))
        assertNull(current.resolveButton(action(previous, OutputChoice.LOCAL)))
        assertNull(previous.resolveButton(action(current, OutputChoice.PC)))
        assertEquals(OutputChoice.LOCAL, current.copy(selected = OutputChoice.PC)
            .resolveButton(action(previous.copy(selected = OutputChoice.BOTH), OutputChoice.PHONE)))
    }

    @Test fun selectedOfflineButtonAndUnreadyActionsNeverLaunchActivities() {
        val idle = RouteControls(false, OutputChoice.LOCAL, false, false, false, false, false)
        val pending = NoticeRoutes.shortcut(phone, idle, OutputChoice.LOCAL)
        assertTrue(pending.isBroadcast)
        RouteReceiver().onReceive(phone,shadowOf(pending).savedIntent)
        val handoff = idle.copy(linked = true, selected = null, busy = true)
        for (key in handoff.keys) {
            val stub = NoticeRoutes.shortcut(phone, handoff, key.target)
            assertTrue(stub.isBroadcast)
            assertNull(RouteControls.read(shadowOf(stub).savedIntent))
        }
        assertNull(shadowOf(phone.application).nextStartedActivity)
    }

    @Test fun notificationCannotSubstituteAnUnrelatedRoomOrStartProjection() {
        val speaker = CastRouteSelection.Device("one", "One", CastRouteSelection.Kind.SPEAKER, true)
        assertEquals(setOf("one"), InlineCast.destination(listOf(speaker),listOf("one"),emptyList()))
        assertTrue(InlineCast.destination(listOf(speaker),listOf("one"),listOf("two")).isEmpty())
        assertTrue(InlineCast.destination(listOf(speaker),listOf("one"),listOf("one","two")).isEmpty())
        val idle = RouteControls(false, OutputChoice.LOCAL, false, false, false, false, false)
        val settings = com.cozyting.app.ui.PrefsCastSettingsStore(phone)
        settings.sourceMode = "app"
        settings.captureEngineMode = com.cozyting.app.capture.CaptureEngineMode.STANDARD
        assertEquals(R.string.inline_cast_permission, InlineCast.start(phone, idle, false))
        assertNull(shadowOf(phone.application).nextStartedActivity)
    }

    @Test fun actionIntentsRequireMatchingConnectionAndOutput() {
        val opts = RouteControls.state(false,false,true,true,true,false,false,false,true,true)
        val start = NoticeRoutes.shortcut(phone, opts, OutputChoice.PHONE)
        val saved = shadowOf(start).savedIntent
        assertEquals(RouteReceiver::class.java.name, saved.component?.className)
        assertTrue(start.isImmutable)
        assertTrue(opts.matches(saved))
        assertFalse(opts.copy(linked = false).matches(saved))
        assertFalse(opts.copy(selected = OutputChoice.LOCAL).matches(saved))
        val stop = NoticeRoutes.shortcut(phone, opts, OutputChoice.LOCAL)
        assertEquals(RouteReceiver::class.java.name, shadowOf(stop).savedIntent.component?.className)
        assertTrue(stop.isImmutable)
        assertEquals(OutputChoice.LOCAL, RouteControls.read(shadowOf(stop).savedIntent))
        assertNull(RouteControls.read(Intent()))
    }

    @Test @Config(qualifiers = "night")
    fun darkShadeHasOneTitleAndOneRowWithLightText() {
        val pcOnly = linked.copy(mixing = false, receiving = false)
        hub.startDesktop(pc, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, pcOnly)
        val n = one()
        @Suppress("DEPRECATION")
        for (rv in listOf(n.contentView,n.bigContentView)) {
            val root = rv.apply(phone, FrameLayout(phone)) as android.widget.LinearLayout
            assertEquals(android.widget.LinearLayout.VERTICAL, root.orientation)
            assertEquals(2, root.childCount)
            val switches = root.findViewById<android.widget.LinearLayout>(R.id.notice_switches)
            assertEquals(android.widget.LinearLayout.HORIZONTAL, switches.orientation)
            assertEquals(2, switches.childCount)
            val dp = phone.resources.displayMetrics.density
            root.measure(View.MeasureSpec.makeMeasureSpec((286*dp).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((48*dp).toInt(), View.MeasureSpec.AT_MOST))
            assertTrue(root.measuredHeight <= 43*dp+1)
            for (id in ids + R.id.notice_heading) {
                val button = root.findViewById<TextView>(id)
                assertTrue(android.graphics.Color.luminance(button.currentTextColor) > 0.8f)
                assertEquals(1,button.maxLines)
            }
        }
        hub.finish(pc)
    }

    @Test fun localTitleRequiresAnOnlineIdleComputerAndNeverOverridesPlaybackOrWarnings() {
        val local = linked.copy(pcLive = false, mixing = false, receiving = false, roomNames = listOf("Kitchen"))
        val ctx = com.cozyting.app.ui.AppLocaleManager.localizedContext(phone)
        val connected = ctx.getString(R.string.link_notice_local_connected)
        assertEquals(connected, hub.heading(ctx, null, local))
        assertEquals(connected, hub.build(phone, null, local).extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Retry", hub.build(phone, null, local.copy(routeStatus = "Retry"))
            .extras.getCharSequence(Notification.EXTRA_TITLE))
        assertNotEquals(connected, hub.heading(ctx, playing, local))
        for (other in listOf(local.copy(online = false), local.copy(recovering = true),
            local.copy(pcLive = true), local.copy(receiving = true), local.copy(busy = true), linked)) {
            assertNotEquals(connected, hub.heading(ctx, null, other))
        }
    }

    @Test fun headerFollowsTheActualSenderAndCountsSelectedRooms() {
        val direct = playing.copy(copy = playing.copy.copy(receiverNames = listOf("Bedroom")))
        val group = linked.copy(roomNames = listOf("Kitchen", "Studio"))
        assertEquals("Reader · Bedroom", hub.heading(phone, direct, null))
        val combined = hub.heading(phone, direct, group)
        assertTrue(combined.contains("Reader") && combined.contains("Kitchen") && combined.contains("2"))
        assertFalse(combined.contains("Bedroom"))
        assertTrue(hub.heading(phone, null, group.copy(mixing=false)).contains("Kitchen"))
        assertEquals("Reader · Bedroom", hub.heading(phone, direct, group.copy(online=false)))
    }

    @Test fun lostRelayPermitsLocalStopOnlyUntilReconnected() {
        val lost = RouteControls.state(true,false,false,false,false,true,false,false,false,false)
        val intent = shadowOf(NoticeRoutes.shortcut(phone, lost, OutputChoice.LOCAL)).savedIntent
        assertEquals(OutputChoice.LOCAL,lost.resolveButton(intent))
        assertNull(lost.block(OutputChoice.LOCAL))
        assertNotNull(lost.block(OutputChoice.PHONE))
        val recovered = RouteControls.state(true,false,true,true,true,true,true,false,true,true)
        val direct = RouteControls.state(true,false,false,false,false,false,false,false,false,false)
        assertNull(recovered.resolveButton(intent))
        assertNull(direct.resolveButton(intent))
        val old = shadowOf(NoticeRoutes.shortcut(phone,recovered,OutputChoice.PC)).savedIntent
        assertNull(lost.resolveButton(old))
    }

    @Test fun disabledMixAndRecoveryNeverInitiateCapture() {
        val opts = RouteControls.state(true,false,true,true,false,false,false,false,false,true)
        assertEquals(R.string.route_block, opts.block(OutputChoice.BOTH))
        assertEquals(R.string.route_wait, opts.copy(busy = true).block(OutputChoice.LOCAL))
        assertEquals(R.string.route_paused, opts.copy(paused = true, mixAllowed = true).block(OutputChoice.BOTH))
        assertTrue(opts.copy(selected = OutputChoice.PC).startsPhone(OutputChoice.BOTH))
        assertFalse(opts.startsPhone(OutputChoice.LOCAL))
        assertEquals(R.string.route_pc_no_sink, opts.copy(pcReady=false).block(OutputChoice.PC))
    }
}
