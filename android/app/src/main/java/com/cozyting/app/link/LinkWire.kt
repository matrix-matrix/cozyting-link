package com.cozyting.app.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.*
import java.net.*
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal object LinkWire {
    const val PORT=49761
    const val PREF="desktop_link_1"
    const val KEY="CozyTing.LanPeer"
    data class Host(val address:String,val fingerprint:String)
    fun wifiIp(c:Context):String {
        val cm=c.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstNotNullOfOrNull { n ->
            if(cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true) null
            else cm.getLinkProperties(n)?.linkAddresses?.firstOrNull { it.address is Inet4Address && it.address.isSiteLocalAddress }?.address?.hostAddress
        }.orEmpty()
    }
    fun fingerprint(cert:X509Certificate):String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(""){"%02X".format(it)}
    fun readBeacon(bytes:ByteArray,address:InetAddress):Host? {
        if(address !is Inet4Address || !address.isSiteLocalAddress) return null
        val m=Regex("CozyTing/1 ([A-F0-9]{64})").matchEntire(String(bytes,Charsets.US_ASCII))?:return null
        return Host(address.hostAddress!!,m.groupValues[1])
    }
    fun connect(c:Context,host:Host):SSLSocket {
        val ip=InetAddress.getByName(host.address)
        require(ip is Inet4Address && ip.isSiteLocalAddress && host.address==ip.hostAddress)
        val local=wifiIp(c)
        require(local.isNotBlank())
        val trust=object:X509TrustManager{
            override fun getAcceptedIssuers():Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain:Array<X509Certificate>,authType:String) { throw CertificateException() }
            override fun checkServerTrusted(chain:Array<X509Certificate>,authType:String) {
                val cert=chain.firstOrNull()?:throw CertificateException()
                cert.checkValidity()
                if(fingerprint(cert)!=host.fingerprint)throw CertificateException("Unrecognized computer")
            }
        }
        val tls=SSLContext.getInstance("TLS").apply{init(null,arrayOf(trust),null)}
        val s=tls.socketFactory.createSocket() as SSLSocket
        try {
            s.enabledProtocols=s.supportedProtocols.filter {it=="TLSv1.3"||it=="TLSv1.2"}.toTypedArray()
            s.bind(InetSocketAddress(InetAddress.getByName(local),0))
            s.tcpNoDelay=true
            // Bound the kernel backlog too, before any media is sent.
            // A write blocked here lets the application discard outdated PCM.
            runCatching { s.sendBufferSize = 64 * 1024 }
            s.soTimeout=6500
            s.connect(InetSocketAddress(ip,PORT),3000)
            s.startHandshake()
            if(fingerprint(s.session.peerCertificates[0] as X509Certificate)!=host.fingerprint) throw CertificateException()
            return s
        } catch(e:Exception){s.close();throw e}
    }
    fun read(input:DataInputStream):JSONObject{
        val n=input.readInt()
        if(n !in 1..65536)throw IOException("Invalid control packet")
        return JSONObject(String(ByteArray(n).also{ input.readFully(it) },Charsets.UTF_8))
    }
    fun write(out:DataOutputStream,body:ByteArray,audio:Boolean=false){
        require(if(audio) body.size in 4..(16384 + LivePcm.HEADER) && body.size%4==0 else body.size in 1..65536)
        out.writeInt(if(audio) -body.size else body.size)
        out.write(body);out.flush()
    }
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(KEY,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun protect(secret:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        return Base64.encodeToString(cipher.iv+cipher.doFinal(secret.toByteArray()),Base64.NO_WRAP)
    }
    fun recover(blob:String):String {
        val data=Base64.decode(blob,Base64.NO_WRAP)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        return String(cipher.doFinal(data,12,data.size-12),Charsets.UTF_8)
    }
    fun erase(){runCatching{KeyStore.getInstance("AndroidKeyStore").apply{load(null)}.deleteEntry(KEY)}}
}

