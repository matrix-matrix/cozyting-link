package com.cozyting.app.link

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.sin
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import com.cozyting.app.CastService
import com.cozyting.app.R
import org.json.JSONObject

internal object BtRules {
    fun target(original: Int, maximum: Int, level: Int): Int = when(level) {
        100 -> maximum
        75 -> maxOf(original, (maximum * 3 + 2) / 4)
        else -> original
    }
    fun restore(expected: String, actual: String?, start: Int, last: Int, current: Int) =
        expected.isNotEmpty() && actual == expected && start in 1 until last && last == current
    fun eligibleRoute(dual:Boolean, direct:Set<String>, synchronized:Set<String>?) =
        dual || (direct.isNotEmpty() && synchronized==direct)
    fun automatic(phoneRoute: Boolean, active: Boolean, allowed: Boolean, paired: Boolean,
                  optedIn: Boolean, declined: Boolean) = phoneRoute && active && allowed && paired && optedIn && !declined
    fun key(choice:OutputChoice) = when(choice) {
        OutputChoice.PHONE -> "Phone"
        OutputChoice.BOTH -> "Both"
        OutputChoice.PC -> "Computer"
        OutputChoice.LOCAL -> "Local"
    }
}

@SuppressLint("MissingPermission")
internal class BluetoothTransport(private val owner:DeskService) {
    val keys=BluetoothKeys(owner)
    private val handoff=BluetoothHandoff(owner)
    fun holdBeforeRelease(){
        if(prefer && bound && canUse && DeskLink.state.optBoolean("btChanging"))
            handoff.hold(host)
    }
    fun cancelResume()=handoff.cancel()
    private val prefs=owner.linkPrefs()
    private val am=owner.getSystemService(AudioManager::class.java)
    val adapter: BluetoothAdapter? get()=owner.getSystemService(BluetoothManager::class.java)?.adapter
    val permitted get()=Build.VERSION.SDK_INT < 31 ||
        owner.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED
    private val valid=Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")
    val host get()=DeskLink.state.optString("btHost").takeIf { valid.matches(it) && it!="00:00:00:00:00:00" } ?: ""
    val supported get()=DeskLink.canControl && DeskLink.state.optBoolean("btFeature")
    val enabled get()=permitted && runCatching { adapter?.isEnabled==true }.getOrDefault(false)
    val bound get()=supported && host.isNotEmpty() && prefs.getString("btApproved",null)==host &&
        enabled && runCatching { adapter?.getRemoteDevice(host)?.bondState==BluetoothDevice.BOND_BONDED }.getOrDefault(false)
    val wants get()=prefs.contains("btApproved") || pending
    var pending=false
    var prefer=false
        private set
    private var activeId=""
    private var endingId=""
    private var requestAt=0L
    private var stable=0
    private var started=false
    private var manual=false
    private var nextStep=0L
    private var route=""
    private var announced=false
    var reason=""
        private set
    private var temporary=false
    private var automaticSwitch=false
    var guide=false
    private var switchingTo:Boolean?=null
    private var switchUntil=0L
    val transitioning:Boolean get(){
        if(!DeskLink.online)return false
        if(DeskLink.state.optBoolean("btChanging"))return true
        val desired=switchingTo?:return false
        if(SystemClock.elapsedRealtime()>=switchUntil)return false
        return if(desired)!live || route!="active"
            else live || !DeskLink.relay || !DeskLink.state.optBoolean("receiving")
    }
    private var offered=false
    private var guardedUntil=0L
    private var blockedReason=""
    private fun allowNextPlayback(){
        guardedUntil=0L
        handoff.clearWifiChoice()
        offered=false
    }
    fun respectWifiChoice(){
        handoff.keepCurrentOnWifi()
        guardedUntil=SystemClock.elapsedRealtime()+15000
        offered=false
    }
    private val userWifi get()=handoff.sameWifiPlayback()
    fun readyToSwitch()=BtRules.eligibleRoute(DeskLink.relay,CastService.activeReceiverIps(),DeskLink.sharedRooms)
    val allowAutomatic get()=auto && !userWifi && canUse && bound
    private var previousActive=false
    private var lastIssue=""
    val level get()=prefs.getInt("btLevel",0)
    val live get()=DeskLink.btLive
    val path get()=route
    val auto get()=prefs.getBoolean("btAuto",true)
    val canUse get()=DeskLink.canMix && DeskLink.mode!=2 && prefs.getBoolean("control",false)
    fun addressForConsent() = host.takeIf { supported && it.isNotEmpty() && permitted }
    fun remember(address:String) {
        if(addressForConsent()!=address)return
        if(prefs.getString("btApproved",null)!=address)
            prefs.edit().putString("btApproved",address).putInt("btLevel",0).putBoolean("btAuto",true).apply()
        pending=false
    }

