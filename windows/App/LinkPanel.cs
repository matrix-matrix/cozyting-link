using System.Text.Json.Nodes;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed class LinkSettings
{
    public LinkSettings Copy()=>(LinkSettings)MemberwiseClone();
    public bool Control {get;set;}
    public bool Accept {get;set;}
    public void EnablePairedControls(){
        Control=true;
        Accept=true;
    }
    public int Mode {get;set;}
    public int Pc {get;set;}=100;
    public int Phone {get;set;}=85;
    public int PcDelay {get;set;}
    public int PhoneDelay {get;set;}
    public bool Duck {get;set;}
    public bool Limit {get;set;}=true;
    public int IdleMinutes {get;set;}
    public void Normalize(){
        Pc=Math.Clamp(Pc,0,100);Phone=Math.Clamp(Phone,0,100);
        Mode=Math.Clamp(Mode,0,3);PcDelay=Math.Clamp(PcDelay,0,1000);PhoneDelay=Math.Clamp(PhoneDelay,0,1000);
        IdleMinutes=Math.Clamp(IdleMinutes,0,60);
    }
}

internal sealed class LinkPanel: Panel
{
    readonly MainForm owner;
    readonly LinkServer link;
    readonly LinkSettings settings;
    readonly Label summary,pairText,desc,level,remoteState;
    readonly ComboBox address;
    readonly ActionButton scan;
    string discoveryHint="";
    bool scanning,found,automatic,guideOpen;
    int scanEpoch;
    long nextScan;
    readonly ActionButton pair,drop;
    readonly ActionButton[] choices=new ActionButton[4];
    readonly Label routeHint;
    static readonly string[] routeNames=["双端投送","仅电脑投送","仅手机投送","各自本地"];
    static readonly string[] routeDetails=["手机和电脑到音箱","手机本机播放","电脑本机播放","停止音箱投送"];
    readonly CheckBox control,accept,duck,limit;
    readonly ComboBox mode,sources;
    readonly NumericUpDown pcDelay,mobileDelay;
    readonly Fader pc,mobile;
    readonly ActionButton[] transport;
    const string SourcePrompt="选择投送音源App";
    readonly Label sourceTitle;
    bool binding,working;
    JsonObject? phone;
    string lastSources="";
    readonly System.Windows.Forms.Timer readTimer=new(){Interval=550};
    readonly ToolTip help=new();
    static T Add<T>(Control p,T c,int x,int y,int w,int h) where T:Control{
        c.SetBounds(x,y,w,h);p.Controls.Add(c);return c;
    }
    static Label TextAt(Control p,string s,int x,int y,int w,int h, bool bold=false,float size=9.5f)=>
        Add(p,new Label{Text=s,Font=Face(size,bold),AutoEllipsis=true,ForeColor=bold?Primary:Secondary,
            TextAlign=ContentAlignment.MiddleLeft,UseMnemonic=false},x,y,w,h);
    static ActionButton ButtonAt(Control p,string s,int x,int y,int w,Action action){
        var b=Add(p,new ActionButton{Text=s,Font=Face(9.3f,true)},x,y,w,34);
        b.Click+=(_,_)=>action();return b;
    }
    CheckBox Check(Control p,string name,int x,int y,int w,Action<bool> set){
        var b=Add(p,new CheckBox{Text=name,Font=Face(9.2f),ForeColor=Secondary},x,y,w,29);
        b.CheckedChanged+=(_,_)=>{if(!binding)set(b.Checked);};return b;
    }
    NumericUpDown Ms(Control p,int x,int y,int w,int min,int max,Action<int> set){
        var b=Add(p,new NumericUpDown{Minimum=min,Maximum=max,Increment=10,Font=Face(9.5f),TextAlign=HorizontalAlignment.Center,AccessibleName="毫秒"},x,y,w,30);
        b.ValueChanged+=(_,_)=>{if(!binding)set((int)b.Value);};return b;
    }
    static ComboBox Choice(Control p,int x,int y,int width)=>Add(p,new ComboBox{DropDownStyle=ComboBoxStyle.DropDownList,Font=Face(9.5f)},x,y,width,29);
    internal LinkPanel(MainForm main,LinkServer server,LinkSettings options){
        SuspendLayout();
        owner=main;link=server;settings=options;
        AccessibleName="手机协同"; BackColor=Canvas;ForeColor=Primary;Font=Face();
        Size=new(608,753);
        TextAt(this,"手机协同",22,10,200,35,true,16);
        TextAt(this,"在「输出设备」选择设备、调音量和延迟",23,39,470,22,false,9).ForeColor=Muted;
        summary=TextAt(this,"",239,12,344,32,true,10);
        summary.TextAlign=ContentAlignment.MiddleRight;
        const int cardGap=12;
        const int routesTop=74, routesHeight=112;
        const int mixerTop=routesTop+routesHeight+cardGap, mixerHeight=182;
        const int remoteTop=mixerTop+mixerHeight+cardGap, remoteHeight=128;
        const int pairTop=remoteTop+remoteHeight+cardGap;
        var a=Add(this,new Card(),22,pairTop,564,738-pairTop);
        TextAt(a,"连接与权限",14,7,220,36,true,11);
        address=Add(a,new ComboBox{Text=link.Address,AccessibleName="自动发现的手机或手动输入 IP",Font=Face(9.6f),DropDownStyle=ComboBoxStyle.DropDown,DropDownWidth=340},16,55,234,30);
        scan=ButtonAt(a,"搜索手机",257,51,94,async()=>await GuidedSearch());
        pair=ButtonAt(a,"开始配对",358,51,94,async()=>await Pair());
        drop=ButtonAt(a,"解除配对",459,51,90,async()=>await Forget());
        pairText=TextAt(a,"",13,92,537,29,true,10);
        desc=TextAt(a,"",13,125,536,26,false,9);
        control=Check(a,"允许手机遥控电脑",17,162,173,v=>{settings.Control=v;owner.LinkChanged();});
        accept=Check(a,"允许接收手机声音",190,162,168,v=>{settings.Accept=v;owner.LinkChanged();});
        TextAt(a,"空闲停投",358,162,73,29,false,9);
        var idle=Ms(a,432,162,67,0,60,v=>{settings.IdleMinutes=v;owner.LinkChanged();});
        idle.Increment=1;idle.Value=settings.IdleMinutes;idle.AccessibleName="空闲停投分钟数，零为关闭";
        TextAt(a,"分钟",503,162,43,29,false,9);help.SetToolTip(idle,"两路均无声时释放音箱，0 表示不自动停止。");
        help.SetToolTip(control,"允许已配对的手机启动和停止本机投送、切换到虚拟声卡、控制播放器和音量。");
        var routes=Add(this,new Card(),22,routesTop,564,routesHeight);
        TextAt(routes,"播放去向",15,5,103,32,true,11);
        routeHint=TextAt(routes,"",121,7,429,29,false,9);
        for(int i=0;i<choices.Length;i++){
            var route=(OutputChoice)i;
            int x=15+135*i;
            var tile=ButtonAt(routes,routeNames[i],x,40,129,async()=>{
                await owner.ChooseOutput(route);
                if(!IsDisposed)RefreshState();
            });
            choices[i]=tile;
            tile.AccessibleName=routeNames[i]+" · "+routeDetails[i];
            var note=TextAt(routes,routeDetails[i],x,74,129,28,false,8.5f);
            note.TextAlign=ContentAlignment.MiddleCenter;
            note.Cursor=Cursors.Hand;
            note.Click+=(_,_)=>tile.PerformClick();
        }
        var b=Add(this,new Card(),22,mixerTop,564,mixerHeight);
        TextAt(b,"音源混音",14,8,103,37,true,11);
        mode=Choice(b,121,13,161);
        mode.AccessibleName="投送冲突时";
        help.SetToolTip(mode,"其他设备正在投送时的处理策略，不改变当前播放去向。");
        mode.Items.AddRange(["冲突时 · 智能协商","冲突时 · 混音优先","冲突时 · 独占播放","冲突时 · 每次询问"]);
        mode.SelectionChangeCommitted+=(_,_)=>{settings.Mode=mode.SelectedIndex;owner.LinkChanged();};
        level=TextAt(b,"",289,9,257,36,false,9);
        TextAt(b,"电脑",15,51,50,31,true);
        pc=Add(b,new Fader("电脑音源音量",300),61,51,300,34);
        pc.Committed+=v=>{settings.Pc=v;owner.LinkChanged();};
        TextAt(b,"手机",15,96,50,31,true);
        mobile=Add(b,new Fader("手机音源音量",300),61,96,300,34);
        mobile.Committed+=v=>{settings.Phone=v;owner.LinkChanged();};
        TextAt(b,"延迟",366,52,42,29);TextAt(b,"延迟",366,97,42,29);
        pcDelay=Ms(b,413,53,87,0,1000,v=>{settings.PcDelay=v;owner.LinkChanged();});
        mobileDelay=Ms(b,413,98,87,0,1000,v=>{settings.PhoneDelay=v;owner.LinkChanged();});
        TextAt(b,"ms",505,52,40,29);TextAt(b,"ms",505,97,40,29);
        duck=Check(b,"手机出声时自动压低电脑音量",17,139,293,v=>{settings.Duck=v;owner.LinkChanged();});
        limit=Check(b,"混音限幅",341,139,204,v=>{settings.Limit=v;owner.LinkChanged();});
        var gainMenu=new ContextMenuStrip();
        gainMenu.Items.Add("电脑音源静音",null,(_,_)=>{settings.Pc=0;owner.LinkChanged();});
        gainMenu.Items.Add("恢复电脑音源 100%",null,(_,_)=>{settings.Pc=100;owner.LinkChanged();});
        pc.ContextMenuStrip=gainMenu;
        help.SetToolTip(pc,"拖动调整电脑声音，右键静音或恢复。");
        var c=Add(this,new Card(),22,remoteTop,564,remoteHeight);
        TextAt(c,"遥控手机",14,7,99,36,true,11);
        remoteState=TextAt(c,"",15,43,534,28);
        sourceTitle=TextAt(c,SourcePrompt,194,7,140,34);
        sourceTitle.TextAlign=ContentAlignment.MiddleRight;
        sources=Choice(c,344,11,202);
        sources.AccessibleName=SourcePrompt;
        sources.DropDownWidth=260;
        sources.SelectionChangeCommitted+=(_,_)=>{
            if(sources.Enabled && phone.Yes("singleApp") && sources.SelectedItem is DeviceOption d)
                link.Send(new{op="source",id=d.Id});
        };
        transport=[
            ButtonAt(c,"上一曲",15,80,170,()=>SendMedia("prev")),
            ButtonAt(c,"播放 / 暂停",195,80,170,()=>SendMedia("toggle")),
            ButtonAt(c,"下一曲",375,80,170,()=>SendMedia("next"))
        ];
        routes.TabIndex=0;b.TabIndex=1;c.TabIndex=2;a.TabIndex=3;
        a.AccessibleName="手机连接与权限";
        routes.AccessibleName="播放去向";
        b.AccessibleName="音源混音";
        c.AccessibleName="遥控手机";
        help.SetToolTip(pair,"打开手机的电脑协同页，选择要配对的手机。本机仅允许所选地址在专用网络内回连。");
        RefreshState();
        readTimer.Tick+=async(_,_)=>{
            RefreshState();
            if(Visible && owner.WindowState!=FormWindowState.Minimized && !guideOpen && !link.Online && !working && !scanning && link.Seconds==0 && !found && address.Text.Length==0 && !address.DroppedDown && !address.Focused && Environment.TickCount64>nextScan)
                await Search(true);
        };
        Disposed+=(_,_)=>{readTimer.Dispose();help.Dispose();gainMenu.Dispose();};
        ResumeLayout(true);
    }
    void SendMedia(string key){if(phone.Yes("control"))link.Send(new{op="media",key});else MessageBox.Show(this,"请在手机上允许电脑控制播放。");}
    record DeviceOption(string Id,string Name){public override string ToString()=>Name;}
    static List<JsonObject> Items(JsonObject? data,string key)=>data?[key] is JsonArray arr?arr.OfType<JsonObject>().Take(63).ToList():[];
    static void UpdateList(ComboBox box,List<JsonObject> items,ref string cache,string empty){
        string ids=string.Join("\n",items.Select(i=>i.Text("id")+"\t"+i.Text("name")));
        if((box.Items.Count>0 && ids==cache)||box.DroppedDown)return;
        cache=ids;
        string? current=(box.SelectedItem as DeviceOption)?.Id;
        box.Items.Clear();
        foreach(var item in items)box.Items.Add(new DeviceOption(item.Text("id"),item.Text("name")));
        if(box.Items.Count==0)box.Items.Add(empty);
        box.SelectedIndex=Math.Max(0,items.FindIndex(i=>i.Text("id")==current));
    }
    internal void Start(){
        // LinkServer.Restore runs when the main form opens, after construction.
        address.Text=link.Address;
        VisibleChanged+=(_,_)=>SyncVisibility();
        SyncVisibility();
    }
    void SyncVisibility(){
        if(IsDisposed || Disposing)return;
        readTimer.Enabled=Visible;
        if(Visible)RefreshState();
    }
    internal void FocusSection(ScrollableControl viewport){
        RefreshState();
        var target=link.Online?(Control)choices.FirstOrDefault(t=>t.Enabled,choices[0]):address;
        viewport.ScrollControlIntoView(target);
        if(target.CanFocus)target.Focus();
    }
    internal static bool OfferSources(JsonObject? state,bool casting) =>
        casting && state.Yes("singleApp") && Items(state,"sources").Any(x=>x.Text("id").Length>0);

