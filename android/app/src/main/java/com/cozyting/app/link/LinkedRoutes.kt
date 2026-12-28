package com.cozyting.app.link

import android.os.SystemClock
import com.cozyting.app.CastService
import com.cozyting.app.R
import com.cozyting.app.cast.InlineCast
import com.cozyting.app.ui.AppLocaleManager
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The wire format only selects a route. The source, capture grant and rooms
 * are always resolved locally. Older invitations stay invitations. */
internal data class LinkedChoice(val id: Int, val source: OutputChoice, val goal: OutputChoice) {
    companion object {
        fun parse(msg: JSONObject): LinkedChoice? {
            if (msg.optString("op") != "choosePhone") return null
            val id = msg.optInt("request")
            if (id <= 0) return null
            val from = when (msg.optString("from")) {
                "Computer" -> OutputChoice.PC
                "Local" -> OutputChoice.LOCAL
                "Phone" -> OutputChoice.PHONE
                else -> return null
            }
            val to = when (msg.optString("to")) {
                "Both" -> OutputChoice.BOTH
                "Phone" -> OutputChoice.PHONE
                else -> return null
            }
            if (from == to) return null
            return LinkedChoice(id, from, to)
        }
    }

    fun check(controls: RouteControls, authorized: Boolean): String? = when {
        !authorized || !controls.linked -> "control"
        controls.busy || controls.selected != source -> "changed"
        goal.pc && !controls.mixAllowed -> "mix"
        source.phone && controls.paused -> "paused"
        else -> null
    }
}

/** Only one transaction can own a pending handoff. All mutations except
 * waiting on the audio worker run on the main looper. */
internal class LinkedRoutes(private val owner: DeskService) {
    private class Transfer(val choice: LinkedChoice) {
        val since = SystemClock.elapsedRealtime()
        val gate = CountDownLatch(1)
        @Volatile var released = false
    }
    @Volatile private var active: Transfer? = null
    private var lastId = 0
    private var pcId = 0
    private var waitingForPc = 0
    private var pcDeadline = 0L
    private var hintUntil = 0L
    private var hint = 0

    private fun permitted() = DeskLink.online && DeskLink.service === owner && DeskLink.paired(owner) &&
        owner.linkPrefs().getBoolean("enabled", false) && owner.linkPrefs().getBoolean("control", false) &&
        DeskLink.canControl && DeskLink.state.optBoolean("directRoutes")

    private fun reply(id: Int, result: String) {
        owner.send(packet("routeResult", "request" to id, "result" to result))
    }

    private fun finish(t: Transfer, status: String) {
        if (active !== t) return
        active = null
        t.gate.countDown()
        reply(t.choice.id, status)
        owner.refreshNotice(force = true)
    }

    fun request(msg: JSONObject) {
        val choice = LinkedChoice.parse(msg) ?: return
        if (choice.id <= lastId) return
        lastId = choice.id
        val now = RouteControls.live()
        val error = choice.check(now, permitted())
        if (error != null) return reply(choice.id, error)
        if (active != null || waitingForPc != 0 || DeskLink.afterRelease != null) return reply(choice.id, "busy")
        DeskLink.invitation = 0
        val t = Transfer(choice)
        active = t
        val failure = try {
            if (choice.source.phone) {
                if (DeskLink.castAction == null || !CastService.lastStats.contains("streaming")) "busy"
                else {
                    DeskLink.castAction?.invoke("mix")
                    if (!DeskLink.relay && !DeskLink.preparing) "mix" else null
                }
            } else {
                when (InlineCast.start(owner, now, choice.goal.pc, choice.id)) {
                    null -> null
                    R.string.inline_cast_permission -> "projection"
                    R.string.inline_cast_receiver -> "rooms"
                    R.string.inline_cast_setup -> "setup"
                    else -> "blocked"
                }
            }
        } catch (_: Exception) { "blocked" }
        if (failure != null) finish(t, failure) else reply(choice.id, "starting")
    }

    fun accepts(id: Int, mix: Boolean): Boolean {
        val t = active ?: return false
        return id == t.choice.id && !t.choice.source.phone && mix == t.choice.goal.pc &&
            permitted() && (!mix || DeskLink.canMix && DeskLink.mode != 2) &&
            SystemClock.elapsedRealtime() - t.since < 22000
    }

    /** Keep the PC playing through the Android service start and capture checks.
     * Only its release acknowledgement lets the phone open the same speaker. */
    fun beforeConnect(id: Int, mix: Boolean): Boolean {
        val t = active ?: return false
        if (!accepts(id, mix)) return false
        if (mix || t.choice.source != OutputChoice.PC) return mix || !DeskLink.pcLive
        if (!owner.send(packet("release", "request" to id))) return false
        return t.gate.await(9, TimeUnit.SECONDS) && t.released && accepts(id, false)
    }

    fun released(id: Int) {
        val t = active ?: return
        if (t.choice.id == id && t.choice.source == OutputChoice.PC && !t.choice.goal.pc) {
            t.released = true
            t.gate.countDown()
        }
    }

    fun setComputer(on: Boolean): Boolean {
        if (waitingForPc != 0 || active != null || !DeskLink.canControl) return false
        val id = ++pcId
        if (!owner.send(packet("chooseComputer", "request" to id, "on" to on))) return false
        waitingForPc = id
        pcDeadline = SystemClock.elapsedRealtime() + 18000
        show(R.string.route_busy, 18000)
        return true
    }

    fun computerResult(msg: JSONObject) {
        if (waitingForPc == 0 || msg.optInt("request") != waitingForPc) return
        waitingForPc = 0
        show(when (msg.optString("result")) {
            "ok" -> 0
            "rooms" -> R.string.route_pc_no_sink
            "control" -> R.string.route_no_control
            "busy" -> R.string.route_wait
            else -> R.string.route_failed
        }, 4500)
    }

    private fun show(value: Int, duration: Long) {
        hint = value
        hintUntil = SystemClock.elapsedRealtime() + duration
        owner.refreshNotice(force = true)
    }

    fun status(): String = if (hint == 0 || SystemClock.elapsedRealtime() >= hintUntil) ""
        else AppLocaleManager.localizedContext(owner).getString(hint)

    fun tick() {
        val now = SystemClock.elapsedRealtime()
        if (waitingForPc != 0 && now >= pcDeadline) {
            waitingForPc = 0
            show(R.string.route_failed, 4500)
        }
        val t = active ?: return
        val elapsed = now - t.since
        val streaming = if (t.choice.goal.pc) DeskLink.relay && DeskLink.state.optBoolean("receiving")
            else !DeskLink.relay && CastService.lastStats.contains("\"streaming\"")
        when {
            !permitted() -> finish(t, "control")
            CastService.running.get() && streaming -> finish(t, "ok")
            t.choice.source.phone && !DeskLink.preparing && !DeskLink.relay -> finish(t, "failed")
            elapsed >= 22000 || elapsed >= 2000 && !CastService.running.get() -> finish(t, "failed")
        }
    }

    fun clear() {
        val t = active
        active = null
        t?.gate?.countDown()
        lastId = 0
        waitingForPc = 0
        hint = 0
    }
}
