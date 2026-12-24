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
    @Test fun unverifiedResultDoesNotChangeAnyPreference() {
        val prefs = PrefsCastSettingsStore(RuntimeEnvironment.getApplication())
        for (wifi in listOf(true, false)) for (keys in listOf(true, false)) {
            prefs.wirelessDebugOnDemand = wifi
            prefs.volumeKeysOnDemand = keys
            for (feature in OnDemandFeature.entries) {
                assertFalse(feature.enableIfGranted(prefs, false))
                assertEquals(wifi, prefs.wirelessDebugOnDemand)
                assertEquals(keys, prefs.volumeKeysOnDemand)
            }
        }
    }

    @Test fun verifiedActionPreservesTheOtherPreferenceAndDoesNotChangeBackgroundControls() {
        val prefs = PrefsCastSettingsStore(RuntimeEnvironment.getApplication())
        prefs.remoteKeys = false
        for (other in listOf(false, true)) {
            prefs.wirelessDebugOnDemand = false
            prefs.volumeKeysOnDemand = other
            assertTrue(OnDemandFeature.WIRELESS.enableIfGranted(prefs, true))
            assertTrue(prefs.wirelessDebugOnDemand)
            assertEquals(other, prefs.volumeKeysOnDemand)
            prefs.wirelessDebugOnDemand = other
            prefs.volumeKeysOnDemand = false
            assertTrue(OnDemandFeature.VOLUME_KEYS.enableIfGranted(prefs, true))
            assertTrue(prefs.volumeKeysOnDemand)
            assertEquals(other, prefs.wirelessDebugOnDemand)
            assertFalse(prefs.remoteKeys)
        }
    }

    @Test fun returningFromSystemSettingsResumesOnceOnlyWithFocus() {
        val next = OnDemandReturn()
        next.leave(OnDemandFeature.VOLUME_KEYS, OnDemandReturn.From.SETTINGS)
        assertNull(next.take(true, false))
        next.onResult()
        assertNull(next.take(false, false))
        assertNull(next.take(true, true))
        val request = requireNotNull(next.take(true, false))
        assertEquals(OnDemandFeature.VOLUME_KEYS, request.feature)
        assertEquals(OnDemandReturn.From.SETTINGS, request.from)
        next.onResult()
        assertNull(next.take(true, false))
    }

    @Test fun cancellationAndReplacingAnEarlierRequestDiscardAnyStaleAction() {
        val next = OnDemandReturn()
        next.leave(OnDemandFeature.WIRELESS, OnDemandReturn.From.SETTINGS)
        next.clear()
        next.onResult()
        assertNull(next.take(true, false))
        next.leave(OnDemandFeature.VOLUME_KEYS, OnDemandReturn.From.PAIRING)
        next.onResult()
        next.leave(OnDemandFeature.WIRELESS, OnDemandReturn.From.SETTINGS)
        assertNull(next.take(true, false))
        next.onResult()
        assertEquals(OnDemandFeature.WIRELESS, next.take(true, false)?.feature)
    }
}
