package com.cozyting.app.link

import android.app.*
import com.cozyting.app.ui.AppLocaleManager
import android.content.*
import android.os.*
import android.widget.Toast
import com.cozyting.app.*
import com.cozyting.app.diag.AppLog
import com.cozyting.app.cast.PrefsDiscoveredDeviceStore
import com.cozyting.app.cast.RoomBalance
import com.cozyting.app.cast.VolumeEdits
import com.cozyting.app.cast.SessionNotice
import com.cozyting.app.cast.SpeakerLabels
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.ui.PrefsCastSettingsStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.*
import java.io.*
import kotlin.concurrent.thread

internal fun packet(op:String,vararg fields:Pair<String,Any?>)=JSONObject().apply{
    put("op",op);fields.forEach{put(it.first,it.second)}
}
internal fun JSONObject.rooms():List<JSONObject>{
    val list=optJSONArray("rooms")?:return emptyList()
    return (0 until minOf(63,list.length())).mapNotNull {list.optJSONObject(it)}
}
internal fun Context.linkPrefs()=getSharedPreferences(LinkWire.PREF,Context.MODE_PRIVATE)

// Only a successful, explicitly confirmed PIN exchange creates a new peer.
// Reconnecting and refreshing an address must preserve a user opt-out.
internal fun android.content.SharedPreferences.linkAccepted(host:LinkWire.Host,protectedToken:String?) {
    val edit=edit().putString("address",host.address)
    if(protectedToken==null){
        edit.apply()
    }else{
        check(edit.remove("btApproved").remove("btLevel").remove("btAuto")
            .putString("fingerprint",host.fingerprint).putString("secret",protectedToken)
            .putBoolean("enabled",true).putBoolean("control",true).commit())
    }
}