    fun fill(s: JSONObject, control:Boolean) {
        s.put("btFeature",true)
        if(!control)return
        val ok=bound
        s.put("btWants",wants).put("btBound",ok).put("btMode",prefer && ok)
            .put("btPath",route).put("btAuto",ok && auto)
            .put("btLevel",if(ok)level else 0)
            .put("btPlaying",ok && route=="active" && am.isMusicActive)
        if(ok){
            s.put("btHost",host)
            s.put("btName",runCatching {adapter?.name?.take(64)}.getOrNull().orEmpty())
        }
    }

    fun setAuto(on:Boolean){
        if(!bound || !canUse)return
        prefs.edit().putBoolean("btAuto",on).apply()
        if(on)allowNextPlayback()
        owner.shareTransport()
    }
    fun setup(){ pending=true; owner.shareTransport(); DeskLink.send(packet("btSetup")) }
    fun choose(on:Boolean, now:Boolean=false, app:String="", automatic:Boolean=false):Boolean {
        if(on && (!canUse || !bound)) return false
        if(!supported || transitioning)return false
        if(!on)handoff.cancel()
        prefer=on
        reason=if(on)app else ""
        temporary=on && app.isNotBlank()
        automaticSwitch=temporary && automatic
        if(!on && (DeskLink.relay || live))respectWifiChoice() else allowNextPlayback()
        if(!on)pending=false
        if(!owner.shareTransport()){prefer=false;reason="";temporary=false;return false}
        if((on && (now || DeskLink.relay) && !live) || (!on && live))
            return request(OutputChoice.BOTH)
        return true
    }
    fun request(goal:OutputChoice):Boolean {
        if(goal==OutputChoice.BOTH && prefer && !bound)return false
        if(!DeskLink.canControl || !prefs.getBoolean("control",false))return false
        val ok=DeskLink.send(packet("btRoute","target" to BtRules.key(goal)))
        if(ok){
            requestAt=SystemClock.elapsedRealtime()
            if(goal==OutputChoice.PHONE && live)respectWifiChoice()
            if(goal==OutputChoice.BOTH){
                switchingTo=prefer
                switchUntil=requestAt+14000
            }
        }
        return ok
    }
    private fun tell(id:Int,vararg args:Any){
        Toast.makeText(owner,owner.getString(id,*args),Toast.LENGTH_LONG).show()
    }

