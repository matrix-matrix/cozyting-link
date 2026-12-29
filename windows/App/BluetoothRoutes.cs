using System.Text.Json.Nodes;
using System.Diagnostics;

namespace CozyTing;

// Both branches run on the existing UI context, yielding to WinRT / MiPlay.
// Native speaker setup cannot be cancelled mid-call. Always join it before
// dropping its stream, including when Bluetooth fails or the user exits.
internal static class BluetoothHandoff
{
    public static async Task<T> Join<T>(Func<Task<T>> speakers,
        Func<CancellationToken,Task> audio,CancellationToken cancellation) {
        cancellation.ThrowIfCancellationRequested();
        using var linked=CancellationTokenSource.CreateLinkedTokenSource(cancellation);
        async Task<T> ConnectSpeakers(){
            try {return await speakers();}
            catch {linked.Cancel();throw;}
        }
        async Task ConnectAudio(){
            linked.Token.ThrowIfCancellationRequested();
            await audio(linked.Token);
        }
        var outputs=ConnectSpeakers();
        var input=ConnectAudio();
        await Task.WhenAll(outputs,input);
        cancellation.ThrowIfCancellationRequested();
        return await outputs;
    }
}

internal sealed partial class MainForm
{
    readonly BluetoothReceiver bt=new();
    BluetoothInput? btInput;
    void CloseInput() {
        var old=btInput;
        btInput=null;
        try{old?.Dispose();}catch{}
    }
    internal void SetBluetoothAuto(bool on){
        if(!config.Link.Control || !Phone.Yes("control") || !link.Online || !Phone.Yes("btFeature"))return;
        if(!BtBound){
            if(on)link.Send(new {op="btGuide"});
            return;
        }
        link.Send(new {op="btAuto",on});
    }
    CancellationTokenSource? btAttempt;
    TaskCompletionSource<bool>? btAck,btReleased;
    string btSession="", btIssue="";
    bool btChanging,btScan,btAllowAddress;
    long btMissingAt,btCloseAt;
    internal bool BtLive=>btSession!="";
    internal bool BtSwitching=>btChanging;
    internal bool BtMixHandoff {get; private set;}
    internal bool BtPreferred=> !HasSeparate && link.Online && Phone.Yes("btMode") && Phone.Yes("btFeature");
    internal bool BtBound=>Phone.Yes("btBound") && bt.Radio.Length==17 && Phone.Text("btHost")==bt.Radio;
    bool BtPermitted => !HasSeparate &&  link.Online && config.Link.Accept && config.Link.Control && Phone.Yes("control") &&
        config.Link.Mode!=2 && !closing && !suspending && !testing;
    internal string BtStatus => !link.Online?Words.Get("BtOffline"):!Phone.Yes("btFeature")?Words.Get("BtUpdate"):
        btChanging?Words.Get("BtChanging"):BtLive?Words.Get("BtLive"):
        btIssue!=""?Words.Get(btIssue):BtPreferred?Words.Get("BtStandby"):Words.Get("BtWifi");
    string BtAddress=>btAllowAddress && link.Online && config.Link.Control && Phone.Yes("control")?bt.Radio:"";
    async Task ProbeBluetooth() {
        if(btScan || !link.Online || !config.Link.Control || !Phone.Yes("control"))return;
        btScan=true;
        try{await bt.RefreshRadio();}finally{btScan=false;}
        if(!link.Online || closing)return;
        if(bt.Radio=="")btIssue="BtRadio";
        else if(btIssue=="BtRadio")btIssue="";
        Share();
    }
    void ResetBluetooth() {
        btAttempt?.Cancel();
        btAck?.TrySetResult(false);
        CloseInput();bt.Dispose();
        btSession="";
        btMissingAt=0;btCloseAt=0;
    }
    async Task EndBluetooth(bool stayWifi=false) {
        btAttempt?.Cancel();
        CloseInput();
        if(btAck!=null){await Task.WhenAny(btAck.Task,Task.Delay(2300));return;}
        if(BtLive && link.Online) {
            var ack=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            btAck=ack;
            if(link.Send(new {op="btFinish",id=btSession,stayWifi}))
                await Task.WhenAny(ack.Task,Task.Delay(1900));
            ack.TrySetResult(false);
            btAck=null;
        }
        ResetBluetooth();Share();
    }
    void BluetoothTick() {
        if(!BtLive || btChanging || btAck!=null)return;
        long now=Environment.TickCount64;
        if(!BtPermitted || !BtBound || session==null){
            _=EndBluetooth();return;
        }
        if(!BtPreferred && !busy && !scanning) {
            _=ChangeBluetoothRoute(OutputChoice.Both);return;
        }
        if(bt.Open && Phone.Text("btPath")=="active"){
            btCloseAt=0;
            btInput?.Poll(now,Phone.Number("btLevel",0),Phone.Yes("btPlaying"));
        } else if(btCloseAt==0) btCloseAt=now+6500;
        if (bt.Open)btMissingAt=0;
        else if(btMissingAt==0)btMissingAt=now;
        if (btMissingAt!=0 && now-btMissingAt>1800 ||
            btCloseAt!=0 && now>btCloseAt && Phone.Text("btPath")!="active") {
            btIssue="BtLost";
            _=EndBluetooth();
            ReportRoute(Words.Get("BtLost"));
        }
    }
    async Task<BluetoothReceiver.Source?> FindPhoneInput() {
        var available=await bt.Sources();
        return BluetoothReceiver.Choose(available,config.Link.BtDevice,link.Name,Phone.Text("btName"));
    }

