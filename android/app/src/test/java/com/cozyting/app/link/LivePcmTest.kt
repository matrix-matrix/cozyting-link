package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class LivePcmTest {
    @Test fun littleEndianStereoSurvivesTheBigEndianHeader() {
        val samples=byteArrayOf(0,1,2,3,4,5,6,7)
        val b=LivePcm.frame(samples,8,7,123_500_000)
        assertEquals("4c5043320000000000000007000000000000007b000800000001020304050607",
            b.joinToString(""){"%02x".format(it)})
        val mono=byteArrayOf(1,2,1,2,3,4,3,4)
        val m=LivePcm.frame(mono,8,8,123_500_000)
        assertEquals(1,m[23].toInt())
        assertArrayEquals(byteArrayOf(1,2,3,4),m.copyOfRange(24,28))
        val odd=LivePcm.frame(mono,4,9,123_500_000)
        assertEquals(0,odd[23].toInt())
        val quiet=LivePcm.frame(ByteArray(4096),4096,10,123_500_000)
        assertEquals(2,quiet[23].toInt())
        assertEquals(24,quiet.size)
        val full=LivePcm.frame(ByteArray(16384){it.toByte()},16384,11,123_500_000)
        val bytes=ByteArrayOutputStream()
        LinkWire.write(DataOutputStream(bytes),full,true)
        assertEquals(-16408,ByteBuffer.wrap(bytes.toByteArray()).int)
        for(length in listOf(0,2,7,16388))assertTrue(runCatching{LivePcm.frame(samples,length,1,0)}.isFailure)
    }
    @Test fun slowCopyDoesNotBlockOrReplayPrimary() {
        val tx=TransmitQueue(true)
        tx.activateCopy(true)
        val raw=ByteArray(4096){it.toByte()}
        repeat(6) { n ->
            tx.push(raw,raw.size)
            val p=tx.next()!!
            assertEquals((n+1).toLong(),ByteBuffer.wrap(p.bytes).getLong(4))
        }
        assertEquals(2,tx.copySkip)
        assertEquals(0,tx.skipped)
        val stale=tx.nextCopy()!!
        assertEquals(3L,ByteBuffer.wrap(stale.bytes).getLong(4))
        tx.clearAudio()
        assertFalse(tx.current(stale))
        tx.push(raw,raw.size)
        val a=tx.next()!!
        assertEquals(7L,ByteBuffer.wrap(a.bytes).getLong(4))
        assertSame(a,tx.nextCopy())
        tx.activateCopy(false)
        tx.push(raw,raw.size)
        assertNotNull(tx.next())
        assertNull(tx.nextCopy())
    }
    @Test fun slowControlLaneNeverBlocksSpare() {
        val tx=TransmitQueue(true)
        tx.activateCopy(true)
        repeat(16) { n ->
            tx.push(ByteArray(128),128)
            assertEquals(n+1L,ByteBuffer.wrap(tx.nextCopy()!!.bytes).getLong(4))
        }
        assertEquals(0,tx.copySkip)
        assertEquals(9,tx.skipped)
    }
}
