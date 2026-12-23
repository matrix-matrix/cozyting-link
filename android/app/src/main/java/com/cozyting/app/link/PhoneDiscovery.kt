package com.cozyting.app.link

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import java.net.*
import kotlin.concurrent.thread

/** Opt in to discoverability by opening the link screen. Replies contain no credentials. */
internal class PhoneDiscovery(private val activity:Activity) {
    @Volatile private var worker:Thread?=null
    @Volatile private var socket:DatagramSocket?=null
    private var lock:WifiManager.MulticastLock?=null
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
                    var last=0L
                    while(worker===Thread.currentThread()){
                        val pkt=DatagramPacket(ByteArray(96),96)
                        try{udp.receive(pkt)}catch(e:SocketTimeoutException){continue}
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(now-last<200 || pkt.address !is Inet4Address || !pkt.address.isSiteLocalAddress)continue
                        val probe=Regex("CozyTingFind/1 ([0-9A-F]{24})").matchEntire(String(pkt.data,0,pkt.length,Charsets.US_ASCII))?:continue
                        val local=LinkWire.wifiIp(activity)
                        if(local.isBlank() || !sameWifi(local,pkt.address))continue
                        val model=Build.MODEL.filterNot{it.isISOControl()}.take(36)
                        val reply=("CozyTingPhone/1 "+probe.groupValues[1]+" "+model).toByteArray()
                        udp.send(DatagramPacket(reply,reply.size,pkt.address,pkt.port))
                        last=now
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