    async Task<bool> PrepareBluetooth(BluetoothReceiver.Source input, string output,
        CancellationToken stop, Func<bool> current, Stopwatch clock) {
        bool Wanted()=>current() && !stop.IsCancellationRequested && BtPermitted && BtBound && BtPreferred;
        if(!Wanted())return false;
        TraceRoute($"A2DP starting +{clock.ElapsedMilliseconds}ms");
        var idle=await BluetoothInput.FindIdlePin(input.Container,stop);
        if(!Wanted())return false;
        TraceRoute($"A2DP pre-existing idle pin={idle!=null} +{clock.ElapsedMilliseconds}ms");
        for(int turn=0;turn<3 && Wanted();turn++){
            if(turn>0){
                bt.Dispose();
                if(idle!=null && turn==1){
                    bool released=await BluetoothInput.WaitForRelease(idle,400,stop);
                    TraceRoute($"A2DP previous pin released={released} +{clock.ElapsedMilliseconds}ms");
                    await Task.Delay(275,stop);
                }else await Task.Delay(500,stop);
                if(!Wanted())return false;
            }
            if(Devices.OutputId()!=output)throw new InvalidOperationException(Words.Get("OutputChanged"));
            if(!await bt.Start(input,stop)){
                TraceRoute("bluetooth open failed "+bt.LastError);continue;
            }
            if(!Wanted())return false;
            TraceRoute($"A2DP profile +{clock.ElapsedMilliseconds}ms");
            var incoming=await BluetoothInput.Open(input.Container,output,idle!=null && turn==0,stop,TraceRoute);
            if(incoming==null){
                TraceRoute($"A2DP missing playback session, attempt {turn+1} +{clock.ElapsedMilliseconds}ms");
                continue;
            }
            if(!Wanted()){incoming.Dispose();return false;}
            btInput=incoming;
            if(bt.Open && Devices.OutputId()==output){
                TraceRoute($"A2DP ready +{clock.ElapsedMilliseconds}ms");
                return true;
            }
            CloseInput();
        }
        return false;
    }
    async Task<bool> BeginBluetooth() {
        if(!BtPermitted || !BtBound || !BtPreferred || btChanging || checkingGroup || pendingJoin)return false;
        if(session==null){
            bool direct=Phone.Yes("direct");
            var ids=IntendedRooms();
            var group=await PrepareGroup(ids,true,direct);
            if(group==null || !BtPermitted || !BtBound || !BtPreferred || btChanging || pendingJoin ||
               Phone.Yes("direct")!=direct || !ids.Order().SequenceEqual(IntendedRooms().Order()))return false;
            if(direct){config.Select(group);config.Save();DisplayList();UpdateUi();}
        }
        if(!Online)return false;
        btChanging=true;
        var startSession=session==null;
        btIssue="";
        using var attempt=new CancellationTokenSource(TimeSpan.FromSeconds(35));
        btAttempt=attempt;
        var stop=attempt.Token;
        var prior=OutputNow;
        BtMixHandoff=prior==OutputChoice.Both;
        try {
            Share();
            var clock=Stopwatch.StartNew();
            TraceRoute("bluetooth selecting");
            var input=await FindPhoneInput();
            if(input==null) {btIssue="BtNoSource";return false;}
            if(!BtPermitted || !BtBound || !BtPreferred || stop.IsCancellationRequested)return false;
            bool Valid()=>btAttempt==attempt && !stop.IsCancellationRequested && BtPermitted && BtBound && BtPreferred;
            if(Phone.Yes("direct")){
                RememberPhoneLevels(Phone!);
                var released=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
                btReleased=released;
                awaitingYield=true;inviteExpiry=Environment.TickCount64+10000;
                try {
                    if(!link.Send(new{op="yield"}))return false;
                    await released.Task.WaitAsync(TimeSpan.FromSeconds(10),stop);
                }finally{
                    if(btReleased==released)btReleased=null;
                    awaitingYield=false;
                }
                if(!Valid() || busy || session!=null || !Online || Phone.Yes("direct"))return false;
                TraceRoute($"handoff released +{clock.ElapsedMilliseconds}ms");
                // Route the PC before opening its A2DP render session. The
                // Streamer sends only silence until BOTH branches are ready.
                await Connect(receive:async (endpoint,token)=>{
                    if(!await PrepareBluetooth(input,endpoint,token,()=>Valid() && session==null,clock))
                        throw new InvalidOperationException(Words.Get("BtFailed"));
                },switchStop:stop,handoffTime:clock);
            } else {
                if(feeding || Phone.Yes("relay")){
                    if(!link.Send(new{op="stopPhone"}))return false;
                    relayWindow.Clear();phoneStartedHost=false;
                    for(int i=0;i<110 && (feeding || Phone.Yes("relay"));i++)await Task.Delay(60,stop);
                } else if(session==null)await Connect();
                if(busy || session==null || Phone.Yes("direct") || Phone.Yes("relay") || feeding || !Valid())return false;
                var original=session;
                if(lastDevice==null || !await PrepareBluetooth(input,lastDevice,stop,()=>session==original,clock))
                    return false;
            }
            if(session==null || btInput==null || !bt.Open || !Valid()){btIssue="BtFailed";return false;}
            if(config.Link.BtDevice!=input.Id){config.Link.BtDevice=input.Id;config.Save();}
            btSession=Guid.NewGuid().ToString("N");
            btCloseAt=Environment.TickCount64+17000;
            TraceRoute($"bluetooth opened +{clock.ElapsedMilliseconds}ms");
            return true;
        }catch(OperationCanceledException){return false;}
        catch(Exception e){ TraceRoute("bluetooth error "+e.GetType().Name);return false;}
        finally{
            if(btAttempt==attempt)btAttempt=null;
            btChanging=false;
            if(!BtLive){
                CloseInput();bt.Dispose();
                if(btIssue=="")btIssue="BtFailed";
                awaitingYield=false;
                if(!closing && link.Online && !busy && !feeding && startSession && session!=null)await Disconnect();
                if(prior==OutputChoice.Both && !closing && session!=null && !busy && !feeding && link.Online &&
                    OutputNow==OutputChoice.Computer && !stop.IsCancellationRequested && BtPermitted)
                    StartPhoneRoute(OutputChoice.Computer,OutputChoice.Both);
                if(prior==OutputChoice.Phone && !closing && session==null && !busy && link.Online &&
                   OutputNow==OutputChoice.Local && !stop.IsCancellationRequested && config.Link.Control && Phone.Yes("control"))
                    StartPhoneRoute(OutputChoice.Local,OutputChoice.Phone);
                if(!closing)ReportRoute(Words.Get(btIssue));
            }
            if(!closing){Share();linkView.RefreshState();}
        }
    }

