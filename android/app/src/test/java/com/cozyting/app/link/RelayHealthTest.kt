package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RelayHealthTest {
    @Test fun stagesDoNotCancelAtTheOldDeadline() {
        for (value in listOf(3000L,6500L,7000L,14999L)){
            assertNotEquals(RelayHealth.Stage.EXPIRED,RelayHealth.stage(value,0))
            assertNotEquals(RelayHealth.Stage.EXPIRED,RelayHealth.stage(0,value))
        }
        assertEquals(RelayHealth.Stage.HEALTHY,RelayHealth.stage(1,1))
        assertEquals(RelayHealth.Stage.WATCH,RelayHealth.stage(3000,1))
        assertEquals(RelayHealth.Stage.RECOVER,RelayHealth.stage(1,6500))
        assertEquals(RelayHealth.Stage.EXPIRED,RelayHealth.stage(15000,0))
        assertEquals(RelayHealth.Stage.EXPIRED,RelayHealth.stage(0,15000))
    }
    @Test fun screenLockIsNotAnEffectiveLowLatencyClaim(){
        assertFalse(RelayHealth.lowLatencyEligible(36,0,true))
        assertFalse(RelayHealth.lowLatencyEligible(36,1,true))
        assertFalse(RelayHealth.lowLatencyEligible(36,2,false))
        assertFalse(RelayHealth.lowLatencyEligible(31,2,true))
        assertTrue(RelayHealth.lowLatencyEligible(36,2,true))
    }
    @Test fun blockedWriteOnlyKeepsFreshUnsentTail(){
        val tx=TransmitQueue(true)
        tx.setDeadline(144)
        repeat(6){tx.push(ByteArray(4096){1},4096)}
        tx.writingAt=1000;tx.wrote(1700)
        assertEquals(1,tx.stalls)
        assertEquals(4,tx.skipped)
        assertEquals(6,RelayHealth.retainAfterWrite(10,6))
        assertEquals(0L,tx.writingAt)
    }
    @Test fun stateCoalescingPreservesManualCommandOrder(){
        val tx=TransmitQueue(true)
        repeat(100) {assertTrue(tx.control(packet("state","step" to it)))}
        assertTrue(tx.control(packet("endRelay")))
        repeat(90) {assertTrue(tx.control(packet("state","step" to it)))}
        fun take()=JSONObject(String(tx.next()!!.bytes))
        assertEquals(99,take().getInt("step"))
        assertEquals("endRelay",take().getString("op"))
        assertEquals(89,take().getInt("step"))
    }
    @Test fun traceKeepsOnlyThirtySecondsEachSide(){
        val ring=RelayIncident()
        repeat(40){assertNull(ring.sample(it*1000L,"x$it",false))}
        val before=ring.sample(40_000,"stall",true)!!.lines()
        assertEquals("x10",before.first())
        assertEquals("stall",before.last())
        assertEquals(31,before.size)
        assertEquals("ok",ring.sample(70_000,"ok",false))
        assertNull(ring.sample(70_001,"expired",false))
    }
}