internal object DeskLink {
    @Volatile var service:DeskService?=null
    @Volatile var online=false
    @Volatile var host:LinkWire.Host?=null
    @Volatile var status=R.string.desk_disconnected
    @Volatile var state=JSONObject()
    @Volatile var pcPeer: PcPeer? = null
    @Volatile var invitation=0
    @Volatile var relay=false
    @Volatile var awaitingResume=false
    @Volatile var suspended=false
    @Volatile var recovering=false
    @Volatile var mixSession=""
    @Volatile var receivedAt=0L
    @Volatile var requestAt=0L
    val pcLive get()=online && state.optBoolean("active")
    val btLive get()=pcLive && state.optBoolean("btLive")
    val bt get()=service?.bluetooth
    val canControl get()=online && state.optBoolean("control")
    val canMix get()=canControl && state.optBoolean("accept")
    val mode get()=state.optInt("mode",0)
    val main=Handler(Looper.getMainLooper())
    var castAction:((String)->Unit)?=null
    var transferAction:((JSONObject)->Unit)?=null
    @Volatile var preparing=false
    val stagedTransfer get()=canControl && state.optInt("transferV")==1 && !btLive
    var afterRelease:(()->Unit)?=null
    fun paired(c:Context)=c.linkPrefs().contains("secret")
    fun open(c:Context, offer:LinkWire.Host?=null){
        c.startActivity(Intent(c,DeskActivity::class.java).apply {
            if(offer!=null) {
                putExtra("offeredHost",offer.address)
                putExtra("offeredIdentity",offer.fingerprint)
            }
        })
    }
    fun forget(c:Context) {
        // Device timing offsets belong to the phone, not the paired computer.
        c.linkPrefs().edit().remove("secret").remove("fingerprint").remove("enabled").remove("bootLink")
            .remove("address").remove("control").remove("btApproved").remove("btLevel").remove("btAuto").apply()
        host=null
        pcPeer=null
        LinkWire.erase()
    }
    fun start(c:Context,explicit:Boolean=false){
        if(service!=null || (!explicit && (!paired(c)||!c.linkPrefs().getBoolean("enabled",false))))return
        runCatching{c.startForegroundService(Intent(c,DeskService::class.java))}.onFailure{status=R.string.desk_foreground}
    }
    fun send(msg:JSONObject)=service?.send(msg)==true
    fun setComputer(on: Boolean): Boolean {
        if (state.optBoolean("directRoutes")) return service?.routes?.setComputer(on) == true
        return if (on) send(packet("start")) else send(packet("output", "virtual" to false))
    }
    fun acceptsAudio():Boolean {
        val s=state
        return online && relay && !awaitingResume && !suspended &&
            (s.optBoolean("receiving") || (mixSession.isNotEmpty() && s.optString("priming")==mixSession))
    }
    fun audio(buf:ByteArray,n:Int){
        if(acceptsAudio())service?.audio(buf,n)
    }
    val assignment get() = if(canControl) service?.assignment else null
    val phoneRooms get() = if(canControl) service?.selection?.selected else null
    val sharedRooms get() = if(pcLive && assignment!=null)
        state.rooms().filter{it.optBoolean("on")}.map{it.optString("id")}.toSet() else phoneRooms
    fun assign(id:String,bit:Int,on:Boolean):Boolean {
        val d=service?:return false
        val current=assignment?:return false
        if(id !in current.masks || btLive || preparing || state.optBoolean("busy"))return false
        if(!d.selection.assign(id,bit,on))return false
        val mask=current.masks.getValue(id)
        d.assignment=SpeakerAssignment(current.masks+(id to if(on)mask or bit else mask and bit.inv()))
        return true
    }
    val desktopOnly: Boolean get() = pcLive && canControl && !CastService.running.get() &&
        !relay && sharedRooms != null
    fun pickRoom(id:String, on:Boolean): Boolean = service?.selection?.pick(id,on) == true
    fun desktopLevels():Pair<Int,Map<String,Int>> {
        val status=state
        val master=status.optInt("master",35).coerceIn(0,100)
        val chosen=sharedRooms.orEmpty()
        return master to status.rooms().filter { it.optString("id") in chosen }
            .associate { it.optString("id") to it.optInt("volume",master).coerceIn(0,100) }
    }
    // Activity callbacks and incoming state are dispatched on the main thread.
    val volumeObservers = mutableSetOf<() -> Unit>()
    val edits = VolumeEdits()
    val waitingVolume get() = edits.pending(state.optInt("volumeAck"),SystemClock.elapsedRealtime())
    fun roomVolume(ip:String,level:Int)=edits.send(SystemClock.elapsedRealtime()){ edit ->
        send(packet("volume","id" to ip,"v" to level,"edit" to edit))
    }
    fun desktopBalance():RoomBalance? {
        val packet=state
        val origin=RoomBalance(packet.optInt("baseMaster",-1),packet.rooms().filter{it.optBoolean("on")}
            .associate{it.optString("id") to it.optInt("basis",-1)})
        val (master, levels)=desktopLevels()
        return origin.takeIf { it.fits(master,levels) }
    }
    fun clearAudio(){ service?.clearAudio() }
    fun invite(c:Context,text:Int){
        invitation=text
        service?.refreshNotice()
        Toast.makeText(c,AppLocaleManager.localizedContext(c).getString(text),Toast.LENGTH_LONG).show()
    }
    fun roomTrimCommand(id:String,ms:Int)=canControl && send(packet("trim","id" to id,"v" to ms))
    fun roomTrim(c:Context,id:String)=c.linkPrefs().getInt("trim_$id",0)
    fun setTrim(c:Context,id:String,ms:Int){c.linkPrefs().edit().putInt("trim_$id",ms.coerceIn(-2950,4950)).apply()}
    fun sendJoin(transferDelay:Int=0, direct:HandoffLevels?=null, prepared:String=""){
        val c=service?:return
        val levels=PrefsCastSettingsStore(c)
        val entries=JSONArray()
        val origin=levels.roomBalance
        val master=direct?.master ?: levels.loadMasterVolume(35)
        val values=direct?.items ?: levels.loadSpeakerVolumes()
        val ids=direct?.items?.keys ?: CastService.activeReceiverIps()
        ids.forEach{entries.put(JSONObject().put("id",it).put("trim",roomTrim(c,it))
            .put("basis",origin?.rooms?.get(it)?:-1).put("volume",values[it]?:master))}
        requestAt=SystemClock.elapsedRealtime()
        // Bind the recovery window before Windows starts its room handshake.
        // The first receiving status can itself be lost during a handoff.
        mixSession=prepared.ifEmpty { java.util.UUID.randomUUID().toString().replace("-","") }
        send(packet("join","prepared" to prepared.isNotEmpty(),"castMuted" to (transferDelay>0 && CastService.speakerGate.muted),"transferDelay" to transferDelay,"baseMaster" to (origin?.master?:-1),"rooms" to entries,"master" to master,"joinRef" to mixSession))
    }
    fun desktopStats():String {
        val s=state
        val a=JSONArray()
        if(online && s.optBoolean("active")) s.rooms().filter{it.optBoolean("on")}.forEach{
            a.put(JSONObject().put("ip",it.optString("id")).put("volume_now",it.optInt("volume"))
                .put("phase",it.optString("phase")).put("ui_state",it.optString("phase"))
                .put("restart_suggested",it.optBoolean("restartSuggested"))
                .put("reverse_timeouts",it.optInt("reverseTimeouts"))
                .put("display_latency_ms",it.optInt("estimate",s.optInt("delay")+it.optInt("trim"))))
        }
        return JSONObject().put("receivers",a).put("latency",JSONObject().put("playback_delay_ms",s.optInt("delay",400))).toString()
    }
    fun requestRelease(onReady:()->Unit){
        if(!canControl)return
        afterRelease=onReady
        send(packet("release"))
        main.postDelayed({if(afterRelease===onReady){afterRelease=null;status=R.string.desk_handoff_timeout}},9000)
    }
    fun offerRoute(activity:Activity,choice:(Boolean)->Unit){
        if(!pcLive){choice(false);return}
        if(mode==1 && canMix){choice(true);return}
        val options=mutableListOf(R.string.desk_control_only)
        if(canMix && mode!=2)options.add(R.string.desk_join)
        if(canControl)options.add(R.string.desk_takeover)
        AlertDialog.Builder(activity).setTitle(R.string.desk_busy_pc).setItems(options.map { activity.getString(it) }.toTypedArray()){_,i->
            when(options[i]){
                R.string.desk_control_only->open(activity)
                R.string.desk_takeover->requestRelease {if(!activity.isFinishing && !activity.isDestroyed)choice(false)}
                else->choice(true)
            }
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
}

internal class DeskService:Service(){
    val routes = LinkedRoutes(this)
    val bluetooth by lazy { BluetoothTransport(this) }
    fun shareTransport(): Boolean = DeskLink.online && send(localState())
    val selection = RoomSelection()
    var assignment: SpeakerAssignment? = null
    private var lastRoomRevision = -1
    private var appliedDirect: Set<String>? = null
    private var phoneVolumeAck=0
    private var reportDesiredUntil=0L
    private val main=Handler(Looper.getMainLooper())
    private val prefs by lazy{linkPrefs()}
    private val store by lazy {PrefsCastSettingsStore(this)}
    private val deviceStore by lazy{PrefsDiscoveredDeviceStore(this)}
    private val targetStore by lazy{PrefsTargetAppStore(this)}
    @Volatile private var live=true
    @Volatile private var socket:Socket?=null
    @Volatile private var queue:TransmitQueue?=null
    @Volatile private var pairing:Pair<LinkWire.Host,String>?=null
    private var task:Thread?=null

    // A desktop-only stream has on-screen remote volume controls. It never
    // registers a remote media session or acquires the phone volume keys.
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        DeskLink.service=this
        SessionNotice.shared.startDesktop(this, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, desktopNotice())
        main.post(pulse)
        task=thread(name="cozy-desktop"){runLink()}
    }
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int):Int{
        when(intent?.action){
            "disconnect"->disconnect(false)
            "toggle"->if(DeskLink.canControl) send(packet(if(DeskLink.pcLive)"stop" else "start"))
            "back"->DeskLink.castAction?.invoke("requestBack")
            "suspend"->DeskLink.castAction?.invoke("suspend")
            "resumeTransfer"->if(DeskLink.relay && DeskLink.suspended)DeskLink.castAction?.invoke("suspend")
        }
        return START_NOT_STICKY
    }
    private fun desktopNotice() = SessionNotice.Desktop(
        online = DeskLink.online,
        canControl = DeskLink.canControl,
        pcLive = DeskLink.pcLive,
        network=if(DeskLink.pcLive) DeskLink.state.optString("networkStatus") else "",
        mixing = DeskLink.relay || DeskLink.btLive,
        bluetooth = DeskLink.btLive,
        suspended = DeskLink.suspended,
        recovering = DeskLink.recovering || DeskLink.awaitingResume,
        invitation = DeskLink.invitation.takeIf { it!=0 }?.let { AppLocaleManager.localizedContext(this).getString(it) }.orEmpty(),
        connectionStatus = AppLocaleManager.localizedContext(this).getString(DeskLink.status),
        receiving = DeskLink.state.optBoolean("receiving"),
        mixAllowed = DeskLink.canMix && DeskLink.mode != 2,
        busy = DeskLink.state.optBoolean("busy"),
        pcReady = DeskLink.state.optBoolean("ready", true) || DeskLink.state.optBoolean("canRediscover"),
        routeStatus = when {
            DeskLink.btLive && bluetooth.reason.isNotBlank() && bluetooth.path=="active" -> getString(R.string.bt_auto_title,bluetooth.reason)
            DeskLink.btLive -> getString(if(bluetooth.path=="active") R.string.bt_active else R.string.bt_checking)
            CastService.audioStatus=="limited" -> getString(R.string.bt_offer_short,CastService.limitedApp.ifBlank{getString(R.string.bt_player)})
            else -> routes.status()
        },
        roomNames = if (DeskLink.pcLive && DeskLink.canControl) {
            val rooms = DeskLink.state.rooms()
            val labels = SpeakerLabels.labels(deviceStore.loadDevices(), rooms)
            rooms.filter { it.optBoolean("on") && it.optString("phase") != "idle" }
                .sortedBy { it.optString("phase") != "streaming" }
                .map { labels[it.optString("id")].orEmpty() }
        } else emptyList(),
    )
    fun refreshNotice(force: Boolean = false){
        if (!live) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { refreshNotice(force) }
            return
        }
        SessionNotice.shared.updateDesktop(this, desktopNotice(), force, CastService.running.get())
    }
    fun pair(host:LinkWire.Host,code:String){
        if(DeskLink.paired(this)||DeskLink.host!=host||!code.matches(Regex("[0-9]{6}")))return
        pairing=host to code;DeskLink.status=R.string.desk_verifying
    }
    fun disconnect(forget:Boolean){
        if(forget)send(packet("forget"))
        if(forget)DeskLink.forget(this) else prefs.edit().putBoolean("enabled",false).apply()
        DeskLink.invitation=0
        if(DeskLink.relay)DeskLink.castAction?.invoke("endRelay")
        main.postDelayed({stopSelf()},if(DeskLink.relay)2500 else 220)
    }
    fun send(msg:JSONObject):Boolean{
        val tx=queue?:return false
        if(tx.control(msg))return true
        runCatching{socket?.close()}; return false
    }
    fun audio(data:ByteArray,n:Int){queue?.push(data,n)}
    fun clearAudio(){queue?.clearAudio()}
    private fun runLink(){
        while(live){
            try{
                val saved=prefs.getString("fingerprint","").orEmpty()
                var connection:LinkWire.Host?=null
                var code:String?=null
                if(saved.isNotEmpty() && prefs.getString("address","").orEmpty().isNotBlank())
                    connection=LinkWire.Host(prefs.getString("address","")!!,saved)
                if(connection==null){
                    var seen=SystemClock.elapsedRealtime()
                    DatagramSocket(LinkWire.PORT).use{ d->
                        d.soTimeout=600
                        while(live && connection==null){
                            if(saved.isEmpty() && DeskLink.host!=null && SystemClock.elapsedRealtime()-seen>6500){
                                DeskLink.host=null
                                DeskLink.status=R.string.desk_wait_pair
                            }
                            val req=pairing
                            if(req!=null){connection=req.first;code=req.second;pairing=null;break}
                            val p=DatagramPacket(ByteArray(128),128)
                            try { d.receive(p) } catch(e:SocketTimeoutException){continue}
                            val host=LinkWire.readBeacon(p.data.copyOf(p.length),p.address)?:continue
                            if(saved.isNotBlank() && host.fingerprint!=saved)continue
                            if(saved.isEmpty() && DeskLink.host!=null && DeskLink.host!=host)continue
                            seen=SystemClock.elapsedRealtime()
                            DeskLink.host=host
                            if(saved.isNotEmpty())connection=host
                            else if(DeskLink.status!=R.string.desk_pair_failed)DeskLink.status=R.string.desk_wait_code
                        }
                    }
                }
                val host=connection?:break
                if(!live)break
                LinkWire.connect(this,host).use{s->
                    socket=s
                    val input=DataInputStream(BufferedInputStream(s.inputStream))
                    val out=DataOutputStream(BufferedOutputStream(s.outputStream))
                    RepairLane.open(s).use repairSession@{repair->
                    val hello=if(code!=null)packet("pair","code" to code,"name" to Build.MODEL.take(32))
                        else packet("hello","token" to LinkWire.recover(prefs.getString("secret","")!!))
                    PcPeer.advertise(hello)
                    if(repair!=null)hello.put("repairPort",repair.port)
                    LinkWire.write(out,hello.put("version",1).put("audio",2).toString().toByteArray())
                    val welcome=LinkWire.read(input)
                    check(welcome.optString("op")=="ok")
                    if(!live)return@repairSession
                    val newToken=if(code!=null){
                        val secret=welcome.getString("token")
                        require(secret.length in 32..128)
                        LinkWire.protect(secret)
                    }else null
                    prefs.linkAccepted(host,newToken)
                    val ticket=welcome.optString("audioTicket","")
                    val dual=welcome.optInt("audio")==2 && ticket.length==44
                    val tx=TransmitQueue(dual)
                    // Authentication and pairing retain the original short timeout.
                    s.soTimeout=RelayHealth.HARD_MS
                    val peer=PcPeer.fromWelcome(welcome)
                    DeskLink.pcPeer=peer
                    queue=tx;DeskLink.host=host;DeskLink.online=true;DeskLink.status=R.string.desk_connected;DeskLink.receivedAt=SystemClock.elapsedRealtime()
                    fun canSendPcm()=live && queue===tx && DeskLink.acceptsAudio()
                    if(dual)repair?.start(s,welcome,tx,::canSendPcm)
                    val copy=if(dual)AudioLane(this,host,tx,ticket,::canSendPcm) else null
                    val writer=thread(name="cozy-audio-tx"){
                        runCatching{
                            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
                            while(live && queue===tx && !s.isClosed){
                                val p=tx.next()?:continue
                                if (p.pcm && (!canSendPcm() || (dual && !tx.current(p)))) continue
                                tx.writingAt=SystemClock.elapsedRealtime()
                                LinkWire.write(out,p.bytes,p.pcm)
                                tx.wrote(SystemClock.elapsedRealtime())
                                if(p.pcm)tx.sent(p,false)
                            }
                        }
                            .onFailure { if(live && !s.isClosed) AppLog.w("CozyLink","tx "+it.javaClass.simpleName) }
                        runCatching{s.close()}
                    }
                    try {
                        while(live && !s.isClosed){
                            val msg=LinkWire.read(input)
                            DeskLink.receivedAt=SystemClock.elapsedRealtime()
                            // Acknowledge on the transport thread, even while a
                            // different thread is releasing a MiPlay session.
                            if(msg.optString("op")=="ping"){
                                tx.control(packet("pong"))
                                continue
                            }
                            main.post {
                                if(live && queue===tx) {
                                    peer.observe(msg)
                                    handle(msg)
                                }
                            }
                        }
                    }finally{writer.interrupt();copy?.close();tx.repair=null;tx.clearAudio()}
                    }
                }
            }catch(e:Exception){
                if(live){
                    if(DeskLink.online) AppLog.w("CozyLink","rx "+e.javaClass.simpleName+
                        " idleMs="+(SystemClock.elapsedRealtime()-DeskLink.receivedAt))
                    if(!DeskLink.paired(this))DeskLink.status=R.string.desk_pair_failed
                    else{
                        DeskLink.status=R.string.desk_reconnecting
                        prefs.edit().remove("address").apply()
                    }
                }
            }finally{
                socket=null;queue=null
                val was=DeskLink.online
                DeskLink.online=false;DeskLink.state=JSONObject()
                DeskLink.pcPeer=null
                if(was)main.post{if(live)lost()}
            }
            if(live)runCatching{Thread.sleep(1100)}
        }
    }
    private fun lost(){
        DeskLink.castAction?.invoke("cancelTransfer")
        bluetooth.disconnected()
        routes.clear()
        DeskLink.edits.reset()
        phoneVolumeAck=0
        selection.reset();assignment=null
        lastRoomRevision = -1
        appliedDirect = null
        DeskLink.afterRelease=null;DeskLink.invitation=0
        if(DeskLink.relay && !DeskLink.btLive) {
            val now=SystemClock.elapsedRealtime()
            incidents.sample(now,"tick=$now transport=lost",true)?.let { AppLog.i("LinkHealth",it) }
        }
        if(DeskLink.relay)DeskLink.castAction?.invoke("lost")
        refreshNotice()
    }
    internal fun reportMute() {
        if (DeskLink.online && !DeskLink.relay) send(localState())
    }

    private fun localState():JSONObject{
        val tx=queue
        val timing=tx?.clockStats?.recent()?:IntArray(4)
        val display=if(DeskLink.relay && !DeskLink.btLive) {
            val pm=getSystemService(android.os.PowerManager::class.java)
            if(!pm.isInteractive) 0 else {
                val process=ActivityManager.RunningAppProcessInfo()
                ActivityManager.getMyMemoryState(process)
                if(process.importance==ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) 2 else 1
            }
        } else -1
        val direct=CastService.running.get() && !DeskLink.relay
        val stats=runCatching{JSONObject(CastService.lastStats)}.getOrNull()
        val reported=stats?.optJSONArray("receivers")
        val states=mutableMapOf<String,JSONObject>()
        for(i in 0 until (reported?.length()?:0))reported?.optJSONObject(i)?.let{states[it.optString("ip")]=it}
        val master=store.loadMasterVolume(35)
        val volumes=store.loadSpeakerVolumes()
        val rooms=JSONArray()
        val control=prefs.getBoolean("control",false)
        val active=CastService.activeReceiverIps()
        if(control)deviceStore.loadDevices().filter{it.isCastSink}.take(63).forEach{d->
            val label=SpeakerLabels.display(d.roomName, d.name)
            rooms.put(JSONObject().put("id",d.id).put("name",label.take(72)).put("on",active.contains(d.id))
                .put("roomName",d.roomName.take(128)).put("deviceName",d.name.take(256))
                .put("deviceKey",d.deviceKey)
                .put("phase",if(direct)states[d.id]?.optString("ui_state").orEmpty() else "")
                .put("restartSuggested",direct && states[d.id]?.optBoolean("restart_suggested")==true)
                .put("reverseTimeouts",if(direct)states[d.id]?.optInt("reverse_timeouts")?:0 else 0)
                .put("trim",DeskLink.roomTrim(this,d.id)).put("volume",
                    if(SystemClock.elapsedRealtime()<reportDesiredUntil || CastService.localVolumePending()) volumes[d.id]?:master
                    else states[d.id]?.optInt("volume_now",volumes[d.id]?:master)?:volumes[d.id]?:master))
        }
        val sources=JSONArray()
        if(control && CastService.running.get() && CastService.activeScopeMode==CaptureScopeMode.SINGLE_APP){
            targetStore.loadFavoriteSources().take(30).forEach{
                val label=runCatching {packageManager.getApplicationLabel(packageManager.getApplicationInfo(it.packageName,0)).toString()}.getOrDefault(it.packageName)
                sources.put(JSONObject().put("id",it.packageName).put("name",label.take(50)))
            }
        }
        val gate=CastService.speakerGate.takeIf { control && direct }
        val route = screenRoute()
        val (kind, serial) = screenPlayers.trackState(route, DeskLink.btLive)
        return packet("state","trackKind" to kind,"trackSerial" to serial,"trackSession" to route,
            "screenHold" to screenPlayers.heldIn(route),"muteSession" to gate?.id.orEmpty(),"castMuted" to (gate?.muted==true),"volumeAck" to phoneVolumeAck,"captureGap" to (queue?.captureGapMs?:0),"txSkip" to (queue?.skipped?:0),
            "cap30" to timing[0],"send30" to timing[1],"spare30" to timing[2],"spareDrop30" to timing[3],
            "screenMode" to display,"wifiHeld" to CastService.relayWifiHeld(),"sendLimit" to (tx?.limit?.ms?:0),
            "lowEligible" to RelayHealth.lowLatencyEligible(Build.VERSION.SDK_INT,display,CastService.relayWifiHeld()),
            "idlePower" to (display >= 0 && getSystemService(PowerManager::class.java)?.isDeviceIdleMode==true),
            "wifiScans" to CastService.scanCount, "writeStalls" to (tx?.stalls ?: 0),
            "txPeak" to (queue?.txPeak?:0),"copyPeak" to (queue?.copyPeak?:0),"copySkip" to (queue?.copySkip?:0),
            "retryReceiverV" to 1,"assignmentV" to 1,"transferV" to 1,"roomSync" to 1,"routes" to true,"directRoutes" to true,"direct" to direct,"relay" to DeskLink.relay,"suspended" to DeskLink.suspended,
            "networkStatus" to CastService.networkStatus,
            "inputState" to (if (control && CastService.running.get()) CastService.audioStatus else ""),
            "paused" to CastService.paused,"control" to control,"rooms" to rooms,"sources" to sources,
            "singleApp" to (control && CastService.running.get() && CastService.activeScopeMode==CaptureScopeMode.SINGLE_APP),
            "sourceId" to (if(sources.length()>0)CastService.targetPackage else ""),
            "source" to if(!control || !CastService.running.get())"" else if(CastService.activeScopeMode==CaptureScopeMode.SINGLE_APP)CastService.targetLabel.take(64) else AppLocaleManager.localizedContext(this).getString(R.string.cast_notif_global_media),
            "master" to master,"delay" to (if(direct && store.delayMs>0)store.delayMs
                else stats?.optJSONObject("latency")?.optInt("playback_delay_ms",store.delayMs)?:store.delayMs)).also { bluetooth.fill(it, control); remotePlayer.fill(it, control) }
    }
    private val incidents=RelayIncident()
    private var stage=RelayHealth.Stage.HEALTHY
    private var priorStalls=0
    private var priorSkips=0
    private var priorOnline=false
    private var traceSession=false
    private fun watchPeer(now:Long) {
        val tx=queue
        val currentSocket=socket
        val online=DeskLink.online && tx!=null
        val write=tx?.writingAt ?: 0L
        val rxAge=if(online) (now-DeskLink.receivedAt).coerceAtLeast(0) else -1L
        val writeAge=if(write>0) (now-write).coerceAtLeast(0) else 0L
        val next=if(online)RelayHealth.stage(rxAge,writeAge) else RelayHealth.Stage.HEALTHY
        val relaying=DeskLink.relay && !DeskLink.btLive
        val stalls=tx?.stalls ?: 0
        val skips=tx?.skipped ?: 0
        if(relaying || traceSession || next!=stage || !online && priorOnline) {
            val pm=getSystemService(Context.POWER_SERVICE) as PowerManager
            val timing=tx?.clockStats?.recent()?:IntArray(4)
            val changed=next!=stage || !online && priorOnline || stalls>priorStalls ||
                skips-priorSkips>=3 || (relaying && !traceSession && next!=RelayHealth.Stage.HEALTHY)
            val data="tick=$now stage=$next online=$online relay=$relaying rxIdle=$rxAge txWait=$writeAge " +
                "wake=${pm.isInteractive} idle=${pm.isDeviceIdleMode} save=${pm.isPowerSaveMode} " +
                "wifiHeld=${CastService.relayWifiHeld()} scans=${CastService.scanCount} " +
                "cap30=${timing[0]} tx30=${timing[1]} repair30=${timing[2]} skip=$skips writes=$stalls"
            incidents.sample(now,data,changed)?.let { AppLog.i("LinkHealth",it) }
        } else {
            incidents.sample(now,"tick=$now online=$online relay=false",false)?.let { AppLog.i("LinkHealth",it) }
        }
        priorStalls=stalls;priorSkips=skips;priorOnline=online;traceSession=relaying
        if(next!=stage && next==RelayHealth.Stage.EXPIRED && currentSocket!=null) {
            thread(name="link-timeout",isDaemon=true) {
                if(currentSocket===socket && tx===queue && live && DeskLink.online) {
                    val at=SystemClock.elapsedRealtime()
                    val since=tx?.writingAt ?: 0L
                    if(RelayHealth.stage(at-DeskLink.receivedAt,if(since>0) at-since else 0L)==RelayHealth.Stage.EXPIRED)
                        runCatching { currentSocket.close() }
                }
            }
        }
        stage=next
    }
    private val pulse=object:Runnable{
        override fun run(){
            if(!live)return
            watchPeer(SystemClock.elapsedRealtime())
            if(DeskLink.online){
                routes.tick()
                bluetooth.tick()
                send(localState())
                // The socket has its own read deadline. A stalled main looper
                // is not a signal that a healthy transport should be closed.
            }
            refreshNotice()
            main.postDelayed(this,1000)
        }
    }
    // In PC-only mode there is no CastService to mirror levels. Persist
    // the live owner's snapshot before a release, including its group basis.
    private fun cacheLiveLevels(s: JSONObject) {
        if (CastService.running.get()) return // CastService owns both direct and relay volume while active.
        if (!DeskLink.canControl || !prefs.getBoolean("control",false) || DeskLink.waitingVolume ||
            !s.optBoolean("active") || selection.pending || !s.optBoolean("roomReady")) return
        val selected = DeskLink.sharedRooms ?: return
        val levels = HandoffLevels.from(s, selected) ?: return
        val saved = store.loadSpeakerVolumes()
        val old = store.loadMasterVolume(35)
        val basis = DeskLink.desktopBalance()
        if (store.roomBalance != basis) store.roomBalance = basis
        if (levels.master != old || levels.items.any { saved[it.key] != it.value }) {
            store.saveMasterVolume(levels.master)
            store.saveSpeakerVolumes(saved + levels.items)
            CastService.levelsChanged()
        }
        s.optInt("delay").takeIf { it in 50..3000 && it != store.delayMs }?.let { store.delayMs = it }
    }

    private fun syncSelection(msg:JSONObject) {
        if (!prefs.getBoolean("control",false) || !msg.optBoolean("control") || !msg.optBoolean("roomReady")) {
            selection.reset();assignment=null
            lastRoomRevision = -1
            appliedDirect = null
            return
        }
        val active = CastService.activeReceiverIps()
        val known = deviceStore.loadDevices().filter { it.isCastSink && it.castable }.map { it.id }.toSet() + active
        val incoming = SpeakerAssignment.read(msg,known)
        if(msg.optInt("assignmentV")==1 && incoming==null)return
        val confirmed = incoming?.assigned(1) ?: RoomSelection.from(msg, known) ?: return
        val revision = msg.optInt("roomRevision")
        val seen = lastRoomRevision
        if (revision < seen) return
        val changed = selection.accept(confirmed, msg.optInt("roomAck"), SystemClock.elapsedRealtime())
        if (selection.pending) return
        assignment = incoming
        lastRoomRevision = revision
        if (changed && (confirmed.isNotEmpty() || incoming!=null)) deviceStore.saveLastSelectedSpeakerIds(confirmed)
        if (!CastService.running.get() || DeskLink.relay) {
            appliedDirect = null
            return
        }
        // A shared preference alone must never start phone playback. During
        // direct casting, join new rooms before dropping the old ones.
        if (DeskLink.recovering || msg.optBoolean("busy") || active.isEmpty()) return
        if (active == confirmed) { appliedDirect = confirmed; return }
        if (appliedDirect == confirmed && !changed) return
        if (confirmed.isEmpty() && seen < 0) return
        fun applyRoom(op:String, ip:String="") {
            val intent = Intent(this, CastService::class.java).setAction(op)
            if (ip.isNotEmpty()) intent.putExtra(CastService.EXTRA_IP,ip)
            if (op==CastService.ACTION_ADD) {
                val volume=store.loadSpeakerVolumes()[ip] ?: store.loadMasterVolume(35)
                val safe=if(store.volumeGuardEnabled) minOf(volume,store.volumeGuardSafeLimit) else volume
                intent.putExtra(CastService.EXTRA_VOLUME,safe.coerceIn(0,100))
            }
            startService(intent)
        }
        runCatching {
            if (confirmed.isEmpty()) applyRoom(CastService.ACTION_STOP)
            else {
                (confirmed-active).forEach { applyRoom(CastService.ACTION_ADD,it) }
                (active-confirmed).forEach { applyRoom(CastService.ACTION_REMOVE,it) }
            }
            appliedDirect = confirmed
        }
    }

    private val screenPlayers by lazy { ScreenPlayers(this) }
    private val remotePlayer by lazy { PlayerRemote(this) }
    private val reportPlayer = Runnable { if (live && DeskLink.online) shareTransport() }
    private fun screenRoute(): String {
        if (!DeskLink.online || !DeskLink.canControl || !prefs.getBoolean("control",false)) return ""
        if (DeskLink.btLive) return DeskLink.state.optString("btSession")
        return DeskLink.mixSession.takeIf { DeskLink.relay && !DeskLink.awaitingResume &&
            !DeskLink.suspended && DeskLink.state.optBoolean("receiving") }.orEmpty()
    }
    private fun screenCommand(msg: JSONObject) {
        val route = screenRoute()
        val id = msg.optString("cycle")
        if (route.isBlank() || route != msg.optString("session") || !id.matches(Regex("[0-9a-f]{32}"))) return
        val op = msg.optString("action")
        if (op !in listOf("pause","resume")) return
        bluetooth.cancelResume()
        val count = screenPlayers.apply(route,id,op=="resume",DeskLink.btLive)
        send(packet("screenResult","cycle" to id,"session" to route,"action" to op,"count" to count))
    }

    private fun handle(msg:JSONObject){
        when(msg.optString("op")){
            "stageDirect","mixReady","commitDirect","cancelTransfer"->{
                if(DeskLink.stagedTransfer && prefs.getBoolean("control",false))
                    DeskLink.transferAction?.invoke(msg)
                return
            }
            "state"->{
                queue?.setDeadline(msg.optInt("audioDeadline",0))
                val arrived=msg.optBoolean("btLive") && !DeskLink.btLive
                if (prefs.getBoolean("control",false) && msg.optBoolean("control")) {
                    val incoming=msg.rooms()
                    val cached=deviceStore.loadDevices().associateBy { it.id }
                    val conflict=incoming.any { row ->
                        val prior=cached[row.optString("id")]?.deviceKey.orEmpty()
                        SpeakerLabels.conflict(prior,SpeakerLabels.key(row.optString("deviceKey")))
                    }
                    if (conflict) {
                        // Never apply a stale peer's allocation or volume to a new device at a reused IP.
                        msg.put("roomReady",false)
                        msg.put("rooms",JSONArray())
                    } else if (!CastService.running.get() || DeskLink.relay) {
                        deviceStore.updateLabels(incoming.filter { it.optString("phase") == "streaming" },localSocket=false)
                    }
                }
                DeskLink.state=msg
                bluetooth.onTransportUpdate()
                if(arrived){bluetooth.tick();shareTransport()}
                if(DeskLink.relay && msg.optBoolean("active") && msg.has("castMuted")) {
                    val gate=CastService.speakerGate
                    gate.set(gate.id,msg.optBoolean("castMuted"))
                }
                syncSelection(msg)
                cacheLiveLevels(msg)
                if (DeskLink.relay && !DeskLink.awaitingResume && msg.optBoolean("receiving")) {
                    DeskLink.mixSession = msg.optString("mixSession").take(64)
                }
                if(DeskLink.relay && !DeskLink.awaitingResume)DeskLink.castAction?.invoke("sync")
                DeskLink.volumeObservers.toList().forEach { it() }
                refreshNotice()
                return
            }
            "btFinish"->{
                val id=msg.optString("id")
                if(id.isNotBlank() && DeskLink.state.optString("btSession")==id) {
                    if(msg.optBoolean("stayWifi"))bluetooth.respectWifiChoice()
                    bluetooth.stop(id)
                    send(packet("btAck","id" to id))
                }
                return
            }
            "btGuide"->{
                if(prefs.getBoolean("control",false) && DeskLink.canControl){
                    bluetooth.guide=true
                    Toast.makeText(this,R.string.bt_win_guide,Toast.LENGTH_LONG).show()
                }
                return
            }
            "btAuto"->{
                if(prefs.getBoolean("control",false) && DeskLink.canControl && msg.opt("on") is Boolean)
                    bluetooth.setAuto(msg.getBoolean("on"))
                return
            }
            "btSelect"->{
                if(prefs.getBoolean("control",false) && DeskLink.canControl && msg.opt("on") is Boolean)
                    bluetooth.choose(msg.getBoolean("on"))
                return
            }
            "choosePhone"->{routes.request(msg);return}
            "computerResult"->{routes.computerResult(msg);return}
            "releaseOK"->{
                if (msg.has("request")) { routes.released(msg.optInt("request")); return }
                val go=DeskLink.afterRelease;DeskLink.afterRelease=null;go?.invoke();return
            }
            "idle"->{
                if(DeskLink.relay)startService(Intent(this,CastService::class.java).setAction(CastService.ACTION_STOP))
                return
            }
            "suspending"->{if(DeskLink.relay)DeskLink.castAction?.invoke("lost");return}
            "handback"->{
                if(DeskLink.relay) DeskLink.castAction?.invoke(if (msg.optBoolean("explicit")) "direct" else "endRelay")
                return
            }
            "lostSpeakers"->{if(DeskLink.relay)DeskLink.castAction?.invoke("lostSpeakers");return}
            "endRelay"->{
                if (DeskLink.relay) DeskLink.castAction?.invoke("endRelay")
                return
            }
            "reject"->{
                if(DeskLink.relay) DeskLink.castAction?.invoke("endRelay")
                return
            }
            "forget"->{DeskLink.forget(this);stopSelf();return}
        }
        if(!prefs.getBoolean("control",false))return
        val command=msg.optString("op")
        when(command){
            "askPhone"->{DeskLink.invite(this,R.string.route_invite_phone);return}
            "invite","ask"->{DeskLink.invite(this,R.string.route_invite_mix);return}
            "yield"->{bluetooth.holdBeforeRelease();DeskLink.castAction?.invoke("remoteYield");return}
            "screenKey"->{screenCommand(msg);return}
            "screenTrack"->{
                val route = screenRoute()
                val serial = msg.optInt("serial",0)
                if (route.isBlank() || route != msg.optString("session") || serial <= 0) return
                val ok = screenPlayers.skip(msg.optInt("key"), DeskLink.btLive,
                    msg.optBoolean("skipBooks",true) || DeskLink.state.optBoolean("skipBooks",true),
                    route, serial)
                send(packet("trackResult","session" to route,"ok" to ok))
                return
            }
            "media" -> {
                remotePlayer.perform(msg) { bluetooth.cancelResume() }
                main.removeCallbacks(reportPlayer)
                main.postDelayed(reportPlayer, 160)
                return
            }
            "suspend"->{if(DeskLink.relay)DeskLink.castAction?.invoke("suspend");return}
        }
        if(!CastService.running.get())return
        val id=msg.optString("id")
        val v=msg.optInt("v",-1)
        val active=CastService.activeReceiverIps()
        fun action(op:String,configure:Intent.()->Unit={}){
            runCatching{startService(Intent(this,CastService::class.java).setAction(op).apply(configure))}
        }
        if(command=="source" && CastService.activeScopeMode==CaptureScopeMode.SINGLE_APP &&
            targetStore.loadFavoriteSources().any{it.packageName==id}){
            action(CastService.ACTION_SWITCH_SOURCE){putExtra(CastService.EXTRA_TARGET_PACKAGE,id)}
            return
        }
        if(command=="stopPhone"){bluetooth.holdBeforeRelease();action(CastService.ACTION_STOP);return}
        if(DeskLink.relay)return
        when(command){
            "retryReceiver" -> {
                if (DeskLink.canControl && id in active)
                    CastService.retryDirect?.invoke(id, msg.optString("sessionId"))
                return
            }
            "castMute" -> {
                val on=msg.opt("on") as? Boolean ?: return
                if (CastService.speakerGate.set(msg.optString("muteSession"),on)) {
                    DeskLink.volumeObservers.toList().forEach { it() }
                }
                send(localState())
            }
            "volume"->if((id.isEmpty()||active.contains(id)) && v in 0..100){
                val edit=msg.optInt("edit")
                if(edit>0 && edit<=phoneVolumeAck)return
                val master=store.loadMasterVolume(35)
                val saved=store.loadSpeakerVolumes()
                val current=active.associateWith { saved[it]?:master }
                val policy=store.volumeGuardPolicy()
                if(id.isEmpty()){
                    val result=RoomBalance.safe(master,current,v,policy,store.roomBalance)
                    store.roomBalance=result.origin
                    store.saveMasterVolume(result.volume)
                    store.saveSpeakerVolumes(saved+result.levels)
                    action(CastService.ACTION_VOLUME){
                        putExtra(CastService.EXTRA_VOLUME,result.volume)
                        putExtra(CastService.EXTRA_SPEAKER_VOLUMES,JSONObject(result.levels).toString())
                    }
                }else{
                    val permitted=if(policy.enabled && (current[id]?:master)<=policy.normalizedSafeLimit)
                        minOf(v,policy.normalizedSafeLimit) else v
                    store.saveSpeakerVolume(id,permitted)
                    store.roomBalance=null
                    action(CastService.ACTION_VOLUME){putExtra(CastService.EXTRA_VOLUME,permitted);putExtra(CastService.EXTRA_IP,id)}
                }
                if(edit>0)phoneVolumeAck=edit
                reportDesiredUntil=SystemClock.elapsedRealtime()+1600
                CastService.levelsChanged()
                DeskLink.volumeObservers.toList().forEach { it() }
                send(localState())
                return
            }
            "delay"->if(v in 50..3000){
                store.delayMs=v
                action(CastService.ACTION_SET_DELAY){putExtra(CastService.EXTRA_DELAY,v)}
                send(localState())
            }
            "trim"->if(active.contains(id) && v in -2950..4950){
                val delay=store.delayMs.takeIf { it>0 } ?: CastService.autoDelayMs(this)
                val ms=v.coerceIn(50-delay,5000-delay)
                DeskLink.setTrim(this,id,ms)
                NativeBridge.adjustRoom(CastService.handle,id,ms)
                send(localState())
            }
            "room"->if(deviceStore.loadDevices().any{it.id==id && it.isCastSink}){
                if(msg.optBoolean("on") || active.size>1)
                    action(if(msg.optBoolean("on"))CastService.ACTION_ADD else CastService.ACTION_REMOVE){putExtra(CastService.EXTRA_IP,id)}
            }
            "pause"->action(if(CastService.paused)CastService.ACTION_RESUME else CastService.ACTION_PAUSE)
        }
    }
    override fun onDestroy(){
        main.removeCallbacks(reportPlayer)
        screenPlayers.reset()
        live=false
        SessionNotice.shared.finish(this)
        runCatching{socket?.close()};task?.interrupt();main.removeCallbacks(pulse)
        if(DeskLink.service===this){
            DeskLink.online=false;DeskLink.service=null;DeskLink.host=null;DeskLink.state=JSONObject()
            DeskLink.pcPeer=null
            DeskLink.status=R.string.desk_disconnected;lost()
        }
        super.onDestroy()
    }
}
