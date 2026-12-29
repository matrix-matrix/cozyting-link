package com.cozyting.app.ui

import org.junit.Assert.*
import org.junit.Test

class SpeakerNameViewTest {
    @Test fun waitMoveAndHoldWithoutOvershoot(){
        val m=NameTravel(88,2f)
        assertEquals(0,m.offset(0))
        assertEquals(0,m.offset(1000))
        assertEquals(22,m.offset(1500))
        assertEquals(44,m.offset(2000))
        assertEquals(88,m.offset(3000))
        assertEquals(88,m.offset(m.durationMs))
        assertEquals(0,m.offset(-50))
    }
    @Test fun densityAndLengthPreserveVisualSpeed(){
        assertEquals(NameTravel(88,2f).movingMs,NameTravel(132,3f).movingMs)
        assertEquals(2*NameTravel(88,2f).movingMs,NameTravel(176,2f).movingMs)
        assertEquals(0,NameTravel(0,3f).offset(99999))
    }
}
