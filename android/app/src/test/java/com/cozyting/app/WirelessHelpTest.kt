package com.cozyting.app

import com.cozyting.app.cast.VolumeKeyCastSession
import org.junit.Assert.*
import org.junit.Test

class WirelessHelpTest {
    private val ready = WirelessCardState(enabled = false, granted = true, mode = WirelessDebugMode.SMART,
        paired = true, developerReady = true, casting = false, temporary = false)

    @Test fun hintsFollowThePreferenceAndLiveState() {
        assertEquals(R.string.wifi_debug_no_permission, ready.copy(granted = false).hint)
        assertEquals(R.string.debug_mode_suggest, ready.copy(mode = WirelessDebugMode.MANUAL, granted = false).hint)
        assertEquals(R.string.wifi_debug_pair_first, ready.copy(paired = false).hint)
        assertEquals(R.string.wifi_debug_dev_first, ready.copy(developerReady = false).hint)
        assertEquals(R.string.wifi_debug_during_cast, ready.copy(casting = true).hint)
        assertEquals(R.string.wifi_debug_when_needed, ready.mode.description)
        assertNull(ready.hint)
    }

    @Test fun temporaryOnIsNotTheUsualState() {
        assertTrue(ready.manualAllowed)
        assertFalse(ready.usual)
        val casting = ready.copy(enabled = true, casting = true, temporary = true)
        assertTrue(casting.enabled)
        assertFalse(casting.usual)
        assertFalse(casting.manualAllowed)
        assertTrue(casting.copy(temporary = false).usual)
        assertFalse(casting.copy(temporary = false).manualAllowed)
        assertFalse(ready.copy(granted = false).manualAllowed)
        assertTrue(ready.copy(enabled = true).usual)
    }

    @Test fun onlyOwnedSessionMakesTheBadgeDifferFromTheUsualState() {
        var enabled = false
        val session = WirelessDebugSession({ enabled }) { enabled = it; WirelessDebugControl.Result.SUBMITTED }
        assertFalse(session.isTemporary())
        session.begin()
        assertTrue(session.isTemporary())
        enabled = false
        session.onSettingChanged()
        assertFalse(session.isTemporary())
        enabled = true
        session.finish()
        assertTrue(enabled)
    }

    @Test fun temporaryHelperDoesNotChangeTheUsualChoice() {
        var enabled = false
        var revision = 1L
        fun session() = VolumeKeyCastSession({ enabled }, {
            enabled = it
            VolumeKeyCastSession.Change.WRITTEN
        }, { revision })
        val keys = session()
        assertFalse(keys.isTemporary())
        assertTrue(keys.onStreaming(true))
        assertTrue(keys.isTemporary())
        assertTrue(keys.finish())
        assertFalse(enabled)
        assertFalse(keys.isTemporary())
        val manual = session()
        manual.onStreaming(true)
        revision++
        assertFalse(manual.isTemporary())
        manual.finish()
        assertTrue(enabled)
        val already = session()
        already.onStreaming(true)
        assertFalse(already.isTemporary())
        already.finish()
        assertTrue(enabled)
    }
}
