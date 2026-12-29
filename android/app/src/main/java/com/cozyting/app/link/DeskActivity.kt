package com.cozyting.app.link

import android.app.*
import android.content.*
import android.graphics.Typeface
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import com.cozyting.app.*
import com.cozyting.app.ui.*
import com.cozyting.app.compat.WindowInsetsApplyCompat

class DeskActivity:Activity() {
    private val windowsDownloads = WindowsDownloadSheet(this)
    override fun attachBaseContext(newBase:Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }
    private var recoveryChecked=false
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus && !recoveryChecked){
            recoveryChecked=true
            com.cozyting.app.cast.MediaMuteReceipt.promptIfUncertain(this)
        }
    }
    private val main=Handler(Looper.getMainLooper())
    private lateinit var root:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var palette:UiPalette
    private val prefs by lazy{linkPrefs()}
    private val discovery by lazy{PhoneDiscovery(this)}
    private var signature=""
    private var transportLamp:TextView?=null
    private var switchAction:android.view.View?=null
    private var showingTransition=false
    private var editing=false
    private var editingHost:LinkWire.Host?=null
    private var reveal=false
    override fun dispatchKeyEvent(event:android.view.KeyEvent):Boolean =
        DeskLink.bt?.keys?.dispatch(event)==true || super.dispatchKeyEvent(event)
    private val btSetup by lazy { BluetoothSetup(this) { signature="";render() } }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==5015)btSetup.result()
    }
    private var offered:LinkWire.Host?=null
    private var waitAfterForget=false
    private var lastEdit=0L
    private val code by lazy { EditText(this).apply {
        inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        hint=getString(R.string.pc_link_code_hint);isSingleLine=true
        setTextColor(palette.textPrimary);setHintTextColor(palette.textSecondary)
        filters=arrayOf(android.text.InputFilter.LengthFilter(6)); isSaveEnabled=false
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
    } }
    private val update=object:Runnable{
        override fun run(){
            btSetup.update()
            val state=DeskLink.state
            if(waitAfterForget && DeskLink.service==null && !DeskLink.paired(this@DeskActivity)){
                waitAfterForget=false
                DeskLink.start(this@DeskActivity,true)
            }
            val ip=if(DeskLink.paired(this@DeskActivity))"" else LinkWire.wifiIp(this@DeskActivity)
            val sig=listOf(ip,DeskLink.bt?.auto,DeskLink.bt?.bound,DeskLink.btLive,DeskLink.bt?.prefer,DeskLink.bt?.path,btSetup.status(),DeskLink.online,DeskLink.host,DeskLink.status,DeskLink.invitation,DeskLink.relay,
                DeskLink.suspended,DeskLink.recovering,CastService.running.get(),DeskLink.paired(this@DeskActivity),
                DeskLink.pcPeer?.version,DeskLink.pcPeer?.missing,state.optBoolean("accept"),
                state.optString("trackChoice"),state.optString("trackResolved"),state.optBoolean("skipBooks",true),
                prefs.getBoolean("control",false),state.optBoolean("control"),state.optBoolean("active"),state.optBoolean("duck"),state.optBoolean("limit"),
                state.optBoolean("hasPc"),state.optBoolean("hasPhone"),state.optInt("mode"),state.optInt("pc"),
                state.optBoolean("busy"),state.optBoolean("receiving"),state.optBoolean("ready"),state.optInt("mobile"),state.optInt("dpc"),state.optInt("dmobile"),state.optInt("idle"),DeskLink.service!=null).joinToString("/")
            if((sig!=signature || showingTransition && DeskLink.bt?.transitioning!=true) && !editing && SystemClock.elapsedRealtime()-lastEdit>200){
                signature=sig;render()
            }
            main.postDelayed(this,600)
        }
    }
    override fun onCreate(bundle:Bundle?){
        super.onCreate(bundle)
        val ip=intent.getStringExtra("offeredHost")
        val fp=intent.getStringExtra("offeredIdentity")
        if(ip!=null && fp!=null)offered=LinkWire.Host(ip,fp)
        val dark=PrefsCastSettingsStore(this).isDark(this)
        palette=UiPalette.forMode(dark)
        WindowInsetsApplyCompat.applyEdgeToEdge(this,dark)
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(26))}
        scroll=ScrollView(this).apply{setBackgroundColor(palette.bgCanvas);addView(root)}
        WindowInsetsApplyCompat.applySystemBarsPadding(scroll)
        setContentView(scroll)
        if(!DeskLink.paired(this)||prefs.getBoolean("enabled",false))DeskLink.start(this,true)
        render()
    }
    override fun onResume(){
        super.onResume()
        recoveryChecked=false
        com.cozyting.app.cast.MediaMuteReceipt.recoverIfIdle(this)
        discovery.start()
        main.post(update)
    }
    override fun onPause(){discovery.stop();main.removeCallbacks(update);super.onPause()}
    override fun onDestroy(){
        btSetup.cancel()
        windowsDownloads.dismiss()
        if(isFinishing && !DeskLink.paired(this) && !DeskLink.online)DeskLink.service?.disconnect(false)
        super.onDestroy()
    }
    private fun dp(n:Int)=UiComponents.dp(this,n)
    private fun label(p:LinearLayout,t:String,size:Float=14f,bold:Boolean=false):TextView=TextView(this).apply{
        text=t;textSize=size;setTextColor(if(bold)palette.textPrimary else palette.textSecondary)
        if(bold)setTypeface(null,Typeface.BOLD)
        setPadding(0,dp(5),0,dp(6))
        p.addView(this)
    }
    private fun card(title:String):LinearLayout{
        val p=UiComponents.panelCard(this,palette,15)
        root.addView(p,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        label(p,title,16f,true)
        return p
    }
    private fun button(p:LinearLayout,name:String,primary:Boolean=false,act:()->Unit){
        val b=UiComponents.tonalButton(this,palette,name,primary){act()}
        if(p.orientation==LinearLayout.HORIZONTAL){
            b.setPadding(dp(4),b.paddingTop,dp(4),b.paddingBottom)
            b.setSingleLine(false)
            b.maxLines=2
            b.minimumHeight=dp(46)
        }
        p.addView(b,LinearLayout.LayoutParams(if(p.orientation==LinearLayout.HORIZONTAL)0 else -1,-2).apply{
            if(p.orientation==LinearLayout.HORIZONTAL){weight=1f;marginEnd=dp(4)}
            topMargin=dp(6)
        })
    }
    private fun row(p:LinearLayout)=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;p.addView(this)}
    private fun toggle(p:LinearLayout,title:String,on:Boolean,act:(Boolean)->Unit){
        p.addView(UiComponents.switchRow(this,palette,title,null,on,true){v->act(v);lastEdit=SystemClock.elapsedRealtime()})
    }
    private fun slider(p:LinearLayout,label:String,v:Int,minVal:Int=0,maxVal:Int=100,unit:String="%",act:(Int)->Unit){
        fun sliderText(value:Int)=getString(R.string.desk_slider_caption,label,value,unit)
        val caption=label(p,sliderText(v),14f,true)
        val seek=SeekBar(this).apply{
            max=maxVal-minVal;progress=v-minVal;contentDescription=label
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar?,progress:Int,user:Boolean){
                    caption.text=sliderText(progress+minVal)
                }
                override fun onStartTrackingTouch(bar:SeekBar?){editing=true}
                override fun onStopTrackingTouch(bar:SeekBar?){
                    editing=false;lastEdit=SystemClock.elapsedRealtime()
                    act(progress+minVal);signature=""
                }
            })
        }
        if (unit=="%" && minVal==0 && maxVal==100) {
            val controls=row(p)
            controls.layoutParams=LinearLayout.LayoutParams(-1,-2)
            UiComponents.addVolumeSteps(controls,seek,palette,label){
                seek.progress=it
                lastEdit=SystemClock.elapsedRealtime()
                act(it);signature=""
            }
        } else p.addView(seek,LinearLayout.LayoutParams(-1,dp(38)))
    }
    private fun command(op:String,vararg fields:Pair<String,Any?>){
        if(!DeskLink.send(packet(op,*fields))) Toast.makeText(this,getString(R.string.desk_pc_off),Toast.LENGTH_SHORT).show()
    }
    private fun selectedOutput() = RouteControls.live().selected

    private fun trackCard() {
        val s = DeskLink.state
        if (!DeskLink.canControl || !prefs.getBoolean("control",false) || !s.has("trackChoice")) return
        val panel = card(getString(R.string.speaker_tracks))
        val buttons = row(panel)
        val targets = mapOf("auto" to R.string.common_auto,"phone" to R.string.desk_phone,"pc" to R.string.desk_pc)
        val selected = s.optString("trackChoice","auto")
        for ((key,name) in targets) {
            button(buttons,getString(name),selected == key) {
                command("trackSettings","target" to key)
            }
        }
        toggle(panel,getString(R.string.speaker_skip_books),s.optBoolean("skipBooks",true)) {
            command("trackSettings","skipBooks" to it)
        }
        val target = targets[s.optString("trackResolved")]
        if (target != null && target != R.string.common_auto)
            label(panel,getString(R.string.speaker_target,getString(target)),13f,true)
        label(panel,getString(R.string.speaker_track_help),12f)
    }

    private fun transportCard(){
        val panel=UiComponents.panelCard(this,palette,15)
        root.addView(panel,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        val b=DeskLink.bt
        val line=row(panel).apply {gravity=Gravity.CENTER_VERTICAL}
        val checking=b?.transitioning==true || DeskLink.btLive && b?.path!="active"
        val blue=DeskLink.btLive && b?.path=="active" && !checking
        val wifi=CastService.running.get() && !DeskLink.btLive && !checking &&
            CastService.networkStatus.isEmpty()
        label(line,getString(R.string.bt_options),15f,true).apply{
            layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(4)}
        }
        val lamp=when {
            checking->R.string.bt_switching
            blue->R.string.bt_link_led
            wifi->R.string.bt_wifi_led
            else->R.string.bt_standby
        }
        transportLamp=label(line,(if(blue || wifi || checking)"● " else "○ ")+getString(lamp),13f,true).apply{
            setTextColor(when{blue->palette.accentBright;wifi->palette.statusSuccess
                checking->palette.statusWarning;else->palette.textTertiary})
            contentDescription=getString(lamp)
            layoutParams=LinearLayout.LayoutParams(-2,-2)
        }
        toggle(panel,getString(R.string.bt_auto),b?.bound==true && b.auto){btSetup.automatic(it)}
        label(panel,getString(R.string.bt_example),12f)
        if(!checking && (b?.bound!=true || DeskLink.state.optString("btIssue").isNotEmpty()))
            label(panel,btSetup.status(),13f)
        if(b?.bound==true){
            if(b.live || DeskLink.relay || checking){
                val actions=row(panel)
                val useBluetooth=!b.live
                button(actions,getString(if(checking)R.string.bt_switching else if(useBluetooth)R.string.bt_switch else R.string.bt_return)){
                    if(!b.transitioning)btSetup.mode(useBluetooth)
                }
                switchAction=actions.getChildAt(0).apply{isEnabled=!checking}
            }
            label(panel,getString(R.string.bt_gain_info),12f)
            if(b.live && b.path=="active")button(row(panel),getString(R.string.bt_tone)){b.testTone()}
            if(!b.live)label(panel,getString(R.string.bt_details),12f)
        }else if(DeskLink.online) {
            label(panel,getString(R.string.bt_guide),13f)
            val actions=row(panel)
            button(actions,getString(R.string.bt_setup),true){btSetup.automatic(true)}
            button(actions,getString(R.string.bt_system)){btSetup.settings()}
        }
    }

    private fun confirmForget(){
        val hint=if(DeskLink.online)getString(R.string.pc_link_forget_online)
            else getString(R.string.pc_link_forget_offline)
        AlertDialog.Builder(this).setTitle(getString(R.string.pc_link_forget_title))
            .setMessage(hint+"\n"+getString(R.string.pc_link_forget_keep))
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(getString(R.string.pc_link_forget)){_,_->
                DeskLink.service?.disconnect(true)?:DeskLink.forget(this)
                waitAfterForget=true
                signature=""
                scroll.scrollTo(0,0)
            }.show()
    }

    private fun pairing(panel:LinearLayout,host:LinkWire.Host?){
        val fresh=host!=editingHost
        if(fresh){code.text.clear();code.error=null;reveal=false;editingHost=host}
        if(host==null){
            val ip=LinkWire.wifiIp(this)
            label(panel,if(ip.isEmpty())getString(R.string.pc_link_wifi)
                else getString(R.string.pc_link_steps))
            if(ip.isNotEmpty()){
                label(panel,getString(R.string.pc_link_address)+"    "+ip,14f,true)
                label(panel,getString(R.string.pc_link_manual),13f)
            }
            if(DeskLink.service==null)button(panel,getString(R.string.pc_link_listen),true){DeskLink.start(this,true)}
            return
        }
        label(panel,getString(R.string.pc_link_code_title),16f,true)
        label(panel,getString(R.string.pc_link_code_body),13f)
        (code.parent as? ViewGroup)?.removeView(code)
        panel.addView(code)
        label(panel,getString(R.string.pc_link_pair_scope),13f)
        toggle(panel,getString(R.string.bt_also),btSetup.withSetup){btSetup.withSetup=it}
        label(panel,getString(R.string.bt_pair_summary),12f)
        button(panel,getString(R.string.pc_link_confirm),true){
            val pin=code.text.toString()
            if(host!=DeskLink.host || DeskLink.service==null)code.error=getString(R.string.pc_link_changed)
            else if(!pin.matches(Regex("[0-9]{6}")))code.error=getString(R.string.pc_link_six)
            else {btSetup.afterLink=btSetup.withSetup;code.text.clear();DeskLink.service?.pair(host,pin)}
        }
        val identity=label(panel,getString(R.string.pc_link_number)+"    "+host.fingerprint.take(12).chunked(4).joinToString("  ")+"\n"+getString(R.string.pc_link_mismatch),13f)
        identity.visibility=if(reveal)View.VISIBLE else View.GONE
        label(panel,getString(R.string.pc_link_verify),14f).apply {
            minimumHeight=dp(44);gravity=Gravity.CENTER_VERTICAL
            setTextColor(palette.accentBright)
            setOnClickListener{
                reveal=!reveal
                identity.visibility=if(reveal)View.VISIBLE else View.GONE
            }
        }
        if(fresh)code.post{
            if(code.isAttachedToWindow && !isFinishing && host==DeskLink.host) {
                code.requestFocus()
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(code,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun render(){
        if(DeskLink.bt?.transitioning==true && transportLamp?.isAttachedToWindow==true){
            if(!showingTransition){
                showingTransition=true
                transportLamp?.apply {
                    text="● "+getString(R.string.bt_switching)
                    contentDescription=getString(R.string.bt_switching)
                    setTextColor(palette.statusWarning)
                }
                switchAction?.isEnabled=false
            }
            return
        }
        transportLamp=null;switchAction=null;showingTransition=false
        val pos=scroll.scrollY
        root.removeAllViews()
        val top=row(root)
        top.gravity=Gravity.CENTER_VERTICAL
        top.addView(UiComponents.iconCircleButton(this,palette,R.drawable.ic_ui_back,getString(R.string.common_back)){finish()})
        label(top,"  "+getString(R.string.home_desktop_short),21f,true)
        val paired=DeskLink.paired(this)
        if(paired)offered=null
        val host=DeskLink.host?.takeIf{paired || offered==null || it==offered}
        if(paired && editingHost!=null){
            editingHost=null;code.text.clear()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(root.windowToken,0)
        }
        val s=DeskLink.state
        // Routing belongs to the home screen. Only show
        // the confirmed state here so the mixer stays within reach.
        val current = if (paired && DeskLink.online) {
            val selected = selectedOutput()
            val status = when {
                !DeskLink.canControl -> getString(DeskLink.status)
                DeskLink.recovering || s.optBoolean("busy") || selected == null -> getString(R.string.route_wait)
                else -> getString(DeskLink.status) + "  ·  " + getString(selected.title)
            }
            label(top, status, 13f).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
            }
            root
        } else {
            card(if(paired)getString(R.string.pc_link_offline) else if(host!=null)getString(R.string.pc_link_connect) else getString(R.string.pc_link_new)).also { panel ->
                if(paired)label(panel,if(DeskLink.service!=null)getString(R.string.pc_link_waiting) else getString(R.string.pc_link_disconnected),13f)
                else if(host!=null && DeskLink.status==R.string.desk_pair_failed)label(panel,getString(DeskLink.status),13f)
            }
        }
        if(!paired) {
            pairing(current,host)
            button(current, getString(R.string.windows_get)) { windowsDownloads.show(palette) }
        }else{
            val peer = DeskLink.pcPeer?.takeIf { DeskLink.online }
            val missing = peer?.missing.orEmpty()
            if (missing.isNotEmpty()) {
                val names = missing.joinToString(getString(R.string.pc_peer_separator)) { getString(it.title) }
                label(current, getString(R.string.pc_peer_hint, names), 13f).apply {
                    minimumHeight = dp(48)
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(palette.accentBright)
                    isFocusable = true
                    setOnClickListener { windowsDownloads.show(palette) }
                }
            }
            val actions=row(current)
            actions.layoutParams=LinearLayout.LayoutParams(-1,-2)
            if(DeskLink.service==null)
                button(actions,getString(R.string.pc_link_reconnect),true) {
                    prefs.edit().putBoolean("enabled",true).apply()
                    DeskLink.start(this,true)
                }
            else button(actions,getString(R.string.pc_link_disconnect)){DeskLink.service?.disconnect(false);signature=""}
            button(actions,getString(R.string.pc_link_forget)){confirmForget()}
            if(!DeskLink.online)label(current,getString(R.string.pc_link_address)+"    "+LinkWire.wifiIp(this).ifBlank{getString(R.string.pc_link_no_wifi)}+"\n"+getString(R.string.pc_link_move),13f)
            transportCard()
            trackCard()
            val privacy=card(getString(R.string.pc_link_remote))
            toggle(privacy,getString(R.string.pc_link_grant),prefs.getBoolean("control",false)){
                prefs.edit().putBoolean("control",it).apply()
            }
            label(privacy,getString(R.string.link_control_scope),12f)
            toggle(privacy,getString(R.string.boot_link),prefs.getBoolean("bootLink",false)){
                prefs.edit().putBoolean("bootLink",it).apply()
            }
            label(privacy,getString(R.string.boot_link_hint),12f)
            DeskLink.invitation.takeIf { it!=0 }?.let { label(current,getString(it),15f,true) }
            if(DeskLink.online && DeskLink.canControl){
                if (DeskLink.relay && DeskLink.suspended) {
                    label(current, getString(R.string.desk_transfer_suspended), 13f)
                }
                val mix=card(getString(R.string.route_mix_controls))
                fun signal(key:String)=getString(if(s.optBoolean(key))R.string.desk_audio else R.string.desk_quiet)
                if(DeskLink.btLive) label(mix,getString(R.string.bt_details),13f)
                else label(mix,getString(R.string.desk_meter,signal("hasPc"),signal("hasPhone")),13f)
                slider(mix,getString(R.string.desk_pc),s.optInt("pc",100)){command("mix","k" to "pc","v" to it)}
                if(!DeskLink.btLive) slider(mix,getString(R.string.desk_phone),s.optInt("mobile",85)){command("mix","k" to "mobile","v" to it)}
                if(!DeskLink.btLive) toggle(mix,getString(R.string.desk_duck),s.optBoolean("duck")){command("mix","k" to "duck","v" to if(it)1 else 0)}
                toggle(mix,getString(R.string.desk_limit),s.optBoolean("limit")){command("mix","k" to "limit","v" to if(it)1 else 0)}
                for((key,title) in listOf("dpc" to getString(R.string.desk_pc_delay),"dmobile" to getString(R.string.desk_phone_delay)))
                    if(!DeskLink.btLive || key!="dmobile")slider(mix,title,s.optInt(key),0,1000," ms"){command("mix","k" to key,"v" to it)}
                slider(mix,getString(R.string.desk_idle),s.optInt("idle"),0,60,getString(R.string.desk_minutes)){command("mix","k" to "idle","v" to it)}
                button(mix,getString(R.string.route_policy,getString(intArrayOf(R.string.desk_smart,R.string.desk_mix,R.string.desk_exclusive,R.string.desk_ask)[DeskLink.mode.coerceIn(0,3)]))){
                    AlertDialog.Builder(this).setTitle(getString(R.string.desk_policy)).setItems(arrayOf(
                        getString(R.string.desk_smart_mode),getString(R.string.desk_mix_mode),
                        getString(R.string.desk_exclusive_mode),getString(R.string.desk_ask_mode)
                    )){_,which->
                        command("mix","k" to "mode","v" to which)
                    }.show()
                }
            }
            if (DeskLink.online && !DeskLink.canControl) label(current,getString(R.string.route_no_control),13f)
            if(DeskLink.online){
                val network=card(getString(R.string.pc_link_network))
                peer?.version?.let { label(network, getString(R.string.pc_peer_version, it), 12f) }
                label(network,"Wi-Fi   "+LinkWire.wifiIp(this)+"   ·   PC   "+host?.address.orEmpty(),12f)
                label(network,getString(R.string.pc_link_keys),12f)
            }
        }
        scroll.post{scroll.scrollTo(0,pos)}
    }
}
