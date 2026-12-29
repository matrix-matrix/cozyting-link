package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test

class RelayTimingTest {
    @Test fun rollingIntervalsSeparateLanesAndDoNotStick() {
        val t=RelayTiming()
        val ms=1_000_000L
        for (lane in RelayTiming.Lane.values()) t.record(lane,1000*ms)
        t.record(RelayTiming.Lane.CAPTURE,1723*ms)
        t.record(RelayTiming.Lane.PRIMARY,1022*ms)
        t.record(RelayTiming.Lane.REPAIR,1030*ms)
        t.miss(1800*ms)
        assertArrayEquals(intArrayOf(723,22,30,1),t.recent(2000*ms))
        assertArrayEquals(IntArray(4),t.recent(31000*ms))
        t.record(RelayTiming.Lane.REPAIR,31001*ms)
        t.reset()
        t.record(RelayTiming.Lane.CAPTURE,32000*ms)
        assertArrayEquals(IntArray(4),t.recent(32000*ms))
    }
    @Test fun receiverDeadlineBoundedAndCompatible() {
        val tx=TransmitQueue(true)
        for(bad in listOf(-5,0,9999)) {
            tx.setDeadline(bad)
            assertEquals(SendLimit.LEGACY,tx.limit)
        }
        val p=TransmitQueue.Packet(ByteArray(4),true,1_000_000L)
        assertFalse(tx.current(p,131_000_000L))
        tx.setDeadline(266)
        assertTrue(tx.current(p,131_000_000L))
        assertFalse(tx.current(p,249_000_000L))
        tx.clearAudio()
        assertFalse(tx.current(p,10_000_000L))
        val old=TransmitQueue(false)
        old.setDeadline(300)
        assertEquals(SendLimit.LEGACY,old.limit)
    }
    @Test fun queueShrinksWithoutRetainingObsoleteAudio() {
        val tx=TransmitQueue(true)
        tx.setDeadline(330)
        repeat(14){tx.push(ByteArray(4),4)}
        assertEquals(0,tx.skipped)
        tx.setDeadline(100)
        tx.push(ByteArray(4),4)
        assertEquals(15-tx.limit.slots,tx.skipped)
        tx.clearAudio()
        assertEquals(0,tx.skipped)
    }
}
