package com.cozyting.app

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import com.cozyting.app.CaptureDebugPolicy.Step
import com.cozyting.app.WirelessDebugControl.Result
import com.cozyting.app.diag.AppLog

/**
 * Owns all temporary switch writes for one cast. Neither the UI nor a helper
 * callback owns a setting. The settings observer outlives individual leases.
 * Do not take captureLock or wait on the shell transport under this lock.
 */
internal class WirelessCaptureSession(
    private val context: Context,
    private val main: Handler,
    private val selection: () -> WirelessDebugMode,
    private val online: () -> Boolean,
    private val live: (Any) -> Boolean,
    private val progress: () -> Pair<Long, Int>,
    private val visible: (WirelessDebugSession?) -> Unit,
) {
    // A policy selection never changes the live output. Switching to manual
    // also prevents further automatic enables during this cast.
    private val mode = selection()
    private val policy = CaptureDebugPolicy()
    private var lease: WirelessDebugSession? = null
    private var unwatch: (() -> Unit)? = null
    private var revision = 0L
    private var finished = false
    private var hold = false
    private var failedDiscovery = false
    private var pairingRejected = false
    private var blocked = false
    private var restoreFailed = false

    private fun snapshot(lan: Boolean = online()) = WirelessDebugControl.signals(
        context, lan, mode.automatic && selection().automatic,
    )

    @Synchronized
    fun start(requestSwitch: Boolean): Result {
        check(!finished && unwatch == null)
        // CastLan is attached after service preflight. request() validates Wi-Fi itself.
        unwatch = runCatching {
            WirelessDebugControl.observe(context, main) { settingChanged() }
        }.getOrNull()
        val signals = snapshot(true)
        policy.observe(signals)
        if (!signals.allowed || signals.enabled == null) return Result.USE_SETTINGS
        if (signals.enabled) return Result.SUBMITTED
        if (!requestSwitch || !signals.optedIn || unwatch == null) return Result.USE_SETTINGS
        return open(holdOpen = false)
    }

    @Synchronized private fun settingChanged() {
        if (finished) return
        lease?.onSettingChanged()
        policy.observe(snapshot(true))
    }

    @Synchronized fun networkChanged() { policy.networkTransition() }

    @Synchronized fun canReuse(): Boolean =
        !finished && !pairingRejected && policy.canReuseAfterNetwork(snapshot())

    @Synchronized fun discoveryFailed(owner: Any) {
        if (!finished && live(owner)) failedDiscovery = true
    }

    @Synchronized fun pairingRejected(owner: Any) {
        if (!finished && live(owner)) pairingRejected = true
    }

    @Synchronized fun failure(): PhoneReturn = when {
        pairingRejected -> PhoneReturn.PAIRING_REJECTED
        blocked || failedDiscovery -> PhoneReturn.DEBUG_UNAVAILABLE
        else -> PhoneReturn.INPUT_LOST
    }

    /** Worker only. Revalidate the owner, LAN, permission and settings before a write. */
    fun prepareRestart(owner: Any): Boolean {
        val plan = synchronized(this) {
            if (finished || !live(owner) || pairingRejected) return false
            failedDiscovery = false
            blocked = false
            val signals = snapshot()
            val step = policy.onHelperExit(SystemClock.elapsedRealtime(), signals)
            trace("plan", step, signals)
            when (step) {
                Step.USE_ENABLED -> return true
                Step.WAIT_FOR_LAN -> return false
                Step.RETURN_LOCAL -> { blocked = true; return false }
                else -> step
            }
        }
        Thread.sleep(400L)
        return synchronized(this) {
            if (finished || !live(owner) || pairingRejected) return false
            val signals = snapshot()
            val step = policy.confirm(plan, signals)
            if (step != plan) trace("recheck", step, signals)
            val permitted = when (step) {
                Step.USE_ENABLED -> true
                Step.REOPEN, Step.REOPEN_AND_HOLD ->
                    unwatch != null && open(step == Step.REOPEN_AND_HOLD) == Result.SUBMITTED
                else -> false
            }
            blocked = !permitted && step != Step.WAIT_FOR_LAN
            permitted
        }
    }

    private fun trace(phase: String, step: Step, signals: CaptureDebugPolicy.Signals) {
        AppLog.i(TAG, "CAPTURE recovery $phase=$step reason=" + (policy.block?.name ?: "none") +
            " wireless=" + signals.enabled + " usb=" + WirelessDebugControl.usbForDiagnostics(context))
    }

    private fun open(holdOpen: Boolean): Result {
        if (lease != null) return Result.USE_SETTINGS
        val current = WirelessDebugControl.newSession(context)
        val result = runCatching { current.begin() }.getOrDefault(Result.USE_SETTINGS)
        if (result != Result.SUBMITTED || !current.isTemporary()) {
            current.finish()
            return if (result == Result.SUBMITTED && !WirelessDebugControl.enabled(context))
                Result.USE_SETTINGS else result
        }
        hold = holdOpen || mode == WirelessDebugMode.KEEP_ON
        AppLog.i(TAG, "CAPTURE acquired temporary wireless switch mode=" + mode.id + " hold=$hold")
        lease = current
        visible(current)
        policy.observe(snapshot(true))
        val ticket = ++revision
        main.postDelayed({
            synchronized(this) { if (!finished && ticket == revision) release() }
        }, 20_000)
        return result
    }

    @Synchronized fun handshake(owner: Any, ok: Boolean) {
        if (finished || !live(owner)) return
        val current = lease ?: return
        if (!ok || !current.isTemporary()) {
            release()
            return
        }
        val ticket = ++revision
        if (hold) {
            val reason = if (mode == WirelessDebugMode.KEEP_ON) "user_choice" else "release_dependency"
            AppLog.i(TAG, "CAPTURE temporary wireless switch held until stop reason=$reason")
            return
        }
        val start = SystemClock.elapsedRealtime()
        val firstBlock = progress().second
        main.postDelayed(object : Runnable {
            override fun run() {
                synchronized(this@WirelessCaptureSession) {
                    if (finished || revision != ticket) return
                    if (!live(owner)) { release(); return }
                    val (beat, blocks) = progress()
                    val age = SystemClock.elapsedRealtime() - start
                    if (DebugWindow.release(age, beat >= start, blocks != firstBlock)) {
                        val healthy = beat >= start && blocks != firstBlock
                        if (release(healthy) && healthy) watchRecoveredInput(owner, blocks)
                    } else main.postDelayed(this, 500)
                }
            }
        }, 2500)
    }

    /** A one-shot observation only. Never reopen the switch on a timer. */
    private fun watchRecoveredInput(owner: Any, firstBlock: Int) {
        val ticket = revision
        val start = SystemClock.elapsedRealtime()
        main.postDelayed({
            synchronized(this) {
                if (finished || ticket != revision || !live(owner) || !online()) return@postDelayed
                val (beat, blocks) = progress()
                val now = SystemClock.elapsedRealtime()
                if (beat > start && now - beat in 0..2000L && blocks != firstBlock) {
                    policy.verifiedProgress(now)
                }
            }
        }, CaptureDebugPolicy.STABLE_MS)
    }

    private fun release(healthy: Boolean = false): Boolean {
        revision++
        val current = lease ?: return false
        lease = null
        visible(null)
        val owned = current.isTemporary() && WirelessDebugControl.enabled(context)
        val ok = runCatching { current.finish() }.getOrDefault(false)
        if (ok && owned && !WirelessDebugControl.enabled(context)) {
            policy.releasedByLink(SystemClock.elapsedRealtime(), healthy)
            AppLog.i(TAG, "CAPTURE released temporary debug switch healthy=$healthy")
            return true
        } else if (!ok) {
            restoreFailed = true
            AppLog.w(TAG, "CAPTURE could not restore temporary debug switch")
        }
        return false
    }

    /** Propagate any unresolved cleanup issue to the existing status card. */
    @Synchronized fun finish(): Boolean {
        if (finished) return !restoreFailed
        finished = true
        runCatching { unwatch?.invoke() }
        unwatch = null
        release()
        return !restoreFailed
    }

    private companion object { const val TAG = "CozyTing" }
}
