package com.cozyting.app

import com.cozyting.app.WirelessDebugControl.Result
import org.junit.Assert.*
import org.junit.Test

class WirelessDebugSessionTest {
    private class Switch(var value: Boolean?) {
        val writes = mutableListOf<Boolean>()
        var allowed = true
        var applied = true
        fun newSession() = WirelessDebugSession({ value }) { enabled ->
            writes += enabled
            if (!allowed) Result.USE_SETTINGS
            else {
                if (applied) value = enabled
                Result.SUBMITTED
            }
        }
    }

    @Test fun automaticStartStopsOnce() {
        val switch = Switch(false)
        val cast = switch.newSession()
        assertEquals(Result.SUBMITTED, cast.begin())
        cast.onSettingChanged()
        assertEquals(true, switch.value)
        assertTrue(cast.finish())
        assertEquals(false, switch.value)
        assertTrue(cast.finish())
        assertEquals(listOf(true, false), switch.writes)
    }

    @Test fun enabledBeforeHandoffIsNeverOwned() {
        val switch = Switch(false)
        val cast = switch.newSession()
        switch.value = true
        cast.begin()
        cast.finish()
        assertEquals(true, switch.value)
        assertTrue(switch.writes.isEmpty())
    }

    @Test fun offThenManualOnIsPreserved() {
        val switch = Switch(false)
        val cast = switch.newSession()
        cast.begin()
        switch.value = false
        cast.onSettingChanged()
        switch.value = true
        cast.onSettingChanged()
        cast.finish()
        assertEquals(listOf(true), switch.writes)
        assertEquals(true, switch.value)
    }

    @Test fun systemAlreadyDisabledDoesNotNeedAnotherWrite() {
        val switch = Switch(false)
        val cast = switch.newSession()
        cast.begin()
        switch.value = false
        assertTrue(cast.finish())
        assertEquals(listOf(true), switch.writes)
    }

    @Test fun failedOrUnconfirmedEnableCannotCloseLaterManualEnable() {
        for (allowed in listOf(true, false)) {
            val switch = Switch(false)
            switch.allowed = allowed
            switch.applied = false
            val cast = switch.newSession()
            cast.begin()
            switch.value = true
            assertTrue(cast.finish())
            assertFalse(false in switch.writes)
        }
    }

    @Test fun interruptedStartAndNextCastHaveSeparateLifetimes() {
        val switch = Switch(false)
        val first = switch.newSession()
        first.begin()
        first.finish()
        val next = switch.newSession()
        next.begin()
        first.finish()
        assertEquals(true, switch.value)
        next.finish()
        assertEquals(listOf(true, false, true, false), switch.writes)
    }

    @Test fun permissionLostDuringCastReportsCleanupFailure() {
        val switch = Switch(false)
        val cast = switch.newSession()
        cast.begin()
        switch.allowed = false
        assertFalse(cast.finish())
        assertTrue(cast.finish())
        assertEquals(listOf(true, false), switch.writes)
    }

    @Test fun unknownStateCannotBeClaimed() {
        val switch = Switch(null)
        val cast = switch.newSession()
        assertEquals(Result.USE_SETTINGS, cast.begin())
        assertTrue(cast.finish())
        assertTrue(switch.writes.isEmpty())
    }
}
