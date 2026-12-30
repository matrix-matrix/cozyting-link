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
    readonly SpeakerToggle speakerToggle;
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
    readonly RouteBadge status,mobileStatus;
    readonly Label route,deviceText,levelText,info;
    readonly NumericUpDown delay;
    readonly ComboBox preset;
    readonly Label latencyDetail;
    void DisplayPreset() {
        int index=PlaybackDelay.Preset((int)delay.Value);
        if(preset.SelectedIndex!=index)preset.SelectedIndex=index;
        if(session==null)latencyDetail.Text=PhoneOwnsTiming
            ? Words.Get("PhoneDelay") : PlaybackDelay.Hint((int)delay.Value);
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
        updatePoller=new(config,typeof(MainForm).Assembly.GetName().Version!,new WindowsUpdates().CheckAsync,
            config.Save,RefreshUpdateHints);
        SuspendLayout();
        Text=Words.Get("Brand");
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
        desktop=new Panel {Size=new(618,753),Margin=Padding.Empty,AccessibleName=Words.Get("CastPc")};
        columns.Controls.Add(desktop);
        linkView=new LinkPanel(this,link,config.Link) {Margin=Padding.Empty};
        columns.Controls.Add(linkView);
        DoubleBuffered=true;
        At(desktop,new PictureBox {Image=new Icon(Icon!,64,64).ToBitmap(),SizeMode=PictureBoxSizeMode.Zoom},22,12,50,50);
        var brandTitle=TextAt(desktop,Words.Get("Brand"),80,7,188,31,16,true,Primary);
        brandTitle.Name="BrandTitle";
        updateHint=TextAt(desktop,"",274,10,253,26,9,false,Blue);
        updateHint.Name="WindowsUpdateHint";
        updateHint.Click+=(_,_)=>{if(updatePoller.Available!=null)CheckWindowsUpdate();};
        status=At(desktop,new RouteBadge{Name="ComputerRoute"},84,40,122,23);
        mobileStatus=At(desktop,new RouteBadge{Name="PhoneRoute"},214,40,122,23);
        status.Click+=(_,_)=>ShowSourceMenu(status,false);
        mobileStatus.Click+=(_,_)=>ShowSourceMenu(mobileStatus,true);
        more=Btn(desktop,Words.Get("Settings"),540,20,78,34);
        more.Click+=(_,_)=>OpenPreferences();

        var a=At(desktop,new Card(),22,74,596,410);
        TextAt(a,Words.Get("Outputs"),16,9,99,32,11,true,Primary);
        deviceText=TextAt(a,Words.Get("Finding"),116,10,254,30,9.2f,false,Muted);
        deviceText.AutoEllipsis=true;
        assignMenu=Btn(a,Words.Get("AssignMenu"),373,10,104,31,9);
        assignMenu.Visible=false;
        assignMenu.Click+=(_,_)=>ShowAssignments(assignMenu);
        refresh=Btn(a,Words.Get("Refresh"),485,10,92,31,9);
        refresh.Click+=async(_,_)=>await Discover(true);
        list=At(a,new Panel {BackColor=White,AutoScroll=true,AccessibleName=Words.Get("SpeakerList")},17,49,563,291);
        At(a,new Panel {BackColor=Edge},18,341,558,1);
        speakerToggle=At(a,new SpeakerToggle(),14,355,36,36);
        speakerToggle.Click+=(_,_)=>ChangeCastMute();
        // The old 68-DIP title extended past x=119 and covered the minus key.
        TextAt(a,Words.Get("Master"),53,353,62,41,10f,true,Primary);
        master=At(a,new Fader(Words.Get("Master"),312),119,358,312,34);
        master.Preview+=v=>RenderLevels();
        master.Committed+=v=>ChangeVolume(null,v);
        guardButton=Btn(a,Words.Get("GuardDefault"),448,356,128,34,9.3f);
        guardButton.Click+=(_,_)=>OpenPreferences(2);
        tips.SetToolTip(guardButton,Words.Get("GuardTip"));
        var b=At(desktop,new Card(),22,496,596,56);
        TextAt(b,Words.Get("PcOutput"),16,10,91,36,10.5f,true,Primary);
        route=TextAt(b,"",111,10,387,36,9.3f);
        Btn(b,Words.Get("Change"),504,11,73,34,9.2f).Click+=(_,_)=>OpenPreferences(1);
        var c=At(desktop,new Card(),22,564,596,83);
        var delayTitle=TextAt(c,Words.Get("Delay"),16,10,48,29,10,true,Primary);
        preset=At(c,new ComboBox {DropDownStyle=ComboBoxStyle.DropDownList,Font=Face(9.3f),
            AccessibleName=Words.Get("DelayPreset"),IntegralHeight=true},65,12,109,30);
        preset.Items.AddRange([Words.Get("Standard"),Words.Get("Balanced"),Words.Get("LowDelay"),Words.Get("Fastest"),Words.Get("Custom")]);
        delay=At(c,new NumericUpDown {Minimum=PlaybackDelay.Minimum,Maximum=3000,Increment=10,Value=config.Delay,
            AccessibleName=Words.Get("BufferMs"),Font=Face(10),TextAlign=HorizontalAlignment.Center},183,12,84,30);
        var delayUnit=TextAt(c,"ms",273,11,42,28);
        latencyDetail=TextAt(c,"",16,43,310,28,9,false,Muted);
        tips.SetToolTip(preset,Words.Get("DelayGuide"));
        tips.SetToolTip(delay,Words.Get("DelayWarning"));
        tips.SetToolTip(latencyDetail,Words.Get("EstimateHelp"));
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
        levelText=TextAt(c,Words.Get("Waiting"),333,10,246,29,9.3f,false,Muted);
        CenterRow(delayTitle,preset,delay,delayUnit,levelText);
        test=Btn(desktop,Words.Get("Test"),22,661,152,45,11);
        test.Click+=async(_,_)=>await Chimes();
        cast=Btn(desktop,Words.Get("Start"),186,661,432,45,11);
        cast.Click+=async(_,_)=>await Toggle();
        info=TextAt(desktop,"",21,710,598,36,9,false,Secondary);
        info.TextAlign=ContentAlignment.MiddleCenter;
        tray=new NotifyIcon {Icon=Icon,Text=Words.Get("TrayIdle"),ContextMenuStrip=menu,
#if GROUP_TEST
            Visible=false
#else
            Visible=true
#endif
        };
        tray.MouseClick+=(_,e)=>{if(e.Button==MouseButtons.Left) ShowApp();};
        ApplyGuard();
        BuildTrayMenu();
        RefreshUpdateHints();
        updateTimer.Tick+=async(_,_)=>{
            updateTimer.Interval=60_000;
            if(!closing && updater is not {IsDisposed:false})
                await updatePoller.CheckIfDue(DateTimeOffset.UtcNow);
        };
        Disposed+=(_,_)=>{updateTimer.Dispose();updatePoller.Dispose();};
        Load+=(_,_)=>FitWorkspace(StartupArea(Screen.AllScreens.OrderByDescending(s=>s.Primary)
            .Select(s=>s.WorkingArea).ToArray()));
        ResizeBegin+=(_,_)=>movingWorkspace=true;
        ResizeEnd+=(_,_)=>{movingWorkspace=false;RefreshWorkspace();};
        DpiChanged+=(_,_)=>BeginInvoke((Action)RefreshWorkspace);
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
            ScheduleUpdateCheck();
            await Discover(false);
            started=true;
            if(!Online || Available.Length!=Selected.Count)discovery.Restart(Environment.TickCount64);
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

    bool movingWorkspace, fittingWorkspace;
    Rectangle fittedWorkspace;
    int fittedDpi;
    int SideWidth => (int)Math.Round(LinkPanel.ColumnDip * DeviceDpi / 96d);

    internal Rectangle StartupArea(params Rectangle[] areas)
    {
        // Prefer the primary display if it can show both columns. In particular
        // don't let the pointer over a portrait screen decide the startup layout.
        foreach (var area in areas)
            if (!MeasureWorkspace(area).Narrow) return area;
        return areas.FirstOrDefault(a=>a.Width>=a.Height,areas[0]);
    }

    internal (Size Client, bool Narrow) MeasureWorkspace(Rectangle area)
    {
        var chrome=Size-ClientSize;
        int maxWidth=Math.Max(1,area.Width-chrome.Width);
        int maxHeight=Math.Max(1,area.Height-chrome.Height);
        int full=desktop.Width+SideWidth;
        int bar=SystemInformation.VerticalScrollBarWidth+4;
        int wideHeight=Math.Max(desktop.Height,linkView.Height);
        bool narrow=area.Width<area.Height || full+(wideHeight>maxHeight?bar:0)>maxWidth;
        int height=narrow?desktop.Height+linkView.Height:wideHeight;
        int width=(narrow?desktop.Width+list.Parent!.Left:full)+(height>maxHeight?bar:0);
        return (new Size(Math.Min(width,maxWidth),Math.Min(height,maxHeight)),narrow);
    }

    void RefreshWorkspace()
    {
        if(movingWorkspace || fittingWorkspace || IsDisposed || Disposing || !Visible ||
            WindowState!=FormWindowState.Normal)return;
        ApplyCurrentMonitor();
    }

    void ApplyCurrentMonitor()
    {
        var area=Screen.FromControl(this).WorkingArea;
        if(area!=fittedWorkspace || DeviceDpi!=fittedDpi)FitWorkspace(area);
    }

    void FitWorkspace(Rectangle area)
    {
        if(IsDisposed || Disposing || fittingWorkspace)return;
        fittingWorkspace=true;
        try {
            var (client,narrow)=MeasureWorkspace(area);
            var reference=list.Parent!;
            int inset=reference.Left;
            int panelWidth=narrow?desktop.Width+inset:SideWidth;
            int cardWidth=narrow?reference.Width:panelWidth-2*inset;
            bool center=fittedWorkspace.IsEmpty || (columns.FlowDirection==FlowDirection.TopDown)!=narrow;
            var origin=Location;
            columns.SuspendLayout();
            try {
                columns.AutoScrollPosition=Point.Empty;
                columns.FlowDirection=narrow?FlowDirection.TopDown:FlowDirection.LeftToRight;
                linkView.ArrangeCards(panelWidth,inset,cardWidth,DeviceDpi);
                ClientSize=client;
            } finally { columns.ResumeLayout(true); }
            int Position(int value,int start,int space,int extent) => center
                ? start+Math.Max(0,(space-extent)/2)
                : Math.Clamp(value,start,Math.Max(start,start+space-extent));
            fittedWorkspace=area;
            fittedDpi=DeviceDpi;
            Location=new Point(Position(origin.X,area.Left,area.Width,Width),
                Position(origin.Y,area.Top,area.Height,Height));
        } finally { fittingWorkspace=false; }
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
        StopUpdateChecks();
        timing?.Close();
        preferences?.Close();
        if(busy || testing) { status.Set(Words.Get("Pc"),Words.Get("Closing"),Secondary);FitBadges();return; }
        if(session!=null) { _=Disconnect();return; }
        finishing=true;
        Close();
    }
    void ClosingApp(object? sender,FormClosingEventArgs e)
    {
        if(finishing) return;
        if(e.CloseReason==CloseReason.WindowsShutDown){
            StopUpdateChecks();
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
        guardButton.Text=config.Protect?Words.Get("GuardOn", config.Threshold):Words.Get("GuardOff");
        guardButton.Style(config.Protect?Soft:White,config.Protect?Blue:Secondary,config.Protect?Soft:Edge);
        MiPlay.Guard(config.Protect,config.Threshold);
    }
    void SaveGuard()
    {
        authorizedHigh.Clear();
        masterAuthorized=false;
        ApplyGuard();config.Save();RenderLevels();
        info.Text=config.Protect?Words.Get("GuardThreshold", config.Threshold):Words.Get("NoGuard");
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
            line.SourceEdit+=(bit,value)=>SetSource(line.Device,bit,value);
            line.Gain.Committed+=v=>ChangeVolume(d.Id,v);
            line.Timing.Click+=(_,_)=>AdjustRoom(line.Device);
            line.RetryRequested+=()=>{
                if(!RetryMember(line.Device))info.Text=Words.Get("RetryBusy");
            };
            tips.SetToolTip(line.Pick,$"{d}\n{d.Id}");
            RefreshCaption(line);
            tips.SetToolTip(line.Timing,Words.Get("TrimHint"));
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
            if(add && Selected.Count>=MiPlay.Capacity) throw new InvalidOperationException(Words.Get("Capacity"));
            if(session!=null){
                if(relayWindow.Interrupted)relayWindow.Clear();
                ResetRecovery();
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
            RouteLanes();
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
                throw new InvalidOperationException(Words.Get("TimingChanged"));
            if(phone){
                var room=RoomSync.PhoneRoom(Phone,d.Id);
                if(room==null || !link.Send(new{op="trim",id=d.Id,v=ms}))
                    throw new InvalidOperationException(Words.Get("CheckDirect"));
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
            string names=string.Join(Words.English?", ":"、",changes.Select(g=>Selected.Find(s=>s.Id==g.Ip) is { } speaker ? DisplaySpeaker(speaker).ToString() : Words.Get("Speaker")).Take(4));
            string question=ip==null?Words.Get("MasterConfirm", target)+string.Join("\n",changes.Take(6).Select(g=>$"{Selected.Find(s=>s.Id==g.Ip)}   {g.From}% → {g.To}%")):Words.Get("DeviceConfirm", names, target);
            volumeDialog=true;
            try{
                return MessageBox.Show(this,question+Words.Get("OverLimit", config.Threshold),
                    Words.Get("GuardTitle"),MessageBoxButtons.YesNo,MessageBoxIcon.Warning,MessageBoxDefaultButton.Button2)==DialogResult.Yes;
            } finally {volumeDialog=false;}
        }
        try {
            if(fromSystem && SystemVolume.SafeTarget(target,mix,config.Protect,config.Threshold)!=target){
                target=SystemVolume.SafeTarget(target,mix,config.Protect,config.Threshold);
                tray.ShowBalloonTip(2200,Words.Get("GuardTitle"),Words.Get("ConfirmLouder"),ToolTipIcon.Info);
            }
            bool sent=mix.Apply(ip,target,config.Protect,config.Threshold,Confirm,(device,value,confirmed)=>{
                if(currentSession!=session || closing) throw new InvalidOperationException(Words.Get("Ended"));
                if(session==null || (device!="" && !joined.Contains(device))) return value;
                return session.Volume(device,value,confirmed);
            });
            if(!sent) return;
            if(ip==null) {
                config.Master=mix.Master;
                masterAuthorized=config.Protect && mix.Master>config.Threshold;
                if(!fromSystem && systemVolume!=null && mix.Master is int value){
                    try {systemVolume.Mirror(value);UpdateVolumeLabel();ShowCastMute();}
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
            if(session==null) info.Text=Words.Get("SavedVolume");
        } catch(Exception ex){failed=Nice(ex);info.Text=failed;}
        finally {
            // A burst of volume edits does not need to rebuild speaker rows,
            // connection state, delay labels or buttons on every message.
            int? limit=config.Protect?config.Threshold:null;
            bool editable=!busy && !testing && !scanning && !checkingGroup && !pendingJoin && !closing;
            master.Display(mix.Master,editable && Selected.Count>0,limit);
            foreach(var line in lines){
                if(mix.Levels.TryGetValue(line.Device.Id,out var level))
                    line.Gain.Display(level,editable && Chosen(line.Device),limit);
            }
        }
    }
    void RenderLevels()
    {
        ShowCastMute();
        if(assignMenu!=null){
            assignMenu.Visible=Independent;
            assignMenu.Enabled=!OutputBusy && !BtLive;
        }
        int? threshold=config.Protect?config.Threshold:null;
        var rooms=session!=null?Selected.Where(d=>joined.Contains(d.Id)).ToList():
            PhoneOwnsTiming?Selected.Where(HasMobile).ToList():Selected;
        mix.Load(rooms.Select(d=>{
            var r=reports.GetValueOrDefault(d.Id);
            int desired=SafeRestore(d,config.SavedLevel(d)??config.Master??35);
            return (d.Id,r is {Streaming:true,Volume:not null}?r.Volume.Value:desired);
        }));
        bool editable=!busy && !testing && !scanning && !checkingGroup && !pendingJoin && !closing;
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
            string mode=!online?Words.Get("Offline"):!selected?Words.Get("Available"):session==null?Words.Get("Selected"):r?.Streaming==true?Words.Get("Playing"):
                r?.Phase=="failed"?Words.Get("Failed"):r?.Phase=="reconnecting"?Words.Get("Retry"):Words.Get("Connecting");
            if(session==null && selected && Phone.Yes("direct") && Phone?["rooms"] is System.Text.Json.Nodes.JsonArray phoneRooms){
                var entry=phoneRooms.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(x=>x.Text("id")==d.Id);
                if(entry.Yes("on"))mode=entry.Text("phase") switch{
                    "streaming"=>Words.Get("PhoneDirect"),"error" or "failed"=>Words.Get("PhoneFailed"),
                    "reconnecting"=>Words.Get("PhoneRetry"),_=>Words.Get("PhoneConnecting")
                };
            }
            var remoteRoom=phoneOnly?RoomSync.PhoneRoom(Phone,d.Id):null;
            bool stalled=r?.RestartSuggested==true || remoteRoom.Yes("restartSuggested");
            bool retrying=r?.ReverseTimeouts>0 || remoteRoom.Number("reverseTimeouts")>0;
            bool canRetry=selected && (session!=null ? joined.Contains(d.Id) :
                remoteRoom!=null && Phone.Number("retryReceiverV")==1 && Phone.Text("muteSession").Length>0);
            row.ShowReconnect(canRetry,editable && !OutputBusy,stalled);
            if(stalled || retrying)mode=Words.Get(stalled?"RetryTimeoutLabel":"RetryRecovering");
            row.State.Text=$"{mode}  ·  {d.Id}";
            var hint=Words.Get(stalled?"RetryRestartHint":"RetryOnlyHint");
            if(tips.GetToolTip(row.Reconnect)!=hint)tips.SetToolTip(row.Reconnect,hint);
            var stateTip=stalled?hint:row.State.Text;
            if(tips.GetToolTip(row.State)!=stateTip)tips.SetToolTip(row.State,stateTip);
            row.State.ForeColor=stalled?Danger:r?.Streaming==true || mode==Words.Get("PhoneDirect")?Green:r?.Phase=="failed" || mode==Words.Get("PhoneFailed")?Danger:Muted;
            int? level=mix.Levels.TryGetValue(d.Id,out int v)?v:config.SavedLevel(d);
            if(phoneOnly && Phone?["rooms"] is System.Text.Json.Nodes.JsonArray mobile){
                var entry=mobile.OfType<System.Text.Json.Nodes.JsonObject>().FirstOrDefault(x=>x.Text("id")==d.Id);
                if(entry.Yes("on"))level=entry.Number("volume");
            }
            if(preview?.FirstOrDefault(g=>g.Ip==d.Id) is Gain proposed)level=proposed.To;
            RefreshAllocation(row,editable,online||selected);
            if (stalled || retrying) {
                row.State.Text=mode;
                row.State.ForeColor=stalled?Danger:Muted;
            } else if (canRetry && (r?.Phase=="reconnecting" || remoteRoom.Text("phase")=="reconnecting")) {
                row.State.Text=Words.Get("Retry");
                row.State.ForeColor=Muted;
            } else if (canRetry && remoteRoom!=null && remoteRoom.Text("phase")!="streaming") {
                row.State.Text=mode;
                row.State.ForeColor=Muted;
            }
            row.Gain.Display(level,editable && rooms.Contains(d),threshold);
            var adjustment=ActiveTrim(d);
            int trim=adjustment??0;
            row.Timing.Text=Words.Get("DelayValue", trim);
            row.Timing.Style(trim==0?White:Soft,Blue,Edge);
            row.Timing.Enabled=editable && adjustment.HasValue;
        }
    }
    async Task Discover(bool manual)
    {
        if(scanning || checkingGroup || pendingJoin || TransferBusy || busy || testing) return;
        discovery.Cancel();
        checkedGroup=[];
        int epoch=lanEpoch;
        scanning=true;failed=null;UpdateUi();
        try {
            var devices=(await BrowseOnce()).ToList();
            if(IsDisposed || closing || epoch!=lanEpoch || suspending) return;
            foreach(var d in Selected.Where(d=>joined.Contains(d.Id))) {
                devices.RemoveAll(x=>x.Id==d.Id);
                devices.Add(d);
            }
            InstallDiscovery(devices);
            if(session==null && Available.Length!=Selected.Count)discovery.Restart(Environment.TickCount64);
            if(destinations.Count==0 && manual)failed=Words.Get("Empty");
        } catch(Exception ex) {failed=Nice(ex);}
        finally {scanning=false;if(!IsDisposed)UpdateUi();}
    }


    void LanguageChanged(Func<string,string> translate)
    {
        Text=Words.Get("Brand");
        bool renamed=Devices.FollowLanguage();
        try { cableDevice=Devices.Cable(); } catch { renamed=false; }
        Words.Refresh(desktop,translate,tips,list);
        Words.RefreshChoices(preset,translate);
        master.LabelAs(Words.Get("Master"));
        linkView.LanguageChanged(translate);
        foreach(ToolStripItem item in menu.Items)item.Text=translate(item.Text??"");
        RefreshUpdateHints();
        if(failed!=null)failed=translate(failed);
        foreach(var line in lines){
            RefreshCaption(line);
            tips.SetToolTip(line.Timing,Words.Get("TrimHint"));
        }
        guardButton.Text=config.Protect?Words.Get("GuardOn",config.Threshold):Words.Get("GuardOff");
        DisplayPreset();
        UpdateUi();
        if(!renamed)info.Text=Words.Get("AliasPending");
    }

    // A2DP carries the phone's media mix even if the last Wi-Fi source was an isolated app.
    // Do not infer a capture scope from the empty fields sent without remote control.
    internal static string ActiveRoute(bool bluetooth,bool? singleApp){
        string path=Words.Get(bluetooth?"RouteBluetooth":"RouteWifi");
        if(!bluetooth && singleApp==null)return path;
        string mode=Words.Get(!bluetooth && singleApp==true?"RouteOneApp":"GlobalAudio");
        return mode+" · "+path;
    }

    void FitBadges(){
        int gap=(int)Math.Round(8*DeviceDpi/96d);
        int available=more.Left-status.Left-3*gap;
        int pc=Math.Min(status.IdealWidth,Math.Max(available/2,available-mobileStatus.IdealWidth));
        status.Width=Math.Max(1,pc);
        mobileStatus.SetBounds(status.Right+gap,status.Top,Math.Max(1,Math.Min(available-pc,mobileStatus.IdealWidth)),status.Height);
    }

    void ShowRouteStatus(int count){
        bool pc=session!=null && !busy && !testing;
        string? issue=pc?NetworkRecovery.Label(recovery.Status):null;
        bool ready=pc && count>0 && issue==null;
        string pcText=busy?Words.Get("Busy"):testing?Words.Get("Test"):
            issue ?? (ready?ActiveRoute(false,false):pc?Words.Get("WaitingConnection"):Words.Get("InLocal"));
        status.Set(Words.Get("Pc"),pcText,ready?Green:issue!=null?Danger:Secondary);

        bool online=link.Online && Phone!=null;
        bool direct=online && Phone.Yes("direct");
        bool blue=online && BtLive && Phone.Text("btPath")=="active";
        bool handoff=online && (btChanging || BtLive && !blue || awaitingYield || phoneRequest!=0 || pendingJoin);
        int destinations=direct && Phone?["rooms"] is System.Text.Json.Nodes.JsonArray rooms?
            rooms.OfType<System.Text.Json.Nodes.JsonObject>().Count(room=>room.Yes("on") && room.Text("phase")=="streaming"):
            ready && (blue || feeding && Phone.Yes("relay")) ? count:0;
        string? fault=direct?NetworkRecovery.Label(Phone.Text("networkStatus")):
            online && (blue || Phone.Yes("relay"))?issue:null;
        bool mobile=online && !handoff && fault==null && destinations>0;
        string text=!online?Words.Get("Disconnected"):handoff?Words.Get("BtSwitchingLed"):
            fault ?? (mobile?ActiveRoute(blue,Phone.Yes("control")?Phone.Yes("singleApp"):null):
            direct || Phone.Yes("relay")?Words.Get("WaitingConnection"):Words.Get("InLocal"));
        mobileStatus.Set(Words.Get("Phone"),text,mobile?(blue?Blue:Green):fault!=null?Danger:Secondary);
        FitBadges();
    }
    void UpdateUi()
    {
        bool live=session!=null && !busy;
        bool available=!busy && !testing && !scanning && !checkingGroup && !pendingJoin && !TransferBusy && !closing;
        bool ready=available && Online;
        int playing=reports.Values.Count(x=>x.Streaming);
        refresh.Enabled=available;
        guardButton.Enabled=!busy;
        preferences?.RefreshAvailability();
        refresh.Text=scanning?Words.Get("Searching"):Words.Get("Refresh");
        deviceText.Text=checkingGroup?Words.Get("CheckingGroup"):scanning?Words.Get("SearchingNetwork"):lines.Count==0?Words.Get("NoMiPlay"):
            live?Words.Get("PlayingCount", playing, joined.Count):Words.Get("SelectedCount", Selected.Count, destinations.Count);
        route.Text=config.Virtual
            ? cableDevice==null?Words.Get("NoVirtual"):Words.Get("SpeakersOnly", CableName)
            : current?.IsCable==true?Words.Get("LoopbackVirtual")
            : Words.Get("Loopback");
        if(live)UpdateVolumeLabel();
        string verb=busy?closing?Words.Get("Exiting"):session==null?Words.Get("ConnectingNow"):Words.Get("Stopping"):live?Words.Get("Stop"):Words.Get("Start");
        ShowRouteStatus(playing);
        cast.Text=verb;
        cast.Style(live?White:Blue,live?Danger:White,live?Edge:Blue);
        cast.Enabled=available && (live || (Selected.Count>0 && (config.Virtual?cableDevice!=null:current!=null)));
        test.Text=testing?Words.Get("PlayingAudio"):Words.Get("Test");
        test.Enabled=ready;
        delay.Enabled=preset.Enabled=!busy && !testing;
        if(!live)DisplayPreset();
        if(!live){levelText.Text=Words.Get("Waiting");meter.Signal=0;meter.Invalidate();}
        tray.Text=live ? (NetworkRecovery.Label(recovery.Status)??Words.Get("TrayActive",playing)) : Words.Get("TrayIdle");
        info.ForeColor=failed==null?Secondary:Danger;
        info.Text=failed??(testing?Words.Get("TestSending"):busy?Words.Get("UpdatingDevices"):live?(config.CloseToTray?Words.Get("KeepTray"):Words.Get("ExitOnClose")):
            config.Virtual?config.Follow?Words.Get("QuickStart", CableName):Words.Get("ManualStart"):Words.Get("AudioHint"));
        RenderLevels();
    }
    async Task Network()
    {
        var members=Available;
        if(busy || session!=null || !Online || scanning) {
            MessageBox.Show(this,Words.Get("StopFirst"),Words.Get("ReturnConnection"));return;
        }
        busy=true;UpdateUi();
        bool ok=false;
        try{ok=await UpdateFirewall(members,[]);}
        finally {busy=false;UpdateUi();if(ok)info.Text=Words.Get("RulesUpdated");if(closing)ExitApp();}
    }

    async Task Toggle()
    {
        if(busy || testing) return;
        if(session!=null) await Disconnect();
        else await Connect();
    }
    static string Nice(Exception ex)
    {
        if(ex is Win32Exception w && w.NativeErrorCode==1223) return Words.Get("AdminCancelled");
        if(ex.Message.Contains("timeout: reverse") || ex.Message.Contains("RTSP"))
            return Words.Get("Timeout");
        if(ex.Message.Contains("no receiver")||ex.Message.Contains("reset by peer"))
            return Words.Get("BusySpeaker");
        return ex.Message.Length>105?ex.Message[..104]+"…":ex.Message;
    }
    async Task Connect(bool tone=false,bool startMuted=false,
        Func<string,CancellationToken,Task>? receive=null, CancellationToken switchStop=default,
        Stopwatch? handoffTime=null,Func<bool>? handoffValid=null,Streamer? warm=null)
    {
        if(!tone && !pendingJoin && receive==null && session==null && !busy && !scanning && !testing && !suspending &&
           (Available.Length!=Selected.Count || !Online || discovery.Pending)){
            if(await PrepareGroup(Selected.Select(d=>d.Id).ToArray(),false,false)==null)return;
        }
        var chosen=Available.Where(d=>tone || pendingJoin || HasDesktop(d)).ToArray();
        if(chosen.Length==0){failed=Words.Get("SelectOnline");if(warm!=null)await Task.Run(warm.Dispose);UpdateUi();return;}
        if(!Online || session!=null || busy || scanning || checkingGroup || suspending || TransferBusy){
            if(warm!=null)await Task.Run(warm.Dispose);
            return;
        }
        busy=true;failed=null; UpdateUi();
        Streamer? pending=warm;
        try {
            if(!await CoordinateStart(tone)){
                RestoreOutput();
                return;
            }
            var missing=SpeakerFirewall.Check(chosen).Where(id=>!askedRules.Contains(id)).ToArray();
            if(missing.Length>0 && !closing)await UpdateFirewall(chosen,missing);
            if(closing)throw new OperationCanceledException();
            // The idle observer already tracks the chosen VB-CABLE endpoint.
            // Revalidate that particular device instead of enumerating all drivers.
            if(receive==null && warm==null || !config.Virtual || cableDevice==null)Observe();
            var dest=config.Virtual?cableDevice:current;
            if(!tone && dest==null) throw new InvalidOperationException(Words.Get("BadOutput"));
            // Do not forward any unrelated audio during an isolated test.
            if(warm!=null && warm.EndpointId!=dest?.Id)throw new InvalidOperationException(Words.Get("OutputChanged"));
            if(warm==null)mixer.Clear();
            mixer.Incoming.Tune(config.Delay);
            pending??=new Streamer(tone?null:dest?.Id,config.Delay,mixer:tone?null:mixer,waitForRoute:!tone);
            if(!tone)pending.Assign(SpeakerAllocation.Encode(chosen,config,pendingJoin || receive!=null ? 3:2));
            if(startMuted && !tone) pending.Silence.Set(pending.Silence.Id,true);
            foreach(var d in chosen) pending.Adjust(d.Id,config.Trim(d));
            var preparing=pending;
            async Task<Report> ConnectSelected() {
                if(handoffTime!=null)TraceRoute($"speakers starting +{handoffTime.ElapsedMilliseconds}ms");
                var connected=await preparing.Connect(chosen.Select(s=>s.Id).ToArray(),config.Delay);
                if(handoffValid!=null && !handoffValid())throw new InvalidOperationException(Words.Get("ChangedRoute"));
                if(!connected.Receivers.Any(r=>r.Streaming))throw new InvalidOperationException(Words.Get("NotReady"));
                if(handoffValid!=null && !chosen.All(d=>connected.Receivers.Any(r=>r.Ip==d.Id && r.Streaming)))
                    throw new InvalidOperationException(Words.Get("GroupNotReady"));
                if(handoffTime!=null)TraceRoute($"speakers ready +{handoffTime.ElapsedMilliseconds}ms");
                return connected;
            }
            void RouteDesktop(){
                if(tone)return;
                if(config.Virtual){
                    if(receive!=null || warm!=null)config.RouteForHandoff(dest!,current);
                    else config.Route(dest!);
                }
                if(Devices.OutputId()!=dest!.Id)
                    throw new InvalidOperationException(Words.Get(config.Virtual?"SwitchFailed":"OutputChanged"));
            }
            Report report;
            if(warm!=null){
                var opening=ConnectSelected();
                try{RouteDesktop();}
                catch{try{await opening;}catch{}throw;}
                report=await opening;
            }else if(receive==null){
                report=await ConnectSelected();
                RouteDesktop();
            }else{
                switchStop.ThrowIfCancellationRequested();
                report=await BluetoothHandoff.Join(ConnectSelected,async token=>{
                    RouteDesktop();
                    await receive(dest!.Id,token);
                },switchStop);
                if(!bt.Open || btInput==null || Devices.OutputId()!=dest!.Id ||
                    !BtPermitted || !BtBound || !BtPreferred)
                    throw new InvalidOperationException(Words.Get("BtFailed"));
            }
            if(handoffTime!=null)TraceRoute($"handoff routes verified +{handoffTime.ElapsedMilliseconds}ms");
            if(!tone)pending.Verify([]);
            session=pending;pending=null;
            joined.Clear();applied.Clear();reports.Clear();health.Clear();
            foreach(var d in chosen) joined.Add(d.Id);
            mix=new(config.Master is int m?SafeRestore(null,m):null,config.GroupOrigin);
            delayTicks=0;emptyTicks=0;
            lastDevice=dest?.Id;
            ShowStats(report);
            if(handoffTime!=null)TraceRoute($"handoff levels ready +{handoffTime.ElapsedMilliseconds}ms");
            if(!tone && dest!=null) {
                StartSystemVolume(dest.Id,session);
                session.RouteReady();
                if(handoffTime!=null)TraceRoute($"handoff stream ready +{handoffTime.ElapsedMilliseconds}ms");
            }
        } catch(Exception ex) {
            if(receive!=null){CloseInput();bt.Dispose();}
            StopSystemVolume();
            failed=Nice(ex);
            pending??=session;
            sourceCycles.Clear();screenCycle=null;session=null;joined.Clear();applied.Clear();reports.Clear();
            if(pending!=null) await Task.Run(pending.Dispose);
            RestoreOutput();
            if(!Visible) tray.ShowBalloonTip(5000,Words.Get("CannotCast"),failed,ToolTipIcon.Warning);
        } finally {
            busy=false;UpdateUi();
            if(closing && !testing) ExitApp();
        }
    }
    void RestoreOutput()
    {
        try { config.Restore();Observe(); lastDevice=current?.Id; }
        catch { failed=Words.Get("SwitchBack"); }
    }
    async Task Disconnect(string? error=null,Action? afterRelease=null)
    {
        if(session==null || busy) return;
        FlushLevels();
        busy=true;failed=error;UpdateUi();
        if(BtLive || btAttempt!=null)await EndBluetooth();
        ResetRecovery();
        var old=session;
        bool endRelay=feeding || relayWindow.Session!="";
        TraceRoute($"stop relay={feeding} error={error!=null} closing={closing}");
        relayWindow.Clear();
        health.Clear();
        feeding=false;phoneStartedHost=false;
        sourceCycles.Clear();screenCycle=null;session=null;joined.Clear();applied.Clear();reports.Clear();
        try { await Task.Run(old.Dispose); }
        catch(Exception ex) {failed=Nice(ex);}
        finally {
            afterRelease?.Invoke();
            StopSystemVolume();
            RestoreOutput();busy=false;UpdateUi();
            if(endRelay && link.Online) {
                link.Send(new{op="endRelay"});
                if(closing)await Task.Delay(200);
            }
            if(!Visible && failed!=null) tray.ShowBalloonTip(4500,Words.Get("Stopped"),failed,ToolTipIcon.Info);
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
        if(!testing && !busy && !volumeDialog)
            UpdateReceiverLabels(report.Receivers.Where(r=>r.Streaming && joined.Contains(r.Ip))
                .Select(r=>new Speaker(r.Ip,r.MiName,r.RoomName,DeviceKey:r.DeviceKey)), live:true);
        var before=reports.Values.Count(x=>x.Streaming);
        reports.Clear();
        foreach(var r in report.Receivers.Where(x=>joined.Contains(x.Ip))) {
            if(!health.TryGetValue(r.Ip,out var monitor))health[r.Ip]=monitor=new();
            var status=monitor.Observe(r,Environment.TickCount64);
            if(status!=Ownership.Normal)
                TraceRoute($"seize status={status} pcFrames={r.Written} timers={r.Timers} acks={r.Acks} relay={feeding} phoneDirect={Phone.Yes("direct")} peer={link.Online}");
            if(status==Ownership.Released) {
                health.Remove(r.Ip);
                if(joined.Count<=1) throw new InvalidOperationException(Words.Get("TakenOver"));
                session.Leave(r.Ip);
                joined.Remove(r.Ip);
                applied.Remove(r.Ip);
                config.Select(Selected.Where(s=>s.Id!=r.Ip));
                RouteLanes();
                config.Save();DisplayList();
                failed=Words.Get("OneTakenOver");
                continue;
            }
            reports[r.Ip]=r;
            if(r.Streaming && (!applied.TryGetValue(r.Ip,out var generation) || generation!=r.Reconnects)){
                bool transfer=pendingJoin && !applied.ContainsKey(r.Ip);
                applied[r.Ip]=r.Reconnects;
                var speaker=Selected.Find(s=>s.Id==r.Ip);
                if(!testing && speaker!=null && (config.SavedLevel(speaker)??config.Master) is int desired) {
                    int level=SafeRestore(speaker,desired);
                    var sent=mix.Restore(r.Ip,r.Volume,level,transfer,authorizedHigh.Contains(r.Ip),session.Volume);
                    if(transfer)TraceRoute($"handoff-level slot={Selected.IndexOf(speaker)} initial={r.Volume} saved={desired} requested={level} queued={sent?.ToString()??"unchanged"}");
                }
            }
        }
        var playing=reports.Values.Where(r=>r.Streaming).ToArray();
        if(playing.Length==0 && reports.Count>0 && reports.Values.All(r=>r.Error=="taken_over"))
            throw new InvalidOperationException(Words.Get("TakenOver"));
        CheckRoutes(playing.Length);
        if(session==null || busy)return;
        if(before!=playing.Length) UpdateUi();else RenderLevels();
        // RoomMix filters delayed samples from our own slider edits. Commit
        // a changed physical level only after it passed that same filter.
        // Never apply it as a change to the group master or any other room.
        if(!testing && !master.Editing && !lines.Any(row=>row.Gain.Editing)){
            bool changed=false;
            foreach(var r in playing){
                if(r.Volume is not int level || !mix.Levels.TryGetValue(r.Ip,out var currentLevel) ||
                    currentLevel!=level || Selected.Find(s=>s.Id==r.Ip) is not { } device ||
                    config.SavedLevel(device)==level) continue;
                TraceRoute($"speaker-level slot={Selected.IndexOf(device)} prior={config.SavedLevel(device)} report={level}");
                config.SaveLevel(device,level);
                authorizedHigh.Remove(device.Id);
                changed=true;
            }
            if(changed) {
                config.GroupOrigin=mix.Origin;
                queuedLevelChanges++;
                persistLevels.Stop();
                persistLevels.Start();
                Share();
            }
        }
        ObservePlayback(playing,report);
        levelText.Text=Words.Get("StreamInfo", (session.Level>.0003?Words.Get("Signal"):Words.Get("Quiet")));
        if(!testing && failed==null) {
            var blocked=Selected.FirstOrDefault(d=>reports.GetValueOrDefault(d.Id)?.RestartSuggested==true);
            info.Text=blocked!=null ? Words.Get("RetryRestartDevice",DisplaySpeaker(blocked)) : playing.Length<joined.Count
                ? Words.Get("SomeMissing", playing.Length, joined.Count)
                : Words.Get("Counters", playing.Select(x=>x.Written).DefaultIfEmpty().Max(), playing.Sum(x=>x.Timers), playing.Sum(x=>x.Reconnects));
        }
        emptyTicks=playing.Length>0 && playing.All(r=>r.Written==0)?emptyTicks+1:0;
        if(emptyTicks>18) throw new InvalidOperationException(Words.Get("NoAudio"));
    }
    async void Tick()
    {
        if(stop.WaitOne(0)) { ExitApp();return; }
        if(open.WaitOne(0)) ShowApp();
        // Also cover keyboard monitor moves, topology changes and restoring
        // from the tray. Equal-DPI monitors don't raise DpiChanged.
        if(!closing && linkClock%4==0)RefreshWorkspace();
        LinkTick();
        SampleIncident(Environment.TickCount64);
        if(discovery.Pending && !automaticBrowse)_=BrowseIdle();
        else if(Visible && WindowState!=FormWindowState.Minimized)_=RefreshIdleLabels();
        if(!closing)ShowRouteStatus(reports.Values.Count(x=>x.Streaming));
        if(busy || closing || !started || volumeDialog) return;
        try {
            tick++;
            if(session!=null) {
                PollScreenKey(session);
                meter.Signal=session.Level;
                meter.Invalidate();
                if(delayTicks>0 && --delayTicks==0) {
                    mixer.Incoming.Tune(config.Delay);
                    session.Delay(config.Delay);
                    Share();
                }
                if(tick%5==0 && !readingStats) _=RefreshStats(session);
            }
            if(testing || scanning || checkingGroup || pendingJoin || TransferBusy || readingDevices || tick%5!=0) return;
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
                else _=Disconnect(Words.Get("AudioDisconnected"));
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
