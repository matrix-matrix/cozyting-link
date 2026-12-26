package com.cozyting.app

import org.junit.Assert.*
import org.junit.Test

class PhoneCastRecoveryTest {
    @Test fun liveLanIsNotATimeoutAndLateEventsCannotOverrideTheFirstDecision() {
        val recovery = PhoneCastRecovery()
        assertEquals(PhoneLanOutage.Step.ONLINE, recovery.network(0, true))
        assertEquals(PhoneLanOutage.Step.ONLINE, recovery.network(21_600_000, true))
        val cause = recovery.inputEnded(PhoneReturn.DEBUG_UNAVAILABLE, true, false)
        assertEquals(PhoneReturn.DEBUG_UNAVAILABLE, cause)
        assertFalse(recovery.beginReturn(requireNotNull(cause))!!.pauseFirst)
        assertNull(recovery.beginReturn(PhoneReturn.RECEIVERS_GONE))
        assertEquals(PhoneReturn.DEBUG_UNAVAILABLE, recovery.ending)
    }

    @Test fun noPauseOnLostCaptureDuringRelayRecovery() {
        val recovery = PhoneCastRecovery()
        assertNull(recovery.inputEnded(PhoneReturn.INPUT_LOST, true, true))
        assertTrue(recovery.inputMissing)
        assertEquals(PhoneReturn.INPUT_LOST, recovery.beginReturn(PhoneReturn.RELAY_ENDED))
        assertFalse(recovery.ending!!.pauseFirst)
        val next = PhoneCastRecovery()
        assertNull(next.inputEnded(PhoneReturn.INPUT_LOST, false, false))
        next.inputReady()
        assertFalse(next.inputMissing)
        assertTrue(next.beginReturn(PhoneReturn.RECEIVERS_GONE)!!.pauseFirst)
    }

    @Test fun noInputRebuildBeforeLanAndLateWakeNeverRejoins() {
        val recovery = PhoneCastRecovery()
        assertEquals(PhoneLanOutage.Step.WAIT, recovery.network(42, false))
        assertNull(recovery.inputEnded(PhoneReturn.DEBUG_UNAVAILABLE, false, true))
        assertEquals(PhoneLanOutage.Step.RETURN_LOCAL, recovery.network(42 + 6 * 3_600_000L, true))
        assertFalse(recovery.beginReturn(PhoneReturn.LAN_TIMEOUT)!!.pauseFirst)
    }
}
