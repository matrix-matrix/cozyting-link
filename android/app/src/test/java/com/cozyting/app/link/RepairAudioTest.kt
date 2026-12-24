package com.cozyting.app.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class RepairAudioTest {
    @Test fun stereoMonoAndSilenceStayBelowDatagramLimit() {
        fun pcm(value:(Int)->Short) = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
            .apply{repeat(2048){putShort(value(it))}}.array()
        for((source,size) in listOf(
            pcm{(it*13-3000).toShort()} to 1056, pcm{((it/2)*13-3000).toShort()} to 540, pcm{0} to 24)){
            val main=LivePcm.frame(source,source.size,55,1000000000L)
            val saved=main.copyOf()
            val repair=RepairAudio.encode(main)
            assertEquals(size,repair.size)
            assertEquals(55L,ByteBuffer.wrap(repair).getLong(4))
            assertEquals(1000L,ByteBuffer.wrap(repair).getLong(12))
            assertArrayEquals(saved,main)
        }
    }

    @Test fun independentRampVector(){
        val ramp=ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        for(i in 0..7) repeat(2){ramp.putShort((i*7).toShort())}
        val raw=RepairAudio.encode(LivePcm.frame(ramp.array(),32,87,500_000_000))
        assertEquals(4,ByteBuffer.wrap(raw).getShort(22).toInt())
        assertEquals(32,raw.size)
        val sample=raw.joinToString(""){"%02x".format(it)}
        assertEquals("4c504332000000000000005700000000000001f4002000040000000034433304",sample)
    }

    @Test fun sessionDataAndAuthenticatedProbeRoundTrip(){
        val material=ByteArray(64){it.toByte()}
        val codec=RepairCipher(material)
        val data=ByteArray(1056){it.toByte()}
        val packet=codec.seal(data)
        assertEquals(1084,packet.size)
        val input=Cipher.getInstance("AES/GCM/NoPadding")
        input.init(Cipher.DECRYPT_MODE,SecretKeySpec(material,0,32,"AES"),GCMParameterSpec(128,packet,0,12))
        assertArrayEquals(data,input.doFinal(packet,12,packet.size-12))
        val nonce=ByteBuffer.allocate(12).putLong(4,1).array()
        val probe=Cipher.getInstance("AES/GCM/NoPadding")
        probe.init(Cipher.ENCRYPT_MODE,SecretKeySpec(material,32,32,"AES"),GCMParameterSpec(128,nonce))
        val ping=nonce+probe.doFinal(byteArrayOf(1))
        assertEquals(true,codec.checkProbe(ping))
        assertNull(codec.checkProbe(ping))
    }
}
