package com.cozyting.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessAdbDiscovery
import com.cozyting.app.capture.shell.WirelessAdbShellClient
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Local UI only. There is no intent, exported component or LAN command to grant this. */
internal class AutomationAccess(private val activity: Activity, private val redraw: () -> Unit) {
    internal enum class Step { BUSY, ALREADY, STOP_FIRST, PAIR, ENABLE, CONFIRM }
    companion object {
        internal const val REQUEST_SETUP = 46
        private val working = AtomicBoolean(false)
        private const val LINK = "io.github.matrixmatrix.cozyting.link"

        internal fun step(grant: Boolean, granted: Boolean, paired: Boolean, enabled: Boolean,
                          active: Boolean, busy: Boolean): Step = when {
            busy -> Step.BUSY
            grant == granted -> Step.ALREADY
            !grant && active -> Step.STOP_FIRST
            !paired -> Step.PAIR
            !enabled -> Step.ENABLE
            else -> Step.CONFIRM
        }

        // The command, package and permission are fixed by the build. Never use a caller's string.
        internal fun operation(packageName: String, grant: Boolean): String? {
            if (packageName != LINK || BuildConfig.APPLICATION_ID != LINK) return null
            return if (grant) "pm grant --user current $LINK android.permission.WRITE_SECURE_SETTINGS"
            else "pm revoke --user current $LINK android.permission.WRITE_SECURE_SETTINGS"
        }
    }

    // Do not let an in-flight grant override a later opt-out on this same card.
    var grantingVolumeKeys = false
        private set
    var wirelessGrantPending = false
        private set
    private val continuation = OnDemandReturn()
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var rendered: List<Boolean>? = null
    @Volatile private var generation = 0
    private fun paired() = PairingNotificationGuide.keyStore(activity).isPaired()
    private fun granted() = WirelessDebugControl.canWrite(activity)
    private fun state() = listOf(granted(), paired(), WirelessDebugControl.enabled(activity), working.get())
    private fun active() = CastService.running.get()
    private fun usable() = !activity.isFinishing && !activity.isDestroyed
    private fun message(id: Int) = Toast.makeText(activity, id, Toast.LENGTH_LONG).show()

    fun close() {
        generation++
        dialog?.dismiss()
        dialog = null
    }

    fun refreshIfChanged() {
        resumeSetup()
        if (rendered != null && usable() && rendered != state()) redraw()
    }