    async Task ChangeBluetoothRoute(OutputChoice target) {
        if(btChanging || busy || closing)return;
        if(target==OutputChoice.Both && BtPreferred){
            if(!BtBound){ReportRoute(Words.Get("BtNeedPair"));return;}
            if(!BtLive)await BeginBluetooth();
            return;
        }
        if(!BtLive)return;
        btChanging=true;BtMixHandoff=target==OutputChoice.Both;
        try {await EndBluetooth(target==OutputChoice.Phone || target==OutputChoice.Both);}
        finally {btChanging=false;Share();}
        if(!link.Online || closing || session==null || busy)return;
        if(target!=OutputChoice.Computer)await ChooseOutput(target);
    }

    async Task BluetoothMessage(JsonObject msg) {
        var op=msg.Text("op");
        if(op=="btAck"){if(BtLive && msg.Text("id")==btSession)btAck?.TrySetResult(true);return;}
        if(!config.Link.Control || !Phone.Yes("control") || !link.Online || !Phone.Yes("btFeature"))return;
        if(op=="btSetup"){
            btIssue="";
            btAllowAddress=true;
            await ProbeBluetooth();
        } else if(op=="btPair" && btAllowAddress && !BtLive && !BtBound){
            ReportRoute(Words.Get("BtNeedPair"));
            if(Visible && ContainsFocus && bluetoothWindow==null)ShowBluetooth();
        } else if(op=="btRoute" && Enum.TryParse<OutputChoice>(msg.Text("target"),false,out var target) &&
                  Enum.IsDefined(target) && !OutputBusy && phoneRequest==0) {
            if(target==OutputChoice.Both && (!BtPermitted || !BtPreferred) && !BtLive)return;
            await ChangeBluetoothRoute(target);
        }
    }
}
