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
    private var mode = WirelessDebugMode.SMART
    private var lease: WirelessDebugSession? = null
    private var enabled: Boolean
        get() = WirelessDebugControl.enabled(ctx)
        set(value) { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", if (value) 1 else 0) }
    private fun session() = WirelessCaptureSession(ctx, Handler(Looper.getMainLooper()),
        selection = { mode }, online = { online }, live = { live && it === owner },
        progress = { SystemClock.elapsedRealtime() to blocks }, visible = { lease = it })

    @Test fun staleRejectionIgnoredAndCurrentPairingFailureStopsRetries() {
        mode = WirelessDebugMode.KEEP_ON
        val s = session()
        s.start(true)
        assertTrue(enabled)
        s.pairingRejected(Any())
        assertEquals(PhoneReturn.INPUT_LOST,s.failure())
        s.pairingRejected(owner)
        s.handshake(owner,false)
        assertEquals(PhoneReturn.PAIRING_REJECTED,s.failure())
        assertFalse(s.prepareRestart(owner))
        assertFalse(s.canReuse())
        assertFalse(enabled)
        s.finish()
    }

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

    @Test fun keepOnIsTemporaryThroughAnEntireCastAndRestoresAtStop() {
        mode = WirelessDebugMode.KEEP_ON
        val s = session()
        assertFalse(enabled)
        assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(true))
        assertTrue(lease?.isTemporary() == true)
        s.handshake(owner, true)
        blocks++
        main.idleFor(Duration.ofMinutes(20))
        usb(false)
        assertTrue(enabled)
        assertTrue(s.prepareRestart(owner))
        s.handshake(owner, true)
        main.idleFor(Duration.ofMinutes(5))
        assertTrue(enabled)
        assertTrue(s.finish())
        assertFalse(enabled)
        assertNull(lease)
    }

    @Test fun allModesPreserveAnExistingUserSwitch() {
        for (choice in WirelessDebugMode.entries) {
            mode = choice
            enabled = true
            val s = session()
            assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(true))
            s.handshake(owner, true)
            main.idleFor(Duration.ofSeconds(40))
            assertNull(lease)
            s.finish()
            assertTrue(enabled)
        }
    }

    @Test fun manualModeRejectsDeferredOrStaleSwitchRequests() {
        mode = WirelessDebugMode.MANUAL
        val s = session()
        assertEquals(WirelessDebugControl.Result.USE_SETTINGS, s.start(true))
        mode = WirelessDebugMode.KEEP_ON
        assertFalse(s.prepareRestart(owner))
        assertFalse(enabled)
        s.finish()
    }

    @Test fun failedStartupReleasesKeepOnAndUserOverrideIsPreserved() {
        mode = WirelessDebugMode.KEEP_ON
        val failed = session()
        failed.start(true)
        failed.handshake(owner, false)
        assertFalse(enabled)
        failed.finish()
        val second = session()
        second.start(true)
        second.handshake(owner, true)
        enabled = false
        main.idle()
        assertFalse(second.prepareRestart(owner))
        enabled = true
        main.idle()
        second.finish()
        assertTrue(enabled)
    }

    @Test fun changingPolicyWhileCastingTakesEffectAtTheNextStart() {
        mode = WirelessDebugMode.KEEP_ON
        val first = session()
        first.start(true)
        first.handshake(owner, true)
        mode = WirelessDebugMode.SMART
        main.idleFor(Duration.ofSeconds(31))
        assertTrue(enabled)
        first.finish()
        val next = session()
        startAndRelease(next)
        next.finish()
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

    private fun usb(enabled: Boolean) {
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, if (enabled) 1 else 0)
        main.idle()
    }

    @Test fun usbTurnsOffDuringCaptureThenReleaseTriggers43msDependencyPath() {
        val s = session()
        startAndRelease(s)
        main.idleFor(Duration.ofMillis(26478))
        usb(false)
        assertFalse(enabled) // No helper loss, no reason for a switch write.
        assertTrue(s.prepareRestart(owner))
        assertTrue(enabled)
        s.handshake(owner, true)
        blocks++
        main.idleFor(Duration.ofMillis(2543))
        assertFalse(enabled)
        assertTrue(s.prepareRestart(owner))
        s.handshake(owner, true)
        usb(true)
        main.idleFor(Duration.ofSeconds(35))
        assertTrue(enabled && lease?.isTemporary() == true)
        assertTrue(s.finish())
        assertFalse(enabled)
        assertEquals(1, Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED))
    }

    @Test fun usbChangesAndUnknownUsbStateDoNotInvalidateManualWirelessDebugging() {
        enabled = true
        val s = session()
        assertEquals(WirelessDebugControl.Result.SUBMITTED, s.start(false))
        usb(false)
        assertTrue(s.prepareRestart(owner))
        usb(true)
        assertTrue(s.prepareRestart(owner))
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, -1)
        main.idle()
        assertTrue(s.prepareRestart(owner))
        assertNull(lease)
        s.finish()
        assertTrue(enabled)
    }

    @Test fun usbDisabledBeforeStartAndUsbTransientDropHaveEquivalentResults() {
        for (initial in listOf(true, false)) {
            usb(initial)
            val s = session()
            startAndRelease(s)
            main.idleFor(Duration.ofSeconds(10))
            usb(false)
            usb(true)
            assertTrue(s.prepareRestart(owner))
            s.handshake(owner, true)
            blocks++
            main.idleFor(Duration.ofSeconds(3))
            assertFalse(enabled)
            s.finish()
        }
    }

    @Test fun disablingDeveloperOptionsOrOptingOutStopsReopen() {
        for (disableDev in listOf(false, true)) {
            mode = WirelessDebugMode.SMART
            val s = session()
            startAndRelease(s)
            if (disableDev) Settings.Global.putInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0)
            else mode = WirelessDebugMode.MANUAL
            main.idle()
            assertFalse(s.prepareRestart(owner))
            assertEquals(PhoneReturn.DEBUG_UNAVAILABLE, s.failure())
            assertFalse(enabled)
            s.finish()
        }
    }

    @Test fun explicitAndroidRestrictionWinsEvenIfWirelessSwitchIsOn() {
        val manager = ctx.getSystemService(android.os.UserManager::class.java)
        val key = android.os.UserManager.DISALLOW_DEBUGGING_FEATURES
        shadowOf(manager).setUserRestriction(android.os.Process.myUserHandle(), key, true)
        try {
            assertEquals(WirelessDebugControl.Result.USE_SETTINGS, WirelessDebugControl.request(ctx, true))
            assertFalse(enabled)
            enabled = true
            val s = session()
            assertEquals(WirelessDebugControl.Result.USE_SETTINGS, s.start(false))
            assertFalse(s.prepareRestart(owner))
            s.finish()
            assertTrue(enabled)
        } finally {
            shadowOf(manager).setUserRestriction(android.os.Process.myUserHandle(), key, false)
        }
    }

    @Test fun noNewAttemptAfterExternalWirelessOff() {
        val s = session()
        enabled = true
        s.start(false)
        enabled = false
        main.idle()
        assertFalse(s.prepareRestart(owner))
        assertFalse(enabled)
        enabled = true
        main.idle()
        assertTrue(s.prepareRestart(owner))
        assertNull(lease)
        s.finish()
        assertTrue(enabled)
    }

    @Test fun onlyAStableStreamCanRearmAnOrdinaryRepair() {
        for (frames in listOf(false, true)) {
            val s = session()
            startAndRelease(s)
            main.idleFor(Duration.ofSeconds(10))
            assertTrue(s.prepareRestart(owner))
            s.handshake(owner, true)
            blocks++
            main.idleFor(Duration.ofSeconds(3))
            if (frames) blocks++
            main.idleFor(Duration.ofSeconds(31))
            assertEquals(frames, s.prepareRestart(owner))
            s.finish()
            assertFalse(enabled)
        }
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
