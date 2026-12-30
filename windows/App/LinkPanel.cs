using System.Text.Json.Nodes;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed class LinkSettings
{
    public LinkSettings Copy()=>(LinkSettings)MemberwiseClone();
    public bool Control {get;set;}
    public bool Accept {get;set;}
    public string TrackChoice {get;set;}="auto";
    public bool SkipBooks {get;set;}=true;
    public string BtDevice {get;set;}="";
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
    public int DuckPercent {get;set;}=32;
    public bool Limit {get;set;}=true;
    public int IdleMinutes {get;set;}
    public void Normalize(){
        if(TrackChoice is not ("auto" or "phone" or "pc"))TrackChoice="auto";
        BtDevice??="";
        Pc=Math.Clamp(Pc,0,100);Phone=Math.Clamp(Phone,0,100);
        DuckPercent=Math.Clamp(DuckPercent,0,100);
        Mode=Math.Clamp(Mode,0,3);PcDelay=Math.Clamp(PcDelay,0,1000);PhoneDelay=Math.Clamp(PhoneDelay,0,1000);
        IdleMinutes=Math.Clamp(IdleMinutes,0,60);
    }
}

internal sealed partial class LinkPanel: Panel
{
    readonly MainForm owner;
    readonly LinkServer link;
    readonly LinkSettings settings;
    readonly Label summary,pairText,desc,level,remoteState,pcInput,phoneInput;
    readonly ComboBox address;
    readonly ActionButton scan,getAndroid,transportMode;
    readonly CheckBox bluetoothAuto,skipBooks;
    readonly ComboBox trackChoice;
    readonly Label trackLabel;
    static readonly string[] trackChoices=["auto","phone","pc"];
    string discoveryHint="";
    bool scanning,found,automatic,guideOpen;
    int scanEpoch;
    long nextScan;
    readonly ActionButton pair,drop;
    readonly ActionButton[] choices=new ActionButton[4];
    readonly Label[] routeCaptions=new Label[4];
    readonly Label routeHint;
    static string[] routeNames=>[Words.Get("Both"),Words.Get("PcOnly"),Words.Get("PhoneOnly"),Words.Get("Local")];
    static string[] routeDetails=>[Words.Get("RouteBoth"),Words.Get("RoutePc"),Words.Get("RoutePhone"),Words.Get("RouteLocal")];
    readonly CheckBox control,accept,duck,limit;
    readonly ComboBox mode,sources;
    readonly NumericUpDown pcDelay,mobileDelay;
    readonly Fader pc,mobile;
    readonly ActionButton[] transport;
    static string SourcePrompt=>Words.Get("SourcePrompt");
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
        var b=Add(p,new NumericUpDown{Minimum=min,Maximum=max,Increment=10,Font=Face(9.5f),TextAlign=HorizontalAlignment.Center,AccessibleName=Words.Get("Ms")},x,y,w,30);
        b.ValueChanged+=(_,_)=>{if(!binding)set((int)b.Value);};return b;
    }
    static ComboBox Choice(Control p,int x,int y,int width)=>Add(p,new ComboBox{DropDownStyle=ComboBoxStyle.DropDownList,Font=Face(9.5f)},x,y,width,29);
    internal LinkPanel(MainForm main,LinkServer server,LinkSettings options){
        SuspendLayout();
        owner=main;link=server;settings=options;
        AccessibleName=Words.Get("PhoneLink"); BackColor=Canvas;ForeColor=Primary;Font=Face();
        Size=new(ColumnDip,753);
        TextAt(this,Words.Get("PhoneLink"),22,4,204,40,true,15);
        summary=TextAt(this,"",233,8,352,32,true,10);
        summary.TextAlign=ContentAlignment.MiddleRight;
        const int cardGap=12;
        const int routesTop=49, routesHeight=171;
        const int mixerTop=routesTop+routesHeight+cardGap, mixerHeight=174;
        const int remoteTop=mixerTop+mixerHeight+cardGap, remoteHeight=120;
        const int pairTop=remoteTop+remoteHeight+cardGap;
        var a=Add(this,new Card(),22,pairTop,564,738-pairTop);
        TextAt(a,Words.Get("Permissions"),14,7,220,36,true,11);
        getAndroid=ButtonAt(a,Words.Get("GetAndroid"),359,8,190,()=>CompanionDialog.Open(owner));
        getAndroid.Name="AndroidDownload";
        getAndroid.Style(Soft,Blue,Soft);
        scan=ButtonAt(a,Words.Get("FindPhone"),16,45,94,async()=>await GuidedSearch());
        scan.Name="SearchPhone";
        address=Add(a,new ComboBox{Text=link.Address,AccessibleName=Words.Get("PhoneAddress"),Font=Face(9.6f),DropDownStyle=ComboBoxStyle.DropDown,DropDownWidth=340},117,49,234,30);
        address.Name="PhoneAddress";
        pair=ButtonAt(a,Words.Get("Pair"),358,45,94,async()=>await Pair());
        drop=ButtonAt(a,Words.Get("Unpair"),459,45,90,async()=>await Forget());
        pairText=TextAt(a,"",13,81,537,29,true,10);
        desc=TextAt(a,"",13,112,536,26,false,9);
        control=Check(a,Words.Get("PhoneRemote"),17,148,173,v=>{settings.Control=v;owner.LinkChanged();});
        accept=Check(a,Words.Get("ReceiveAudio"),190,148,168,v=>{settings.Accept=v;owner.LinkChanged();});
        var idleLabel=TextAt(a,Words.Get("IdleStop"),358,148,73,29,false,9);
        var idle=Ms(a,432,148,67,0,60,v=>{settings.IdleMinutes=v;owner.LinkChanged();});
        idle.Increment=1;idle.Value=settings.IdleMinutes;idle.AccessibleName=Words.Get("IdleMinutes");
        var minutes=TextAt(a,Words.Get("Minutes"),503,148,43,29,false,9);help.SetToolTip(idle,Words.Get("IdleTip"));
        help.SetToolTip(control,Words.Get("PhoneControlHelp"));
        var routes=Add(this,new Card(),22,routesTop,564,routesHeight);
        TextAt(routes,Words.Get("PlaybackRoute"),15,2,103,30,true,11);
        routeHint=TextAt(routes,"",121,3,429,29,false,9);
        for(int i=0;i<choices.Length;i++){
            var route=(OutputChoice)i;
            int x=15+135*i;
            var tile=ButtonAt(routes,routeNames[i],x,34,129,async()=>{
                await owner.ChooseOutput(route);
                if(!IsDisposed)RefreshState();
            });
            choices[i]=tile;
            tile.AccessibleName=routeNames[i]+" · "+routeDetails[i];
            var note=TextAt(routes,routeDetails[i],x,68,129,24,false,8.5f);
            routeCaptions[i]=note;
            note.TextAlign=ContentAlignment.MiddleCenter;
            note.Cursor=Cursors.Hand;
            note.Click+=(_,_)=>tile.PerformClick();
        }
        trackLabel=TextAt(routes,Words.Get("SpeakerTracks"),15,94,119,31,false,9.2f);
        trackLabel.Name="TrackLabel";
        // WinForms centers label text slightly below the native check-box
        // glyphs. Keep the control bounds aligned and center the ink as well.
        trackLabel.Padding=new Padding(0,0,0,2);
        trackChoice=Choice(routes,139,96,166);
        trackChoice.Name="TrackChoice";
        trackChoice.AccessibleName=Words.Get("SpeakerTracks");
        trackChoice.Items.AddRange([Words.Get("TrackAuto"),Words.Get("Phone"),Words.Get("Pc")]);
        trackChoice.SelectionChangeCommitted+=(_,_)=>{
            if(!binding && trackChoice.SelectedIndex>=0)
                owner.SetTrackOptions(trackChoices[trackChoice.SelectedIndex],settings.SkipBooks);
        };
        skipBooks=Check(routes,Words.Get("SkipBooks"),320,94,230,
            v=>owner.SetTrackOptions(settings.TrackChoice,v));
        skipBooks.Name="SkipBooks";
        foreach(Control part in new Control[]{trackLabel,trackChoice,skipBooks})
            help.SetToolTip(part,Words.Get("SpeakerTrackTip"));
        bluetoothAuto=Check(routes,Words.Get("BtAutomatic"),17,130,391,v=>{
            owner.SetBluetoothAuto(v);
            if(!IsDisposed)RefreshState();
        });
        bluetoothAuto.Name="BluetoothAuto";
        routes.Layout+=(_,_)=>AlignTrackRow();
        trackChoice.HandleCreated+=(_,_)=>AlignTrackRow();
        trackChoice.SizeChanged+=(_,_)=>AlignTrackRow();
        trackLabel.TextChanged+=(_,_)=>AlignTrackRow();
        var audioHelp=new[]{"BtCaptureHelp","BtVolumeHelp","BtRangeHelp"}
            .Select(key=>Words.Get(key).Replace("。","。\n").Replace(". ",".\n").Trim());
        help.AutoPopDelay=18000;
        help.SetToolTip(bluetoothAuto,string.Join("\n\n",audioHelp));
        transportMode=Add(routes,new ActionButton{GearLink=true,Text=Words.Get("BtSettingsButton"),
            Font=Face(9.2f),Name="TransportMode"},427,128,122,34);
        transportMode.Style(White,Blue,White);
        transportMode.Click+=(_,_)=>owner.ShowBluetooth();
        var b=Add(this,new Card(),22,mixerTop,564,mixerHeight);
        var mixerTitle=TextAt(b,Words.Get("Mixer"),14,8,103,37,true,11);
        mode=Choice(b,121,13,161);
        mode.AccessibleName=Words.Get("Conflict");
        help.SetToolTip(mode,Words.Get("PolicyHelp"));
        mode.Items.AddRange([Words.Get("AutoMode"),Words.Get("MixMode"),Words.Get("ExclusiveMode"),Words.Get("AskMode")]);
        mode.SelectionChangeCommitted+=(_,_)=>{settings.Mode=mode.SelectedIndex;owner.LinkChanged();};
        level=TextAt(b,"",289,9,257,36,false,9);
        TextAt(b,Words.Get("Pc"),15,47,83,21,true,9);
        pcInput=TextAt(b,"",15,68,85,20,false,8.5f);
        pcInput.Name="PcInputState";
        pc=Add(b,new Fader(Words.Get("PcGain"),260),101,51,260,34);
        pc.Committed+=v=>{settings.Pc=v;owner.LinkChanged();};
        TextAt(b,Words.Get("Phone"),15,92,83,21,true,9);
        phoneInput=TextAt(b,"",15,113,85,20,false,8.5f);
        phoneInput.Name="PhoneInputState";
        mobile=Add(b,new Fader(Words.Get("PhoneGain"),260),101,96,260,34);
        mobile.Committed+=v=>{settings.Phone=v;owner.LinkChanged();};
        var pcLabel=TextAt(b,Words.Get("Delay"),366,52,42,29);
        var phoneLabel=TextAt(b,Words.Get("Delay"),366,97,42,29);
        pcDelay=Ms(b,413,53,87,0,1000,v=>{settings.PcDelay=v;owner.LinkChanged();});
        mobileDelay=Ms(b,413,98,87,0,1000,v=>{settings.PhoneDelay=v;owner.LinkChanged();});
        var pcMs=TextAt(b,"ms",505,52,40,29);
        var phoneMs=TextAt(b,"ms",505,97,40,29);
        limit=Check(b,Words.Get("Limiter"),17,135,204,v=>{settings.Limit=v;owner.LinkChanged();});
        var gainMenu=new ContextMenuStrip();
        gainMenu.Items.Add(Words.Get("PcMute"),null,(_,_)=>{settings.Pc=0;owner.LinkChanged();});
        gainMenu.Items.Add(Words.Get("PcRestore"),null,(_,_)=>{settings.Pc=100;owner.LinkChanged();});
        pc.ContextMenuStrip=gainMenu;
        help.SetToolTip(pc,Words.Get("PcTip"));
        var c=Add(this,new Card(),22,remoteTop,564,remoteHeight);
        TextAt(c,Words.Get("RemotePhone"),14,7,83,31,true,11);
        remoteState=TextAt(c,"",104,7,227,31,false,9.2f);
        remoteState.Name="RemotePhoneState";
        duck=Check(c,Words.Get("Duck"),285,8,184,v=>{settings.Duck=v;owner.LinkChanged();RefreshDucking();});
        duck.Name="PhoneDucking";
        duckLevel=Add(c,new ActionButton{Font=Face(9f,true),Name="DuckPercent",CornerRadius=8,DropArrow=true},475,8,74,29);
        duckLevel.Click+=(_,_)=>ShowDuckMenu();
        duckToggle.Bind(duckLevel);
        Disposed+=(_,_)=>duckMenu?.Dispose();
        help.SetToolTip(duck,Words.Get("Duck"));
        help.SetToolTip(duckLevel,Words.Get("DuckRetain"));
        c.SizeChanged+=(_,_)=>ArrangeRemoteHeader();
        sourceTitle=TextAt(c,SourcePrompt,15,42,140,30);
        sources=Choice(c,160,41,389);
        sources.AccessibleName=SourcePrompt;
        sources.DropDownWidth=260;
        sources.SelectionChangeCommitted+=(_,_)=>{
            if(sources.Enabled && phone.Yes("singleApp") && sources.SelectedItem is DeviceOption d)
                link.Send(new{op="source",id=d.Id});
        };
        transport=[
            ButtonAt(c,Words.Get("Previous"),15,75,170,()=>SendMedia(0)),
            ButtonAt(c,Words.Get("PlayPause"),195,75,170,()=>SendMedia(1)),
            ButtonAt(c,Words.Get("Next"),375,75,170,()=>SendMedia(2))
        ];
        // The same panel becomes as wide as the desktop cards when stacked.
        // Keep edge controls pinned and give the extra width to the inputs.
        const AnchorStyles right = AnchorStyles.Top | AnchorStyles.Right;
        foreach (Control part in new Control[] { getAndroid,pair,drop,idleLabel,idle,minutes,
            skipBooks,transportMode,pcLabel,phoneLabel,pcDelay,mobileDelay,pcMs,phoneMs,duck,duckLevel })
            part.Anchor = right;
        foreach (Control part in new Control[] { address,pairText,desc,accept,
            routeHint,trackChoice,bluetoothAuto,level,pc,mobile,remoteState,sources })
            part.Anchor = right | AnchorStyles.Left;
        ChoiceRow(sourceTitle,sources,15);
        ChoiceRow(mixerTitle,mode,8,level);
        CenterRow(mixerTitle,level);
        CenterRow(pcLabel,pcDelay,pcMs);
        CenterRow(phoneLabel,mobileDelay,phoneMs);
        CenterRow(scan,address,pair,drop);
        CenterRow(control,accept,idleLabel,idle,minutes);
        CenterRow(transportMode,bluetoothAuto);
        routes.TabIndex=0;b.TabIndex=1;c.TabIndex=2;a.TabIndex=3;
        a.AccessibleName=Words.Get("PhonePermissions");
        routes.AccessibleName=Words.Get("PlaybackRoute");
        b.AccessibleName=Words.Get("Mixer");
        c.AccessibleName=Words.Get("RemotePhone");
        help.SetToolTip(pair,Words.Get("PairTip"));
        RefreshState();
        readTimer.Tick+=async(_,_)=>{
            RefreshState();
            if(Visible && owner.WindowState!=FormWindowState.Minimized && !guideOpen && !link.Online && !working && !scanning && link.Seconds==0 && !found && address.Text.Length==0 && !address.DroppedDown && !address.Focused && Environment.TickCount64>nextScan)
                await Search(true);
        };
        Disposed+=(_,_)=>{readTimer.Dispose();help.Dispose();gainMenu.Dispose();};
        ResumeLayout(true);
    }
    // A native drop-down picks its own height from its font at each DPI.
    // Center all three using their measured height in the same free band.
    void AlignTrackRow(){
        int middleTwice=routeCaptions[0].Bottom+bluetoothAuto.Top;
        int gap=LogicalToDeviceUnits(12);
        int captionWidth=trackLabel.PreferredWidth;
        int left=trackLabel.Left+captionWidth+gap;
        int width=skipBooks.Left-gap-left;
        if(width>=LogicalToDeviceUnits(90)){
            if(trackLabel.Width!=captionWidth)trackLabel.Width=captionWidth;
            if(trackChoice.Left!=left || trackChoice.Width!=width)
                trackChoice.SetBounds(left,trackChoice.Top,width,trackChoice.Height);
        }
        void Center(Control item){
            int top=(middleTwice-item.Height+1)/2;
            if(item.Top!=top)item.Top=top;
        }
        Center(trackLabel);
        Center(trackChoice);
        Center(skipBooks);
    }

    internal const int ColumnDip = 608;
    internal void ArrangeCards(int panelWidth, int inset, int cardWidth, int dpi) {
        int Dip(int n) => (int)Math.Round(n*dpi/96d);
        int margin = Dip(15);
        void Row(Control[] row, int gap) {
            // Compute both edges from the original units; repeated moves must
            // not accumulate fractional pixel errors at 125% or 150% scaling.
            int pitch = cardWidth - 2*margin + gap;
            int Edge(int i) => margin + (int)Math.Round(i*pitch/(double)row.Length);
            for (int i=0; i<row.Length; i++)
                row[i].SetBounds(Edge(i),0,Edge(i+1)-gap-Edge(i),0,BoundsSpecified.X|BoundsSpecified.Width);
        }
        SuspendLayout();
        Width = panelWidth;
        foreach (var card in Controls.OfType<Card>())
            card.SetBounds(inset,0,cardWidth,0,BoundsSpecified.X|BoundsSpecified.Width);
        summary.Width = inset + cardWidth - summary.Left;
        Row(choices,Dip(6));
        Row(routeCaptions,Dip(6));
        Row(transport,Dip(10));
        AlignTrackRow();
        ResumeLayout(true);
    }
    int renderedMediaSerial;
    void SendMedia(int index) {
        var button = transport[index];
        if (!link.Online || !phone.Yes("control") || !button.Enabled) return;
        if (link.Send(new { op="media", key=button.MediaAction, mediaSerial=renderedMediaSerial })) {
            button.FlashMediaKey();
            owner.TrackRemoteOperation("phone");
        }
    }

    void ShowMediaControls(JsonObject? peer, bool granted) {
        var status = granted ? peer.Text("mediaState") : "";
        renderedMediaSerial = granted ? peer.Number("mediaSerial") : 0;
        void Set(int index, string key, string caption) {
            var button = transport[index];
            button.Enabled = granted && status != "idle";
            string label = Words.Get(caption);
            if (button.MediaAction == key && button.AccessibleName == label) return;
            button.SetMediaAction(key, label);
            help.SetToolTip(button, label);
        }
        Set(0, "prev", "Previous");
        if (status == "playing") Set(1, "pause", "PlayerPause");
        else if (status == "paused") Set(1, "play", "PlayerPlay");
        else Set(1, "toggle", "PlayPause");
        Set(2, "next", "Next");
    }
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

    // Keep the device and status on one line. Only the middle caption
    // stretches when moving between the stacked and side-by-side layouts.
    void ArrangeRemoteHeader(bool reserveApp=false){
        if(duck.Parent is not Control card || card.IsDisposed)return;
        int Dip(int value)=>LogicalToDeviceUnits(value);
        int Measure(string value)=>TextRenderer.MeasureText(value,duck.Font,Size.Empty,
            TextFormatFlags.SingleLine|TextFormatFlags.NoPrefix).Width+Dip(23);
        int amountWidth=Dip(74);
        int amountLeft=card.ClientSize.Width-Dip(15)-amountWidth;
        int edge=amountLeft-Dip(5);
        var label=Words.Get("Duck");
        if(edge-Measure(label)-remoteState.Left<Dip(reserveApp?225:183))label=Words.Get("DuckShort");
        if(duck.Text!=label)duck.Text=label;
        duck.AccessibleName=Words.Get("Duck");
        int width=Measure(label);
        int left=edge-width;
        if(duckLevel.Left!=amountLeft || duckLevel.Width!=amountWidth || duckLevel.Top!=remoteState.Top+(remoteState.Height-duckLevel.Height)/2)
            duckLevel.SetBounds(amountLeft,remoteState.Top+(remoteState.Height-duckLevel.Height)/2,amountWidth,duckLevel.Height);
        if(left<=remoteState.Left+Dip(12))return;
        int top=remoteState.Top+(remoteState.Height-duck.Height)/2;
        if(duck.Left!=left || duck.Width!=width || duck.Top!=top)
            duck.SetBounds(left,top,width,duck.Height);
        int available=left-Dip(10)-remoteState.Left;
        if(remoteState.Width!=available)remoteState.Width=available;
    }

    // Keep the capture mode and route visible even for long Android labels.
    string CastStatus(JsonObject? state,bool direct){
        var route=direct?Words.Get("PhoneDirect"):Words.Get("Mixing");
        if(!state.Yes("singleApp"))return Words.Get("AllMedia")+route;
        var app=state.Text("source").Trim();
        if(app.Length==0 && state.Text("sourceId").Length>0)
            app=Items(state,"sources").FirstOrDefault(x=>x.Text("id")==state.Text("sourceId")).Text("name").Trim();
        if(app.Length==0)app=Words.Get("UnknownApp");
        app=app.ReplaceLineEndings(" ").Replace('\t',' ');
        string Line(string name)=>Words.Get("AppRoute", name, route);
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

    void ShowInput(Label label,string code){
        var text=InputStatus.Caption(code);
        if(label.Text==text)return;
        label.Text=text;
        label.ForeColor=code=="signal"?Green:code is "limited" or "quiet" or "stalled"?Danger:Secondary;
        help.SetToolTip(label,code=="limited"?Words.Get("InLimitedHelp"):text);
    }

    internal void RenderRemote(JsonObject? state,bool online){
        ArrangeRemoteHeader(online && state.Yes("singleApp") && (state.Yes("direct") || state.Yes("relay")));
        bool granted=online && state.Yes("control");
        bool direct=granted && state.Yes("direct");
        bool cast=direct || (granted && state.Yes("relay"));
        remoteState.Text=!online ? Words.Get("ConnectPhone")
            : !granted ? Words.Get("GrantRemote")
            : !cast ? Words.Get("RemoteConnected")
            : state.Yes("paused") || state.Yes("suspended") ? Words.Get("Suspended")
            : NetworkRecovery.Label(state.Text("networkStatus")) ?? CastStatus(state,direct);
        var offer=OfferSources(state,cast);
        sourceTitle.Visible=sources.Visible=sources.Enabled=offer;
        // Keep the summary beside the heading. Only the optional single-app
        // picker needs a second row; give its space to the keys otherwise.
        int top = (int)Math.Round((offer ? 76 : 54)*DeviceDpi/96d);
        int bottom = remoteState.Parent!.ClientSize.Height - (int)Math.Round((offer ? 11 : 15)*DeviceDpi/96d);
        foreach(var key in transport)
            if(key.Top!=top || key.Bottom!=bottom)
                key.SetBounds(0,top,0,Math.Max(1,bottom-top),BoundsSpecified.Y|BoundsSpecified.Height);
        ShowMediaControls(state, granted);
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
            summary.Text=link.Online?Words.Get("ConnectedName", link.Name):link.Paired?Words.Get("PhonePending"):link.Seconds>0?Words.Get("PhoneConfirm"):Words.Get("NotPaired");
            var details=link.Details;
            var hintKey=details?.HintKey;
            getAndroid.Visible=link.Seconds<=0 && (!link.Online || hintKey!=null);
            summary.ForeColor=link.Online?Green:Secondary;
            if (link.Online && !scanning && !address.DroppedDown)discoveryHint="";
            pair.Text=link.Paired?Words.Get("NewAddress"):Words.Get("Pair");
            pair.Enabled=!working && (!scanning || automatic) && !owner.Mixing;
            scan.Enabled=(!scanning || automatic) && !working;
            scan.Text=scanning && !automatic?Words.Get("Searching"):Words.Get("FindPhone");
            drop.Text=link.Paired?Words.Get("Unpair"):Words.Get("CleanRules");
            drop.Enabled=!working && (link.Paired || link.Address!="");
            pairText.Text=link.Seconds>0?Words.Get("EnterCode"):!string.IsNullOrEmpty(discoveryHint)?discoveryHint:link.Paired?Words.Get("PairedName", link.Name):Words.Get("PhoneSteps");
            desc.Text=link.Error!=""?link.Error:link.Online?Words.Get("ChangedAddress"):link.Paired?
                Words.Get("ReconnectHint"):
                Words.Get("PairHint");
            if(details!=null && link.Seconds<=0 && string.IsNullOrEmpty(discoveryHint)){
                if(details.Version.Length!=0)
                    pairText.Text="Android v"+details.Version+"   ·   "+pairText.Text;
                if(link.Error=="" && hintKey!=null)
                    desc.Text=Words.Get(hintKey);
            }
            desc.ForeColor=hintKey!=null && link.Error=="" ? Blue : Secondary;
            control.Checked=settings.Control;accept.Checked=settings.Accept;
            RefreshDucking();limit.Checked=settings.Limit;
            if(!mode.DroppedDown && mode.SelectedIndex!=settings.Mode)mode.SelectedIndex=settings.Mode;
            pc.Display(settings.Pc,true,null);mobile.Display(settings.Phone,true,null);
            if(!pcDelay.Focused)pcDelay.Value=settings.PcDelay;
            if(!mobileDelay.Focused)mobileDelay.Value=settings.PhoneDelay;
            ShowInput(pcInput,owner.PcInput);
            ShowInput(phoneInput,owner.PhoneInput);
            skipBooks.Checked=settings.SkipBooks;
            if(!trackChoice.DroppedDown){
                var target=owner.ResolvedTrack;
                var caption=Words.Get("TrackAuto")+(target=="" ? "" : " · "+Words.Get(target=="phone"?"Phone":"Pc"));
                if(trackChoice.Items[0]?.ToString()!=caption)trackChoice.Items[0]=caption;
                var index=Array.IndexOf(trackChoices,settings.TrackChoice);
                if(trackChoice.SelectedIndex!=index)trackChoice.SelectedIndex=index;
            }
            bluetoothAuto.Checked=link.Online && phone.Yes("btAuto");
            bluetoothAuto.Enabled=link.Online && phone.Yes("btFeature") && phone.Yes("control") &&
                settings.Control && settings.Accept && settings.Mode!=2 && !owner.OutputBusy;
            transportMode.Enabled=!owner.OutputBusy;
            var combined=owner.BtLive;
            mobile.Enabled=mobileDelay.Enabled=!combined;
            help.SetToolTip(mobile,combined?Words.Get("BtShared"):"");
            if(combined) {
                phoneInput.Text=Words.Get(owner.Phone.Text("btPath")=="active"?"BtIn":"InChecking");
                phoneInput.ForeColor=Blue;
                pcInput.Text=Words.Get("BtCombined");
            }
            level.Text=combined?Words.Get("BtSystemMix"):owner.SignalSummary;
            routeHint.Text=owner.OutputHint;
            var selected=owner.BtSwitching && owner.BtMixHandoff ? OutputChoice.Both : owner.OutputNow;
            for(int i=0;i<choices.Length;i++){
                var value=(OutputChoice)i;
                var tile=choices[i];
                bool active=selected==value;
                tile.Enabled=owner.AllowOutput(value)||active;
                tile.Text=routeNames[i];
                tile.AccessibleName=(active?Words.Get("SelectedPrefix"):"")+routeNames[i]+" · "+routeDetails[i];
                tile.Style(active?Blue:White,active?White:Blue,active?Blue:Edge);
                tile.AccessibleDescription=active?Words.Get("CurrentRoute"):routeDetails[i];
            }
            RenderRemote(phone,link.Online);
            if(combined)remoteState.Text=Words.Get("BtShared");
            if(help.GetToolTip(remoteState)!=remoteState.Text)help.SetToolTip(remoteState,remoteState.Text);
        }finally{binding=false;}
    }
    internal void LanguageChanged(Func<string,string> translate)
    {
        duckMenu?.Close();
        binding=true;
        try {
            Words.Refresh(this,translate,help);
            Words.RefreshChoices(mode,translate);
            sources.AccessibleName=SourcePrompt;
            Words.RefreshChoices(trackChoice,translate);
            AlignTrackRow();
            trackChoice.AccessibleName=Words.Get("SpeakerTracks");
            if(pc.ContextMenuStrip is { } gains)
                foreach(ToolStripItem item in gains.Items)item.Text=translate(item.Text??"");
            pc.LabelAs(Words.Get("PcGain"));
            mobile.LabelAs(Words.Get("PhoneGain"));
            discoveryHint="";
            lastSources="";
        } finally {binding=false;}
        RefreshState();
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
                    discoveryHint=Words.Get("EnterAddress");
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
                0=>Words.Get("NoDiscovery"),
                1 when address.SelectedIndex==0=>Words.Get("SelectedName", devices[0].Name, pair.Text),
                _=>Words.Get("PhoneCount", devices.Length)
            };
            if(!passive && devices.Length>1 && owner.ContainsFocus)address.DroppedDown=true;
        }catch{if(epoch==scanEpoch)discoveryHint=Words.Get("SearchFailed");}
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
            MessageBox.Show(owner,Words.Get("IpHelp"),Words.Get("CheckIp"));
            address.Focus();address.SelectAll();return;
        }
        working=true;RefreshState();
        try{
            var profile=await PhoneNetwork.Profile(local);
            if(IsDisposed || owner.Mixing)return;
            var warning=PhoneNetwork.Warning(profile);
            if(warning!=null){MessageBox.Show(owner,warning,Words.Get("CheckPcNetwork"));return;}
            if(link.Paired || link.Address!=ip){
                string hint=profile==null?Words.Get("PrivateOnly"):"";
                if(MessageBox.Show(owner,hint+Words.Get("ConnectionQuestion", ip)+
                    (link.Paired?"":Words.Get("PairGrants")),Words.Get("AllowConnection"),MessageBoxButtons.OKCancel,MessageBoxIcon.Information)!=DialogResult.OK)return;
                if(!await Task.Run(()=>Maintenance.Network(ip,true)))throw new IOException(Words.Get("NetworkRuleFailed"));
            }
            discoveryHint="";
            if(link.Paired){link.Move(ip);return;}
            do{
                link.Enroll(ip);RefreshState();
                using var guide=new PairingGuide(false,link);
                if(guide.ShowDialog(owner)!=DialogResult.Retry)break;
            }while(!link.Paired && !IsDisposed);
            if(!link.Paired)discoveryHint=Words.Get("PairEnded");
        }catch(Exception ex){MessageBox.Show(this,ex.Message,Words.Get("ConnectionSettings"));}
        finally{working=false;RefreshState();}
    }
    async Task Forget(){
        if(MessageBox.Show(this,link.Paired?Words.Get("ForgetConfirm"):Words.Get("CleanConfirm"),drop.Text,MessageBoxButtons.OKCancel)!=DialogResult.OK)return;
        working=true;
        try{link.Send(new{op="forget"});await Task.Delay(180);await owner.RevokePeer(true);}
        finally{working=false;RefreshState();}
    }
}
