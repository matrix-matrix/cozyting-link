package com.cozyting.app

import android.Manifest
import android.content.Context
import android.os.UserManager
import android.provider.Settings
import android.view.View
import android.widget.CheckBox
import com.cozyting.app.AdbAuthorizationTimeout.Result
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.ui.PrefsCastSettingsStore
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h740dp-xxhdpi")
class AdbAuthorizationTimeoutTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val resolver get() = app.contentResolver
    private val key = AdbAuthorizationTimeout.SETTING
    private var systemValue: String? = "604800000"
    private var editable = true
    private var writes = 0
    private fun policy() = AdbAuthorizationTimeout(app, { systemValue }, {
        writes++
        systemValue = it.toString()
        true
    }, { editable })

    @Before fun init() {
        app.getSharedPreferences("link_debug_timeout",Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun newPairingOffersDefaultButOnlyCompletionChangesTimeout() {
        val policy = policy()
        assertTrue(policy.chosen)
        assertFalse(policy.awaitingFinish)
        policy.paired()
        assertEquals(0,writes)
        assertTrue(policy.awaitingFinish)
        assertEquals(Result.APPLIED, policy().finishPairing(true))
        assertEquals("0", systemValue)
        assertEquals(Result.UNCHANGED, policy.finishPairing(true))
        assertEquals(1,writes)
        assertEquals(Result.APPLIED, policy().setDisabled(false))
        assertEquals("604800000",systemValue)
    }

    @Test fun optOutAndRejectedOrMissingPairingDoNothing() {
        val policy = policy()
        assertEquals(Result.UNCHANGED,policy.finishPairing(true))
        policy.paired()
        assertEquals(Result.UNCHANGED,policy.finishPairing(false))
        policy.chosen = false
        assertFalse(policy().chosen)
        assertEquals(Result.UNCHANGED,policy().finishPairing(true))
        assertEquals(0,writes)
    }

    @Test fun revocationNeverDefersAWriteUntilAnUnrelatedGrant() {
        val policy = policy()
        policy.paired()
        editable = false
        assertEquals(Result.DENIED,policy.finishPairing(true))
        editable = true
        assertEquals(Result.UNCHANGED,policy().finishPairing(true))
        assertEquals(0,writes)
    }

    @Test fun preservesNonDefaultAndSystemChanges() {
        systemValue = "3600123"
        val policy = policy()
        policy.paired()
        systemValue = "400000"
        assertEquals(Result.UNCHANGED,policy.finishPairing(true))
        assertEquals(Result.FAILED,policy.setDisabled(true,3600123L))
        assertEquals(0,writes)
        assertEquals(Result.APPLIED,policy.setDisabled(true))
        assertEquals(400000L,policy().restoreValue)
        assertEquals(Result.UNCHANGED,policy.setDisabled(true))
        assertEquals(Result.APPLIED,policy().setDisabled(false))
        assertEquals("400000",systemValue)
        assertEquals(2,writes)
    }

    @Test fun noChangesOnAlreadyDisabledOrUnreadableOrRejectedWrite() {
        systemValue = "0"
        val policy = policy()
        policy.paired()
        assertFalse(policy.awaitingFinish)
        assertEquals(Result.UNCHANGED,policy.finishPairing(true))
        systemValue = "bad"
        assertEquals(Result.FAILED,policy.setDisabled(true))
        assertEquals(0,writes)
        systemValue = null
        assertEquals(604800000L,policy.current)
        assertEquals(Result.FAILED,AdbAuthorizationTimeout(app, {throw SecurityException()}, {true}, {true}).setDisabled(true))
        assertEquals(Result.FAILED,AdbAuthorizationTimeout(app, {"604800000"}, {false}, {true}).setDisabled(true))
        assertEquals(Result.FAILED,AdbAuthorizationTimeout(app, {"604800000"}, {true}, {true}).setDisabled(true))
    }

    @Test fun separatePermissionActionDoesNotChangeCastingMode() {
        val prefs = PrefsCastSettingsStore(app)
        prefs.wirelessDebugMode = WirelessDebugMode.KEEP_ON
        prefs.volumeKeysOnDemand = false
        assertFalse(OnDemandFeature.DISABLE_AUTH_TIMEOUT.enableIfGranted(prefs, false, policy()))
        assertEquals(0,writes)
        assertTrue(OnDemandFeature.DISABLE_AUTH_TIMEOUT.enableIfGranted(prefs,true,policy()))
        assertEquals("0",systemValue)
        assertTrue(OnDemandFeature.RESTORE_AUTH_TIMEOUT.enableIfGranted(prefs,true,policy()))
        assertEquals("604800000",systemValue)
        assertEquals(WirelessDebugMode.KEEP_ON,prefs.wirelessDebugMode)
        assertFalse(prefs.volumeKeysOnDemand)
    }

    private fun grant() {
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        shadowOf(app.getSystemService(UserManager::class.java)).setIsSystemUser(true)
        Settings.Global.putLong(resolver,key,604800000L)
        Settings.Global.putInt(resolver,"adb_wifi_enabled",0)
    }

    @Test fun pairingGuideExplainsScopeAndDoesNotWriteUntilDone() {
        grant()
        val store = PairingNotificationGuide.keyStore(app)
        val c = Robolectric.buildActivity(WirelessDebugGuideActivity::class.java).setup()
        try {
            c.windowFocusChanged(true)
            fun choice() = c.get().window.decorView.findViewWithTag<CheckBox>(R.string.adb_timeout_intro)
            assertTrue(choice().isChecked)
            val matches = arrayListOf<View>()
            c.get().window.decorView.findViewsWithText(matches,app.getString(R.string.adb_timeout_scope),View.FIND_VIEWS_WITH_TEXT)
            assertTrue(matches.isNotEmpty())
            store.getOrCreateIdentity()
            store.markPaired()
            AdbAuthorizationTimeout(app).paired()
            ReflectionHelpers.callInstanceMethod<Unit>(c.get(),"renderUi")
            assertTrue(choice().isChecked)
            assertEquals(604800000L,Settings.Global.getLong(resolver,key))
            ReflectionHelpers.callInstanceMethod<Unit>(c.get(),"applyAndFinish")
            assertEquals(0L,Settings.Global.getLong(resolver,key))
            assertEquals(0,Settings.Global.getInt(resolver,"adb_wifi_enabled"))
        } finally { store.clearPairing(); c.pause().stop().destroy() }
    }

    @Test fun existingPairingOrRecheckDoesNotChangeTheSystem() {
        grant()
        val store = PairingNotificationGuide.keyStore(app)
        store.getOrCreateIdentity()
        store.markPaired()
        val c = Robolectric.buildActivity(WirelessDebugGuideActivity::class.java).setup()
        try {
            c.windowFocusChanged(true)
            assertNull(c.get().window.decorView.findViewWithTag<View>(R.string.adb_timeout_intro))
            ReflectionHelpers.callInstanceMethod<Unit>(c.get(),"applyAndFinish")
            assertEquals(604800000L,Settings.Global.getLong(resolver,key))
        } finally { store.clearPairing(); c.pause().stop().destroy() }
    }

    @Test fun uncheckingTheDefaultSurvivesPairingAndExplicitFinish() {
        grant()
        val store = PairingNotificationGuide.keyStore(app)
        val c = Robolectric.buildActivity(WirelessDebugGuideActivity::class.java).setup()
        try {
            c.windowFocusChanged(true)
            fun choice() = c.get().window.decorView.findViewWithTag<CheckBox>(R.string.adb_timeout_intro)
            assertTrue(choice().isChecked)
            choice().performClick()
            store.getOrCreateIdentity()
            store.markPaired()
            AdbAuthorizationTimeout(app).paired()
            ReflectionHelpers.callInstanceMethod<Unit>(c.get(),"renderUi")
            assertFalse(choice().isChecked)
            ReflectionHelpers.callInstanceMethod<Unit>(c.get(),"applyAndFinish")
            assertEquals(604800000L,Settings.Global.getLong(resolver,key))
            assertFalse(AdbAuthorizationTimeout(app).awaitingFinish)
        } finally { store.clearPairing(); c.pause().stop().destroy() }
    }

    @Test fun settingsSwitchIsReversibleAndIndependent() {
        grant()
        val store = PairingNotificationGuide.keyStore(app)
        store.getOrCreateIdentity()
        store.markPaired()
        val prefs = PrefsCastSettingsStore(app)
        prefs.captureEngineMode = CaptureEngineMode.WIRELESS_DEBUG
        prefs.wirelessDebugMode = WirelessDebugMode.KEEP_ON
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            c.windowFocusChanged(true)
            fun row() = c.get().window.decorView.findViewWithTag<View>(R.string.adb_timeout_title)
            fun checkSummary(on: Boolean) {
                val a = c.get()
                assertEquals("ADB 授权永不超时", a.getString(R.string.adb_timeout_title))
                val summary = a.getString(if (on) R.string.adb_timeout_on else R.string.adb_timeout_off,
                    a.getString(R.string.adb_timeout_days, 7))
                assertTrue(summary.startsWith(if (on) "已开启" else "已关闭"))
                val found = ArrayList<View>()
                a.window.decorView.findViewsWithText(found, summary, View.FIND_VIEWS_WITH_TEXT)
                assertEquals(1, found.size)
                assertEquals(on, row().createAccessibilityNodeInfo().isChecked)
            }
            checkSummary(false)
            assertTrue(row().isEnabled)
            assertEquals(604800000L,Settings.Global.getLong(resolver,key))
            assertTrue(row().performClick())
            assertEquals(0L,Settings.Global.getLong(resolver,key))
            assertEquals("value from settings reader",0L,AdbAuthorizationTimeout(c.get()).current)
            assertTrue(c.get().hasWindowFocus())
            assertTrue(row().isEnabled)
            checkSummary(true)
            assertTrue(row().performClick())
            assertEquals(604800000L,Settings.Global.getLong(resolver,key))
            checkSummary(false)
            assertEquals(0,Settings.Global.getInt(resolver,"adb_wifi_enabled"))
            assertEquals(WirelessDebugMode.KEEP_ON,prefs.wirelessDebugMode)
        } finally { store.clearPairing(); c.pause().stop().destroy() }
    }
}
