package com.cozyting.app.link

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.cozyting.app.CastService
import com.cozyting.app.R
import com.cozyting.app.cast.SessionNotice

/** Only a live PC granting control offers PC destinations. A saved pairing alone
 * is insufficient. Busy handoffs never promote a requested destination to current. */
internal data class RouteControls(
    val linked: Boolean,
    val selected: OutputChoice?,
    val busy: Boolean,
    val mixAllowed: Boolean,
    val pcReady: Boolean,
    val paused: Boolean,
    val pcHasOutput: Boolean,
    // A disconnected relay is neither local nor a direct phone cast. It may
    // only be stopped locally. Never acquire the speakers from the lost PC.
    val localExitOnly: Boolean = false,
) {
    fun permitsExit(target: OutputChoice) = localExitOnly && target == OutputChoice.LOCAL
    val actionOrigin: String? get() = if (localExitOnly) "offlineRelay" else selected?.name
    val panelKeys: List<RouteKey> get() = if (linked) OutputChoice.entries.map {
        RouteKey(it.title, it.detail, it == selected, it)
    } else listOf(
        RouteKey(R.string.notice_phone_route, R.string.home_phone_to_devices, selected == OutputChoice.PHONE, OutputChoice.PHONE),
        RouteKey(R.string.notice_local_route, R.string.home_play_on_phone, selected == OutputChoice.LOCAL, OutputChoice.LOCAL),
    )

    val keys: List<RouteKey> get() {
        val current = selected
        if (!linked) return listOf(
            RouteKey(R.string.notice_phone_route, if (current == OutputChoice.PHONE) R.string.route_phone_active else R.string.route_restore,
                current == OutputChoice.PHONE, OutputChoice.PHONE),
            RouteKey(R.string.notice_local_route, if (current == OutputChoice.LOCAL) R.string.route_local_active else R.string.route_stop,
                current == OutputChoice.LOCAL, OutputChoice.LOCAL),
        )
        if (current == null) return listOf(
            RouteKey(R.string.route_phone_pending, R.string.route_wait, false, null),
            RouteKey(R.string.route_pc_pending, R.string.route_wait, false, null),
        )
        return listOf(
            RouteKey(if (current.phone) R.string.route_phone_on else R.string.route_phone_off,
                if (current.phone) R.string.route_phone_to_local else R.string.route_phone_to_sink,
                current.phone, current.togglePhone()),
            RouteKey(if (current.pc) R.string.route_pc_on else R.string.route_pc_off,
                if (current.pc) R.string.route_pc_to_local else R.string.route_pc_to_sink,
                current.pc, current.togglePc()),
        )
    }

    fun label(target: OutputChoice) = when {
        linked -> target.title
        target == OutputChoice.PHONE -> R.string.notice_phone_route
        else -> R.string.notice_local_route
    }

    fun block(target: OutputChoice): Int? = when {
        permitsExit(target) -> null
        !linked && target.pc -> R.string.notice_route_changed
        busy || selected == null -> R.string.route_wait
        target == selected -> null
        !linked && pcHasOutput && target == OutputChoice.PHONE -> R.string.route_no_control
        target == OutputChoice.BOTH && !mixAllowed -> R.string.route_block
        target == OutputChoice.BOTH && selected == OutputChoice.PHONE && paused -> R.string.route_paused
        target == OutputChoice.PC && !pcHasOutput && !pcReady -> R.string.route_pc_no_sink
        else -> null
    }

    fun startsPhone(target: OutputChoice) = selected?.phone == false && target.phone

    // A pending intent belongs to exactly one of the controls that was rendered.
    fun acceptsButton(intent: Intent, target: OutputChoice) =
        matches(intent) && read(intent) == target && keys.any { it.target == target }

    // A delayed PC button must never start phone capture, stop phone audio,
    // or change the PC a second time. Only rebase it if the phone stopped
    // while the notification was still showing the previous phone session.
    fun resolveButton(intent: Intent): OutputChoice? {
        val desired = read(intent) ?: return null
        if (acceptsButton(intent, desired)) return desired
        if (!linked || !intent.getBooleanExtra(EXPECT_PC, false)) return null
        val previous = OutputChoice.entries.firstOrNull { it.name == intent.getStringExtra(EXPECT_FROM) } ?: return null
        val current = selected ?: return null
        if (!previous.phone || current.phone || previous.togglePc() != desired || current.pc == desired.pc) return null
        return current.togglePc()
    }

    fun matches(intent: Intent) = intent.hasExtra(EXPECT_PC) && intent.getBooleanExtra(EXPECT_PC, false) == linked &&
        actionOrigin != null && intent.getStringExtra(EXPECT_FROM) == actionOrigin

    companion object {
        const val ACTION = "io.github.matrixmatrix.cozyting.link.CHOOSE_OUTPUT"
        const val TARGET = "output"
        const val EXPECT_PC = "withPc"
        const val EXPECT_FROM = "currentOutput"

        fun read(intent: Intent): OutputChoice? {
            if (intent.action != ACTION) return null
            val name = intent.getStringExtra(TARGET)
            return OutputChoice.entries.firstOrNull { it.name == name }
        }

        fun state(phone: Boolean, paused: Boolean, online: Boolean, control: Boolean,
                  active: Boolean, relay: Boolean, receiving: Boolean, switching: Boolean,
                  canMix: Boolean, ready: Boolean, waitingForRelay: Boolean = false): RouteControls {
            val linked = online && control
            if (phone && relay && (!linked || waitingForRelay)) {
                return RouteControls(false, null, true, false, false, paused, online && active, localExitOnly = true)
            }
            val selected = when {
                linked -> OutputChoice.current(phone, active, relay, receiving)
                relay -> null
                phone -> OutputChoice.PHONE
                else -> OutputChoice.LOCAL
            }
            return RouteControls(linked, selected, switching || selected == null,
                linked && canMix, ready, paused, online && active)
        }

        fun live(): RouteControls {
            val s = DeskLink.state
            if (DeskLink.btLive && DeskLink.canControl) return RouteControls(true,OutputChoice.BOTH,s.optBoolean("busy"),DeskLink.canMix,true,false,true)
            return state(CastService.running.get(), CastService.paused, DeskLink.online, DeskLink.canControl,
                DeskLink.pcLive, DeskLink.relay, s.optBoolean("receiving"),
                DeskLink.preparing || DeskLink.recovering || (DeskLink.canControl && s.optBoolean("busy")),
                DeskLink.canMix && DeskLink.mode != 2, s.optBoolean("ready", true) || s.optBoolean("canRediscover"),
                DeskLink.awaitingResume || CastService.networkStatus == "wifi")
        }

        /** Route changes must come from a live user gesture. A notification start
         * supplies its own local, prevalidated request without opening an activity. */
        fun choose(ctx: Context, target: OutputChoice, expected: Intent? = null,
                   keepShortcut: Boolean = false, beginPhone: ((Boolean) -> Unit)? = null): Boolean {
            val now = live()
            fun fail(label: Int): Boolean {
                Toast.makeText(ctx, label, Toast.LENGTH_SHORT).show()
                return false
            }
            if (expected != null && !now.acceptsButton(expected, target)) return fail(R.string.notice_route_changed)
            now.block(target)?.let { return fail(it) }
            if (now.permitsExit(target)) {
                val finish = DeskLink.castAction ?: return fail(R.string.notice_route_changed)
                if (keepShortcut) SessionNotice.shared.keepPhoneShortcut()
                finish("exitOffline")
                return true
            }
            val from = now.selected ?: return false
            if (target == from) return false
            if(now.linked && (DeskLink.btLive || target==OutputChoice.BOTH && DeskLink.bt?.prefer==true)) {
                return DeskLink.bt?.request(target)==true || fail(R.string.bt_pair_guide)
            }
            if (now.startsPhone(target) && beginPhone == null) return false
            if (now.linked) {
                DeskLink.invitation = 0
                DeskLink.service?.refreshNotice()
            }
            fun action(name: String) = DeskLink.castAction?.let { it(name); true } ?: false
            val result = when (from.transitionTo(target)) {
                OutputChoice.Transition.KEEP -> false
                OutputChoice.Transition.START_PC -> DeskLink.setComputer(true)
                OutputChoice.Transition.STOP_PC -> DeskLink.setComputer(false)
                OutputChoice.Transition.START_PHONE -> { beginPhone?.invoke(false); true }
                OutputChoice.Transition.RELEASE_TO_PHONE -> {
                    DeskLink.requestRelease { if (DeskLink.canControl) beginPhone?.invoke(false) }
                    true
                }
                OutputChoice.Transition.YIELD_TO_PC -> action("yield")
                OutputChoice.Transition.STOP_PHONE -> {
                    val stopped = ctx.startService(Intent(ctx, CastService::class.java)
                        .setAction(CastService.ACTION_STOP)
                        .putExtra(CastService.EXTRA_STOP_SOURCE, if (keepShortcut)
                            CastService.STOP_SOURCE_NOTIFICATION else CastService.STOP_SOURCE_MAIN_UI)) != null
                    if (stopped && keepShortcut && !now.linked) SessionNotice.shared.keepPhoneShortcut()
                    stopped
                }
                OutputChoice.Transition.JOIN -> if (from == OutputChoice.PHONE) action("mix")
                    else { beginPhone?.invoke(true); true }
                OutputChoice.Transition.HAND_BACK -> action("requestBack")
                OutputChoice.Transition.KEEP_PC -> action("pcOnly")
                OutputChoice.Transition.STOP_BOTH -> {
                    val ok = action("bothLocal")
                    if (ok && !DeskLink.state.optBoolean("routes")) DeskLink.send(packet("output","virtual" to false))
                    ok
                }
            }
            return result || fail(R.string.route_failed)
        }
    }
}
