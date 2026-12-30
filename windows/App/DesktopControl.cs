using System.Runtime.InteropServices;
using System.Text.Json.Nodes;
using Microsoft.Win32;
namespace CozyTing;

internal sealed partial class MainForm
{
    readonly LinkServer link=new();
    internal JsonObject? Phone {get;private set;}
    internal bool Mixing=>feeding;
    readonly AudioMix mixer=new();
    bool feeding {get=>mixer.Enabled;set{
        mixer.Enabled=value;
        if(!value){link.ClearRepairs();mixer.Clear();}
        if(session!=null && !busy && !closing && !testing){
            if(!value && !relayWindow.Interrupted && !pendingJoin && !btChanging) {
                try{ReconcileOutputs(2);}catch(Exception ex){failed=Nice(ex);RouteLanes();}
            }else RouteLanes();
        }
    }}
    bool pendingJoin;
    bool phoneStartedHost,awaitingYield;
    long inviteExpiry;
    long idleSince;
    bool suspending;
    int linkClock;
    internal string SignalSummary=>feeding && link.Slow ? Words.Get("PeerBuffering") : PhoneInterrupted ? Words.Get("PhoneStall") : feeding?Words.Get("PhoneBuffer", mixer.Incoming.Buffered, (mixer.PhonePeak>.0005f?Words.Get("Signal"):Words.Get("Quiet"))):link.Online?Words.Get("WaitMix"):Words.Get("NoPhone");
    [DllImport("user32.dll")] static extern IntPtr SendMessageTimeout(IntPtr wnd,int msg,IntPtr wp,IntPtr lp,uint flags,uint timeout,out IntPtr result);
    [DllImport("user32.dll")] static extern IntPtr GetShellWindow();
    static void MediaKey(string action){
        var command=action switch{"prev"=>12,"next"=>11,"toggle"=>14,"pause"=>47,_=>0};
        if(command!=0) SendMessageTimeout(GetShellWindow(),0x0319,GetShellWindow(),(IntPtr)(command<<16),2,650,out _);
    }
    void OnUi(Action call){
        try{if(IsHandleCreated && !IsDisposed)BeginInvoke((Action)(()=>{if(!IsDisposed)call();}));}
        catch(InvalidOperationException){}
    }
    void InitializeLink(){
        System.Net.NetworkInformation.NetworkChange.NetworkAddressChanged+=NetworkChanged;
        System.Net.NetworkInformation.NetworkChange.NetworkAvailabilityChanged+=NetworkChanged;
        SystemEvents.PowerModeChanged+=PowerEvent;
        mixer.Set(config.Link);
        link.RepairEnabled=()=>feeding;
        link.MixerWaiting=()=>mixer.Incoming.Waiting;
        link.AudioDeadline=()=>mixer.Incoming.DeadlineMs;
        mixer.Incoming.PullRepair=link.PullRepair;
        link.Diagnostic+=reason=>OnUi(()=>{
            TraceRoute("link "+reason);
            if((feeding || pendingJoin) && (reason.StartsWith("rx=") || reason.StartsWith("tx=") || reason.StartsWith("transport ")))
                MarkIncident(reason);
        });
        link.Pcm+=data=>{if(feeding || incomingSession!="")mixer.Incoming.Push(data);};
        link.Message+=msg=>{
            var received=Environment.TickCount64;
            OnUi(()=>{
                if(msg.Text("op")!="volume"){Receive(msg);return;}
                var start=Environment.TickCount64;
                Receive(msg);
                volumeWaitMax=Math.Max(volumeWaitMax,start-received);
                volumeWorkMax=Math.Max(volumeWorkMax,Environment.TickCount64-start);
            });
        };
        // First pairing only. Reconnect, resume and IP changes must not reset
        // permissions later disabled by the user.
        link.NewPairing+=()=>OnUi(()=>{
            if(!link.Paired)return;
            config.Link.BtDevice="";
            config.Link.EnablePairedControls();
            LinkChanged();
        });
        link.Connection+=connected=>OnUi(()=>{
            CancelStage(false);
            ++peerEpoch;phoneGroup="";checkedGroup=[];
            if(!connected){
                ResetBluetooth();
                btAllowAddress=false;btIssue="";
                lastVolumeEdit=0;phoneVolumeEdit=0;duckAck=0;shared.Reset();Phone=null;awaitingYield=false;requestedOutput=null;
                ClearRemote();
                SyncTiming();
                routeMessage="";
                // A phone leaving Wi-Fi must not stop ongoing PC playback.
                if(feeding || pendingJoin){
                    relayWindow.Lost(Environment.TickCount64,joined);
                    TraceRoute("relay-link-lost");
                    feeding=false;
                }
            }
            linkView.RefreshState();
            Share();
        });
        link.Restore();
    }
    void CloseLink(){
        CancelStage(false);
        System.Net.NetworkInformation.NetworkChange.NetworkAddressChanged-=NetworkChanged;
        System.Net.NetworkInformation.NetworkChange.NetworkAvailabilityChanged-=NetworkChanged;
        SystemEvents.PowerModeChanged-=PowerEvent;
        ResetBluetooth();
        link.Dispose();
    }
    void PowerEvent(object sender,PowerModeChangedEventArgs e){
        if(e.Mode==PowerModes.Suspend)OnUi(()=>{
            suspending=true;
            ChangedLan();
            if(feeding)link.Send(new{op="suspending"});
            if(session!=null && !busy)_=Disconnect();
        });
        if(e.Mode==PowerModes.Resume)OnUi(()=>{suspending=false;ChangedLan();});
    }
    async Task<bool> CoordinateStart(bool tone){
        if(pendingJoin || !link.Online)return true;
        if(Phone==null) {
            for(int i=0;i<12 && link.Online && Phone==null;i++)await Task.Delay(110);
            if(link.Online && Phone==null){failed=Words.Get("PhoneSync");return false;}
        }
        if(!Phone.Yes("direct"))return true;
        if(tone || !Phone.Yes("control") || !config.Link.Control) {
            failed=Words.Get("RemoteNeeded");return false;
        }
        bool allowMix=config.Link.Accept && config.Link.Mode!=2;
        if(config.Link.Mode==1 && allowMix){InvitePhone();failed=Words.Get("MixRequested");return false;}
        ShowApp();
        if(config.Link.Mode==0 && allowMix) {
            var pick=MessageBox.Show(this,Words.Get("AskMix"),
                Words.Get("CastOptions"),MessageBoxButtons.YesNoCancel,MessageBoxIcon.Question,MessageBoxDefaultButton.Button3);
            if(pick==DialogResult.Cancel)return false;
            if(pick==DialogResult.Yes){InvitePhone();failed=Words.Get("ConfirmInvite");return false;}
        }else if(config.Link.Mode==3 && allowMix){
            var pick=MessageBox.Show(this,Words.Get("AskTakeover"),Words.Get("ManualChoice"),
                MessageBoxButtons.YesNoCancel,MessageBoxIcon.Question,MessageBoxDefaultButton.Button3);
            if(pick==DialogResult.Cancel){OpenLink();return false;}
            if(pick==DialogResult.Yes){InvitePhone();return false;}
        }else if(MessageBox.Show(this,Words.Get("ConfirmExclusive"),Words.Get("Exclusive"),MessageBoxButtons.OKCancel,
            MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)!=DialogResult.OK)return false;
        awaitingYield=true; inviteExpiry=Environment.TickCount64+10000;
        link.Send(new{op="yield"});failed=Words.Get("WaitHandoff");
        return false;
    }
    void OpenLink(){
        ShowApp();
        linkView.FocusSection(columns);
    }
    int duckAck;
    long lastDuckShare;
    bool duckPreviewPending;
    internal void ChangeDuckPercent(int value,bool commit,int edit=0){
        if(BtLive || value is <0 or >100)return;
        if(edit>0)duckAck=edit;
        var now=Environment.TickCount64;
        if(config.Link.DuckPercent!=value){
            config.Link.DuckPercent=value;
            mixer.Set(config.Link);
            // Use the existing delayed, exit-flushed settings save. No file
            // write or reconfiguration of the stream on the mixer thread.
            queuedLevelChanges++;
            persistLevels.Stop();persistLevels.Start();
        }
        linkView?.RefreshDucking();
        duckPreviewPending=true;
        if(commit || now-lastDuckShare>=45)PublishDucking(now);
    }
    void PublishDucking(long now){
        lastDuckShare=now;
        duckPreviewPending=false;
        Share();
    }
    internal void LinkChanged(){
        config.Link.Normalize();config.Save();mixer.Set(config.Link);
        if(!config.Link.Control || !config.Link.Accept || config.Link.Mode==2){
            if(BtLive || btAttempt!=null)_=EndBluetooth();
            relayWindow.Clear();
            if(feeding){link.Send(new{op="endRelay"});feeding=false;phoneStartedHost=false;}
        }
        Share();
    }
    void LinkTick(){
        if(duckPreviewPending)PublishDucking(Environment.TickCount64);
        if(transferTicket is {} t && Environment.TickCount64-t.Started>=12000)CancelStage();
        RouteTick();
        BluetoothTick();
        TrackPreview();
        PreviewPlayer();
        if(awaitingYield && inviteExpiry<Environment.TickCount64){
            awaitingYield=false;failed=Words.Get("HandoffCancelled");UpdateUi();
        }
        if(session!=null && !busy && !testing && recovery.Status=="" && config.Link.IdleMinutes>0 && mixer.PcPeak<.0004 && mixer.PhonePeak<.0004){
            if(idleSince==0)idleSince=Environment.TickCount64;
            else if(Environment.TickCount64-idleSince>config.Link.IdleMinutes*60000L){
                if(feeding)link.Send(new{op="idle"});
                feeding=false;idleSince=0;_=Disconnect();
            }
        }else idleSince=0;
        if(++linkClock%5==0 && link.MayRefresh) Share();
    }
    int lastVolumeEdit,phoneVolumeEdit,volumeSnapshot;
    long lastPhoneEdit;
    internal void AdjustPhone(string id,int value){
        if(!Phone.Yes("direct") || !Phone.Yes("control") || !config.Link.Control)return;
        lastPhoneEdit=Environment.TickCount64;
        if(link.Send(new{op="volume",id,v=value,edit=++phoneVolumeEdit}) && Phone!=null){
            if(id=="")Phone["master"]=value;
            else if(Phone["rooms"] is JsonArray remote)
                foreach(var room in remote.OfType<JsonObject>().Where(r=>r.Text("id")==id))room["volume"]=value;
        }
    }

