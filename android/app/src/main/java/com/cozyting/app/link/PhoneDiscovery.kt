package com.cozyting.app.link

import android.app.Activity
import android.app.KeyguardManager
import android.net.wifi.WifiManager
import android.os.Build
import java.net.*
import kotlin.concurrent.thread

/** Discovery runs on the visible collaboration page or the unpaired home page. */
internal class PhoneDiscovery(private val activity:Activity, private val onPairRequest: ((LinkWire.Host) -> Unit)? = null) {
    private companion object {
        // Back dismisses an invitation for its full lifetime, including rotation.
        val shown = linkedMapOf<String, Long>()
        var lastShown = -30000L
    }
    @Volatile private var worker:Thread?=null
    @Volatile private var socket:DatagramSocket?=null
    private var lock:WifiManager.MulticastLock?=null
    private fun unlocked() = activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    private fun offer(thread:Thread, ip:String, offer:PairingPrompt.Offer){
        activity.runOnUiThread {
            val now=android.os.SystemClock.elapsedRealtime()
            if(!PairingPrompt.eligible(activity.hasWindowFocus(),unlocked(),DeskLink.paired(activity),
                    worker===thread && !activity.isFinishing && !activity.isDestroyed))return@runOnUiThread
            shown.entries.removeAll{now-it.value>125000}
            if(offer.id in shown || now-lastShown<10000)return@runOnUiThread
            shown[offer.id]=now
            lastShown=now
            onPairRequest?.invoke(LinkWire.Host(ip,offer.fingerprint))
        }
    }
    fun start(){
        stop()
        lock=runCatching{
            val wifi=activity.applicationContext.getSystemService(WifiManager::class.java)
            wifi.createMulticastLock("CozyTing.discovery").apply{setReferenceCounted(false);acquire()}
        }.getOrNull()
        val t=thread(start=false,name="cozy-discovery"){
            runCatching{
                DatagramSocket(null).use{udp->
                    udp.reuseAddress=true;udp.broadcast=true
                    udp.bind(InetSocketAddress(49762));udp.soTimeout=1000
                    if(worker!==Thread.currentThread())return@use
                    socket=udp
                    var last=-200L
                    val prompt=PairingPrompt { java.util.UUID.randomUUID().toString().replace("-","").take(24).uppercase() }
                    val find=Regex("CozyTingFind/1 ([0-9A-F]{24})")
                    while(worker===Thread.currentThread()){
                        val pkt=DatagramPacket(ByteArray(160),160)
                        try{udp.receive(pkt)}catch(e:SocketTimeoutException){continue}
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(pkt.address !is Inet4Address || !pkt.address.isSiteLocalAddress || !unlocked())continue
                        if(onPairRequest!=null && DeskLink.paired(activity))break
                        val message=String(pkt.data,0,pkt.length,Charsets.US_ASCII)
                        val probe=find.matchEntire(message)
                        if(probe==null && onPairRequest==null)continue
                        val local=LinkWire.wifiIp(activity)
                        if(local.isBlank() || !runCatching{sameWifi(local,pkt.address)}.getOrDefault(false))continue
                        val from=pkt.socketAddress.toString()
                        val response=if(probe!=null){
                            if(now-last<200)continue
                            last=now
                            val model=Build.MODEL.filterNot{it.isISOControl()}.take(36)
                            "CozyTingPhone/1 "+probe.groupValues[1]+" "+model
                        }else{
                            val invite=prompt.accept(message,from,now)
                            if(invite!=null)offer(Thread.currentThread(),pkt.address.hostAddress!!,invite)
                            prompt.reply(message,from,now)?:continue
                        }
                        val reply=response.toByteArray()
                        if(worker===Thread.currentThread())runCatching{udp.send(DatagramPacket(reply,reply.size,pkt.address,pkt.port))}
                    }
                }
            }
        }
        worker=t;t.start()
    }
    private fun sameWifi(ip:String,remote:InetAddress):Boolean{
        val self=InetAddress.getByName(ip)
        val prefix=NetworkInterface.getByInetAddress(self)?.interfaceAddresses
            ?.firstOrNull{it.address==self}?.networkPrefixLength?.toInt()?:return false
        if(prefix !in 8..31)return false
        val a=self.address;val b=remote.address
        return (0 until prefix).all{i-> ((a[i/8].toInt() xor b[i/8].toInt()) and (128 shr (i%8)))==0}
    }
    fun stop(){
        worker=null;socket?.close();socket=null
        runCatching {lock?.release()};lock=null
    }
}
