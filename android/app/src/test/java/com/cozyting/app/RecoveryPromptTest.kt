package com.cozyting.app

import android.app.Dialog
import android.content.Intent
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.capture.shell.WirelessAdbShellClient
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.cozyting.app.ui.PrefsCastSettingsStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecoveryPromptTest {
    @Test fun rejectedPairingHasAnExplicitRepairPathWithoutFirstUseInstructions() {
        CastService.running.set(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java,
            Intent().putExtra("ui_preview", true)).setup()
        val home = controller.get()
        val store = PairingNotificationGuide.keyStore(home)
        fun labels(view: View): String = when (view) {
            is TextView -> view.text.toString()
            is ViewGroup -> (0 until view.childCount).joinToString(" ") { labels(view.getChildAt(it)) }
            else -> ""
        }
        try {
            store.getOrCreateIdentity()
            store.markPaired()
            store.trust.record(store.trust.ticket(),WirelessAdbShellClient.ShellResult.Error(pairingRejected = true))
            val dialog = home.openWirelessPrecheckDialogForTest("Missing pairing")
            val displayed = labels(requireNotNull(dialog.window).decorView)
            assertTrue(displayed.contains(home.getString(R.string.adb_pairing_help)))
            assertFalse(displayed.contains(home.getString(R.string.wireless_dialog_need_pair_title)))
            assertFalse(displayed.contains(home.getString(R.string.wireless_dialog_need_pair_footnote)))
        } finally {
            store.clearPairing()
            controller.pause().stop().destroy()
        }
    }

    @Test fun returningToHomeNeverTurnsStatusIntoARequestForSettings() {
        CastService.running.set(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java,
            Intent().putExtra("ui_preview", true)).setup()
        val home = controller.get()
        try {
            PrefsCastSettingsStore(home).captureEngineMode = CaptureEngineMode.WIRELESS_DEBUG
            home.intent.removeExtra("ui_preview")
            // Include all former magic words and a localized, real service failure.
            for (detail in listOf("无线调试", "无感采集", "Wireless Debugging", "ワイヤレスデバッグ",
                home.getString(R.string.cast_debug_retry_detail))) {
                CastService.lastFailMessage = detail
                repeat(2) {
                    ReflectionHelpers.callInstanceMethod<Unit>(home, "syncCastStateFromService",
                        ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType!!, false))
                    assertNull(ReflectionHelpers.getField<Dialog?>(home, "wirelessPromptDialog"))
                }
            }
            assertTrue(home.openWirelessPrecheckDialogForTest("Missing pairing").isShowing)
        } finally {
            CastService.lastFailMessage = ""
            controller.pause().stop().destroy()
        }
    }
}
