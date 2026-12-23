package com.cozyting.app.ui

import android.content.Context
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FreshCaptureDefaultsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("cozyting_ui_settings", Context.MODE_PRIVATE)

    @Test fun freshStartIsGlobalWithoutEnablingAutomaticPermissions() {
        prefs.edit().clear().commit()
        val settings = PrefsCastSettingsStore(context)
        assertEquals(CaptureEngineMode.WIRELESS_DEBUG, settings.captureEngineMode)
        assertEquals(CaptureScopeMode.GLOBAL_MEDIA, settings.captureScopeMode)
        assertFalse(settings.wirelessDebugOnDemand)
        assertFalse(settings.volumeKeysOnDemand)
    }

    @Test fun selectedSingleAppIsRememberedWhenSwitchingBetweenEngines() {
        prefs.edit().clear().putString("capture_scope_mode", "single_app").commit()
        val settings = PrefsCastSettingsStore(context)
        assertEquals(CaptureScopeMode.SINGLE_APP, settings.captureScopeMode)
        settings.captureEngineMode = CaptureEngineMode.STANDARD
        assertEquals(CaptureScopeMode.GLOBAL_MEDIA, settings.captureScopeMode)
        assertEquals(CaptureEngineMode.STANDARD, PrefsCastSettingsStore(context).captureEngineMode)
        settings.captureEngineMode = CaptureEngineMode.WIRELESS_DEBUG
        assertEquals(CaptureScopeMode.SINGLE_APP, settings.captureScopeMode)
    }
}
