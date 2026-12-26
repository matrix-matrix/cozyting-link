package com.cozyting.app

import org.junit.Assert.*
import org.junit.Test

class RelayRecoveryTest {
    private fun decide(online:Boolean=true,peer:Boolean=true,permission:Boolean=true,session:String="original",
                       devices:Boolean=true,receiving:Boolean=false,sent:Boolean=false,expired:Boolean=false)=
        RelayRecovery.next(online,peer,permission,"original",session,devices,receiving,sent,expired)

    @Test fun resumeOnlySameAuthorizedSession(){
        assertEquals(RelayRecovery.REJOIN,decide())
        assertEquals(RelayRecovery.WAIT,decide(sent=true))
        assertEquals(RelayRecovery.DONE,decide(receiving=true))
        assertEquals(RelayRecovery.WAIT,decide(online=false))
        for (wrong in listOf(decide(peer=false),decide(permission=false),decide(session="new",receiving=true),
                decide(devices=false),decide(expired=true))) assertEquals(RelayRecovery.END,wrong)
    }

    @Test fun neitherRequestNorReportARejoinBeforeInputIsReady() {
        var calls = 0
        for (action in listOf(decide(online=false),decide(session="other"),decide(devices=false),
            decide(peer=false),decide(permission=false),decide(expired=true),decide(sent=true))) {
            assertEquals(action,action.withInputReady { calls++; true })
        }
        assertEquals(0,calls)
        for (ack in listOf(false,true)) {
            val next=decide(receiving=ack)
            assertEquals(RelayRecovery.WAIT,next.withInputReady { false })
            assertEquals(if(ack) RelayRecovery.DONE else RelayRecovery.REJOIN,next.withInputReady { true })
        }
    }

    @Test fun overnightNoNetworkDoesNotConsumeTime(){
        val c=RouteRecovery()
        val morning=25_511_429L
        assertEquals(RouteRecovery.Step.HEALTHY,c.evaluate(0,true,2,2))
        assertEquals(RouteRecovery.Step.WAIT_NETWORK,c.evaluate(10,false,0,2))
        assertNull(c.remaining)
        assertEquals(RouteRecovery.Step.WAIT_NETWORK,c.evaluate(morning-1,false,0,2))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(morning,true,0,2))
        assertTrue(c.due(morning,false))
        assertFalse(c.due(morning+3000,false))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(morning+59999,true,0,2))
        assertEquals(RouteRecovery.Step.PAUSE_LOCAL,c.evaluate(morning+60000,true,0,2))
    }

    @Test fun briefRecoveryAndSecondOutage(){
        val c=RouteRecovery()
        c.evaluate(10,true,0,2)
        assertEquals(RouteRecovery.Step.WAIT_NETWORK,c.evaluate(55_000,false,0,2))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(90_000,true,0,2))
        assertEquals(RouteRecovery.Step.HEALTHY,c.evaluate(90_001,true,2,2))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(900_000,true,1,2))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(1_900_000,true,1,2))
        assertEquals(RouteRecovery.Step.CHECK,c.evaluate(1_900_010,true,0,2))
    }

    @Test fun matchOnlyIntendedRooms(){
        val a=RoomIdentity("a","Display","Living")
        val b=RoomIdentity("b","Display","Bed")
        val changed=b.copy(address="c")
        val old=listOf(a,b)
        assertEquals(changed,b.locate(old,listOf(changed,a)))
        assertEquals(a,a.locate(old,listOf(changed,a)))
        assertNull(b.locate(old,listOf(changed,changed.copy(address="d"))))
        assertNull(b.locate(old,listOf(b.copy(name="another"))))
        assertNull(b.locate(old,listOf(b.copy(address="a"))))
        assertNull(b.copy(room="").locate(old,listOf(changed.copy(room=""))))
    }
}
