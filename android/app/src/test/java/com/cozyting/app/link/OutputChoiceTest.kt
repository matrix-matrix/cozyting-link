package com.cozyting.app.link

import com.cozyting.app.link.OutputChoice.*
import com.cozyting.app.link.OutputChoice.Transition.*
import org.junit.Assert.*
import org.junit.Test

class OutputChoiceTest {
    @Test fun eitherButtonFlipsExactlyOneOutputAndCanUndoIt() {
        for (from in OutputChoice.entries) {
            val phone = from.togglePhone()
            val pc = from.togglePc()
            assertEquals(!from.phone, phone.phone)
            assertEquals(from.pc, phone.pc)
            assertEquals(from.phone, pc.phone)
            assertEquals(!from.pc, pc.pc)
            assertEquals(from, phone.togglePhone())
            assertEquals(from, pc.togglePc())
            assertEquals(phone.togglePc(), pc.togglePhone())
            val state = RouteControls(true, from, false, true, true, false, from.pc)
            assertEquals(listOf(BOTH,PC,PHONE,LOCAL), state.panelKeys.map { it.target })
            assertEquals(listOf(PHONE,LOCAL), state.copy(linked = false).panelKeys.map { it.target })
            assertEquals(listOf(phone, pc), state.keys.map { it.target })
            assertEquals(listOf(from.phone, from.pc), state.keys.map { it.active })
        }
    }
    @Test fun fourStatesAreDistinct() {
        assertEquals(LOCAL,OutputChoice.current(false,false,false,false))
        assertEquals(PC,OutputChoice.current(false,true,false,false))
        assertEquals(PHONE,OutputChoice.current(true,false,false,false))
        assertEquals(BOTH,OutputChoice.current(true,true,true,true))
    }
    @Test fun waitForHandoffAcknowledgement() {
        assertNull(OutputChoice.current(true,true,true,false))
        assertNull(OutputChoice.current(false,true,true,true))
        assertNull(OutputChoice.current(true,false,true,true))
        assertNull(OutputChoice.current(true,true,false,false))
    }
    @Test fun allSixteenSourceDestinationPairs() {
        val states = listOf(BOTH,PC,PHONE,LOCAL)
        val table = listOf(
            listOf(KEEP,KEEP_PC,HAND_BACK,STOP_BOTH),
            listOf(JOIN,KEEP,RELEASE_TO_PHONE,STOP_PC),
            listOf(JOIN,YIELD_TO_PC,KEEP,STOP_PHONE),
            listOf(JOIN,START_PC,START_PHONE,KEEP),
        )
        for ((i, from) in states.withIndex()) for ((k, to) in states.withIndex()) {
            assertEquals("$from -> $to", table[i][k], from.transitionTo(to))
        }
    }
}