internal class TransmitQueue(private val numbered: Boolean = false) {
    data class Packet(val bytes:ByteArray,val pcm:Boolean=false,val time:Long=System.nanoTime(),val generation:Long=0,val snapshot:Boolean=false)
    private val guard = ReentrantLock()
    val clockStats=RelayTiming()
    @Volatile internal var limit=SendLimit.LEGACY
        private set
    fun setDeadline(ms:Int) {
        if(numbered)limit=SendLimit.fromDeadline(ms)
    }
    private val available = guard.newCondition()
    private val controls = ArrayDeque<Packet>()
    private val frames = ArrayDeque<Packet>()
    private val copies = ArrayDeque<Packet>()
    private var sequence = 0L
    private var copyActive = false
    @Volatile var repair:RepairLane?=null
    @Volatile private var generation = 0L
    @Volatile var txPeak = 0
        private set
    @Volatile var copyPeak = 0
        private set
    @Volatile var copySkip = 0
        private set
    @Volatile var skipped = 0
        private set
    @Volatile var captureGapMs = 0
        private set
    private var lastNanos = 0L
    @Volatile var writingAt = 0L
    @Volatile var lastWriteMs = 0L
        private set
    @Volatile var stalls = 0
        private set
    fun wrote(now: Long) {
        val start = writingAt
        writingAt = 0L
        if (start <= 0) return
        lastWriteMs = (now-start).coerceAtLeast(0)
        if (lastWriteMs < 350L || !numbered) return
        guard.withLock {
            stalls++
            val keep = RelayHealth.retainAfterWrite(lastWriteMs,frames.size)
            while (frames.size > keep) { frames.removeFirst(); skipped++ }
        }
    }

    fun control(j:JSONObject): Boolean {
        val packet = Packet(j.toString().toByteArray(), snapshot = j.optString("op")=="state")
        return guard.withLock {
            // Only adjacent periodic snapshots supersede one another. Never
            // let an acknowledgement jump across a user command.
            if(packet.snapshot && controls.lastOrNull()?.snapshot==true) controls.removeLast()
            if (controls.size >= 32) return false
            controls.addLast(packet)
            available.signalAll()
            true
        }
    }
    fun push(buffer:ByteArray,n:Int){
        if(n !in 4..minOf(buffer.size,16384) || n%4!=0)return
        val now = System.nanoTime()
        guard.withLock {
            val bytes=if(numbered)LivePcm.frame(buffer,n,++sequence,now) else buffer.copyOf(n)
            val p=Packet(bytes,true,now,generation)
            if (lastNanos!=0L) captureGapMs=maxOf(captureGapMs,((p.time-lastNanos)/1_000_000L).coerceAtMost(9999).toInt())
            lastNanos=p.time
            clockStats.record(RelayTiming.Lane.CAPTURE,now)
            while(frames.size>=limit.slots){frames.removeFirst();skipped++}
            frames.addLast(p)
            val repairOffered = repair?.offer(p)==true
            if(!repairOffered && copyActive) {
                if(copies.size>=4){copies.removeFirst();copySkip++}
                copies.addLast(p)
            }
            available.signalAll()
        }
    }
    fun clearAudio()=guard.withLock {
        frames.clear()
        copies.clear()
        clockStats.reset()
        generation++
        lastNanos=0L
        captureGapMs=0
        skipped=0
        txPeak=0
        copyPeak=0
        copySkip=0
    }
    fun activateCopy(active:Boolean)=guard.withLock {
        copies.clear()
        copyActive=active && numbered
        available.signalAll()
    }
    fun current(p:Packet,now:Long=System.nanoTime()) =
        p.generation==generation && now-p.time in 0L until limit.ms*1_000_000L
    fun repairSent(p:Packet) {
        if(p.generation==generation)clockStats.record(RelayTiming.Lane.REPAIR,System.nanoTime())
    }
    fun sent(p:Packet, copy:Boolean){
        if(p.generation!=generation)return
        val now=System.nanoTime()
        clockStats.record(if(copy) RelayTiming.Lane.REPAIR else RelayTiming.Lane.PRIMARY,now)
        val ms=((now-p.time)/1_000_000L).coerceIn(0,9999).toInt()
        if(copy)copyPeak=maxOf(copyPeak,ms) else txPeak=maxOf(txPeak,ms)
    }
    fun nextCopy():Packet? = guard.withLock {
        if(copies.isEmpty() && copyActive)available.await(500,TimeUnit.MILLISECONDS)
        while(copies.isNotEmpty()) {
            val frame=copies.removeFirst()
            if(current(frame))return frame
            copySkip++
        }
        null
    }
    fun next():Packet? = guard.withLock {
        if (controls.isEmpty() && frames.isEmpty()) available.await(500,TimeUnit.MILLISECONDS)
        if (controls.isNotEmpty()) return controls.removeFirst()
        while (frames.isNotEmpty()) {
            val frame=frames.removeFirst()
            if(if(numbered)current(frame) else System.nanoTime()-frame.time<210_000_000L) return frame
            skipped++
        }
        null
    }
}
