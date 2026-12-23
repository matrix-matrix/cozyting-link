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
    private val main=Handler(Looper.getMainLooper())
    private lateinit var root:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var palette:UiPalette
    private val prefs by lazy{linkPrefs()}
    private val discovery by lazy{PhoneDiscovery(this)}
    private var signature=""
    private var editing=false
    private var lastEdit=0L
    private val code by lazy { EditText(this).apply {
        inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        hint="6 位配对码";isSingleLine=true
        setTextColor(palette.textPrimary);setHintTextColor(palette.textSecondary)
        filters=arrayOf(android.text.InputFilter.LengthFilter(6)); isSaveEnabled=false
        importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
    } }
    private val update=object:Runnable{
        override fun run(){
            val state=DeskLink.state
            val sig=listOf(DeskLink.online,DeskLink.host,DeskLink.status,DeskLink.invitation,DeskLink.relay,
                DeskLink.suspended,DeskLink.recovering,CastService.running.get(),DeskLink.paired(this@DeskActivity),
                state.optBoolean("accept"),
                state.optBoolean("control"),state.optBoolean("active"),state.optBoolean("duck"),state.optBoolean("limit"),
                state.optBoolean("hasPc"),state.optBoolean("hasPhone"),state.optInt("mode"),state.optInt("pc"),
                state.optBoolean("busy"),state.optBoolean("receiving"),state.optBoolean("ready"),state.optInt("mobile"),state.optInt("dpc"),state.optInt("dmobile"),state.optInt("idle"),DeskLink.service!=null).joinToString("/")
            if(sig!=signature && !editing && SystemClock.elapsedRealtime()-lastEdit>200){
                signature=sig;render()
            }
            main.postDelayed(this,600)
        }
    }
    override fun onCreate(bundle:Bundle?){
        super.onCreate(bundle)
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
    override fun onResume(){super.onResume();discovery.start();main.post(update)}
    override fun onPause(){discovery.stop();main.removeCallbacks(update);super.onPause()}
    override fun onDestroy(){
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
        val caption=label(p,"$label    $v$unit",14f,true)
        val seek=SeekBar(this).apply{
            max=maxVal-minVal;progress=v-minVal;contentDescription=label
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar?,progress:Int,user:Boolean){
                    caption.text="$label    "+(progress+minVal)+unit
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
        if(!DeskLink.send(packet(op,*fields))) Toast.makeText(this,"电脑未连接",Toast.LENGTH_SHORT).show()
    }
    private fun selectedOutput() = OutputChoice.current(
        CastService.running.get(), DeskLink.pcLive, DeskLink.relay,
        DeskLink.state.optBoolean("receiving")
    )

    private fun render(){
        val pos=scroll.scrollY
        root.removeAllViews()
        val top=row(root)
        top.gravity=Gravity.CENTER_VERTICAL
        top.addView(UiComponents.iconCircleButton(this,palette,R.drawable.ic_ui_back,getString(R.string.common_back)){finish()})
        label(top,"  "+getString(R.string.home_desktop_short),21f,true)
        val host=DeskLink.host
        val paired=DeskLink.paired(this)
        val s=DeskLink.state
        // Routing belongs to the home screen and quick panel. Only show
        // the confirmed state here so the mixer stays within reach.
        val current = if (paired && DeskLink.online) {
            val selected = selectedOutput()
            val status = when {
                !DeskLink.canControl -> DeskLink.status
                DeskLink.recovering || s.optBoolean("busy") || selected == null -> getString(R.string.route_wait)
                else -> DeskLink.status + "  ·  " + getString(selected.title)
            }
            label(top, status, 13f).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
            }
            root
        } else {
            card(getString(R.string.desk_connection)).also { panel ->
                label(panel, DeskLink.status + (if (paired) "" else host?.let{"  ·  "+it.address}.orEmpty()),13f)
            }
        }
        if(!paired) {
            val ip=LinkWire.wifiIp(this)
            label(current,"本机 Wi-Fi 地址    "+ip.ifBlank{"请接入家庭 Wi-Fi"},13f)
            label(current,"保持此页打开，电脑「手机协同」会自动搜索并选择手机。核对两端指纹一致后输入电脑显示的配对码。找不到时可在电脑手动填写上方地址。")
            if(host!=null){
                label(current,"电脑指纹    "+host.fingerprint.take(12).chunked(4).joinToString("  "),15f,true)
                (code.parent as? ViewGroup)?.removeView(code);current.addView(code)
                button(current,"确认指纹一致并配对",true){
                    val pin=code.text.toString()
                    if(pin.length==6 && host==DeskLink.host){code.text.clear();DeskLink.service?.pair(host,pin)}
                    else code.error="请输入电脑上的 6 位配对码"
                }
            }
            if(DeskLink.service==null)button(current,"搜索电脑",true){DeskLink.start(this,true)}
        }else{
            if(!DeskLink.online && DeskLink.service==null)
                button(current,"重新连接",true) {
                    // Explicit reconnect reverses the existing "disconnect" preference.
                    prefs.edit().putBoolean("enabled",true).apply()
                    DeskLink.start(this,true)
                }
            if(DeskLink.invitation.isNotEmpty())label(current,DeskLink.invitation,15f,true)
            if(DeskLink.online && DeskLink.canControl){
                if (DeskLink.relay && DeskLink.suspended) {
                    label(current, getString(R.string.desk_transfer_suspended), 13f)
                }
                val play=row(card(getString(R.string.route_win_controls)))
                button(play,"上一曲"){command("media","key" to "prev")}
                button(play,"播放 / 暂停"){command("media","key" to "toggle")}
                button(play,"下一曲"){command("media","key" to "next")}
                val mix=card(getString(R.string.route_mix_controls))
                label(mix,"电脑"+(if(s.optBoolean("hasPc"))"有声音" else "静音")+"   ·   手机"+(if(s.optBoolean("hasPhone"))"有声音" else "静音"),13f)
                slider(mix,"电脑",s.optInt("pc",100)){command("mix","k" to "pc","v" to it)}
                slider(mix,"手机",s.optInt("mobile",85)){command("mix","k" to "mobile","v" to it)}
                toggle(mix,"手机出声时压低电脑声音",s.optBoolean("duck")){command("mix","k" to "duck","v" to if(it)1 else 0)}
                toggle(mix,"混音限幅",s.optBoolean("limit")){command("mix","k" to "limit","v" to if(it)1 else 0)}
                for((key,title) in listOf("dpc" to "电脑音源延迟","dmobile" to "手机音源延迟"))
                    slider(mix,title,s.optInt(key),0,1000," ms"){command("mix","k" to key,"v" to it)}
                slider(mix,"空闲停投 · 0 为关闭",s.optInt("idle"),0,60," 分钟"){command("mix","k" to "idle","v" to it)}
                button(mix,getString(R.string.route_policy,listOf("智能","混音","独占","手动")[DeskLink.mode.coerceIn(0,3)])){
                    AlertDialog.Builder(this).setTitle("有其他设备正在投送时").setItems(arrayOf("智能 · 主动开始时协商","混音 · 主动开始时加入","独占 · 不加入混音","手动 · 每次询问")){_,which->
                        command("mix","k" to "mode","v" to which)
                    }.show()
                }
            }
            if (DeskLink.online && !DeskLink.canControl) label(current,getString(R.string.route_no_control),13f)
            val privacy=card("授权与连接")
            label(privacy,"Wi-Fi   "+LinkWire.wifiIp(this)+"   ·   PC   "+host?.address.orEmpty(),12f)
            toggle(privacy,"允许电脑控制手机播放",prefs.getBoolean("control",false)){
                prefs.edit().putBoolean("control",it).apply()
            }
            label(privacy,getString(R.string.link_control_scope),12f)
            label(privacy,"仅电脑投送时，手机侧键调手机本地音量。各房间音量可在手机页面上调整。",12f)
            if(DeskLink.service!=null)button(privacy,"断开协同"){DeskLink.service?.disconnect(false);signature=""}
            button(privacy,"解除配对"){
                AlertDialog.Builder(this).setTitle("解除此电脑的配对？").setNegativeButton("取消",null).setPositiveButton("解除"){_,_->
                    DeskLink.service?.disconnect(true)?:run{prefs.edit().clear().apply();LinkWire.erase()}
                    signature=""
                }.show()
            }
        }
        scroll.post{scroll.scrollTo(0,pos)}
    }
}
