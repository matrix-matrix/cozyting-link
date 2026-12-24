using System.ComponentModel;
using System.Diagnostics;
using NAudio.CoreAudioApi;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm : Form
{
    readonly Settings config=Settings.Load();
    readonly System.Windows.Forms.Timer pulse=new() { Interval=180 };
    readonly EventWaitHandle stop,open;
    readonly NotifyIcon tray;
    readonly ContextMenuStrip menu=new();
    readonly Panel list;
    readonly FlowLayoutPanel columns;
    readonly Panel desktop;
    readonly LinkPanel linkView;
    readonly Fader master;
    readonly ActionButton guardButton;
    readonly List<SpeakerLine> lines=new();
    readonly HashSet<string> authorizedHigh=new();
    readonly Dictionary<string,int> applied=new();
    readonly Dictionary<string,Remote> reports=new();
    readonly ToolTip tips=new();
    RoomMix mix=new();
    bool volumeDialog,readingStats,masterAuthorized,readingDevices;
    readonly System.Windows.Forms.Timer persistLevels = new(){Interval=190};
    int queuedLevelChanges;
    long volumeWaitMax,volumeWorkMax;
    void FlushLevels()
    {
        persistLevels.Stop();
        if(queuedLevelChanges==0)return;
        try { config.Save(); }
        catch(Exception ex){failed=Nice(ex);info.Text=failed;}
        if(queuedLevelChanges>1 || volumeWaitMax>80 || volumeWorkMax>80)
            TraceRoute($"volume changes={queuedLevelChanges} uiWaitMax={volumeWaitMax} applyMax={volumeWorkMax}");
        queuedLevelChanges=0;
        volumeWorkMax=volumeWaitMax=0;
    }
    TimingDialog? timing;
    readonly HashSet<string> joined=new();
    readonly ActionButton refresh,cast,test,more;
    readonly Label status,route,deviceText,levelText,info;
    readonly NumericUpDown delay;
    readonly ComboBox preset;
    readonly Label latencyDetail;
    void DisplayPreset() {
        int index=PlaybackDelay.Preset((int)delay.Value);
        if(preset.SelectedIndex!=index)preset.SelectedIndex=index;
        if(session==null)latencyDetail.Text=PhoneOwnsTiming
            ? "手机直投  ·  全组缓冲 + 单台补偿" : PlaybackDelay.Hint((int)delay.Value);
    }
    readonly LevelBar meter;
    Streamer? session;
    Endpoint? current,cableDevice;
    string? lastDevice,failed;
    bool busy,scanning,closing,finishing,testing,started;
    int tick,delayTicks,emptyTicks;
    readonly bool hidden;
    List<Speaker> destinations=new();

    static T At<T>(Control parent,T child,int x,int y,int w,int h) where T:Control
    {
        child.SetBounds(x,y,w,h);
        parent.Controls.Add(child);
        return child;
    }
    static Label TextAt(Control p,string s,int x,int y,int w,int h,float size=9.5f,bool bold=false,Color? color=null)
        => At(p,new Label {Text=s,Font=Face(size,bold),ForeColor=color??Secondary,TextAlign=ContentAlignment.MiddleLeft,
            AutoSize=false,AutoEllipsis=true,UseMnemonic=false},x,y,w,h);
    static ActionButton Btn(Control p,string s,int x,int y,int w,int h,float pt=9.5f)
        => At(p,new ActionButton {Text=s,Font=Face(pt,true)},x,y,w,h);

    public MainForm(EventWaitHandle stop,EventWaitHandle open,bool hidden)
    {
        this.stop=stop;this.open=open;this.hidden=hidden;
        SuspendLayout();
        Text="窝爱听·Link";
        Font=Face();
        Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        StartPosition=FormStartPosition.CenterScreen;
        FormBorderStyle=FormBorderStyle.FixedSingle;
        MaximizeBox=false;
        BackColor=Canvas;
        AutoScaleDimensions=new SizeF(96,96);
        AutoScaleMode=AutoScaleMode.Dpi;
        ClientSize=new(1226,753);
        columns=new FlowLayoutPanel {
            Dock=DockStyle.Fill, FlowDirection=FlowDirection.LeftToRight,
            WrapContents=false, AutoScroll=true, Margin=Padding.Empty, Padding=Padding.Empty
        };
        Controls.Add(columns);
        desktop=new Panel {Size=new(618,753),Margin=Padding.Empty,AccessibleName="电脑投送"};
        columns.Controls.Add(desktop);
        linkView=new LinkPanel(this,link,config.Link) {Margin=Padding.Empty};
        columns.Controls.Add(linkView);
        DoubleBuffered=true;
        At(desktop,new PictureBox {Image=new Icon(Icon!,64,64).ToBitmap(),SizeMode=PictureBoxSizeMode.Zoom},22,16,44,44);
        TextAt(desktop,"窝爱听·Link",76,10,203,35,16,true,Primary);
        TextAt(desktop,"Windows 全局投音",78,39,206,22,9,false,Muted);
        status=TextAt(desktop,"未连接",290,19,230,34,10,true,Secondary);
        status.TextAlign=ContentAlignment.MiddleRight;
        more=Btn(desktop,"设置",540,19,78,34);
        more.Click+=(_,_)=>OpenPreferences();

        var a=At(desktop,new Card(),22,74,596,410);
        TextAt(a,"输出设备",16,9,99,32,11,true,Primary);
        deviceText=TextAt(a,"正在搜索…",119,10,345,30,9.2f,false,Muted);
        refresh=Btn(a,"重新搜索",485,10,92,31,9);
        refresh.Click+=async(_,_)=>await Discover(true);
        list=At(a,new Panel {BackColor=White,AutoScroll=true,AccessibleName="音箱列表"},17,49,563,291);
        At(a,new Panel {BackColor=Edge},18,341,558,1);
        TextAt(a,"总音量",16,353,80,41,10.5f,true,Primary);
        master=At(a,new Fader("总音量",338),93,358,338,34);
        master.Preview+=v=>RenderLevels();
        master.Committed+=v=>ChangeVolume(null,v);
        guardButton=Btn(a,"保护 60%",448,356,128,34,9.3f);
        guardButton.Click+=(_,_)=>OpenPreferences(2);
        tips.SetToolTip(guardButton,"打开设置，调整高音量保护阈值或关闭保护。");
        var b=At(desktop,new Card(),22,496,596,56);
        TextAt(b,"电脑输出",16,10,91,36,10.5f,true,Primary);
        route=TextAt(b,"",111,10,387,36,9.3f);
        Btn(b,"更改",504,11,73,34,9.2f).Click+=(_,_)=>OpenPreferences(1);
        var c=At(desktop,new Card(),22,564,596,83);
        TextAt(c,"延迟",16,10,48,29,10,true,Primary);
        preset=At(c,new ComboBox {DropDownStyle=ComboBoxStyle.DropDownList,Font=Face(9.3f),
            AccessibleName="全组延迟档位",IntegralHeight=true},65,12,109,30);
        preset.Items.AddRange(["标准","均衡","低延迟","极速","自定义"]);
        delay=At(c,new NumericUpDown {Minimum=PlaybackDelay.Minimum,Maximum=3000,Increment=10,Value=config.Delay,
            AccessibleName="全组缓冲毫秒数",Font=Face(10),TextAlign=HorizontalAlignment.Center},183,12,84,30);
        TextAt(c,"ms",273,11,42,28);
        latencyDetail=TextAt(c,"",16,43,310,28,9,false,Muted);
        tips.SetToolTip(preset,"标准 800 ms（较慢网络可填 1000） · 均衡 400 · 低延迟 250 · 极速 150。混音时只设置一次。");
        tips.SetToolTip(delay,"50–3000 毫秒。低于 150 毫秒为实验设置。出现卡顿或断音时请调高。");
        tips.SetToolTip(latencyDetail,"发送端估算从 AAC 入队到计划播放时刻。另计手机传输和混音等待，不含音箱内部缓冲。");
        DisplayPreset();
        preset.SelectionChangeCommitted+=(_,_)=>{
            int chosen=PlaybackDelay.Value(preset.SelectedIndex);
            if(chosen>0)delay.Value=chosen;
            else { delay.Focus();delay.Select(0,delay.Text.Length); }
            DisplayPreset();
        };
        delay.ValueChanged+=(_,_)=>{
            if(syncingDelay)return;
            if(PhoneOwnsTiming){
                int v=(int)delay.Value;
                if(link.Send(new{op="delay",v}))Phone!["delay"]=v;
                SyncTiming();
                RenderLevels();
                return;
            }
            config.Delay=(int)delay.Value;config.Save();delayTicks=3;DisplayPreset();RenderLevels();
            latencyDetail.Text=PlaybackDelay.Hint(config.Delay);
            Share();
        };
        meter=At(c,new LevelBar(),337,50,238,10);
        levelText=TextAt(c,"等待投送",333,10,246,29,9.3f,false,Muted);
        test=Btn(desktop,"测试音",22,661,152,45,11);
        test.Click+=async(_,_)=>await Chimes();
        cast=Btn(desktop,"开始投送",186,661,432,45,11);
        cast.Click+=async(_,_)=>await Toggle();
        info=TextAt(desktop,"",21,710,598,36,9,false,Secondary);
        info.TextAlign=ContentAlignment.MiddleCenter;
        tray=new NotifyIcon {Icon=Icon,Text="窝爱听·Link · 未连接",ContextMenuStrip=menu,
#if GROUP_TEST
            Visible=false
#else
            Visible=true
#endif
        };
        tray.MouseClick+=(_,e)=>{if(e.Button==MouseButtons.Left) ShowApp();};
        ApplyGuard();
        BuildTrayMenu();
        Load+=(_,_)=>FitWorkspace(Screen.FromControl(this).WorkingArea);
        DpiChanged+=(_,e)=>BeginInvoke((Action)(()=>FitWorkspace(Screen.FromRectangle(e.SuggestedRectangle).WorkingArea)));
        Shown+=async(_,_)=>{
            if(hidden) Hide();
            WindowsUpdates.CleanDownloads();
            InitializeLink();
            linkView.Start();
            config.Restore();
            Observe();
            lastDevice=current?.Id;
            mix=new(config.Master is int m?SafeRestore(null,m):null,config.GroupOrigin);
            DisplayList();
            UpdateUi();
            pulse.Start();
            await Discover(false);
            started=true;
        };
        pulse.Tick+=(_,_)=>Tick();
        volumeTick.Tick+=(_,_)=>PollSystemVolume();
        persistLevels.Tick+=(_,_)=>FlushLevels();
        FormClosed+=(_,_)=>{FlushLevels();persistLevels.Dispose();};
        FormClosed+=(_,_)=>{StopSystemVolume();volumeTick.Dispose();};
        FormClosing+=ClosingApp;
        FormClosed+=(_,_)=>{pulse.Stop();CloseLink();tray.Visible=false;tray.Dispose();tips.Dispose();menu.Dispose();pulse.Dispose();};
        ResumeLayout(true);
    }

    // Fit both columns at the current DPI. A narrow desktop gets a single scrollable
    // page with the same controls and live connection, never a second form.
    internal (Size Client, bool Narrow) MeasureWorkspace(Rectangle area)
    {
        var chrome=Size-ClientSize;
        int maxWidth=Math.Max(1,area.Width-chrome.Width);
        int maxHeight=Math.Max(1,area.Height-chrome.Height);
        int full=desktop.Width+linkView.Width;
        int bar=SystemInformation.VerticalScrollBarWidth+4;
        int required=full+(desktop.Height>maxHeight?bar:0);
        bool narrow=required>maxWidth;
        int width=narrow?Math.Max(desktop.Width,linkView.Width)+bar:required;
        int height=narrow?desktop.Height+linkView.Height:desktop.Height;
        return (new Size(Math.Min(width,maxWidth),Math.Min(height,maxHeight)),narrow);
    }

    void FitWorkspace(Rectangle area)
    {
        if(IsDisposed || Disposing)return;
        var (client,narrow)=MeasureWorkspace(area);
        columns.AutoScrollPosition=Point.Empty;
        columns.FlowDirection=narrow?FlowDirection.TopDown:FlowDirection.LeftToRight;
        ClientSize=client;
        Location=new Point(area.Left+(area.Width-Width)/2,area.Top+(area.Height-Height)/2);
    }

    void ShowApp()
    {
        Show();
        WindowState=FormWindowState.Normal;
        Activate();
    }
    void ExitApp()
    {
        closing=true;
        timing?.Close();
        preferences?.Close();
        if(busy || testing) { status.Text="正在退出";return; }
        if(session!=null) { _=Disconnect();return; }
        finishing=true;
        Close();
    }
    void ClosingApp(object? sender,FormClosingEventArgs e)
    {
        if(finishing) return;
        if(e.CloseReason==CloseReason.WindowsShutDown){
            FlushLevels();
            StopSystemVolume();
            try {config.Restore();} catch {}
            return;
        }
        e.Cancel=true;
        if(!config.CloseToTray) { BeginInvoke(ExitApp); return; }
        preferences?.Close();
        Hide();
    }
    string CableName => cableDevice?.Name.Replace(" (VB-Audio Virtual Cable)","") ?? Devices.CableAlias;
    void Observe() => ApplyEndpoints(Devices.Default(),Devices.Cable());
    void ApplyEndpoints(Endpoint? output,Endpoint? cable)
    {
        current=output;
        cableDevice=cable;
        // Never change the capture source during a live route.
        if(session==null) config.SelectCapture(cableDevice!=null);
        if(current is {IsCable:false} && current.Id!=config.Previous && !config.Routed) {
            config.Remember();
            config.Save();
        }
    }


    List<Speaker> Selected => config.Targets??[];
    bool Chosen(Speaker d)=>Selected.Contains(d);
    Speaker[] Available=>Selected.Where(s=>destinations.Contains(s) || joined.Contains(s.Id)).ToArray();
    bool Online=>Available.Length>0;
    void ApplyGuard()
    {
        guardButton.Text=config.Protect?$"保护阈值 {config.Threshold}%":"保护已关闭";
        guardButton.Style(config.Protect?Soft:White,config.Protect?Blue:Secondary,config.Protect?Soft:Edge);
        MiPlay.Guard(config.Protect,config.Threshold);
    }
    void SaveGuard()
    {
        authorizedHigh.Clear();
        masterAuthorized=false;
        ApplyGuard();config.Save();RenderLevels();
        info.Text=config.Protect?$"调高音量跨过 {config.Threshold}% 时需确认。":"已关闭高音量保护，音量可以直接调到 100%。";
    }
    int SafeRestore(Speaker? d,int value)
    {
        bool confirmed=d==null?masterAuthorized:authorizedHigh.Contains(d.Id);
        return config.Protect && !confirmed?Math.Min(value,config.Threshold):value;
    }
    void RefreshCaption(SpeakerLine line)
    {
        var caption=DisplaySpeaker(line.Device).ToString();
        if(line.Pick.Text==caption)return;
        line.SetCaption(caption);
        tips.SetToolTip(line.Pick,$"{caption}\n{line.Device.Id}");
    }
    void DisplayList()
    {
        list.AutoScrollPosition=Point.Empty;
        list.SuspendLayout();
        foreach(var old in lines) old.Dispose();
        lines.Clear();
        var display=destinations.Concat(Selected).DistinctBy(d=>d.Id).ToList();
        float scale=DeviceDpi/96f;
        // Reserve the native scrollbar before layout. If the rows are even a
        // few pixels wider, WinForms adds an unnecessary horizontal bar too.
        int rowWidth=list.Width-SystemInformation.GetVerticalScrollBarWidthForDpi(DeviceDpi)-1;
        foreach(var d in display) {
            var line=new SpeakerLine(d,Chosen(d));
            if(scale!=1) line.Scale(new SizeF(scale,scale));
            if(line.Width>rowWidth){
                line.Width=rowWidth;
                line.Timing.Width=Math.Min(line.Timing.Width,rowWidth-line.Timing.Left-1);
            }
            line.Location=new Point(0,(int)Math.Round(lines.Count*65*scale));
            line.Pick.CheckedChanged+=(_,_)=>ChangeSelection(line);
            line.Gain.Committed+=v=>ChangeVolume(d.Id,v);
            line.Timing.Click+=(_,_)=>AdjustRoom(d);
            tips.SetToolTip(line.Pick,$"{d}\n{d.Id}");
            RefreshCaption(line);
            tips.SetToolTip(line.Timing,"单独调整这台设备的播放时间，正值延后，负值提前。");
            lines.Add(line);
            list.Controls.Add(line);
        }
        list.ResumeLayout(true);
        list.Invalidate();
    }
    void ChangeSelection(SpeakerLine row)
    {
        if(busy||closing||testing)return;
        var d=row.Device;
        bool add=row.Pick.Checked;
        try {
            if(add && Selected.Count>=MiPlay.Capacity) throw new InvalidOperationException("已达到设备数量上限。");
            if(session!=null){
                if(add){
                    session.Adjust(d.Id,config.Trim(d));
                    session.Join(d.Id);
                    joined.Add(d.Id);
                } else {
                    if(joined.Count>1 && joined.Contains(d.Id)) session.Leave(d.Id);
                    joined.Remove(d.Id);health.Remove(d.Id);
                    reports.Remove(d.Id);
                    applied.Remove(d.Id);
                }
            }
            config.Select(add?Selected.Append(d):Selected.Where(s=>s.Id!=d.Id));
            config.Save();
            failed=null;
            if(session!=null && joined.Count==0){_=Disconnect();Share();return;}
        } catch(Exception ex){
            failed=Nice(ex);
            DisplayList();
        }
        UpdateUi();Share();
        if(add)_=CheckNewRooms();
    }
    void AdjustRoom(Speaker d)
    {
        if(busy || testing || timing!=null) return;
        var phone=PhoneOwnsTiming;
        int group=ActiveDelay;
        if(ActiveTrim(d) is not int start)return;
        using var dialog=new TimingDialog(DisplaySpeaker(d),group,start,ms=>{
            if(phone!=PhoneOwnsTiming || group!=ActiveDelay || (phone && !Chosen(d)))
                throw new InvalidOperationException("投送设备或全组缓冲已变化，请重新打开补偿设置。");
            if(phone){
                var room=RoomSync.PhoneRoom(Phone,d.Id);
                if(room==null || !link.Send(new{op="trim",id=d.Id,v=ms}))
                    throw new InvalidOperationException("请检查手机直投连接。");
                room["trim"]=ms;
                RenderLevels();
                return;
            }
            if(session!=null && joined.Contains(d.Id)) session.Adjust(d.Id,ms);
            config.SetTrim(d,ms);
            config.Save();RenderLevels();Share();
        },session!=null && joined.Contains(d.Id)?()=>Chimes():null);
        timing=dialog;
        try {dialog.ShowDialog(this);}
        finally {timing=null;}
    }
    void ChangeVolume(string? ip,int target) => ApplyVolume(ip,target,fromSystem:false);
    void ApplyVolume(string? ip,int target,bool fromSystem)
    {
        if(busy || testing || closing || volumeDialog) return;
        if(session==null && Phone.Yes("direct") && CanSyncRooms){
            AdjustPhone(ip??"",target);
            return;
        }
        var currentSession=session;
        bool Confirm(Gain[] changes){
            string names=string.Join("、",changes.Select(g=>Selected.Find(s=>s.Id==g.Ip) is { } speaker ? DisplaySpeaker(speaker).ToString() : "音箱").Take(4));
            string question=ip==null?$"调整总音量到 {target}%？\n"+string.Join("\n",changes.Take(6).Select(g=>$"{Selected.Find(s=>s.Id==g.Ip)}   {g.From}% → {g.To}%")):$"将{names}音量调到 {target}%？";
            volumeDialog=true;
            try{
                return MessageBox.Show(this,question+$"\n\n这会超过 {config.Threshold}% 的保护阈值，请先确认音量合适。",
                    "高音量保护",MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)==DialogResult.Yes;
            } finally {volumeDialog=false;}
        }
        try {
            if(fromSystem && SystemVolume.SafeTarget(target,mix,config.Protect,config.Threshold)!=target){
                target=SystemVolume.SafeTarget(target,mix,config.Protect,config.Threshold);
                tray.ShowBalloonTip(2200,"高音量保护","请在窝爱听·Link中确认更高音量。",ToolTipIcon.Info);
            }
            bool sent=mix.Apply(ip,target,config.Protect,config.Threshold,Confirm,(device,value,confirmed)=>{
                if(currentSession!=session || closing) throw new InvalidOperationException("投送已结束。");
                if(session==null || (device!="" && !joined.Contains(device))) return value;
                return session.Volume(device,value,confirmed);
            });
            if(!sent) return;
            if(ip==null) {
                config.Master=mix.Master;
                masterAuthorized=config.Protect && mix.Master>config.Threshold;
                if(!fromSystem && systemVolume!=null && mix.Master is int value){
                    try {systemVolume.Mirror(value);UpdateVolumeLabel();}
                    catch {VolumeLinkFailed();}
                }
            }
            foreach(var d in Selected.Where(s=>ip==null || s.Id==ip)) {
                if(!mix.Levels.TryGetValue(d.Id,out var v)) continue;
                config.SaveLevel(d,v);
                if(config.Protect && v>config.Threshold)authorizedHigh.Add(d.Id);
                else authorizedHigh.Remove(d.Id);
            }
            config.GroupOrigin=mix.Origin;
            // Apply and acknowledge every edit immediately, write the final
            // settings once per burst. Stop and exit also flush pending edits.
            if(session==null) config.Save();
            else {
                queuedLevelChanges++;
                persistLevels.Stop();
                persistLevels.Start();
            }
            failed=null;
            Share();
            if(session==null) info.Text="音量已保存，下次投送时生效。";
        } catch(Exception ex){failed=Nice(ex);info.Text=failed;}
        finally {
            // A burst of volume edits does not need to rebuild speaker rows,
            // connection state, delay labels or buttons on every message.
            int? limit=config.Protect?config.Threshold:null;
            bool editable=!busy && !testing && !scanning && !closing;
            master.Display(mix.Master,editable && Selected.Count>0,limit);
            foreach(var line in lines){
                if(mix.Levels.TryGetValue(line.Device.Id,out var level))
                    line.Gain.Display(level,editable && Chosen(line.Device),limit);
            }
        }
    }
    void RenderLevels()
    {
        int? threshold=config.Protect?config.Threshold:null;
        var rooms=Selected;
        mix.Load(rooms.Select(d=>{
            var r=reports.GetValueOrDefault(d.Id);
            int desired=SafeRestore(d,config.SavedLevel(d)??config.Master??35);
            return (d.Id,r is {Streaming:true,Volume:not null}?r.Volume.Value:desired);
        }));
        bool editable=!busy && !testing && !scanning && !closing;
        var phoneOnly=session==null && Phone.Yes("direct") && CanSyncRooms;
        master.Display(phoneOnly?Phone.Number("master"):mix.Master,editable && rooms.Count>0,threshold);
        var preview=master.Editing && !phoneOnly ? mix.Preview(master.Value) : null;
        foreach(var row in lines){
            var d=row.Device;
            bool selected=Chosen(d);
            bool online=destinations.Contains(d)||joined.Contains(d.Id);
            var r=reports.GetValueOrDefault(d.Id);
            row.Pick.Enabled=editable && (online||selected);
            row.Pick.ForeColor=selected?Blue:Primary;
            string mode=!online?"离线":!selected?"可加入":session==null?"已选择":r?.Streaming==true?"播放中":
                r?.Phase=="failed"?"连接失败":r?.Phase=="reconnecting"?"重连中":"连接中";
            if(session==null && selected && Phone.Yes("direct") && Phone?["rooms"] is System.Text.Json.Nodes.JsonArray phoneRooms){
                var entry=phoneRooms.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(x=>x.Text("id")==d.Id);
                if(entry.Yes("on"))mode=entry.Text("phase") switch{
                    "streaming"=>"手机直投","error" or "failed"=>"手机未接通",
                    "reconnecting"=>"手机重连中",_=>"手机连接中"
                };
            }
            row.State.Text=$"{mode}  ·  {d.Id}";
            row.State.ForeColor=r?.Streaming==true || mode=="手机直投"?Green:r?.Phase=="failed" || mode=="手机未接通"?Danger:Muted;
            int? level=mix.Levels.TryGetValue(d.Id,out int v)?v:config.SavedLevel(d);
            if(phoneOnly && Phone?["rooms"] is System.Text.Json.Nodes.JsonArray mobile){
                var entry=mobile.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(x=>x.Text("id")==d.Id);
                if(entry.Yes("on"))level=entry.Number("volume");
            }
            if(preview?.FirstOrDefault(g=>g.Ip==d.Id) is Gain proposed)level=proposed.To;
            row.Gain.Display(level,editable && selected,threshold);
            var adjustment=ActiveTrim(d);
            int trim=adjustment??0;
            row.Timing.Text=$"延迟 {trim:+0;-0;0} ms";
            row.Timing.Style(trim==0?White:Soft,Blue,Edge);
            row.Timing.Enabled=editable && adjustment.HasValue;
        }
    }
    async Task Discover(bool manual)
    {
        if(scanning || busy || testing) return;
        scanning=true;failed=null;UpdateUi();
        try {
            var devices=await Task.Run(MiPlay.Discover);
            if(IsDisposed || closing) return;
            foreach(var d in Selected.Where(d=>joined.Contains(d.Id))) {
                devices.RemoveAll(x=>x.Id==d.Id);
                devices.Add(d);
            }
            destinations=devices.OrderBy(d=>d.Room).ThenBy(d=>d.Name).ThenBy(d=>d.Id).ToList();
            RoomSelection.Match(config,destinations);
            config.Save();DisplayList();
            if(destinations.Count==0 && manual)failed="未发现设备，请确认电脑与音箱在同一局域网。";
        } catch(Exception ex) {failed=Nice(ex);}
        finally {scanning=false;if(!IsDisposed)UpdateUi();}
    }


    void UpdateUi()
    {
        bool live=session!=null && !busy;
        bool available=!busy && !testing && !scanning && !closing;
        bool ready=available && Online;
        int playing=reports.Values.Count(x=>x.Streaming);
        refresh.Enabled=available;
        guardButton.Enabled=!busy;
        preferences?.RefreshAvailability();
        refresh.Text=scanning?"搜索中…":"重新搜索";
        deviceText.Text=scanning?"正在搜索局域网设备…":lines.Count==0?"未找到可用的妙播设备":
            live?$"正在播放 {playing} / {joined.Count} 台   ·   可随时勾选或移除":$"已选 {Selected.Count} 台   ·   在线 {destinations.Count} 台   ·   可多选";
        route.Text=config.Virtual
            ? cableDevice==null?"虚拟声卡不可用，请在设置中安装或选择自动":$"{CableName}   ·   仅音箱出声"
            : current?.IsCable==true?"系统回环   ·   当前默认设备是虚拟声卡"
            : "系统回环   ·   电脑也会出声";
        if(live)UpdateVolumeLabel();
        string verb=busy?closing?"正在退出…":session==null?"正在连接…":"正在停止…":live?"停止投送":"开始投送";
        status.Text=busy?"处理中":live?(playing>0?$"●   {playing} 台播放中":"正在连接"):scanning?"搜索设备":Online?"设备就绪":"未连接";
        status.ForeColor=live && playing>0?Green:Secondary;
        cast.Text=verb;
        cast.Style(live?White:Blue,live?Danger:White,live?Edge:Blue);
        cast.Enabled=available && (live || (ready && (config.Virtual?cableDevice!=null:current!=null)));
        test.Text=testing?"播放中…":"测试音";
        test.Enabled=ready;
        delay.Enabled=preset.Enabled=!busy && !testing;
        if(!live)DisplayPreset();
        if(!live){levelText.Text="等待投送";meter.Signal=0;meter.Invalidate();}
        tray.Text=live?$"窝爱听·Link · {playing} 台播放中":"窝爱听·Link · 未连接";
        info.ForeColor=failed==null?Secondary:Danger;
        info.Text=failed??(testing?"正在发送三声提示音…":busy?"正在更新音箱连接…":live?(config.CloseToTray?"关闭窗口后继续投送。可在系统托盘停止或退出。":"关闭主窗口将停止电脑投送并退出。"):
            config.Virtual?config.Follow?$"按 Win + Ctrl + V 选择「{CableName}」即可开始投送。":"选择房间后点击「开始投送」，停止时恢复电脑输出。":"全局投送包含系统提示音。测试音只发送三声提示音。");
        RenderLevels();
    }
    async Task Network()
    {
        var members=Available;
        if(busy || session!=null || !Online || scanning) {
            MessageBox.Show(this,"请先停止投送，勾选已发现的音箱。","音箱回连");return;
        }
        busy=true;UpdateUi();
        bool ok=false;
        try{ok=await UpdateFirewall(members,[]);}
        finally {busy=false;UpdateUi();if(ok)info.Text="防火墙规则已更新。现在可以开始投送。";if(closing)ExitApp();}
    }

    async Task Toggle()
    {
        if(busy || testing) return;
        if(session!=null) await Disconnect();
        else await Connect();
    }
    static string Nice(Exception ex)
    {
        if(ex is Win32Exception w && w.NativeErrorCode==1223) return "已取消管理员授权。";
        if(ex.Message.Contains("timeout: reverse") || ex.Message.Contains("RTSP"))
            return "家庭屏回连超时。请在设置 → 高级设置中修复音箱连接，然后重试。";
        if(ex.Message.Contains("no receiver")||ex.Message.Contains("reset by peer"))
            return "未能连接音箱，请停止其他投送并重新搜索。";
        return ex.Message.Length>105?ex.Message[..104]+"…":ex.Message;
    }
    async Task Connect(bool tone=false)
    {
        var chosen=Available;
        if(!Online || session!=null || busy || scanning || suspending) return;
        busy=true;failed=null; UpdateUi();
        Streamer? pending=null;
        try {
            if(!await CoordinateStart(tone)){
                RestoreOutput();
                return;
            }
            var missing=SpeakerFirewall.Check(chosen).Where(id=>!askedRules.Contains(id)).ToArray();
            if(missing.Length>0 && !closing)await UpdateFirewall(chosen,missing);
            if(closing)return;
            Observe();
            var dest=config.Virtual?cableDevice:current;
            if(!tone && dest==null) throw new InvalidOperationException("所选输出不可用，请重新选择。");
            // Do not forward any unrelated audio during an isolated test.
            mixer.Clear();
            mixer.Incoming.Tune(config.Delay);
            pending=new Streamer(tone?null:dest?.Id,config.Delay,mixer:tone?null:mixer);
            foreach(var d in chosen) pending.Adjust(d.Id,config.Trim(d));
            var report=await pending.Connect(chosen.Select(s=>s.Id).ToArray(),config.Delay);
            if(!report.Receivers.Any(r=>r.Streaming)) throw new InvalidOperationException("音箱尚未就绪，请停止其他投送后重试。");
            if(!tone && config.Virtual){
                config.Route(dest!);
                if(Devices.Default()?.Id!=dest!.Id) throw new InvalidOperationException("Windows 未能选择虚拟声卡。");
            }
            if(!tone && !config.Virtual && Devices.Default()?.Id!=dest?.Id)
                throw new InvalidOperationException("连接时默认输出已更改，请重新开始投送。");
            session=pending;pending=null;
            joined.Clear();applied.Clear();reports.Clear();health.Clear();
            foreach(var d in chosen) joined.Add(d.Id);
            mix=new(config.Master is int m?SafeRestore(null,m):null,config.GroupOrigin);
            delayTicks=0;emptyTicks=0;
            lastDevice=dest?.Id;
            ShowStats(report);
            if(!tone && dest!=null)StartSystemVolume(dest.Id,session);
        } catch(Exception ex) {
            StopSystemVolume();
            failed=Nice(ex);
            pending??=session;
            session=null;joined.Clear();applied.Clear();reports.Clear();
            if(pending!=null) await Task.Run(pending.Dispose);
            RestoreOutput();
            if(!Visible) tray.ShowBalloonTip(5000,"投送未能开始",failed,ToolTipIcon.Warning);
        } finally {
            busy=false;UpdateUi();
            if(closing && !testing) ExitApp();
        }
    }
    void RestoreOutput()
    {
        try { config.Restore();Observe(); lastDevice=current?.Id; }
        catch { failed="请按 Win + Ctrl + V 切回原来的电脑扬声器。"; }
    }
    async Task Disconnect(string? error=null)
    {
        if(session==null || busy) return;
        FlushLevels();
        busy=true;failed=error;UpdateUi();
        var old=session;
        bool endRelay=feeding || relayWindow.Session!="";
        TraceRoute($"stop relay={feeding} error={error!=null} closing={closing}");
        relayWindow.Clear();
        health.Clear();
        feeding=false;phoneStartedHost=false;
        session=null;joined.Clear();applied.Clear();reports.Clear();
        try { await Task.Run(old.Dispose); }
        catch(Exception ex) {failed=Nice(ex);}
        finally {
            StopSystemVolume();
            RestoreOutput();busy=false;UpdateUi();
            if(endRelay && link.Online) {
                link.Send(new{op="endRelay"});
                if(closing)await Task.Delay(200);
            }
            if(!Visible && failed!=null) tray.ShowBalloonTip(4500,"已停止投送",failed,ToolTipIcon.Info);
            if(closing && !testing) ExitApp();
        }
    }
    async Task Chimes()
    {
        if(busy || testing || !Online) return;
        testing=true;
        bool once=session==null;
        try {
            if(once) await Connect(true);
            if(session!=null) {
                UpdateUi();
                if(once) await Task.Delay(900);
                await session.TestSound();
                await Task.Delay(config.Delay+Math.Max(0,Available.Select(config.Trim).DefaultIfEmpty().Max())+700);
            }
        } catch(Exception ex){failed=Nice(ex);}
        finally {
            if(once && session!=null) await Disconnect(failed);
            testing=false;UpdateUi();
            if(closing) ExitApp();
        }
    }



    void ShowStats(Report report)
    {
        if(session==null) return;
        var before=reports.Values.Count(x=>x.Streaming);
        reports.Clear();
        foreach(var r in report.Receivers.Where(x=>joined.Contains(x.Ip))) {
            if(!health.TryGetValue(r.Ip,out var monitor))health[r.Ip]=monitor=new();
            var status=monitor.Observe(r,Environment.TickCount64);
            if(status!=Ownership.Normal)
                TraceRoute($"seize status={status} pcFrames={r.Written} timers={r.Timers} acks={r.Acks} relay={feeding} phoneDirect={Phone.Yes("direct")} peer={link.Online}");
            if(status==Ownership.Released) {
                health.Remove(r.Ip);
                if(joined.Count<=1) throw new InvalidOperationException("音箱通知接管且传输中断，已停投。请确认音箱空闲后重新选择。");
                session.Leave(r.Ip);
                joined.Remove(r.Ip);
                applied.Remove(r.Ip);
                config.Select(Selected.Where(s=>s.Id!=r.Ip));
                config.Save();DisplayList();
                failed="有一台音箱已被其他播放接管，其他房间继续播放。";
                continue;
            }
            reports[r.Ip]=r;
            if(r.Streaming && (!applied.TryGetValue(r.Ip,out var generation) || generation!=r.Reconnects)){
                applied[r.Ip]=r.Reconnects;
                var speaker=Selected.Find(s=>s.Id==r.Ip);
                if(!testing && speaker!=null && (config.SavedLevel(speaker)??config.Master) is int desired) {
                    int level=SafeRestore(speaker,desired);
                    if(r.Volume!=level) mix.Expect(r.Ip,session.Volume(r.Ip,level,authorizedHigh.Contains(r.Ip)));
                }
            }
        }
        var playing=reports.Values.Where(r=>r.Streaming).ToArray();
        if(playing.Length==0 && reports.Count>0 && reports.Values.All(r=>r.Phase=="failed"))
            throw new InvalidOperationException("所有音箱均已断开，请在高级设置中修复音箱连接。");
        if(before!=playing.Length) UpdateUi();else RenderLevels();
        ObservePlayback(playing,report);
        levelText.Text=$"48 kHz   ·   AAC   ·   {(session.Level>.0003?"有声音":"静音")}";
        if(!testing && failed==null) {
            info.Text=playing.Length<joined.Count
                ? $"播放中 {playing.Length}/{joined.Count} 台。如新设备无法加入，请在设置 → 高级设置中修复音箱连接。"
                : $"已发送 {playing.Select(x=>x.Written).DefaultIfEmpty().Max():N0} 帧    ·    计时请求 {playing.Sum(x=>x.Timers):N0}    ·    重连 {playing.Sum(x=>x.Reconnects)}";
        }
        emptyTicks=playing.Length>0 && playing.All(r=>r.Written==0)?emptyTicks+1:0;
        if(emptyTicks>18) throw new InvalidOperationException("没有音频送达，请检查网络并重新连接。");
    }
    async void Tick()
    {
        if(stop.WaitOne(0)) { ExitApp();return; }
        if(open.WaitOne(0)) ShowApp();
        LinkTick();
        if(busy || closing || !started || volumeDialog) return;
        try {
            tick++;
            if(session!=null) {
                meter.Signal=session.Level;
                meter.Invalidate();
                if(delayTicks>0 && --delayTicks==0) {
                    mixer.Incoming.Tune(config.Delay);
                    session.Delay(config.Delay);
                    Share();
                }
                if(tick%5==0 && !readingStats) _=RefreshStats(session);
            }
            if(testing || scanning || readingDevices || tick%5!=0) return;
            // Core Audio enumeration may wait on a third-party driver. Only
            // publish the result if it still belongs to this playback session.
            var active=session;
            var prior=current;
            readingDevices=true;
            (Endpoint? Output,Endpoint? Cable) endpoints;
            try { endpoints=await Task.Run(()=>(Devices.Default(),Devices.Cable())); }
            catch when (closing || busy || IsDisposed || session!=active || current!=prior){ return; }
            finally { readingDevices=false; }
            if(closing || busy || IsDisposed || session!=active || testing || scanning || current!=prior)return;
            var oldVirtual=cableDevice;
            ApplyEndpoints(endpoints.Output,endpoints.Cable);
            if(oldVirtual?.Id!=cableDevice?.Id) UpdateUi();
            if(lastDevice==current?.Id) return;
            lastDevice=current?.Id;
            if(session!=null) {
                if(config.Virtual) _=Disconnect();
                else if(current!=null) _=SwitchLoop(current.Id);
                else _=Disconnect("电脑音频输出已断开。");
                return;
            }
            UpdateUi();
            if(current?.IsCable==true && config.Follow && config.Virtual && Online) {
                config.Routed=true;config.Save();_=Connect();
            }
        } catch(Exception ex) {
            if(session!=null) _=Disconnect(Nice(ex));
            else {failed=Nice(ex);UpdateUi();}
        }
    }
    async Task RefreshStats(Streamer active)
    {
        readingStats=true;
        try {
            var snapshot=await Task.Run(active.Stats);
            if(session==active && !busy && !volumeDialog && !closing && !IsDisposed) ShowStats(snapshot);
        } catch(Exception ex) {
            if(session==active && !busy && !closing) await Disconnect(Nice(ex));
        } finally {readingStats=false;}
    }
    async Task SwitchLoop(string id)
    {
        // Restart capture on a different endpoint without routing any other application individually.
        await Disconnect();
        if(!closing && !IsDisposed && current?.Id==id) await Connect();
    }
}