    // Keep the capture mode and route visible even for long Android labels.
    string CastStatus(JsonObject? state,bool direct){
        var route=direct?"手机直投":"混音中";
        if(!state.Yes("singleApp"))return "全局媒体 · "+route;
        var app=state.Text("source").Trim();
        if(app.Length==0 && state.Text("sourceId").Length>0)
            app=Items(state,"sources").FirstOrDefault(x=>x.Text("id")==state.Text("sourceId")).Text("name").Trim();
        if(app.Length==0)app="未知应用";
        app=app.ReplaceLineEndings(" ").Replace('\t',' ');
        string Line(string name)=>$"单APP模式 · {name} · {route}";
        bool Fits(string text)=>TextRenderer.MeasureText(text,remoteState.Font,Size.Empty,
            TextFormatFlags.SingleLine|TextFormatFlags.NoPrefix).Width<=remoteState.ClientSize.Width;
        var full=Line(app);
        if(Fits(full))return full;
        var offsets=System.Globalization.StringInfo.ParseCombiningCharacters(app);
        int lo=0,hi=offsets.Length;
        while(hi-lo>1){
            int mid=(lo+hi)/2;
            if(Fits(Line(app[..offsets[mid]]+"…")))lo=mid;else hi=mid;
        }
        return Line(app[..offsets[lo]]+"…");
    }

