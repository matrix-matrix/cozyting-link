package com.cozyting.app

import com.cozyting.app.ui.PrefsCastSettingsStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnDemandAccessTest {
    private val validKeyModes = listOf(false to false, true to false, true to true)

    @Test fun upgradeAndSelectionAreIndependentOfButtonOrder() {
        val context = RuntimeEnvironment.getApplication()
        val raw = context.getSharedPreferences("cozyting_ui_settings", android.content.Context.MODE_PRIVATE)
        val legacy = "wireless_debug_on_demand"
        val current = "wireless_debug_mode"
        val store = PrefsCastSettingsStore(context)
        try {
            raw.edit().remove(current).remove(legacy).apply()
            assertEquals(WirelessDebugMode.MANUAL, store.wirelessDebugMode)
            raw.edit().putBoolean(legacy, false).apply()
            assertEquals(WirelessDebugMode.MANUAL, store.wirelessDebugMode)
            raw.edit().putBoolean(legacy, true).apply()
            assertEquals(WirelessDebugMode.SMART, store.wirelessDebugMode)
            for (mode in WirelessDebugMode.entries) {
                store.wirelessDebugMode = mode
                assertEquals(mode.id, raw.getString(current, null))
                assertEquals(mode, PrefsCastSettingsStore(context).wirelessDebugMode)
                assertEquals(mode.automatic, store.wirelessDebugOnDemand)
                assertFalse(raw.contains(legacy))
            }
            raw.edit().putString(current, "unknown").apply()
            assertEquals(WirelessDebugMode.MANUAL, store.wirelessDebugMode)
        } finally {
            raw.edit().remove(current).remove(legacy).apply()
        }
    }

    @Test fun unverifiedResultDoesNotChangeAnyPreference() {
        val prefs = PrefsCastSettingsStore(RuntimeEnvironment.getApplication())
        for (wifi in listOf(true, false)) for ((remote, demand) in validKeyModes) {
            prefs.wirelessDebugMode = if (wifi) WirelessDebugMode.SMART else WirelessDebugMode.MANUAL
            prefs.remoteKeys = remote
            prefs.volumeKeysOnDemand = demand
            for (feature in OnDemandFeature.entries) {
                assertFalse(feature.enableIfGranted(prefs, false))
                assertEquals(wifi, prefs.wirelessDebugOnDemand)
                assertEquals(remote, prefs.remoteKeys)
                assertEquals(demand, prefs.volumeKeysOnDemand)
            }
        }
    }

    @Test fun wirelessGrantPreservesBothKeyPreferences() {
        val prefs = PrefsCastSettingsStore(RuntimeEnvironment.getApplication())
        for ((remote, demand) in validKeyModes) {
            prefs.wirelessDebugMode = WirelessDebugMode.MANUAL
            prefs.remoteKeys = remote
            prefs.volumeKeysOnDemand = demand
            assertTrue(OnDemandFeature.WIRELESS_SMART.enableIfGranted(prefs, true))
            assertTrue(prefs.wirelessDebugOnDemand)
            assertEquals(remote, prefs.remoteKeys)
            assertEquals(demand, prefs.volumeKeysOnDemand)
        }
    }

    @Test fun verifiedKeyGrantEnablesBackgroundControlsAndLeavesWirelessChoiceUntouched() {
        val prefs = PrefsCastSettingsStore(RuntimeEnvironment.getApplication())
        for (wifi in listOf(false, true)) {
            prefs.wirelessDebugMode = if (wifi) WirelessDebugMode.SMART else WirelessDebugMode.MANUAL
            prefs.remoteKeys = false
            assertTrue(OnDemandFeature.VOLUME_KEYS.enableIfGranted(prefs, true))
            assertTrue(prefs.remoteKeys)
            assertTrue(prefs.volumeKeysOnDemand)
            assertEquals(wifi, prefs.wirelessDebugOnDemand)
        }
    }

    @Test fun keyPreferenceChangesAreDirectionalAndPersistAcrossNewStoreInstances() {
        val app = RuntimeEnvironment.getApplication()
        fun expect(remote: Boolean, demand: Boolean) {
            val current = PrefsCastSettingsStore(app)
            assertEquals(remote, current.remoteKeys)
            assertEquals(demand, current.volumeKeysOnDemand)
        }
        val prefs = PrefsCastSettingsStore(app)
        prefs.remoteKeys = false
        prefs.volumeKeysOnDemand = true
        expect(true, true)
        prefs.volumeKeysOnDemand = false
        expect(true, false)
        prefs.volumeKeysOnDemand = true
        prefs.remoteKeys = false
        expect(false, false)
        prefs.remoteKeys = true
        expect(true, false)
    }

    @Test fun enablingBackgroundKeysDoesNotReactivateAnIneffectiveLegacyOptIn() {
        val app = RuntimeEnvironment.getApplication()
        val raw = app.getSharedPreferences("cozyting_ui_settings", android.content.Context.MODE_PRIVATE)
        // Exercise the setter both before and after a settings screen has read the old combination.
        for (readFirst in listOf(false, true)) {
            raw.edit().putBoolean("cast_remote_keys", false)
                .putBoolean("volume_keys_on_demand", true).commit()
            val prefs = PrefsCastSettingsStore(app)
            if (readFirst) {
                assertFalse(prefs.remoteKeys)
                assertFalse(prefs.volumeKeysOnDemand)
            }
            prefs.remoteKeys = true
            assertTrue(prefs.remoteKeys)
            assertFalse(PrefsCastSettingsStore(app).volumeKeysOnDemand)
        }
    }

    @Test fun returningFromSystemSettingsResumesOnceOnlyWithFocus() {
        val next = OnDemandReturn()
        next.leave(OnDemandFeature.VOLUME_KEYS, OnDemandReturn.From.SETTINGS)
        assertNull(next.take(true, false))
        next.onResult(ok = false)
        assertNull(next.take(false, false))
        assertNull(next.take(true, true))
        val request = requireNotNull(next.take(true, false))
        assertEquals(OnDemandFeature.VOLUME_KEYS, request.feature)
        assertEquals(OnDemandReturn.From.SETTINGS, request.from)
        next.onResult(ok = true)
        assertNull(next.take(true, false))
    }

    @Test fun cancellationAndReplacingAnEarlierRequestDiscardAnyStaleAction() {
        val next = OnDemandReturn()
        next.leave(OnDemandFeature.WIRELESS_SMART, OnDemandReturn.From.SETTINGS)
        next.clear()
        next.onResult(ok = true)
        assertNull(next.take(true, false))
        next.leave(OnDemandFeature.VOLUME_KEYS, OnDemandReturn.From.PAIRING)
        next.onResult(ok = true)
        next.leave(OnDemandFeature.WIRELESS_SMART, OnDemandReturn.From.SETTINGS)
        assertNull(next.take(true, false))
        next.onResult(ok = true)
        assertEquals(OnDemandFeature.WIRELESS_SMART, next.take(true, false)?.feature)
    }
}
