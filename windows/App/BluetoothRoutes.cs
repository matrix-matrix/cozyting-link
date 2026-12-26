using System.Text.Json.Nodes;
using System.Diagnostics;

namespace CozyTing;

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
    TaskCompletionSource<bool>? btAck;
    string btSession="", btIssue="";
    bool btChanging,btScan,btAllowAddress;
    long btMissingAt,btCloseAt;
    internal bool BtLive=>btSession!="";
    internal bool BtSwitching=>btChanging;
    internal bool BtMixHandoff {get; private set;}
    internal bool BtPreferred=>link.Online && Phone.Yes("btMode") && Phone.Yes("btFeature");
    internal bool BtBound=>Phone.Yes("btBound") && bt.Radio.Length==17 && Phone.Text("btHost")==bt.Radio;
    bool BtPermitted => link.Online && config.Link.Accept && config.Link.Control && Phone.Yes("control") &&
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

    async Task<bool> BeginBluetooth() {
        if(!BtPermitted || !BtBound || !BtPreferred || !Online || btChanging)return false;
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
            TraceRoute("bluetooth selecting");
            var input=await FindPhoneInput();
            if(input==null) {btIssue="BtNoSource";return false;}
            if(!BtPermitted || !BtBound || !BtPreferred || stop.IsCancellationRequested)return false;
            if(Phone.Yes("direct")){
                RememberPhoneLevels(Phone!);
                awaitingYield=true;inviteExpiry=Environment.TickCount64+10000;
                if(!link.Send(new{op="yield"})){awaitingYield=false;return false;}
                for(int i=0;i<110 && (awaitingYield || busy || session==null);i++)await Task.Delay(110,stop);
            }else if(feeding || Phone.Yes("relay")){
                if(!link.Send(new{op="stopPhone"}))return false;
                relayWindow.Clear();phoneStartedHost=false;
                for(int i=0;i<110 && (feeding || Phone.Yes("relay"));i++)await Task.Delay(60,stop);
            }else if(session==null)await Connect();
            if(busy || session==null || Phone.Yes("direct") || Phone.Yes("relay") || feeding ||
                !BtPermitted || !BtBound || !BtPreferred || stop.IsCancellationRequested)return false;
            var original=session;
            bool Wanted()=>session==original && !stop.IsCancellationRequested && BtPermitted && BtBound && BtPreferred;
            for(int turn=0;turn<3 && Wanted();turn++) {
                if(turn>0){
                    bt.Dispose();
                    await Task.Delay(950,stop);
                    if(!Wanted())return false;
                }
                if(!await bt.Start(input,stop)){
                    TraceRoute("bluetooth open failed "+bt.LastError);continue;
                }
                if(!Wanted())return false;
                var incoming=await BluetoothInput.Open(input.Container,stop,TraceRoute);
                if(incoming==null) {
                    TraceRoute($"A2DP missing playback session, attempt {turn+1}");
                    continue;
                }
                if(!Wanted()){incoming.Dispose();return false;}
                btInput=incoming;
                await incoming.Activate(stop);
                if(!Wanted())return false;
                if(bt.Open)break;
                CloseInput();
            }
            if(btInput==null || !bt.Open || !Wanted()){btIssue="BtFailed";return false;}
            if(config.Link.BtDevice!=input.Id){config.Link.BtDevice=input.Id;config.Save();}
            btSession=Guid.NewGuid().ToString("N");
            btCloseAt=Environment.TickCount64+17000;
            TraceRoute("bluetooth opened");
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