    internal void RenderRemote(JsonObject? state,bool online){
        bool granted=online && state.Yes("control");
        bool direct=granted && state.Yes("direct");
        bool cast=direct || (granted && state.Yes("relay"));
        remoteState.Text=!online ? "请先连接手机"
            : !granted ? "请在手机上授权电脑控制"
            : !cast ? "已连接，可控制手机播放器"
            : state.Yes("paused") || state.Yes("suspended") ? "传输已暂停，可在手机通知控制卡恢复"
            : CastStatus(state,direct);
        var offer=OfferSources(state,cast);
        sourceTitle.Visible=sources.Visible=sources.Enabled=offer;
        foreach(var key in transport)key.Enabled=granted;
        var apps=offer?Items(state,"sources"):[];
        UpdateList(sources,apps,ref lastSources,SourcePrompt);
        if(offer && !sources.DroppedDown){
            int index=apps.FindIndex(x=>x.Text("id")==state.Text("sourceId"));
            if(index!=sources.SelectedIndex)sources.SelectedIndex=index;
        }
    }

    internal void RefreshState(){
        if(IsDisposed || Disposing)return;
        binding=true;
        try {
            phone=owner.Phone;
            summary.Text=link.Online?$"已连接  ·  {link.Name}":link.Paired?"等待手机重新连接":link.Seconds>0?"等待手机确认":"未配对";
            summary.ForeColor=link.Online?Green:Secondary;
            if (link.Online && !scanning && !address.DroppedDown)discoveryHint="";
            pair.Text=link.Paired?"更新地址":"开始配对";
            pair.Enabled=!working && (!scanning || automatic) && !owner.Mixing;
            scan.Enabled=(!scanning || automatic) && !working;
            scan.Text=scanning && !automatic?"搜索中…":"搜索手机";
            drop.Text=link.Paired?"解除配对":"清理规则";
            drop.Enabled=!working && (link.Paired || link.Address!="");
            pairText.Text=link.Seconds>0?"正在等待手机输入配对码":!string.IsNullOrEmpty(discoveryHint)?discoveryHint:link.Paired?$"已配对   {link.Name}":"打开手机窝爱听·Link，点「电脑协同」";
            desc.Text=link.Error!=""?link.Error:link.Online?"手机地址变化时，重新搜索手机并更新地址。":link.Paired?
                "手机打开「电脑协同」，断开后点「重新连接」。更换手机请先解除配对。":
                "选中手机并点「开始配对」，在手机上输入电脑显示的 6 位配对码。";
            control.Checked=settings.Control;accept.Checked=settings.Accept;
            duck.Checked=settings.Duck;limit.Checked=settings.Limit;
            if(!mode.DroppedDown && mode.SelectedIndex!=settings.Mode)mode.SelectedIndex=settings.Mode;
            pc.Display(settings.Pc,true,null);mobile.Display(settings.Phone,true,null);
            if(!pcDelay.Focused)pcDelay.Value=settings.PcDelay;
            if(!mobileDelay.Focused)mobileDelay.Value=settings.PhoneDelay;
            level.Text=owner.SignalSummary;
            routeHint.Text=owner.OutputHint;
            var selected=owner.OutputNow;
            for(int i=0;i<choices.Length;i++){
                var value=(OutputChoice)i;
                var tile=choices[i];
                bool active=selected==value;
                tile.Enabled=owner.AllowOutput(value)||active;
                tile.Text=(active?"✓ ":"")+routeNames[i];
                tile.AccessibleName=(active?"已选 · ":"")+routeNames[i]+" · "+routeDetails[i];
                tile.Style(active?Blue:White,active?White:Blue,active?Blue:Edge);
                tile.AccessibleDescription=active?"当前播放去向":routeDetails[i];
            }
            RenderRemote(phone,link.Online);
        }finally{binding=false;}
    }
    void BeginGesture(){
        if(automatic){scanEpoch++;scanning=automatic=false;}
        nextScan=Environment.TickCount64+4000;
    }
    async Task GuidedSearch(){
        if(working || guideOpen)return;
        BeginGesture();guideOpen=true;
        try{
            bool retry=false;
            while(!IsDisposed){
                using var guide=new PairingGuide(link.Paired,retry:retry);
                var answer=guide.ShowDialog(owner);
                if(answer==DialogResult.Retry){
                    discoveryHint="填写手机「电脑协同」页的 Wi-Fi 地址";
                    address.Focus();address.SelectAll();return;
                }
                if(answer!=DialogResult.OK)return;
                await Search(false);
                if(IsDisposed || !Visible || !owner.ContainsFocus || found || address.DroppedDown)return;
                retry=true;
            }
        }finally{guideOpen=false;RefreshState();}
    }
    async Task Search(bool passive){
        if(scanning || working)return;
        var epoch=++scanEpoch;
        automatic=passive;scanning=true;RefreshState();
        try{
            var before=address.Text;
            var devices=await Task.Run(FindPhone.Search);
            if(IsDisposed || epoch!=scanEpoch || !Visible || address.Text!=before || address.DroppedDown || (passive && address.Focused))return;
            string original=address.SelectedItem is PhoneChoice old?old.Address:address.Text;
            address.Items.Clear();
            foreach(var item in devices)address.Items.Add(item);
            int match=Array.FindIndex(devices,d=>d.Address==original);
            if(devices.Length==1 && (string.IsNullOrWhiteSpace(original) || original==link.Address || original==devices[0].Address))address.SelectedIndex=0;
            else if(match>=0)address.SelectedIndex=match;
            else address.Text=original;
            found=devices.Length>0;
            discoveryHint=devices.Length switch{
                0=>"未找到手机，请打开「电脑协同」或手动填写 Wi-Fi 地址",
                1 when address.SelectedIndex==0=>$"已选中 {devices[0].Name}，请点「{pair.Text}」",
                _=>$"发现 {devices.Length} 台手机，请在上方选择"
            };
            if(!passive && devices.Length>1 && owner.ContainsFocus)address.DroppedDown=true;
        }catch{if(epoch==scanEpoch)discoveryHint="搜索失败，可手动填写手机地址。";}
        finally{if(epoch==scanEpoch){nextScan=Environment.TickCount64+4000;scanning=automatic=false;RefreshState();}}
    }
    async Task Pair(){
        if(working || guideOpen)return;
        BeginGesture();
        var ip=address.SelectedItem is PhoneChoice selected?selected.Address:address.Text.Trim();
        if(ip.Length==0 && address.Items.Count>1){address.DroppedDown=true;return;}
        if(ip.Length==0){await GuidedSearch();return;}
        var local=LinkServer.LocalFor(ip);
        if(local==null){
            MessageBox.Show(owner,"请确认手机和电脑在同一局域网。打开手机窝爱听·Link → 电脑协同，填写页面上的 Wi-Fi 地址（IPv4），或点「搜索手机」。","检查手机地址");
            address.Focus();address.SelectAll();return;
        }
        working=true;RefreshState();
        try{
            var profile=await PhoneNetwork.Profile(local);
            if(IsDisposed || owner.Mixing)return;
            var warning=PhoneNetwork.Warning(profile);
            if(warning!=null){MessageBox.Show(owner,warning,"检查电脑网络");return;}
            if(link.Paired || link.Address!=ip){
                string hint=profile==null?"请确认当前为可信的专用网络。\n\n":"";
                if(MessageBox.Show(owner,hint+$"请保持手机窝爱听·Link 首页或「电脑协同」打开。\n\nWindows 将请求管理员确认，只允许所选手机（{ip}）通过专用网络连接窝爱听·Link。"+
                    (link.Paired?"":"\n\n完成后，在手机输入电脑显示的 6 位配对码。确认配对将开启双向遥控和电脑接收手机声音。可随时在两端关闭，配对不会自动投送。"),"允许这台手机连接",MessageBoxButtons.OKCancel,MessageBoxIcon.Information)!=DialogResult.OK)return;
                if(!await Task.Run(()=>Maintenance.Network(ip,true)))throw new IOException("未能设置专用网络规则，请确认管理员请求，或联系电脑管理员。");
            }
            discoveryHint="";
            if(link.Paired){link.Move(ip);return;}
            do{
                link.Enroll(ip);RefreshState();
                using var guide=new PairingGuide(false,link);
                if(guide.ShowDialog(owner)!=DialogResult.Retry)break;
            }while(!link.Paired && !IsDisposed);
            if(!link.Paired)discoveryHint="配对已结束。可重新开始配对，或清理已添加的网络规则。";
        }catch(Exception ex){MessageBox.Show(this,ex.Message,"连接设置");}
        finally{working=false;RefreshState();}
    }
    async Task Forget(){
        if(MessageBox.Show(this,link.Paired?"要解除配对并清除此手机的防火墙规则吗？":"要清理此次配对添加的手机防火墙规则吗？",drop.Text,MessageBoxButtons.OKCancel)!=DialogResult.OK)return;
        working=true;
        try{link.Send(new{op="forget"});await Task.Delay(180);await owner.RevokePeer(true);}
        finally{working=false;RefreshState();}
    }
}
