package com.cozyting.app.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.cozyting.app.BuildConfig
import com.cozyting.app.R
import com.cozyting.app.SettingsActivity
import com.cozyting.app.WirelessDebugMode
import com.cozyting.app.WirelessDebugControl
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessDebugGuideActivity
import com.cozyting.app.cast.VolumeKeyAccessibilityService
import com.cozyting.app.cast.VolumeKeyServiceControl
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
    private val wifi = R.string.debug_mode_smart
    private val keep = R.string.debug_mode_keep
    private val manual = R.string.debug_mode_manual
    private val keys = R.string.cast_keys_on_demand
    private val remote = R.string.cast_remote_title
    private val usual = R.string.cast_keys_usual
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
        val oldWifi = before.wirelessDebugMode
        val oldRemote = before.remoteKeys
        val oldKeys = before.volumeKeysOnDemand
        val oldPermission = WirelessDebugControl.canWrite(app)
        val resolver = app.contentResolver
        val oldDebug = Settings.Global.getString(resolver, "adb_wifi_enabled")
        val oldServices = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        try {
            before.captureEngineMode = CaptureEngineMode.WIRELESS_DEBUG
            before.wirelessDebugMode = WirelessDebugMode.MANUAL
            before.volumeKeysOnDemand = false
            before.remoteKeys = false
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
            before.wirelessDebugMode = oldWifi
            before.remoteKeys = oldRemote
            before.volumeKeysOnDemand = oldKeys
            setPermission(oldPermission)
        }
    }

    // Read the actual knob position, not just the stored setting or accessibility text.
    // Re-find each row because clicking one option can replace the other rows.
    private fun expectSwitch(id: Int, checked: Boolean) {
        val title = screen.getString(id)
        val row = requireNotNull(screen.window.decorView.findViewWithTag<ViewGroup>(id)) { title }
        val track = (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<FrameLayout>().single()
        val thumb = track.getChildAt(0).layoutParams as FrameLayout.LayoutParams
        assertEquals(title, checked, thumb.marginStart > (track.layoutParams.width - thumb.width) / 2)
    }

    private fun expectChoices(wireless: Boolean, volume: Boolean, background: Boolean = volume) {
        assertEquals(wireless, prefs.wirelessDebugOnDemand)
        assertEquals(volume, prefs.volumeKeysOnDemand)
        assertEquals(background, prefs.remoteKeys)
        expectSwitch(keys, volume)
        expectSwitch(remote, background)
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
        assertTrue(contains(when (id) {
            wifi -> R.string.access_need_wifi_demand
            keep -> R.string.access_need_wifi_keep
            else -> R.string.access_need_keys_demand
        }))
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
        for (id in listOf(wifi, keep, keys)) {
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
        expectChoices(granted && id in listOf(wifi, keep), granted && id == keys)
        if (id != keys) expectMode(if (granted) id else manual)
    }

    @Test fun backFromPairingDiscardsPendingKeysEvenIfPermissionChanged() = withSettings {
        accept(explanation(keys))
        val shadow = shadowOf(screen)
        val request = requireNotNull(shadow.nextStartedActivityForResult)
        controller.windowFocusChanged(false).pause()
        setPermission(true)
        shadow.receiveResult(request.intent, Activity.RESULT_CANCELED, Intent())
        controller.resume().windowFocusChanged(true)
        main.idleFor(1100, TimeUnit.MILLISECONDS)
        expectChoices(false, false)
        assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
    }

    private fun expectMode(label: Int) {
        assertEquals(label, prefs.wirelessDebugMode.label)
        for (id in listOf(keep, wifi, manual)) {
            val button = requireNotNull(screen.window.decorView.findViewWithTag<View>(id))
            assertTrue(button.isEnabled)
            assertEquals(id == label, button.isSelected)
            assertEquals(id == label, button.createAccessibilityNodeInfo().isChecked)
        }
    }

    @Test fun grantResumesTheRequestedKeepOnChoice() = withSettings {
        returnFromGuide(keep, true)
        expectMode(keep)
    }

    @Test fun cancelKeepOnLeavesManualSelected() = withSettings {
        explanation(keep).getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        main.idle()
        expectMode(manual)
    }

    @Test fun selectingModesDoesNotToggleDebugOrChangeKeySettings() = withSettings(granted = true) {
        expectMode(manual)
        for (id in listOf(keep, wifi, manual, wifi, keep, manual)) {
            tap(id)
            expectMode(id)
            expectChoices(id != manual, false)
        }
    }

    @Test fun guideGrantOptInAppliesToWifiOnly() = withSettings { returnFromGuide(wifi, true) }

    @Test fun guideGrantEnablesDemandAndBackgroundKeysTogether() = withSettings { returnFromGuide(keys, true) }

    @Test fun successfulPairingWithoutPermissionDoesNotEnableAnything() = withSettings {
        returnFromGuide(wifi, false)
        assertFalse(WirelessDebugControl.canWrite(screen))
    }

    @Test fun keyGuideReturnWithoutGrantDoesNotEnableBackgroundKeys() = withSettings {
        returnFromGuide(keys, false)
        setPermission(true)
        main.idleFor(1100, TimeUnit.MILLISECONDS)
        expectChoices(false, false)
    }

    @Test fun grantedDemandKeepsWirelessIndependentAndTurningItOffPreservesBackgroundKeys() = withSettings(granted = true) {
        tap(wifi)
        expectChoices(true, false)
        tap(keys)
        expectChoices(true, true)
        tap(manual)
        expectChoices(false, true)
        tap(keys)
        expectChoices(false, false, background = true)
        assertFalse(ShadowAlertDialog.getLatestAlertDialog()?.isShowing == true)
        assertNull(shadowOf(screen).nextStartedActivity)
    }

    @Test fun disablingBackgroundClearsDemandImmediatelyAndTurningItBackOnDoesNotRearm() = withSettings(granted = true) {
        val help = arrayListOf<View>()
        screen.window.decorView.findViewsWithText(help, screen.getString(R.string.cast_keys_example),
            View.FIND_VIEWS_WITH_TEXT)
        assertTrue(help.isNotEmpty())
        expectChoices(false, false)
        tap(keys)
        expectChoices(false, true)
        tap(remote)
        expectChoices(false, false)
        tap(remote)
        expectChoices(false, false, background = true)
        assertNull(shadowOf(screen).nextStartedActivity)
    }

    // Only the Robolectric settings provider is changed. A write to its enabled-services
    // list does not imply binding, so deliver the actual service lifecycle callback separately.
    private fun withHelper(initiallyEnabled: Boolean = false, test: (bind: () -> Unit) -> Unit) {
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val resolver = screen.contentResolver
        val before = Settings.Secure.getString(resolver, key)
        val name = ComponentName(screen, VolumeKeyAccessibilityService::class.java).flattenToString()
        val service = Robolectric.buildService(VolumeKeyAccessibilityService::class.java).create()
        try {
            if (initiallyEnabled) Settings.Secure.putString(resolver, key, name)
            test {
                VolumeKeyAccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
                    .apply { isAccessible = true }.invoke(service.get())
                main.idleFor(1100, TimeUnit.MILLISECONDS)
                assertTrue(VolumeKeyServiceControl.state(screen).settled(true))
            }
        } finally {
            service.destroy()
            Settings.Secure.putString(resolver, key, before)
        }
    }

    @Test fun manualHelperEnablesBackgroundOnlyOnceBoundAndSurvivesBackgroundOff() = withSettings(granted = true) {
        withHelper { bind ->
            tap(usual)
            assertEquals(true, VolumeKeyServiceControl.state(screen).enabled)
            assertFalse(VolumeKeyAccessibilityService.connected)
            expectChoices(false, false)
            bind()
            expectChoices(false, false, background = true)
            expectSwitch(usual, true)
            tap(remote)
            expectChoices(false, false)
            assertTrue(VolumeKeyServiceControl.state(screen).settled(true))
            expectSwitch(usual, true)
        }
    }

    @Test fun existingSystemServiceDoesNotOptInAndIsNeverDisabledByTheMaster() = withSettings(granted = true) {
        withHelper(initiallyEnabled = true) { bind ->
            bind()
            expectChoices(false, false)
            expectSwitch(usual, true)
            tap(keys)
            expectChoices(false, true)
            tap(remote)
            main.idleFor(1100, TimeUnit.MILLISECONDS)
            expectChoices(false, false)
            expectSwitch(usual, true)
            assertTrue(VolumeKeyServiceControl.state(screen).settled(true))
        }
    }

    @Test fun timedOutManualEnableDoesNotChangeBackgroundEvenIfServiceBindsLater() = withSettings(granted = true) {
        withHelper { bind ->
            tap(usual)
            main.idleFor(5500, TimeUnit.MILLISECONDS)
            expectChoices(false, false)
            bind()
            expectChoices(false, false)
        }
    }

    @Test fun bindingWhilePausedPastTheDeadlineCannotOptInOnResume() = withSettings(granted = true) {
        withHelper { bind ->
            tap(usual)
            controller.windowFocusChanged(false).pause()
            main.idleFor(5000, TimeUnit.MILLISECONDS)
            bind()
            controller.resume().windowFocusChanged(true)
            main.idle()
            expectChoices(false, false)
            expectSwitch(usual, true)
        }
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