    private fun output():String? {
        if(!permitted)return null
        return runCatching {
            val devices=if(Build.VERSION.SDK_INT>=33)am.getAudioDevicesForAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            else return null // No per-output verification, no automatic volume changes.
            val d=devices.singleOrNull()?.takeIf { it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                ?:return null
            d.address.uppercase().takeIf { valid.matches(it) }
        }.getOrNull()
    }
    // Windows creates its A2DP render session only after the phone starts
    // the stream. Prime the selected peer with zeros even if media is paused.
    private var warmUntil=0L
    private var primed=false
    private var probeQueued=false
    fun onTransportUpdate(){
        if(!DeskLink.state.optBoolean("btChanging") || !prefer || live || !canUse){
            warmUntil=0L;primed=false;return
        }
        if(warmUntil==0L)warmUntil=SystemClock.elapsedRealtime()+13000
        if(!probeQueued)waitForOutput()
    }
    private fun waitForOutput(){
        probeQueued=false
        if(warmUntil<=SystemClock.elapsedRealtime() || !DeskLink.online || live || !prefer ||
            !DeskLink.state.optBoolean("btChanging") || DeskLink.bt!==this)return
        val address=host
        val connected=address.isNotBlank() && output()==address && bound && canUse
        if(!connected)primed=false
        if(!primed && connected){
            val dev=am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).singleOrNull {
                it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address,true)
            }
            if(dev!=null){
                primed=true
                Thread {
                    try{
                        val zero=ShortArray(4800)
                        val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                            .setBufferSizeInBytes(24000).build()
                        try{
                            if(!track.setPreferredDevice(dev) || output()!=address)return@Thread
                            track.play()
                            android.util.Log.i("LinkBt","priming A2DP")
                            repeat(23) {
                                if(!DeskLink.online || !DeskLink.state.optBoolean("btChanging") ||
                                    it>2 && track.routedDevice?.id!=dev.id || track.write(zero,0,zero.size)<0)return@Thread
                            }
                        }finally{track.release()}
                    }catch(_:Exception){android.util.Log.w("LinkBt","prime unavailable")}
                }.start()
            }
        }
        probeQueued=true
        DeskLink.main.postDelayed({waitForOutput()},125)
    }
    private var testing=false
    fun testTone(){
        if(testing || !bound || !live || output()!=host){tell(R.string.bt_checking);return}
        val address=host
        val sink=am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).singleOrNull {
            it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address,true)
        } ?:return tell(R.string.bt_checking)
        testing=true
        Thread {
            try{
                val samples=ShortArray(48000) { i ->
                    val t=i%24000
                    if(t>=16800) 0 else (1440*sin(2*Math.PI*640*t/48000)*
                        minOf(1.0,t/1200.0,(16800-t)/1200.0)).toInt().toShort()
                }
                val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(24000).build()
                try {
                    if(!track.setPreferredDevice(sink))return@Thread
                    track.play()
                    track.write(ShortArray(12000),0,12000)
                    Thread.sleep(140)
                    if(!live || track.routedDevice?.id!=sink.id || output()!=address)return@Thread
                    android.util.Log.i("LinkBt","test through A2DP index="+am.getStreamVolume(stream))
                    for(offset in samples.indices step 2400) {
                        if(!live || track.routedDevice?.id!=sink.id)break
                        track.write(samples,offset,2400)
                    }
                    track.stop()
                    Thread.sleep(320)
                }finally{track.release()}
            } catch(_:Exception){DeskLink.main.post{tell(R.string.bt_failed)}}
            finally{DeskLink.main.post{testing=false}}
        }.start()
    }
    private val receipt get()=owner.getSharedPreferences("bt-volume-lease",Context.MODE_PRIVATE)
    private val stream=AudioManager.STREAM_MUSIC
    private fun restore() {
        val r=receipt
        val addr=r.getString("pc",null)?:return
        val out=output()
        if(out!=addr)return
        val start=r.getInt("start",-1)
        val last=r.getInt("last",-1)
        val current=am.getStreamVolume(stream)
        if(BtRules.restore(addr,out,start,last,current) && !am.isStreamMute(stream)){
            if(output()!=addr)return
            if(runCatching { am.setStreamVolume(stream,start,0) }.isFailure)return
            if(am.getStreamVolume(stream)!=start)return
            android.util.Log.i("LinkBt","A2DP restored $start")
        }
        r.edit().clear().apply()
    }

    // Only adjust a verified A2DP output. A changed index belongs to the user.
    // Save before each write; recovery is deferred when another endpoint wins.
    private fun adjust(now:Long) {
        if(stable<2 || manual || level==0 || now<nextStep || !bound || output()!=host)return
        val r=receipt
        if(!started) {
            restore()
            if(r.contains("pc"))return
            started=true
        }
        val current=am.getStreamVolume(stream)
        val original=r.getInt("start",current)
        if(am.isStreamMute(stream) || current==0 || current!=r.getInt("last",current)){
            manual=true;r.edit().clear().apply();return
        }
        val max=am.getStreamMaxVolume(stream)
        val target=BtRules.target(original,max,level)
        if(current>=target)return
        val next=minOf(target,current+maxOf(1,max/12))
        val address=host
        if(!r.edit().putString("pc",address).putInt("start",original).putInt("last",next).commit())return
        if(output()!=address || am.getStreamVolume(stream)!=current) {
            r.edit().putInt("last",current).apply();manual=true;return
        }
        if(runCatching { am.setStreamVolume(stream,next,0) }.isFailure) {
            manual=true;r.edit().putInt("last",current).apply()
        }
        android.util.Log.i("LinkBt","A2DP step $current -> $next/$max")
        nextStep=now+700
    }
    fun selectLevel(value:Int){
        if(value !in listOf(0,75,100))return
        if(live)restore()
        prefs.edit().putInt("btLevel",value).apply()
        manual=false;started=false;nextStep=0
    }
    fun stop(id:String=activeId){
        if(id.isEmpty() || activeId!=id)return
        endingId=id
        handoff.cancel()
        keys.close()
        restore()
        activeId=""
        route=""
        stable=0;started=false;manual=false;announced=false;nextStep=0
        prefer=false
        temporary=false
        reason=""
        requestAt=0
    }
    fun disconnected(){
        handoff.cancel()
        stop();prefer=false;pending=false;temporary=false;reason="";allowNextPlayback();guide=false
        offered=false;switchingTo=null;endingId="";warmUntil=0L;primed=false
    }
    fun tick(){
        val now=SystemClock.elapsedRealtime()
        val s=DeskLink.state
        val issue=s.optString("btIssue")
        if(!transitioning || issue.isNotEmpty() && !s.optBoolean("btChanging"))switchingTo=null
        if(issue!=lastIssue && issue.isNotEmpty() && !s.optBoolean("btChanging")){
            handoff.cancel()
            if(prefer || previousActive)tell(if(issue=="BtNoSource")R.string.bt_pick else R.string.bt_failed)
            if(temporary){prefer=false;temporary=false;reason="";respectWifiChoice()}
        }
        lastIssue=issue
        val id=s.optString("btSession")
        val using=live && id.isNotBlank() && id!=endingId && bound && canUse
        if(activeId.isNotEmpty() && (!using || id!=activeId))stop()
        if(using){
            activeId=id
            val actual=output()
            val priorPath=route
            route=when {
                actual==host -> "active"
                Build.VERSION.SDK_INT<33 -> "unverified"
                else -> "waiting"
            }
            if(route!=priorPath)android.util.Log.i("LinkBt","A2DP path=$route level=$level")
            if(route=="active"){
                handoff.ready(host)
                keys.sync(am.isMusicActive)
                stable++
                if(!announced) {
                    announced=true
                    if(automaticSwitch)tell(R.string.bt_switched,reason)
                }
                adjust(now)
            } else {stable=0;keys.close()}
        }else if(!live){
            if(receipt.contains("pc"))restore()
            if(previousActive && temporary)prefer=false
            if(temporary && !s.optBoolean("btChanging") && now-requestAt>18000){
                prefer=false;temporary=false;reason="";tell(R.string.bt_failed)
            }
        }
        previousActive=live
        val limited=CastService.running.get() && CastService.audioStatus=="limited" &&
            !CastService.paused && CastService.networkStatus.isEmpty()
        if(!limited){offered=false;blockedReason=""}
        if(guardedUntil!=0L && !live && !s.optBoolean("btChanging")){
            if(CastService.running.get() && CastService.audioStatus in setOf("idle","signal"))
                allowNextPlayback()
            else if(!CastService.running.get() && now>guardedUntil)
                allowNextPlayback()
        }
        // CaptureHealth already requires fresh, silent PCM and a confirmed
        // restricted playback track. Do not wait another two service pulses.
        if(!limited || offered || transitioning || now-requestAt<3200 || s.optBoolean("busy"))return
        val label=CastService.limitedApp.ifBlank { owner.getString(R.string.bt_player) }
        val eligible=readyToSwitch()
        val permission=canUse
        val paired=bound
        val declined=userWifi
        if(BtRules.automatic(eligible,limited,permission,paired,auto,declined)){
            blockedReason=""
            offered=true
            if(!choose(true,true,label,automatic=true)){offered=false;requestAt=now;tell(R.string.bt_failed)}
        } else {
            val reason=when{
                !auto->"switch off"
                !paired->"unavailable"
                !permission->"control"
                !eligible->"targets pending"
                else->"manual Wi-Fi for current track"
            }
            if(reason!=blockedReason)android.util.Log.i("LinkBt","restricted input: $reason")
            blockedReason=reason
        }
    }
}
