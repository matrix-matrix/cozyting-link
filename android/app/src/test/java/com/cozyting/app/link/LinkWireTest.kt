package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.InetAddress

class LinkWireTest {
    @Test fun udpDiscoveryRequiresPrivateSourceAndCompleteFingerprint(){
        val beacon=("CozyTing/1 "+"A".repeat(64)).toByteArray()
        val from=InetAddress.getByName("10.0.0.8")
        assertNotNull(LinkWire.readBeacon(beacon,from))
        assertNull(LinkWire.readBeacon(beacon,InetAddress.getByName("192.0.2.8")))
        assertNull(LinkWire.readBeacon(beacon.dropLast(1).toByteArray(),from))
    }
    @Test fun controlFrameRoundTripAndSizeLimits(){
        val bytes=ByteArrayOutputStream()
        LinkWire.write(DataOutputStream(bytes),packet("volume","v" to 45).toString().toByteArray())
        assertEquals(45,LinkWire.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))).getInt("v"))
        for(n in listOf(0,-4096,65537,Int.MAX_VALUE)){
            val body=ByteArrayOutputStream();DataOutputStream(body).writeInt(n)
            assertTrue(runCatching{LinkWire.read(DataInputStream(ByteArrayInputStream(body.toByteArray())))}.isFailure)
        }
    }
    @Test fun audioIsBoundedAndControlsWin(){
        val q=TransmitQueue()
        repeat(10){n->q.push(ByteArray(4096){n.toByte()},4096)}
        q.control(packet("stop"))
        assertFalse(q.next()!!.pcm)
        assertEquals(3,q.next()!!.bytes[0].toInt())
        q.clearAudio()
        assertNull(q.next())
    }
    @Test fun frameOwnsItsAudio(){
        val bytes=ByteArray(4096){2}
        val q=TransmitQueue();q.push(bytes,bytes.size)
        bytes.fill(4)
        assertEquals(2,q.next()!!.bytes.first().toInt())
        val buffer=ByteArrayOutputStream()
        LinkWire.write(DataOutputStream(buffer),bytes,true)
        assertEquals(-4096,DataInputStream(ByteArrayInputStream(buffer.toByteArray())).readInt())
    }
}
