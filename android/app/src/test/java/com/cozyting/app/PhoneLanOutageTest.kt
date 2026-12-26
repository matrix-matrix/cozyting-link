package com.cozyting.app

import com.cozyting.app.PhoneLanOutage.Step.*
import org.junit.Assert.*
import org.junit.Test

class PhoneLanOutageTest {
    @Test fun recoversBeforeFortyFiveSecondsAndNeverCountsSeparateLossesTogether() {
        val loss=PhoneLanOutage()
        for (i in 0..3) {
            val start=100_000L*i
            assertEquals(WAIT,loss.observe(start,false))
            assertEquals(WAIT,loss.observe(start+44_998,false))
            assertEquals(2L,loss.remaining(start+44_998))
            assertEquals(ONLINE,loss.observe(start+44_999,true))
            assertFalse(loss.offline)
        }
    }
    @Test fun reconnectAndTimeoutAtTheDeadlineMakeTheSameDecision() {
        for (connected in listOf(true,false)) {
            val loss=PhoneLanOutage()
            assertEquals(WAIT,loss.observe(101L,false))
            assertEquals(WAIT,loss.observe(15_101L,false))
            assertEquals(RETURN_LOCAL,loss.observe(45_101L,connected))
            assertEquals(RETURN_LOCAL,loss.observe(45_102L,true))
            loss.clear()
            assertEquals(ONLINE,loss.observe(45_103L,true))
        }
    }
    @Test fun wakingFromSixHoursOfSleepCannotRejoinEvenIfTheIpIsBack() {
        val loss=PhoneLanOutage()
        loss.observe(7_000,false)
        assertEquals(RETURN_LOCAL,loss.observe(7_000+6*60*60_000L,true))
    }
    @Test fun stopCancelsTheDeadlineAndMissingReceiverAloneDoesNotCount() {
        val loss=PhoneLanOutage()
        loss.observe(123,false)
        loss.clear()
        assertNull(loss.remaining(44_000))
        assertEquals(ONLINE,loss.observe(900_000,true))
        assertEquals(ONLINE,loss.observe(9_000_000,true))
    }
}