    fun addTo(parent: LinearLayout, palette: UiPalette, guide: Boolean = false) {
        if (Build.VERSION.SDK_INT < 30 || activity.packageName != LINK) return
        val now = state()
        rendered = now
        val (allowed, paired, wifi, busy) = now
        if (guide && allowed) return
        fun dp(n: Int) = UiComponents.dp(activity, n)
        val box = UiComponents.panelCard(activity, palette, 12)
        parent.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(6) })
        fun line(id: Int, strong: Boolean = false, color: Int = palette.textSecondary) {
            box.addView(TextView(activity).apply {
                setText(id)
                textSize = if (strong) 14f else 12.5f
                setTextColor(color)
                if (strong) setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, dp(5))
            })
        }
        line(if (guide) R.string.access_guide else R.string.access_title, true, palette.textPrimary)
        if (!guide) line(R.string.access_shared)
        line(if (allowed) R.string.access_granted else R.string.access_denied, true,
            if (allowed) palette.statusSuccess else palette.statusWarning)
        line(when {
            busy -> R.string.access_busy
            guide -> R.string.access_guide_help
            !paired -> R.string.access_need_pair
            !wifi && !allowed -> R.string.access_paired
            allowed -> R.string.access_active
            else -> R.string.access_ready
        })
        val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        box.addView(buttons)
        val caption = when {
            !paired && !allowed -> R.string.access_pair
            allowed -> R.string.access_drop
            else -> R.string.access_get
        }
        val action = UiComponents.tonalButton(activity, palette, activity.getString(caption), !allowed) {
            request(!allowed)
        }.apply {
            filterTouchesWhenObscured = true
            isEnabled = !busy
            if (busy) alpha = .55f
        }
        buttons.addView(action, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.65f))
        if (!guide) {
            buttons.addView(UiComponents.tonalButton(activity, palette, activity.getString(R.string.access_check)) {
                redraw()
                message(if (granted()) R.string.access_granted else R.string.access_denied)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        }
    }

    /** Called only for an explicit tap on a disabled-by-permission feature. */
    fun offer(feature: OnDemandFeature) {
        if (!usable() || !activity.hasWindowFocus() || dialog?.isShowing == true) return
        if (activity.packageName != LINK || Build.VERSION.SDK_INT < 30) {
            message(R.string.access_manual_only)
            return
        }
        if (working.get()) { message(R.string.access_busy); return }
        continuation.clear()
        if (granted()) { complete(feature); return }
        val guide = AlertDialog.Builder(activity)
            .setTitle(R.string.access_needed_title)
            .setMessage(activity.getString(feature.reason) + "\n\n" + activity.getString(R.string.access_after_grant))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.access_continue, null)
            .create()
        showGuarded(guide) { proceed(true, feature) }
    }

    private fun showGuarded(d: AlertDialog, proceed: () -> Unit) {
        dialog = d
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            filterTouchesWhenObscured = true
            setOnClickListener {
                if (!usable() || dialog !== d || !d.isShowing || !hasWindowFocus()) return@setOnClickListener
                d.dismiss()
                proceed()
            }
        }
    }

    private fun complete(feature: OnDemandFeature) {
        val prefs = PrefsCastSettingsStore(activity)
        val timeout = if (feature.changesTimeout) AdbAuthorizationTimeout(activity) else null
        val ok = feature.enableIfGranted(prefs, granted(), timeout)
        redraw()
        message(when {
            ok -> feature.done
            feature.changesTimeout -> R.string.adb_timeout_failed
            else -> R.string.access_failed
        })
    }

    private fun launchSetup(intent: Intent, feature: OnDemandFeature?, from: OnDemandReturn.From) {
        runCatching {
            if (feature == null) {
                activity.startActivity(intent)
            } else {
                continuation.leave(feature, from)
                activity.startActivityForResult(intent, REQUEST_SETUP)
            }
        }.onFailure {
            continuation.clear()
            message(R.string.access_manual_only)
        }
    }

    fun setupReturned(ok: Boolean) {
        continuation.onResult(ok)
        // Android delivers the result before onResume. The foreground ticker also
        // retries if the pairing guide is still finishing a permission request.
        main.post { resumeSetup() }
    }

    private fun resumeSetup() {
        if (!usable() || dialog?.isShowing == true) return
        val request = continuation.take(activity.hasWindowFocus(), working.get()) ?: return
        when {
            granted() -> complete(request.feature)
            !paired() -> redraw()
            request.from == OnDemandReturn.From.SETTINGS && !WirelessDebugControl.enabled(activity) -> redraw()
            else -> proceed(true, request.feature)
        }
    }

    private fun request(grant: Boolean) {
        if (!usable() || !activity.hasWindowFocus() || dialog?.isShowing == true) return
        continuation.clear()
        proceed(grant, null)
    }

    private fun proceed(grant: Boolean, feature: OnDemandFeature?) {
        when (step(grant, granted(), paired(), WirelessDebugControl.enabled(activity), active(), working.get())) {
            Step.BUSY -> { message(R.string.access_busy); return }
            Step.ALREADY -> {
                if (feature != null) complete(feature) else redraw()
                return
            }
            Step.STOP_FIRST -> { message(R.string.access_stop_first); return }
            Step.PAIR -> {
                launchSetup(Intent(activity, WirelessDebugGuideActivity::class.java),
                    feature, OnDemandReturn.From.PAIRING)
                return
            }
            Step.ENABLE -> {
                val enable = AlertDialog.Builder(activity).setTitle(R.string.access_open)
                    .setMessage(if (feature == null) R.string.access_turn_on else R.string.access_return_from_debug)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.access_open, null)
                    .create()
                showGuarded(enable) {
                    launchSetup(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                        feature, OnDemandReturn.From.SETTINGS)
                }
                return
            }
            Step.CONFIRM -> Unit
        }
        val d = AlertDialog.Builder(activity)
            .setTitle(if (grant) R.string.access_confirm else R.string.access_revoke_title)
            .setMessage(if (grant) R.string.access_consent else R.string.access_revoke_details)
            .setNegativeButton(if (grant) R.string.access_skip else android.R.string.cancel, null)
            .setPositiveButton(if (grant) R.string.access_grant_now else R.string.access_revoke_now, null)
            .create()
        showGuarded(d) {
            if (!grant && active()) { message(R.string.access_stop_first); return@showGuarded }
            if (!working.compareAndSet(false, true)) return@showGuarded
            grantingVolumeKeys = grant && feature == OnDemandFeature.VOLUME_KEYS
            wirelessGrantPending = grant && feature != null && !grantingVolumeKeys
            val ticket = generation
            val context = activity.applicationContext
            redraw()
            thread(name = "link-local-permission") {
                val result = runCatching { applyConfirmed(context, grant, ticket) }.getOrDefault(R.string.access_no_adb)
                main.post {
                    wirelessGrantPending = false
                    grantingVolumeKeys = false
                    working.set(false)
                    if (ticket == generation && usable()) {
                        if (feature != null && grant && result == R.string.access_ok) {
                            complete(feature)
                        } else {
                            redraw()
                            message(result)
                        }
                    }
                }
            }
        }
    }

    private fun applyConfirmed(ctx: Context, grant: Boolean, ticket: Int): Int {
        val command = operation(ctx.packageName, grant) ?: return R.string.access_failed
        val store = PairingNotificationGuide.keyStore(ctx)
        if (store.trust.rejected) return R.string.adb_pairing_rejected
        if (!store.isPaired() || !WirelessDebugControl.enabled(ctx)) return R.string.access_no_adb
        val trustTicket = store.trust.ticket()
        val ep = WirelessAdbDiscovery(ctx).waitForLocalConnection(5000L) ?: return R.string.access_no_adb
        if (ep.host != "127.0.0.1" || ep.port !in 1..65535) return R.string.access_no_adb
        val identity = store.getOrCreateIdentity()
        if (ticket != generation || (!grant && active())) return R.string.access_failed
        if (WirelessDebugControl.canWrite(ctx) != grant) {
            val reply = WirelessAdbShellClient.runShellCommand("127.0.0.1", ep.port, identity, command)
            if (reply is WirelessAdbShellClient.ShellResult.Error && reply.pairingRejected) {
                store.trust.record(trustTicket, reply)
                return R.string.adb_pairing_rejected
            }
            // A successful ADB transport does not mean that PackageManager accepted the change.
            for (i in 0..12) {
                if (WirelessDebugControl.canWrite(ctx) == grant) break
                if (i < 12) Thread.sleep(100)
            }
            if (WirelessDebugControl.canWrite(ctx) != grant) {
                return if (reply is WirelessAdbShellClient.ShellResult.Error) R.string.access_no_adb else R.string.access_failed
            }
        }
        return if (grant) R.string.access_ok else R.string.access_removed
    }
}
