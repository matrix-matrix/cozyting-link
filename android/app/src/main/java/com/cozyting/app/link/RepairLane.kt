package com.cozyting.app.link

import android.os.Process
import org.json.JSONObject
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** One key per direction, delivered over the authenticated TLS session.
 * The phone never sends a packet to an address supplied in the hello body. */
internal class RepairCipher(material:ByteArray) {
    private val tx=SecretKeySpec(material,0,32,"AES")
    private val rx=SecretKeySpec(material,32,32,"AES")
    private val sender=Cipher.getInstance("AES/GCM/NoPadding")
    private val receiver=Cipher.getInstance("AES/GCM/NoPadding")
    private var outgoing=0L
    private var lastProbe=0L

    @Synchronized fun seal(data:ByteArray):ByteArray {
        require(data.size in 1..1056 && outgoing<Long.MAX_VALUE)
        val packet=ByteArray(data.size+28)
        ByteBuffer.wrap(packet).putLong(4,++outgoing)
        sender.init(Cipher.ENCRYPT_MODE,tx,GCMParameterSpec(128,packet,0,12))
        sender.doFinal(data,0,data.size,packet,12)
        return packet
    }

    fun checkProbe(raw:ByteArray):Boolean? {
        if(raw.size!=29)return null
        val header=ByteBuffer.wrap(raw)
        if(header.int!=0)return null
        val counter=header.long
        if(counter<=lastProbe)return null
        receiver.init(Cipher.DECRYPT_MODE,rx,GCMParameterSpec(128,raw,0,12))
        val flag=receiver.doFinal(raw,12,17).single().toInt()
        if(flag !in 0..1)return null
        lastProbe=counter
        return flag==1
    }
}

/** An optional low-delay copy, never a command channel. A two-way probe must
 * succeed before it replaces the TCP spare. Both the queue and keys are ephemeral. */
internal class RepairLane private constructor(private val socket:DatagramSocket):Closeable {
    val port:Int get()=socket.localPort
    private val frames=ArrayBlockingQueue<TransmitQueue.Packet>(12)
    @Volatile private var timing:RelayTiming?=null
    @Volatile private var confirmedUntil=0L
    private lateinit var cipher:RepairCipher
    private var worker:Thread?=null
    private var receiver:Thread?=null
    private fun active()=!socket.isClosed && System.nanoTime()<confirmedUntil && confirmedUntil!=0L
    fun offer(frame:TransmitQueue.Packet):Boolean {
        if(!active() || frame.bytes.size<24)return false
        if((ByteBuffer.wrap(frame.bytes).getShort(20).toInt() and 65535)>4096)return false
        if(frames.offer(frame))return true
        // A full repair queue must never stall the capture or the lossless writer.
        if(frames.poll()!=null)timing?.miss(System.nanoTime())
        return frames.offer(frame)
    }

    private fun send(bytes:ByteArray) {
        val packet=cipher.seal(bytes)
        socket.send(DatagramPacket(packet,packet.size))
    }
    fun start(peer:Socket,welcome:JSONObject,tx:TransmitQueue,allowed:()->Boolean) {
        val destination=welcome.optInt("repairPort")
        val material=welcome.optString("repairKeys")
        if(destination !in 1024..65535 || material.length!=88){close();return}
        try {
            val key=Base64.getDecoder().decode(material)
            require(key.size==64)
            try { cipher=RepairCipher(key) } finally { key.fill(0) }
            timing=tx.clockStats
            socket.connect(InetSocketAddress(peer.inetAddress,destination))
            socket.soTimeout=1300
            receiver=thread(name="cozy-repair-probe") {
                val ping=DatagramPacket(ByteArray(30),30)
                while(!socket.isClosed) {
                    try {
                        ping.length=30
                        socket.receive(ping)
                        if(ping.length!=29 || !allowed())continue
                        val good=runCatching{cipher.checkProbe(ping.data.copyOf(29))}.getOrNull()?:continue
                        if(good)confirmedUntil=System.nanoTime()+2_400_000_000L
                        send(byteArrayOf(0))
                    } catch (_:SocketTimeoutException) {
                        if(!allowed())confirmedUntil=0
                    } catch (_:Exception) {
                        if(!socket.isClosed)confirmedUntil=0
                    }
                }
            }
            worker=thread(name="cozy-repair-tx"){
                runCatching{Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)}
                while(!socket.isClosed){
                    try {
                        val frame=frames.poll(500,TimeUnit.MILLISECONDS)?:continue
                        if(!allowed() || !active())continue
                        if(!tx.current(frame)){tx.clockStats.miss(System.nanoTime());continue}
                        val raw=RepairAudio.encode(frame.bytes)
                        // Only stagger the spare. The primary never waits here.
                        val slack=frame.time+4_000_000L-System.nanoTime()
                        if(slack>0)LockSupport.parkNanos(slack)
                        if(allowed() && active() && tx.current(frame)){
                            send(raw)
                            tx.repairSent(frame)
                        }
                    } catch (_:InterruptedException) {break}
                    catch (_:Exception) {confirmedUntil=0;tx.clockStats.miss(System.nanoTime())}
                }
            }
            tx.repair=this
        }catch(_:Exception){close()}
    }
    override fun close(){
        confirmedUntil=0
        socket.close()
        worker?.interrupt()
        receiver?.interrupt()
        frames.clear()
    }
    companion object {
        fun open(tls:Socket):RepairLane? = runCatching{
            RepairLane(DatagramSocket(InetSocketAddress(tls.localAddress,0)))
        }.getOrNull()
    }
}
