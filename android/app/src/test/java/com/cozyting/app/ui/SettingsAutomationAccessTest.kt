package com.cozyting.app.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import com.cozyting.app.BuildConfig
import com.cozyting.app.R
import com.cozyting.app.SettingsActivity
import com.cozyting.app.WirelessDebugControl
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowViewRootImpl

/** Exercise the actual settings switches. All permission changes affect only Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h915dp-xxhdpi")
class SettingsAutomationAccessTest {
    private val wifi = R.string.wifi_debug_auto
    private val keys = R.string.cast_keys_on_demand
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PrefsCastSettingsStore(app)
    private val main get() = shadowOf(Looper.getMainLooper())
    private lateinit var controller: ActivityController<SettingsActivity>
    private val screen get() = controller.get()

    private fun setPermission(enabled: Boolean) {
        val permission = Manifest.permission.WRITE_SECURE_SETTINGS
        if (enabled) shadowOf(app).grantPermissions(permission) else shadowOf(app).denyPermissions(permission)
        assertEquals(enabled, WirelessDebugControl.canWrite(app))
    }

    private fun withSettings(granted: Boolean = false, test: () -> Unit) {
        // The separate acceptance package is deliberately ineligible for the grant flow.
        assumeFalse(BuildConfig.IS_ACCEPTANCE)
        val before = prefs
        val oldEngine = before.captureEngineMode
        val oldWifi = before.wirelessDebugOnDemand
        val oldKeys = before.volumeKeysOnDemand
        val oldPermission = WirelessDebugControl.canWrite(app)
        val resolver = app.contentResolver
        val oldDebug = Settings.Global.getString(resolver, "adb_wifi_enabled")
        val oldServices = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        try {
            before.captureEngineMode = CaptureEngineMode.WIRELESS_DEBUG
            before.wirelessDebugOnDemand = false
            before.volumeKeysOnDemand = false
            setPermission(granted)
            controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            controller.windowFocusChanged(true)
            main.idle()
            assertTrue(screen.hasWindowFocus())
            assertFalse(PairingNotificationGuide.keyStore(screen).isPaired())
            test()
            // Opting into future automation must never enable either system switch here.
            assertEquals(oldDebug, Settings.Global.getString(resolver, "adb_wifi_enabled"))
            assertEquals(oldServices, Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
        } finally {
            if (::controller.isInitialized) controller.pause().stop().destroy()
            before.captureEngineMode = oldEngine
            before.wirelessDebugOnDemand = oldWifi
            before.volumeKeysOnDemand = oldKeys
            setPermission(oldPermission)
        }
    }

    private fun expectChoices(wireless: Boolean, volume: Boolean) {
        assertEquals(wireless, prefs.wirelessDebugOnDemand)
        assertEquals(volume, prefs.volumeKeysOnDemand)
    }

    private fun tap(id: Int) {
        val row = requireNotNull(screen.window.decorView.findViewWithTag<View>(id)) { screen.getString(id) }
        assertTrue(screen.getString(id), row.isEnabled && row.isClickable)
        assertTrue(row.performClick())
        main.idle()
    }

    private fun explanation(id: Int): AlertDialog {
        tap(id)
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertTrue(dialog.isShowing)
        val decor = requireNotNull(dialog.window).decorView
        fun contains(text: Int): Boolean {
            val matches = arrayListOf<View>()
            decor.findViewsWithText(matches, screen.getString(text), View.FIND_VIEWS_WITH_TEXT)
            return matches.isNotEmpty()
        }
        assertTrue(contains(R.string.access_needed_title))
        assertTrue(contains(if (id == wifi) R.string.access_need_wifi_demand else R.string.access_need_keys_demand))
        assertEquals(screen.getString(android.R.string.cancel),
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).text.toString())
        assertEquals(screen.getString(R.string.access_continue),
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).text.toString())
        expectChoices(false, false)
        assertNull(shadowOf(screen).nextStartedActivity)
        return dialog
    }

    @Suppress("DEPRECATION")
    @Test fun bothSwitchesExplainTheirOwnNeedAndCancelOrBackLeavesBothOff() = withSettings {
        for (id in listOf(wifi, keys)) {
            for (back in listOf(false, true)) {
                controller.windowFocusChanged(true)
                val dialog = explanation(id)
                if (back) dialog.onBackPressed()
                else dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
                main.idle()
                assertFalse(dialog.isShowing)
                expectChoices(false, false)
                assertFalse(WirelessDebugControl.canWrite(screen))
                assertNull(shadowOf(screen).nextStartedActivity)
            }
        }
    }

    private fun accept(dialog: AlertDialog) {
        val proceed = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        assertTrue(proceed.filterTouchesWhenObscured)
        if (!proceed.hasWindowFocus()) {
            // AlertDialog has its own ViewRoot. Robolectric focuses the activity automatically,
            // but not all versions dispatch the focus event to a second window.
            val root = requireNotNull(dialog.window?.decorView?.parent)
            Shadow.extract<ShadowViewRootImpl>(root).callWindowFocusChanged(true)
            main.idle()
        }
        assertTrue(proceed.hasWindowFocus())
        assertTrue(proceed.performClick())
        main.idle()
        assertFalse(dialog.isShowing)
    }

    private fun returnFromGuide(id: Int, granted: Boolean) {
        accept(explanation(id))
        val shadow = shadowOf(screen)
        val request = requireNotNull(shadow.nextStartedActivityForResult)
        assertEquals(WirelessDebugGuideActivity::class.java.name, request.intent.component?.className)
        assertEquals(com.cozyting.app.AutomationAccess.REQUEST_SETUP, request.requestCode)
        expectChoices(false, false)
        controller.windowFocusChanged(false).pause()
        if (granted) setPermission(true)
        shadow.receiveResult(request.intent, Activity.RESULT_OK, Intent())
        controller.resume().windowFocusChanged(true)
        // Include one full foreground refresh in case the result arrived before focus.
        main.idleFor(1100, TimeUnit.MILLISECONDS)
        expectChoices(granted && id == wifi, granted && id == keys)
    }

    @Test fun guideGrantOptInAppliesToWifiOnly() = withSettings { returnFromGuide(wifi, true) }

    @Test fun guideGrantOptInAppliesToVolumeKeysOnly() = withSettings { returnFromGuide(keys, true) }

    @Test fun successfulPairingWithoutPermissionDoesNotEnableAnything() = withSettings {
        returnFromGuide(wifi, false)
        assertFalse(WirelessDebugControl.canWrite(screen))
    }

    @Test fun grantedSwitchesAreIndependentAndNeedNoGuide() = withSettings(granted = true) {
        tap(wifi)
        expectChoices(true, false)
        tap(keys)
        expectChoices(true, true)
        tap(wifi)
        expectChoices(false, true)
        tap(keys)
        expectChoices(false, false)
        assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
        assertNull(shadowOf(screen).nextStartedActivity)
    }

    @Test fun alreadyPairedPhoneCanCancelAtTheFinalConfirmation() = withSettings {
        val store = PairingNotificationGuide.keyStore(screen)
        val resolver = screen.contentResolver
        val previous = Settings.Global.getString(resolver, "adb_wifi_enabled")
        try {
            store.getOrCreateIdentity()
            store.markPaired()
            Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)
            accept(explanation(keys))
            val prompt = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
            assertTrue(prompt.isShowing)
            assertEquals(screen.getString(R.string.access_grant_now),
                prompt.getButton(DialogInterface.BUTTON_POSITIVE).text.toString())
            expectChoices(false, false)
            prompt.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            main.idle()
            setPermission(true)
            main.idleFor(1100, TimeUnit.MILLISECONDS)
            expectChoices(false, false)
        } finally {
            Settings.Global.putString(resolver, "adb_wifi_enabled", previous)
            store.clearPairing()
        }
    }

    @Test fun returningWithoutEnablingDebuggingDoesNotLoopOrSaveTheChoice() = withSettings {
        val store = PairingNotificationGuide.keyStore(screen)
        val resolver = screen.contentResolver
        val previous = Settings.Global.getString(resolver, "adb_wifi_enabled")
        try {
            store.getOrCreateIdentity()
            store.markPaired()
            Settings.Global.putInt(resolver, "adb_wifi_enabled", 0)
            accept(explanation(wifi))
            accept(requireNotNull(ShadowAlertDialog.getLatestAlertDialog()))
            val shadow = shadowOf(screen)
            val request = requireNotNull(shadow.nextStartedActivityForResult)
            assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, request.intent.action)
            controller.windowFocusChanged(false).pause()
            shadow.receiveResult(request.intent, Activity.RESULT_CANCELED, Intent())
            controller.resume().windowFocusChanged(true)
            main.idleFor(1100, TimeUnit.MILLISECONDS)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
            assertNull(shadow.nextStartedActivityForResult)
            expectChoices(false, false)
            setPermission(true)
            main.idleFor(1100, TimeUnit.MILLISECONDS)
            expectChoices(false, false)
        } finally {
            Settings.Global.putString(resolver, "adb_wifi_enabled", previous)
            store.clearPairing()
        }
    }
}
