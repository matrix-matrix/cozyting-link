package com.cozyting.app.cast

import org.junit.Assert.*
import org.junit.Test

class SpeakerGateTest {
    @Test fun muteNeverEditsInputOrCarriesAcrossSessions() {
        val source=byteArrayOf(7,-5,4,1)
        val gate=SpeakerGate()
        assertFalse(gate.set("",true))
        gate.begin()
        val first=gate.id
        assertTrue(gate.set(first,true))
        assertArrayEquals(ByteArray(4),gate.output(source,4))
        assertArrayEquals(byteArrayOf(7,-5,4,1),source)
        assertTrue(gate.set(first,false))
        assertSame(source,gate.output(source,4))
        gate.set(first,true)
        gate.end()
        assertFalse(gate.muted)
        gate.begin()
        assertFalse(gate.set(first,true))
        assertFalse(gate.muted)
    }

    @Test fun handoffRetainsSilenceButRejectsStaleCommands() {
        val gate=SpeakerGate()
        gate.begin()
        val earlier=gate.id
        gate.set(earlier,true)
        gate.begin(gate.muted)
        assertTrue(gate.muted)
        assertFalse(gate.set(earlier,false))
        assertArrayEquals(ByteArray(4096),gate.output(ByteArray(4096){1},4096))
        assertTrue(gate.set(gate.id,false))
        assertFalse(gate.muted)
        assertFalse(SpeakerGate().muted)
    }
}
