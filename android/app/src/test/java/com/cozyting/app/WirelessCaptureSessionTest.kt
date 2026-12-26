package com.cozyting.app

import android.Manifest
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WirelessCaptureSessionTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())
    private val owner = Any()
    private var live = true
    private var online = true
    private var blocks = 1
    private var lease: WirelessDebugSession? = null
    private var enabled: Boolean
        get() = WirelessDebugControl.enabled(ctx)
        set(value) { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", if (value) 1 else 0) }
    private fun session() = WirelessCaptureSession(ctx, Handler(Looper.getMainLooper()),
        optedIn = { true }, online = { online }, live = { live && it === owner },
        progress = { SystemClock.elapsedRealtime() to blocks }, visible = { lease = it })

    @Suppress("DEPRECATION")
    @Before fun system() {
        shadowOf(ctx).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 1)
        enabled = false
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = Shadow.newInstanceOf(NetworkCapabilities::class.java)
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(cm).setNetworkCapabilities(cm.allNetworks.first(), caps)
    }

    private fun startAndRelease(s: WirelessCaptureSession) {
        assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(true))
        assertTrue(enabled && lease?.isTemporary() == true)
        s.handshake(owner, true)
        blocks++
        main.idleFor(Duration.ofMillis(2500))
        assertFalse(enabled)
    }

    @Test fun ordinaryRecoveryThenImmediateLossHoldsOnlyUntilThisCastEnds() {
        val s = session()
        startAndRelease(s)
        main.idleFor(Duration.ofMinutes(40))
        assertTrue(s.prepareRestart(owner))
        s.handshake(owner, true)
        blocks++
        main.idleFor(Duration.ofMillis(2543))
        assertFalse(enabled)
        assertTrue(s.prepareRestart(owner))
        s.handshake(owner, true)
        main.idleFor(Duration.ofSeconds(25))
        assertTrue(enabled)
        s.finish()
        assertFalse(enabled)
        assertNull(lease)
        assertFalse(s.prepareRestart(owner))
        val fresh = session()
        startAndRelease(fresh)
        fresh.finish()
    }

    @Test fun externalRestrictionDuringCastingCannotTriggerAnEnable() {
        val s = session()
        startAndRelease(s)
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0)
        main.idle()
        assertFalse(s.prepareRestart(owner))
        assertEquals(PhoneReturn.DEBUG_UNAVAILABLE, s.failure())
        assertFalse(enabled)
        s.finish()
        assertFalse(enabled)
    }

    @Test fun userChangeAndOldCallbacksCannotTurnOffALaterManualEnable() {
        val s = session()
        assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(true))
        s.handshake(owner, true)
        enabled = false
        main.idle()
        enabled = true
        main.idle()
        s.finish()
        main.idleFor(Duration.ofSeconds(30))
        assertTrue(enabled)
    }

    @Test fun initiallyEnabledNeverClaimedAndStaleOwnersAreRejected() {
        enabled = true
        val s = session()
        assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(false))
        assertFalse(s.prepareRestart(Any()))
        assertTrue(s.prepareRestart(owner))
        assertNull(lease)
        s.finish()
        assertTrue(enabled)
    }

    @Test fun staleReleaseAndSettingsCallbacksCannotAffectAnotherCast() {
        val first = session()
        first.start(true)
        first.handshake(owner, true)
        blocks++
        main.idleFor(Duration.ofMillis(2000))
        assertTrue(first.finish())
        val second = session()
        second.start(true)
        main.idleFor(Duration.ofMillis(520))
        assertTrue(enabled)
        assertFalse(first.prepareRestart(owner))
        assertTrue(second.finish())
        assertFalse(enabled)
    }

    @Test fun noWatchdogLeakAfterIncompleteStartup() {
        val s = session()
        s.start(true)
        assertTrue(enabled)
        main.idleFor(Duration.ofSeconds(21))
        assertFalse(enabled)
        assertTrue(s.finish())
    }

    @Test fun networkTransitionCancelsReopenEvenOnSameAddress() {
        val s = session()
        startAndRelease(s)
        online = false
        s.networkChanged()
        assertFalse(s.prepareRestart(owner))
        online = true
        assertFalse(s.prepareRestart(owner))
        assertFalse(enabled)
        s.finish()
    }
}
