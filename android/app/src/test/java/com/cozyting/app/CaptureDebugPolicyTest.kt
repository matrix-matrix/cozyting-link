package com.cozyting.app

import com.cozyting.app.CaptureDebugPolicy.Step.*
import com.cozyting.app.capture.shell.LocalAdbWindow
import org.junit.Assert.*
import org.junit.Test

class CaptureDebugPolicyTest {
    private val normal = CaptureDebugPolicy.Signals(true, false, true, true, true, true)
    private val enabled = normal.copy(enabled = true)

    @Test fun replayRelease33msWithNoPriorExit() {
        val policy = CaptureDebugPolicy()
        policy.observe(enabled)
        policy.releasedByLink(10_000, true)
        val step = policy.onHelperExit(10_033, normal)
        assertEquals(REOPEN_AND_HOLD, step)
        assertEquals(step, policy.confirm(step, normal))
        assertEquals(USE_ENABLED, policy.onHelperExit(20_000, enabled))
        assertEquals(RETURN_LOCAL, policy.onHelperExit(20_001, normal))
    }

    @Test fun ordinaryRestartCannotConsumeThe43msDependencyRecovery() {
        val policy = CaptureDebugPolicy()
        policy.releasedByLink(0, true)
        val first = policy.onHelperExit(32_079, normal)
        assertEquals(REOPEN, first)
        assertEquals(REOPEN, policy.confirm(first, normal))
        policy.observe(enabled)
        policy.releasedByLink(38_053, true)
        val second = policy.onHelperExit(38_096, normal)
        assertEquals(REOPEN_AND_HOLD, second)
        assertEquals(second, policy.confirm(second, normal))
        repeat(20) { assertEquals(RETURN_LOCAL, policy.onHelperExit(38_097L + it, normal)) }
    }

    @Test fun ordinaryRetryDoesNotLoopOrClaimAnUnhealthyRelease() {
        for (at in listOf(9_999L, 11_501L, 70_000L)) {
            val policy = CaptureDebugPolicy()
            policy.releasedByLink(10_000, true)
            assertEquals(REOPEN, policy.onHelperExit(at, normal))
            assertEquals(RETURN_LOCAL, policy.onHelperExit(at + 3_000, normal))
        }
        val timedOut = CaptureDebugPolicy()
        timedOut.releasedByLink(100, false)
        assertEquals(REOPEN, timedOut.onHelperExit(104, normal))
    }

    @Test fun disabledBySystemOrUserWinsEvenDuringDelay() {
        for (denied in listOf(normal.copy(usbAllowed = false), normal.copy(developerEnabled = false),
            normal.copy(enabled = null), normal.copy(optedIn = false), normal.copy(mayWrite = false))) {
            val policy = CaptureDebugPolicy()
            policy.observe(normal)
            val plan = policy.onHelperExit(5000, normal)
            assertEquals(RETURN_LOCAL, policy.confirm(plan, denied))
        }
        val changed = CaptureDebugPolicy()
        changed.observe(enabled)
        changed.observe(normal)
        assertEquals(RETURN_LOCAL, changed.onHelperExit(5010, normal))
        assertEquals(RETURN_LOCAL, changed.onHelperExit(5020, enabled))
        val withoutUsb = CaptureDebugPolicy()
        val wifiOnly = normal.copy(usbAllowed = false)
        withoutUsb.observe(wifiOnly)
        assertEquals(REOPEN, withoutUsb.onHelperExit(1000, wifiOnly))
    }

    @Test fun lanAndManualChangesRevokePendingReopens() {
        val policy = CaptureDebugPolicy()
        policy.releasedByLink(10_000, true)
        val step = policy.onHelperExit(10_043, normal)
        policy.networkTransition()
        assertEquals(WAIT_FOR_LAN, policy.confirm(step, normal.copy(online = false)))
        assertEquals(RETURN_LOCAL, policy.confirm(step, normal))
        assertFalse(policy.canReuseAfterNetwork(normal))
        assertTrue(policy.canReuseAfterNetwork(enabled))
        val manual = CaptureDebugPolicy()
        assertEquals(USE_ENABLED, manual.confirm(manual.onHelperExit(100, normal), enabled))
        assertEquals(USE_ENABLED, CaptureDebugPolicy().onHelperExit(100, enabled.copy(optedIn = false)))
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