    void Share(){
        if(!link.Online)return;
        volumeSnapshot++;
        var set=config.Link;
        shared.Publish(Selected.Select(d=>d.Id+"="+config.Assigned(d)+(ActiveSelection(d)?"+":"-")));
        var rooms=Selected.Concat(destinations).DistinctBy(d=>d.Id).Take(63).Select(d=>new{
            id=d.Id,name=d.ToString(),roomName=d.Room,deviceName=d.Name,deviceKey=d.DeviceKey,on=ActiveSelection(d),sources=config.Assigned(d),trim=config.Trim(d),
            volume=mix.Levels.TryGetValue(d.Id,out int actual)?actual:config.SavedLevel(d)??config.Master??35,
            basis=mix.Origin?.Rooms?.GetValueOrDefault(d.Id)??0,
            estimate=reports.GetValueOrDefault(d.Id)?.Estimate,
            restartSuggested=reports.GetValueOrDefault(d.Id)?.RestartSuggested==true,
            reverseTimeouts=reports.GetValueOrDefault(d.Id)?.ReverseTimeouts??0,
            phase=!joined.Contains(d.Id)?"idle":reports.GetValueOrDefault(d.Id)?.Phase switch {
                "streaming"=>"streaming","reconnecting"=>"reconnecting","failed"=>"error",_=>"connecting"}
        }).ToArray();
        link.Send(new{op="state",retryReceiverV=1,assignmentV=Independent?1:0,transferV=1,priming=incomingSession,castMuted=set.Control && session?.Silence.Muted==true,
            muteSession=set.Control && !testing?session?.Silence.Id??"":"",
            volumeAck=lastVolumeEdit,baseMaster=mix.Origin?.Master??-1,roomReady=CanSyncRooms && shared.Ready,roomAck=shared.Ack,roomRevision=shared.Revision,routes=true,directRoutes=true,canRediscover=Selected.Count>0,ready=Online,control=set.Control,accept=set.Accept,active=session!=null && !testing,virt=config.Virtual,
            mediaState=set.Control?pcPlayer.State:"",mediaSerial=set.Control?pcPlayer.Serial:0,
            trackChoice=set.TrackChoice,skipBooks=set.SkipBooks,trackResolved=ResolvedTrack,
            btFeature=true,btHost=BtAddress,btLive=BtLive,btSession,btIssue,btChanging,
            networkStatus=recovery.Status,busy=busy||btChanging||TransferBusy,receiving=feeding,mixSession=relayWindow.Session,standard=config.Delay is 800 or 1000,pc=set.Pc,mobile=set.Phone,dpc=set.PcDelay,dmobile=set.PhoneDelay,idle=set.IdleMinutes,
            audioDeadline=mixer.Incoming.DeadlineMs,duck=set.Duck,duckPercent=set.DuckPercent,duckAck,limit=set.Limit,mode=set.Mode,master=mix.Master??config.Master??35,delay=config.Delay,
            pcInput=set.Control?PcInput:"",outputHealthy=OutputHealthy,
            hasPc=mixer.PcPeak>.0003f,hasPhone=mixer.PhonePeak>.0003f,rooms=set.Control?rooms:[]});
    }
    internal async Task RevokePeer(bool local){
        if(feeding){link.Send(new{op="endRelay"});feeding=false;phoneStartedHost=false;}
        relayWindow.Clear();
        link.Forget();
        ResetBluetooth();config.Link.BtDevice="";
        config.Link.Control=config.Link.Accept=false;config.Save();
        if(!local && MessageBox.Show(this,Words.Get("UnpairedCleanup"),Words.Get("PcLink"),MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
        try{if(!await Task.Run(()=>Maintenance.Network(null,true)))throw new IOException();}
        catch{MessageBox.Show(this,Words.Get("UnpairedLeftRule"));}
    }
    internal void InvitePhone(){
        if(!link.Online || !config.Link.Accept || !config.Link.Control || config.Link.Mode==2)return;
        if(!Phone.Yes("control")){MessageBox.Show(this,Words.Get("EnablePhoneRemote"));return;}
        link.Send(new{op=Phone.Yes("direct")?"invite":"ask"});
        tray.ShowBalloonTip(3000,Words.Get("PhoneLink"),Words.Get("ConfirmMix"),ToolTipIcon.Info);
    }
    internal void Handback()=>_=ReleaseHost(true);
    async Task ReleaseHost(bool notify){
        if(busy){return;}
        if(notify && CanStage && feeding && session!=null){await ReturnDirect();return;}
        // Publish the last applied per-room values before disconnecting the
        // physical endpoints. Their shutdown reports can contain prior levels.
        if(session!=null) {
            foreach(var d in Selected)
                if(mix.Levels.TryGetValue(d.Id,out int level))config.SaveLevel(d,level);
            config.GroupOrigin=mix.Origin;config.Save();
            Share();
        }
        relayWindow.Clear();
        feeding=false;pendingJoin=false;
        if(session!=null)await Disconnect();
        if(notify)link.Send(new{op="handback",@explicit=true});
        Share();
    }
    async void Receive(JsonObject msg){
        if(!link.Online || closing)return;
        try{
            string op=msg.Text("op");
            if(op=="state"){
                lastPhoneReport=Environment.TickCount64;
                if(feeding && !BtLive)
                    mixer.Incoming.RadioHint(msg.Number("screenMode",-1),msg.Yes("idlePower"),msg.Number("wifiScans"),msg.Yes("lowEligible"));
                ScreenPhoneState(msg);
                ReceivePhoneState(msg);
                if(msg.Yes("btWants") && !btAllowAddress && msg.Yes("control") && config.Link.Control){
                    btAllowAddress=true;_=ProbeBluetooth();
                }
                return;
            }
            if(op=="trackResult"){
                if(CurrentScreenRoute!="" && msg.Text("session")==CurrentScreenRoute)
                    TraceRoute($"screen track phoneAccepted={msg.Yes("ok")}");
                return;
            }
            if(op=="screenResult"){ScreenResponse(msg);return;}
            if(op is "btAck" or "btSetup" or "btRoute" or "btPair"){
                await BluetoothMessage(msg);return;
            }
            if(op=="roomPick"){ReceivePick(msg);return;}
            if(op=="resumeMix"){
                ResumeRelay(msg.Text("mixSession"),(msg["rooms"] as JsonArray)?.Select(x=>x?.GetValue<string>()??"").ToArray());
                return;
            }
            if(op=="routeResult"){await CompletePhoneRoute(msg.Number("request"),msg.Text("result"));return;}
            if(op=="stageMix"){await PrepareDesktop(msg);return;}
            if(op=="returnDirect"){
                if(CanStage && msg.Text("session")==relayWindow.Session)await ReturnDirect();
                return;
            }
            if(op=="directReady"){
                if(transferTicket is {} t && directAck!=null && msg.Text("session")==relayWindow.Session &&
                   Current(t,msg.Text("ref"),Selected.Select(d=>d.Id).ToArray()))directAck.TrySetResult(true);
                return;
            }
            if(op=="cancelTransfer"){
                if(transferTicket is {} t && msg.Text("ref")==t.Id)CancelStage(false);
                return;
            }
            if(op=="chooseComputer"){await SetComputerFromPhone(msg);return;}
            if(op=="forget"){await RevokePeer(false);return;}
            if(op=="leave"){
                CancelStage();
                if(btChanging && Phone!=null)Phone["relay"]=false;
                relayWindow.Clear();
                bool finish=RoutePolicy.StopOnLeave(msg.Text("next"),config.Link.Control,phoneStartedHost,feeding,mixer.PcPeak<.0004f);
                phoneStartedHost=false;feeding=false;pendingJoin=false;
                if(finish && session!=null && !busy)await Disconnect();
                Share();return;
            }
            if(!config.Link.Control || testing){if(op=="join")link.Send(new{op="reject"});return;}
            if(op=="release"){
                if(msg.ContainsKey("request")){
                    var idToRelease=msg.Number("request");
                    if(!LinkedRoutes.CanRelease(phoneRequest,idToRelease,phoneSource,phoneGoal,
                        config.Link.Control && Phone.Yes("control"),OutputBusy) || session==null || releasedForPhone)return;
                    releasedForPhone=true;
                    await ReleaseHost(false);
                    if(phoneRequest==idToRelease) link.Send(new{op="releaseOK",request=idToRelease});
                    return;
                }
                if(busy)return;
                requestedOutput=null;
                await ReleaseHost(false);
                link.Send(new{op="releaseOK"});return;
            }
            if(op=="join"){await JoinPhone(msg);return;}
            if(op=="yielded" && !busy){
                if(msg.Yes("requested") && (!awaitingYield || Environment.TickCount64>inviteExpiry))return;
                awaitingYield=false;
                if(Phone!=null)Phone["direct"]=false;
                if(btReleased!=null){btReleased.TrySetResult(true);return;}
                if(session==null && Selected.Count>0)await Connect();
                return;
            }
            if(busy||volumeDialog)return;
            int v=msg.Number("v",-1);string id=msg.Text("id");
            var row=lines.Find(r=>r.Device.Id==id);
            var o=config.Link;
            switch(op){
                case "castMute":
                    if(session?.Silence.Handle(msg)==true) MirrorCastMute();
                    break;
                case "trackSettings":
                    if(Phone.Yes("control"))
                        SetTrackOptions(msg.ContainsKey("target")?msg.Text("target"):o.TrackChoice,
                            msg.ContainsKey("skipBooks")?msg.Yes("skipBooks"):o.SkipBooks);
                    break;
                case "media":
                    await SendPlayerKey(msg);
                    return;
                case "output":
                    if(msg.Yes("virtual") && Devices.Cable()!=null && !Phone.Yes("direct")){
                        if(!config.Virtual && session!=null)await Disconnect();
                        if(config.Capture==CapturePreference.Loopback)config.Capture=CapturePreference.Cable;
                        Observe();config.Save();UpdateUi();
                        if(session==null && Selected.Count>0)await Connect();
                    }else if(!msg.Yes("virtual")) {
                        if(session!=null)await Disconnect();
                        RestoreOutput();
                    }
                    break;
                case "start": if(!Phone.Yes("direct") && session==null && Selected.Count>0)await Connect();break;
                case "stop": if(session!=null)await Disconnect();break;
                case "discover":await Discover(true);break;
                case "delay" when session!=null && v is >=50 and <=3000:delay.Value=v;break;
                case "room" when row!=null && row.Pick.Enabled:SelectRoom(id,msg.Yes("on"));break;
                case "volume" when v is >=0 and <=100:
                    int edit=msg.Number("edit");
                    if(edit>0 && edit<=lastVolumeEdit)break;
                    if(edit>0)lastVolumeEdit=edit;
                    int snapshot=volumeSnapshot;
                    if(session!=null && (id=="" || (row!=null && Chosen(row.Device))))ChangeVolume(id==""?null:id,v);
                    if(snapshot==volumeSnapshot) Share();
                    return;
                case "retryReceiver" when session!=null && row!=null && Phone.Yes("control"):
                    RetryMember(row.Device,msg.Text("sessionId"));break;
                case "trim" when session!=null && row!=null && Chosen(row.Device) && v is >=-2950 and <=4950:
                    int ms=Math.Clamp(v,50-config.Delay,5000-config.Delay);
                    if(joined.Contains(id))session?.Adjust(id,ms);
                    config.SetTrim(row.Device,ms);config.Save();RenderLevels();break;
                case "mix":
                    switch(msg.Text("k")){
                        case "pc":o.Pc=v;break;
                        case "mobile":o.Phone=v;break;
                        case "dpc":o.PcDelay=v;break;
                        case "dmobile":o.PhoneDelay=v;break;
                        case "duckPercent":
                            if(BtLive || v is <0 or >100)return;
                            ChangeDuckPercent(v,true,msg.Number("edit"));
                            return;
                        case "duck":
                            if(BtLive || v is not (0 or 1))return;
                            o.Duck=v==1;linkView.RefreshDucking();break;
                        case "limit":o.Limit=v==1;break;
                        case "mode":o.Mode=v;break;
                        case "idle":o.IdleMinutes=v;break;
                        default:return;
                    }
                    LinkChanged();break;
            }
            Share();
        }catch(Exception ex){failed=Nice(ex);UpdateUi();}
    }
    async Task JoinPhone(JsonObject msg){
        int transfer=msg.Number("transferDelay");
        if(pendingJoin)return;
        if(!config.Link.Accept || !config.Link.Control || config.Link.Mode==2 || busy || scanning || checkingGroup || BtLive || btChanging || suspending){
            if(ReceiverDiscovery.GiveBack(transfer,session==null,config.Link.Control && Phone.Yes("control")
                && !suspending && !closing && !btChanging,busy || session!=null)){
                if(link.Send(new{op="handback",@explicit=true}))ReportRoute(Words.Get("ReturnDirect"));
                return;
            }
            link.Send(new{op="reject"});return;
        }
        pendingJoin=true;
        bool startHere=session==null;
        int peer=peerEpoch;
        var handoff=msg.Text("joinRef");
        Streamer? staged=null;
        relayWindow.Join(handoff);
        var joining=relayWindow.Session;
        bool StillCurrent()=>pendingJoin && joining==relayWindow.Session && !closing && !suspending &&
            peer==peerEpoch && link.Online && config.Link.Control && Phone.Yes("control");
        void Reject(){
            if(!StillCurrent())return;
            if(ReceiverDiscovery.GiveBack(transfer,startHere,true,session!=null)){
                // The current Android client has already released its sender
                // before JOIN. Keep its capture and resume the original group.
                bool sent=link.Send(new{op="handback",@explicit=true});
                TraceRoute($"join-return-direct sent={sent}");
                if(sent)ReportRoute(Words.Get("ReturnDirect"));
            }else link.Send(new{op="reject"});
        }
        TraceRoute($"join-start newHost={startHere} rooms={Selected.Count}");
        try{
            if(session==null){
                var selection=msg["rooms"] as JsonArray;
                if(selection==null){Reject();return;}
                {
                    var ids=JoinIds(ReceiverDiscovery.ActiveIds(selection,false));
                    if(ids.Length==0){Reject();return;}
                    if(msg.Yes("prepared")){
                        if(transferTicket is not {} ticket || !Current(ticket,handoff,ids) || nextSender==null){
                            Reject();return;
                        }
                        staged=nextSender;nextSender=null;CancelStage(false);
                    }else if(TransferBusy){Reject();return;}
                    var known=await PrepareGroup(ids,true,transfer>0);
                    if(!StillCurrent())return;
                    if(known==null || !config.Link.Accept || config.Link.Mode==2){Reject();return;}
                    config.Select(known);
                    if(transfer is >=50 and <=3000)config.Delay=transfer;
                    if(Phone!=null)Phone["direct"]=false;
                    SyncTiming();
                    foreach(var item in selection.OfType<JsonObject>()){
                        if(known.Find(d=>d.Id==item.Text("id")) is not Speaker d)continue;
                        config.SetTrim(d,item.Number("trim"));
                        int? previous=config.SavedLevel(d);
                        int incoming=item.Number("volume",-1);
                        int requested=incoming is >=0 and <=100?incoming:previous??config.Master??35;
                        int accepted=Math.Clamp(requested,0,config.Protect?config.Threshold:100);
                        TraceRoute($"join-level slot={known.IndexOf(d)} previous={previous} incoming={incoming} accepted={accepted}");
                        config.SaveLevel(d,accepted);
                    }
                    config.Master=Math.Clamp(msg.Number("master",35),0,config.Protect?config.Threshold:100);
                    var basis=new Balance(msg.Number("baseMaster",-1),selection.OfType<JsonObject>().ToDictionary(
                        item=>item.Text("id"),item=>item.Number("basis",-1)));
                    config.GroupOrigin=basis.Fits(config.Master.Value,known.ToDictionary(d=>d.Id,d=>config.SavedLevel(d)??35))?basis:null;
                    config.Save();DisplayList();UpdateUi();
                }
                if(Online){
                    if(staged!=null){incomingSession=handoff;Share();}
                    await Connect(startMuted:msg.Yes("castMuted"),handoffValid:StillCurrent,
                        handoffTime:System.Diagnostics.Stopwatch.StartNew(),warm:staged);
                    staged=null;
                }
            }
            if(session==null || !pendingJoin || !config.Link.Accept || !config.Link.Control ||
                config.Link.Mode==2 || joining!=relayWindow.Session){
                Reject();return;
            }
            if(Independent && !startHere){
                if(!Selected.Any(HasMobile) || !Selected.Any(HasDesktop)) {Reject();return;}
                var missing=Selected.Where(d=>!joined.Contains(d.Id)).ToArray();
                if(missing.Any(d=>!destinations.Contains(d)) || (missing.Length>0 && SpeakerFirewall.Check(missing).Length!=0)){
                    RouteFailure(Words.Get("GroupNotReady")); Reject();return;
                }
                try{ ReconcileOutputs(3); }
                catch{ReconcileOutputs(2);throw;}
            }
            phoneStartedHost=startHere; requestedOutput=null;
            if(incomingSession=="")mixer.Incoming.Clear();
            // If the socket dropped mid-handoff the new socket must explicitly
            // rejoin this exact mix. Never infer consent from reconnection.
            if(!link.Online || relayWindow.Interrupted){
                relayWindow.Lost(Environment.TickCount64,joined);
                TraceRoute("join-await-resume");Share();return;
            }
            feeding=true;TraceRoute("mix-joined");Share();
        } catch(Exception ex) {
            TraceRoute("join-error "+ex.GetType().Name);
            if(StillCurrent()){RouteFailure(Nice(ex));Reject();}
        } finally{
            if(staged!=null)_=Task.Run(staged.Dispose);
            incomingSession="";
            pendingJoin=false;
            RouteLanes();
            checkedGroup=[];
            if(!feeding && (!relayWindow.Interrupted || session==null))relayWindow.Clear();
            if(!closing && !IsDisposed){UpdateUi();linkView.RefreshState();}
        }
    }
}
