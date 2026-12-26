package com.cozyting.app

import com.cozyting.app.CaptureDebugPolicy.Restart.*
import com.cozyting.app.capture.shell.LocalAdbWindow
import org.junit.Assert.*
import org.junit.Test

class CaptureDebugPolicyTest {
    private fun CaptureDebugPolicy.onLoss(
        now: Long, online:Boolean = true, enabled:Boolean = false, optedIn:Boolean = true,
        mayWrite:Boolean = true, disconnected:Boolean = true,
    ) = restart(now,online,enabled,optedIn,mayWrite,disconnected)

    @Test fun replayObserved33msFailureAndRestoreAfterStop() {
        val policy = CaptureDebugPolicy()
        assertFalse(policy.keepUntilStop)
        var enabled = false
        val writes = mutableListOf<Boolean>()
        fun session()= WirelessDebugSession({ enabled }) {
            enabled=it
            writes+=it
            WirelessDebugControl.Result.SUBMITTED
        }
        val start=session()
        start.begin()
        assertTrue(start.isTemporary())
        start.finish()
        policy.releasedByLink(10_000)
        assertEquals(REOPEN_ONCE,policy.onLoss(10_033))
        assertTrue(policy.learned && policy.keepUntilStop && policy.canReopen)
        val retry=session()
        retry.begin()
        assertEquals(ALREADY_ON,policy.onLoss(20_000,enabled=enabled))
        assertTrue(retry.isTemporary())
        assertTrue(retry.finish())
        assertFalse(enabled)
        assertEquals(listOf(true,false,true,false),writes)
        assertTrue(CaptureDebugPolicy(knownDependency=true).keepUntilStop)
    }

    @Test fun noFalseLearningFromManualChangesSlowDeathOrNetworkLoss() {
        val slow=CaptureDebugPolicy()
        slow.releasedByLink(5_000)
        assertEquals(REOPEN_ONCE,slow.onLoss(8_000))
        assertFalse(slow.learned)
        assertEquals(ASK_USER,slow.onLoss(9_000))
        val changed=CaptureDebugPolicy()
        changed.releasedByLink(100)
        changed.externalOff()
        assertEquals(ASK_USER,changed.onLoss(135))
        assertFalse(changed.learned)
        val offline=CaptureDebugPolicy()
        offline.releasedByLink(100)
        assertEquals(WAIT_FOR_NETWORK,offline.onLoss(133,online=false))
        assertEquals(ASK_USER,offline.onLoss(17_000))
        assertEquals(ALREADY_ON,offline.onLoss(17_500,enabled=true))
        assertFalse(offline.learned)
    }

    @Test fun noRepeatedEnableAfterDisconnectOrUserOverride() {
        val a=CaptureDebugPolicy()
        a.releasedByLink(100)
        assertEquals(REOPEN_ONCE,a.onLoss(500))
        a.networkTransition()
        assertFalse(a.canReopen)
        repeat(50){assertEquals(ASK_USER,a.onLoss(900+it.toLong()))}
        assertEquals(ASK_USER,CaptureDebugPolicy().onLoss(100, optedIn=false))
        assertEquals(ASK_USER,CaptureDebugPolicy().onLoss(100, mayWrite=false))
        assertEquals(ALREADY_ON,CaptureDebugPolicy().onLoss(100,enabled=true, optedIn=false))
    }

    @Test fun briefLossKeepsCaptureAndLongLossParksOnce() {
        for (duration in listOf(0L,15_000L,30_000L,44_999L))
            assertFalse(CaptureDebugPolicy.shouldPark(duration,true,false))
        assertTrue(CaptureDebugPolicy.shouldPark(45_000,true,false))
        assertFalse(CaptureDebugPolicy.shouldPark(61_000,true,true))
        assertFalse(CaptureDebugPolicy.shouldPark(8*60*60_000L,false,false))
    }

    @Test fun staleAnnouncementIsFollowedByNewLocalPort() {
        var now=0L
        var calls=0
        val result=LocalAdbWindow.find(8000L,{now},{true}) { window ->
            calls++
            now+=window
            if(calls==1) null else 12345
        }
        assertEquals(12345,result)
        assertEquals(2,calls)
        assertEquals(3000L,now)
    }

    @Test fun discoveryIsBoundedAndCancelledWithoutLateDelivery() {
        var now=0L
        var calls=0
        val noService=LocalAdbWindow.find<Int>(8000L,{now},{true}) { wait ->
            calls++;now+=wait;null
        }
        assertNull(noService)
        assertEquals(8000L,now)
        assertEquals(4,calls)
        var live=true
        assertNull(LocalAdbWindow.find(6000L,{now},{live}) { live=false;12345 })
        assertNull(LocalAdbWindow.find<Int>(6000L,{now},{false}) { error("stale generation") })
    }
}
