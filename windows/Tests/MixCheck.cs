using System.Net;
using System.Runtime.InteropServices;
using System.Text;
namespace CozyTing;

internal static class MixCheck
{
    static void Check(bool ok,string name){
        if(!ok)throw new Exception(name);
        Console.WriteLine($"PASS {name}");
    }
    static async Task HandoffChecks(){
        foreach(bool receiverFirst in new[]{true,false}){
            var devices=new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
            var phone=new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            bool first=false,second=false;
            var start=BluetoothHandoff.Join(()=>{first=true;return devices.Task;},
                ct=>{second=true;return phone.Task.WaitAsync(ct);},CancellationToken.None);
            Check(first && second && !start.IsCompleted,"start both connections before either callback");
            if(receiverFirst)phone.SetResult();else devices.SetResult(2);
            Check(!start.IsCompleted,"one ready connection is not enough to resume media");
            if(receiverFirst)devices.SetResult(2);else phone.SetResult();
            Check(await start==2,"handoff keeps both verified receivers");
        }
        var outputs=new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
        bool stopped=false;
        var bad=BluetoothHandoff.Join(()=>outputs.Task,async ct=>{
            try{await Task.Delay(Timeout.Infinite,ct);}finally{stopped=true;}
        },CancellationToken.None);
        outputs.SetException(new IOException("no receivers"));
        try{await bad;throw new Exception("accepted missing receivers");}
        catch(IOException){Check(stopped,"speaker failure closes in-flight Bluetooth first");}
        var pending=new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
        var failed=BluetoothHandoff.Join(()=>pending.Task,_=>Task.FromException(new IOException("no audio")),CancellationToken.None);
        Check(!failed.IsCompleted,"Bluetooth failure waits for the native connection to settle before disposal");
        pending.SetResult(2);
        try{await failed;throw new Exception("accepted failed Bluetooth");}
        catch(IOException){Check(failed.IsFaulted,"Bluetooth failure does not commit route");}
        using var stop=new CancellationTokenSource();
        bool opened=false;
        stop.Cancel();
        try{
            await BluetoothHandoff.Join(()=>{opened=true;return Task.FromResult(0);},_=>Task.CompletedTask,stop.Token);
            throw new Exception("accepted cancelled request");
        }catch(OperationCanceledException){Check(!opened,"cancelled route cannot switch outputs");}
        using var during=new CancellationTokenSource();
        var hold=new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
        var cancelled=BluetoothHandoff.Join(()=>hold.Task,ct=>Task.Delay(Timeout.Infinite,ct),during.Token);
        during.Cancel();hold.SetResult(2);
        try{await cancelled;throw new Exception("committed after cancellation");}
        catch(OperationCanceledException){Check(cancelled.IsCanceled,"cancel during handoff never resumes phone");}
    }
    public static int Run(){
        var a1=new Speaker("127.0.0.2","Screen","A");
        var b1=new Speaker("127.0.0.3","Screen","B");
        var prefs1=new Settings();
        prefs1.Select([a1,b1]);
        Check(prefs1.Assigned(a1)==3 && prefs1.Assigned(b1)==3,"legacy selection starts with both inputs");
        prefs1.Assign(a1,2);prefs1.Assign(b1,1);
        Check(SpeakerAllocation.Encode(prefs1.Targets!,prefs1,3)=="127.0.0.2=2,127.0.0.3=1","one distinct stream per room");
        Check(SpeakerAllocation.Encode(prefs1.Targets!,prefs1,2)=="127.0.0.2=2","PC alone cannot reach phone-only speaker");
        Check(SpeakerAllocation.Encode(prefs1.Targets!,prefs1,1)=="127.0.0.3=1","phone alone cannot reach PC-only speaker");
        prefs1.Assign(a1,3);
        Check(SpeakerAllocation.Encode(prefs1.Targets!,prefs1,3)=="127.0.0.2=3,127.0.0.3=1","partial mix");
        Check(SpeakerAllocation.Last(3,2,1,false) && !SpeakerAllocation.Last(1,2,1,false),"last live speaker guard");
        var moved=b1 with{Id="127.0.0.9"};
        RoomSelection.Match(prefs1,[a1,moved]);
        Check(prefs1.Assigned(moved)==1 && prefs1.Assigned(b1)==0,"membership follows verified relocation");
        prefs1.Assign(moved,0);
        Check(prefs1.Targets!.Count==1 && prefs1.Sources.Count==0,"unassign without stale source");
        Task.Run(ReceiverDiscoveryCheck.Run).GetAwaiter().GetResult();
        var id=Guid.NewGuid().ToString("N");
        var ticket=new TransferTicket(id,2,1,["A","B"],100);
        Check(ticket.Valid(id,2,1,["B","A"],101),"transfer group order is irrelevant");
        Check(!ticket.Valid(id,2,1,["A","A"],101) && !ticket.Valid(id,2,1,["A"],101),
            "duplicate or partial groups cannot commit");
        Check(!ticket.Valid(id,3,1,["A","B"],101) && !ticket.Valid(id,2,2,["A","B"],101) &&
            !ticket.Valid(id,2,1,["A","B"],12100) && !ticket.Valid("stale",2,1,["A","B"],101),
            "peer, network, deadline and transaction must all match");
        Task.Run(HandoffChecks).GetAwaiter().GetResult();
        Check(BluetoothInput.IdlePin(true,true,false) && !BluetoothInput.IdlePin(true,true,true) &&
              !BluetoothInput.IdlePin(false,true,false) && !BluetoothInput.IdlePin(true,false,false),
              "only pinned idle Windows service is stale");
        var cold=new BluetoothStartup(false);
        cold.Observe(BluetoothStartup.Stage.Source,400);
        Check(cold.DeadlineMs==3200,"normal source activation keeps its timeout");
        var previous=new BluetoothStartup(true);
        previous.Observe(BluetoothStartup.Stage.Source,110);
        Check(previous.DeadlineMs is >=1250 and <1850,"stale pin still permits phone profile startup");
        Check(!BluetoothInput.NeedsRecovery(false,false,0,7000) &&
              !BluetoothInput.NeedsRecovery(true,false,0,200) &&
              !BluetoothInput.NeedsRecovery(true,true,0,8000) &&
              BluetoothInput.NeedsRecovery(true,false,0,1700) &&
              !BluetoothInput.NeedsRecovery(true,false,1,1900) &&
              BluetoothInput.NeedsRecovery(true,false,1,5300) &&
              !BluetoothInput.NeedsRecovery(true,false,2,9000),"startup silence and pause never cycle an idle audio session");
        previous.Observe(BluetoothStartup.Stage.Activation,135);
        Check(previous.DeadlineMs==3200,"activation transition clears the stale classification");
        var startup=new BluetoothStartup(true);
        startup.Observe(BluetoothStartup.Stage.Render,180);
        Check(startup.DeadlineMs==3200,"new service activity waits for the actual paired render");
        for(int t=3000;t<4000;t+=90){
            startup.Observe(BluetoothStartup.Stage.Source,t);
            startup.Observe(BluetoothStartup.Stage.Render,t+40);
        }
        Check(startup.DeadlineMs==4000,"session flapping cannot indefinitely extend a connection");
        BluetoothReceiver.Source first=new("A","Phone"), other=new("B","PHONE");
        Check(BluetoothReceiver.Choose([first],"","model","phone")==first,"Bluetooth paired alias");
        Check(BluetoothReceiver.Choose([first,other],"","Phone","")==null,"Bluetooth duplicate names require selection");
        Check(BluetoothReceiver.Choose([first,other],"B","Phone","")==other,"Bluetooth saved identity");
        Check(BluetoothReceiver.Choose([first],"B","Phone","")==null,"Bluetooth never substitutes a missing identity");
        var group=Guid.NewGuid();
        const string endpoint=@"SWD\MMDEVAPI\{0.0.1.00000000}.{device}";
        Check(BluetoothInput.Matches(group,group,endpoint,"Phone A2DP SNK") &&
              !BluetoothInput.Matches(group,Guid.NewGuid(),endpoint,"Phone A2DP SNK") &&
              !BluetoothInput.Matches(group,group,endpoint,"Headset") &&
              !BluetoothInput.Matches(Guid.Empty,Guid.Empty,endpoint,"Phone A2DP SNK"),"Only selected A2DP sink can be adjusted");
        Check(BluetoothInput.Target(-32,100)==0 && BluetoothInput.Target(-32,75)==-6 &&
              BluetoothInput.Target(-32,0)==-32 && BluetoothInput.Target(-2,75)==-2 &&
              BluetoothInput.Target(1,100)==1 && !BluetoothInput.Owns(.54f,.72f),"Input gain capped with manual priority");
        var progress=new OutputProgress();
        progress.Observe(0,34,12,1);
        Check(!progress.Current(1),"old counters do not prove recovery");
        progress.Observe(0,88,17,1001);
        Check(progress.Current(1001) && !progress.Current(7000),"write and ACK freshness");
        progress.Observe(1,101,18,7001);
        Check(!progress.Current(7001),"new generation begins unconfirmed");
        Check(InputStatus.Pc(true,true,false,true)=="signal" &&
              InputStatus.Phone(true,true,true,false,false,true,false,false,"limited")=="limited",
              "PC sound does not hide a restricted phone track");
        Check(InputStatus.Pc(false,false,false,false)=="local" &&
              InputStatus.Phone(true,true,true,false,false,false,false,false,"signal")=="signal","phone direct");
        Check(InputStatus.Phone(true,true,true,false,false,true,false,false,"signal")=="checking",
              "wait for mixed phone frames");
        Check(InputStatus.Phone(false,true,true,false,false,false,false,false,"signal")=="offline" &&
              InputStatus.Pc(true,true,true,true)=="muted","offline and muted");
        var network=new NetworkRecovery();
        Check(network.Observe(0,false,0,2)=="wifi" && !network.Probe(0),"LAN outage consumes no retry");
        const long morning=25511429L;
        Check(network.Observe(morning,true,0,2)=="retry" && network.Probe(morning),"overnight verified retry");
        Check(network.Observe(morning+59999,true,0,2)=="retry" &&
              network.Observe(morning+60000,true,0,2)=="local","pause and release at sixty seconds");
        Check(network.Observe(morning+61000,true,1,2)=="partial" &&
              network.Observe(morning+126000,true,1,2)=="partial","do not release a healthy member");
        var original=new Speaker("a","Screen","Living");
        Check(NetworkRecovery.Match(original,[original],[original with {Id="b"}])?.Id=="b","DHCP address");
        Check(NetworkRecovery.Match(original,[original],[original with {Id="b"},original with {Id="c"}])==null,
            "reject ambiguous devices");
        var longGap=new RelayWindow();
        longGap.Join();var mixId=longGap.Session;
        longGap.Lost(0,["a","b"]);
        Check(!longGap.Resume(mixId,morning,true,true,["a","b"],["a","c"]),"changed target blocks old mix");
        Check(!longGap.Resume(mixId,morning,true,true,["a"],["a","b"]),"different phone selection blocks resume");
        Check(!longGap.Resume(mixId,morning,true,false,["a","b"],["a","b"]),"auth revoked during overnight outage");
        Check(longGap.Resume(mixId,morning,true,true,["a","b"],["b","a"]),"same rooms and session restore overnight");
        longGap.Lost(morning,["a","b"]);longGap.Clear();
        Check(!longGap.Resume(mixId,morning+1000,true,true,["a","b"],["a","b"]),"manual choice wins");
        LivePcmCheck.Run();
        AdaptiveCheck.Run();
        var once = new Remote("test","streaming",null,["123ms seize=2"],40,40,140,20,10,1,0,0);
        var guard = new StreamHealth();
        Check(guard.Observe(once,100)==Ownership.Checking,"one seize is not a disconnect");
        Check(guard.Observe(once with {Written=190,Timers=15},1650)==Ownership.Continuing,"advancing clock and media retain session");
        Check(guard.Observe(once with {Written=250,Timers=21},4600)==Ownership.Normal,"history cannot trigger the same event again");
        Check(guard.Observe(once with {Notifies=["700ms seize=2"]},5000)==Ownership.Checking,"new seize has a new window");
        Check(guard.Observe(once with {Notifies=["700ms seize=2"],Phase="reconnecting"},5400)==Ownership.Released,"stop before reconnecting into a takeover");
        var noClock=new StreamHealth();
        noClock.Observe(once,0);
        Check(noClock.Observe(once with {Written=400},3000)==Ownership.Released,"writes alone cannot prove a live receiver");
        var slow=new StreamHealth();
        slow.Observe(once with {Timers=0},0);
        Check(slow.Observe(once with {Timers=0,Written=321},4100)==Ownership.Checking,"allow a heartbeat on a non-timer speaker");
        Check(slow.Observe(once with {Timers=0,Written=385,Acks=21},5300)==Ownership.Continuing,"heartbeats can confirm continued playback");
        var clear=new StreamHealth();clear.Observe(once,0);
        Check(clear.Observe(once with {Notifies=["123ms seize=2","510ms seize=0"]},2800)==Ownership.Normal,"new clear supersedes stale indication");
        var relay=new RelayWindow();
        relay.Join();var token=relay.Session;
        relay.Lost(0);
        Check(!relay.Resume("another",1200,true,true),"stale mix cannot attach");
        Check(!relay.Resume(token,2200,false,true),"stopped host cannot be restarted by a reconnect");
        Check(!relay.Resume(token,2600,true,false),"revoked permission refuses reconnect");
        Check(relay.Resume(token,6000,true,true),"existing mix survives a six second gap");
        Check(!relay.Resume(token,6500,true,true),"resume is one-shot");
        relay.Lost(8000);
        Check(!relay.Resume(token,24500,true,true),"expired mix cannot be revived");
        relay.Clear();Check(!relay.Resume(token,8500,true,true),"handoff clears the resume window");
        for(int i=0;i<4;i++)Check(PlaybackDelay.Preset(PlaybackDelay.Value(i))==i,"preset round trip "+i);
        Check(PlaybackDelay.Value(3)==150 && PlaybackDelay.Preset(50)==4 && PlaybackDelay.Blocks(150)==2,"ultra low delay and custom range");
        Check(LinkedRoutes.CanRelease(8,8,OutputChoice.Computer,OutputChoice.Phone,true,false),"matching phone release");
        Check(!LinkedRoutes.CanRelease(8,7,OutputChoice.Computer,OutputChoice.Phone,true,false),"stale release");
        Check(!LinkedRoutes.CanRelease(0,0,OutputChoice.Computer,OutputChoice.Phone,true,false),"no transaction");
        Check(!LinkedRoutes.CanRelease(8,8,OutputChoice.Computer,OutputChoice.Both,true,false),"mix never releases PC");
        Check(!LinkedRoutes.CanRelease(8,8,OutputChoice.Computer,OutputChoice.Phone,false,false),"revoked release");
        Check(!LinkedRoutes.CanRelease(8,8,OutputChoice.Computer,OutputChoice.Phone,true,true),"busy release");
        Check(LinkedRoutes.Failure("projection")!=null && LinkedRoutes.Failure("ok")==null,"projection consent feedback");
        foreach(var source in Enum.GetValues<OutputChoice>()){
            foreach(var phone in new[]{true,false})foreach(var cast in new[]{false,true}){
                var goal=RoutePolicy.ForSource(source,phone,cast);
                bool pcOn=source is OutputChoice.Both or OutputChoice.Computer;
                bool phoneOn=source is OutputChoice.Both or OutputChoice.Phone;
                Check((goal is OutputChoice.Both or OutputChoice.Phone)==(phone?cast:phoneOn) &&
                      (goal is OutputChoice.Both or OutputChoice.Computer)==(phone?pcOn:cast),
                    $"badge source={source} phone={phone} send={cast} isolates the other source");
            }
        }
        var handoff=new RoomMix(50);
        int writes=0;
        int ApplyLevel(string ip,int v,bool high){writes++;return v;}
        handoff.Load([("A",61),("B",30)]);
        Check(handoff.Restore("A",61,61,true,false,ApplyLevel)==null &&
              handoff.Restore("B",30,30,true,false,ApplyLevel)==null && writes==0,"matching levels do not trigger writes");
        handoff.Load([("B",30),("A",61)]);
        handoff.Load([("B",30),("A",60)]);
        Check(handoff.Master==50 && handoff.Levels["A"]==61 && handoff.Levels["B"]==30,"briefly ignore stale startup readings");
        handoff.Load([("B",30),("A",60)],Environment.TickCount64+5000);
        Check(handoff.Levels["A"]==60 && handoff.Levels["B"]==30 && handoff.Master==50 && writes==0,
            "accept stable 60 after 61 with no corrective write");
        Check(handoff.Restore("A",60,61,true,false,ApplyLevel)==null && writes==0 && handoff.Levels["A"]==60,
            "respect one point lower at handoff without turning up the speaker");
        Check(handoff.Restore("B",30,30,false,false,ApplyLevel)==null && writes==0,"ordinary feedback is read-only");
        Check(handoff.Restore("A",72,60,true,false,ApplyLevel)==60 && writes==1,"still enforce a lower safety ceiling");
        handoff.Apply("A",61,false,90,_=>true,ApplyLevel);
        handoff.Load([("A",60),("B",30)]);
        Check(handoff.Levels["A"]==61 && handoff.Master==50 && writes==2,"explicit edit supersedes readback");
        Check(RoutePolicy.Current(false,false,false,false)==OutputChoice.Local,"local output");
        Check(RoutePolicy.Current(true,false,false,false)==OutputChoice.Phone,"phone output");
        Check(RoutePolicy.Current(false,false,true,false)==OutputChoice.Computer,"PC output");
        Check(RoutePolicy.Current(false,true,true,true)==OutputChoice.Both,"dual output");
        Check(RoutePolicy.Current(false,true,true,false)==null,"pending mix not shown as active");
        Check(!RoutePolicy.StopOnLeave("pc",true,true,true,true),"silent PC kept after explicit switch");
        Check(RoutePolicy.StopOnLeave("local",true,false,true,false),"both local stops even a non-silent PC");
        Check(!RoutePolicy.StopOnLeave("local",false,false,true,false),"denied host control respected");
        Check(RoutePolicy.StopOnLeave("",true,true,true,true),"legacy quiet host cleanup");
        var choices=new[]{OutputChoice.Both,OutputChoice.Computer,OutputChoice.Phone,OutputChoice.Local};
        var expected=new RouteStep[,]{
            { RouteStep.None,RouteStep.DropPhone,RouteStep.HandBack,RouteStep.StopBoth },
            { RouteStep.InviteMix,RouteStep.None,RouteStep.InvitePhone,RouteStep.StopComputer },
            { RouteStep.InviteMix,RouteStep.YieldComputer,RouteStep.None,RouteStep.StopPhone },
            { RouteStep.InviteMix,RouteStep.StartComputer,RouteStep.InvitePhone,RouteStep.None }
        };
        for(int i=0;i<4;i++)for(int k=0;k<4;k++)
            Check(RoutePolicy.Next(choices[i],choices[k])==expected[i,k],$"route {choices[i]} to {choices[k]}");
        var shared=new RoomSync();
        var living=new Speaker("127.0.0.2","screen","a");
        var bedroom=new Speaker("127.0.0.3","screen","b");
        var rooms=new System.Text.Json.Nodes.JsonArray(
            new System.Text.Json.Nodes.JsonObject{["id"]=living.Id,["on"]=true},
            new System.Text.Json.Nodes.JsonObject{["id"]=bedroom.Id,["on"]=true});
        Check(!shared.Next(2),"no unnegotiated room writes");
        shared.Begin();shared.Publish([living.Id,bedroom.Id]);int rev=shared.Revision;
        shared.Publish([bedroom.Id,living.Id]);
        Check(rev==shared.Revision && shared.Next(2) && !shared.Next(1),"stable room order and acknowledgement");
        Check(RoomSync.Match(rooms,[bedroom,living],true)?.Count==2,"phone group matches independently discovered PC devices");
        Check(RoomSync.Match(rooms,[living],true)==null,"unknown room cannot silently replace the active group");
        rooms[1]!["on"]=false;
        Check(RoomSync.Match(rooms,[living],true)?.Count==1,"known active subset accepted");
        shared.Reset();Check(shared.Ack==0 && !shared.Ready,"discard old connection edit acknowledgements");
        const string exe="app.exe";
        string Rule(int proto,string ip)=>$"v2.33|Action=Allow|Active=TRUE|Dir=In|Protocol={proto}|Profile=Private|App={exe}|RA4={ip}|";
        var tcp=Rule(6,living.Id);var udp=Rule(17,living.Id);
        var ids=new[]{living.Id,bedroom.Id};
        Check(SpeakerFirewall.Missing(ids,exe,tcp,udp).SequenceEqual([bedroom.Id]),"detect missing bedroom");
        tcp+="RA4="+bedroom.Id+"|";
        Check(SpeakerFirewall.Missing(ids,exe,tcp,udp).SequenceEqual([bedroom.Id]),"UDP coverage also required");
        udp+="RA4="+bedroom.Id+"|";
        Check(SpeakerFirewall.Missing(ids,exe,tcp,udp).Length==0,"existing pair needs no authorization");
        Check(SpeakerFirewall.Missing(ids,"other",tcp,udp).Length==2 &&
            SpeakerFirewall.Missing(ids,exe,tcp,udp.Replace("Private","Public")).Length==2,"ignore unrelated and public rules");
        Check(SpeakerFirewall.Missing(["127.0.0.4"],exe,tcp,udp).Length==1,"DHCP changes invalidate coverage");
        var recover=new RelayWindow();var refId=Guid.NewGuid().ToString("N");
        recover.Join(refId);recover.Lost(100);
        Check(recover.Interrupted && !recover.Resume("other",200,true,true) &&
            recover.Resume(refId,200,true,true),"same pending mix can resume after lost first acknowledgement");
        var balance=new RoomMix(50);
        balance.Load([("a",30),("b",50)]);
        int Change(string? room,int value) {
            int count=0;
            balance.Apply(room,value,false,60,_=>true,(id,v,c)=>{count++;return v;});
            return count;
        }
        bool Pair(int a,int b)=>balance.Levels["a"]==a && balance.Levels["b"]==b;
        Check(Change(null,55)==2 && Pair(35,55),"master 50 -> 55 preserves initial room delta");
        balance.Load([("a",30),("b",50)]);
        Check(Pair(35,55),"out-of-order pre-edit echo ignored");
        for(int i=54;i>=30;--i)Change(null,i);
        Check(Pair(10,30),"equal to baseline minimum remains relative");
        Change(null,25);
        Check(Pair(25,25),"strictly below original 30 merges at 25");
        Change(null,31);Check(Pair(31,31),"raise after merge stays together");
        Change("a",20);Change(null,36);Check(Pair(25,36),"single edit captures new baseline");
        Change(null,0);Change(null,50);Check(Pair(50,50),"zero clears balance");
        Change("a",85);Change(null,90);Check(Pair(100,90),"upper clip");
        Change(null,50);Check(Pair(85,50),"upper clipping is reversible");
        Change("a",30);
        for(int i=0;i<50;i++){Change(null,56);Change(null,41);Change(null,55);}
        Check(Pair(35,55),"fast alternating commits have no cumulative drift");
        var restored=new RoomMix(55,balance.Origin);
        restored.Load([("a",35),("b",55)]);
        Check(restored.Preview(33).Select(g=>g.To).SequenceEqual([13,33]),"handoff preserves original merge point");
        var net=new NetworkAudio();
        var f=new float[Aac.Samples];
        var pcm=new short[Aac.Samples];
        Array.Fill(pcm,(short)16384);
        byte[] frame=MemoryMarshal.AsBytes(pcm.AsSpan()).ToArray();
        var fast=new NetworkAudio();fast.Tune(150);
        fast.Push(frame);fast.Read(f);
        Check(f.All(v=>v==0),"ultra waits for a second block");
        fast.Push(frame);fast.Read(f);
        Check(f.All(v=>Math.Abs(v-.5f)<.001f),"ultra starts with two blocks");
        fast.Tune(250);
        Check(fast.Buffered>0 && fast.TargetMs==64,"retune retains queued audio");
        fast.Read(f);
        Check(f.All(v=>Math.Abs(v-.5f)<.001f),"no forced silent block when changing preset");
        fast.Read(f);
        Check(fast.Underruns==1 && fast.TargetMs==64 && fast.WaitMs==-1,"starvation leaves the latency budget unchanged");
        for(int i=0;i<2;i++)fast.Push(frame);
        fast.Read(f);
        Check(fast.TargetMs==64 && f.All(v=>Math.Abs(v-.5f)<.001f),"short burst resumes one block early");
        fast.Push(frame);fast.Read(f);
        Check(f.All(v=>Math.Abs(v-.5f)<.001f),"speech resumes after jitter");
        for(int i=0;i<2200;i++){fast.Push(frame);fast.Read(f);}
        Check(fast.TargetMs==64 && fast.Underruns==1,"stable audio stays at the baseline");
        for(int i=0;i<6;i++){
            for(int k=0;k<7;k++)fast.Push(frame);
            for(int k=0;k<14;k++)fast.Read(f);
        }
        Check(fast.TargetMs==64,"one short burst has hysteresis at 250 ms");
        fast.Clear();Check(fast.Buffered==0 && fast.WaitMs<0 && fast.TargetMs==64,"new session resets adaptive buffer");
        fast.Tune(150);
        fast.Push(frame);fast.Push(frame);fast.Read(f);fast.Read(f);
        long prior=fast.Underruns;
        fast.Push(frame.AsSpan(0,frame.Length-144));fast.Read(f);
        Check(fast.Underruns==prior && f.All(v=>Math.Abs(v-.5f)<.001f),"short clock-adjusted block still plays");
        Check(fast.ShortBlocks>0,"sub-millisecond deficit corrected at the same target");
        fast.Push(frame.AsSpan(0,frame.Length/2));fast.Read(f);
        Check(fast.TargetMs==42 && f[80]>.4f && f[^1]==0 && f[1000]<f[800],"real loss preserves valid tail with stereo fade");
        net.Push(frame);net.Read(f);
        Check(f.All(v=>v==0) && net.Buffered==21,"network prebuffer");
        for(int i=0;i<25;i++)net.Push(frame);
        Check(net.Buffered<=342 && net.Trims>0,"bounded jitter queue");
        net.Read(f);Check(f.All(v=>Math.Abs(v-.5f)<.001f),"network stereo decode");
        net.Clear();
        var m=new AudioMix{Enabled=true};
        var options=new LinkSettings{Pc=50,Phone=70,Limit=true};
        m.Set(options);
        for(int i=0;i<PlaybackDelay.Blocks(400);i++)m.Incoming.Push(frame);
        var phoneSamples=new short[Aac.Samples];var pcSamples=new short[Aac.Samples];
        Array.Fill(f,.2f);m.Process(f,phoneSamples,pcSamples);
        Check(Math.Abs(phoneSamples[100]-11468)<2 && Math.Abs(pcSamples[100]-3276)<2,
            "source-only samples isolated before mix on same tick");
        Check(Math.Abs(f[100]-.45f)<.0001f && m.Both==1,"two source gain sum");
        options.Pc=100;options.Phone=100;
        m.Set(options);
        Array.Fill(f,1f);m.Process(f);
        Check(f.All(v=>v<=.961f && v>.9f),"sum limiter");
        options.Duck=true;m.Set(options);
        for(int i=0;i<48;i++){
            m.Incoming.Push(frame);Array.Fill(f,.03f);m.Process(f);
        }
        Check(m.BackgroundGain is >.31f and <.33f,"automatic background reduction");
        for(int i=0;i<120;i++){Array.Fill(f,.03f);m.Process(f);}
        Check(m.BackgroundGain>.99f,"smooth recovery from ducking");
        var inherited=System.Text.Json.JsonSerializer.Deserialize<LinkSettings>("""{"Duck":true,"Pc":80}""")!;
        Check(inherited.DuckPercent==32 && inherited.Duck,"existing settings inherit 32% without losing the switch");
        inherited.DuckPercent=119;inherited.Normalize();
        Check(inherited.DuckPercent==100,"retained level bounded above");
        inherited.DuckPercent=-3;inherited.Normalize();
        Check(inherited.DuckPercent==0,"retained level bounded below");
        options.Pc=80;options.Phone=70;
        m.Clear();
        for(int i=0;i<PlaybackDelay.Blocks(400);i++)m.Incoming.Push(frame);
        foreach(int percent in new[]{32,15,0,60,37,100,1,99,32}){
            options.DuckPercent=percent;
            m.Set(options);
            var saved=System.Text.Json.JsonSerializer.Deserialize<LinkSettings>(
                System.Text.Json.JsonSerializer.Serialize(options))!;
            Check(saved.DuckPercent==percent && saved.Pc==80,"retained ratio persists independently "+percent);
            var before=m.BackgroundGain;
            float goal=percent/100f;
            for(int i=0;i<170;i++){
                Array.Fill(f,.25f);m.Incoming.Push(frame);
                m.Process(f,phoneSamples,pcSamples);
                if(i==0)Check(Math.Abs(f[0]-(.35f+.2f*before))<.0003f &&
                    Math.Abs(m.BackgroundGain-before)<=.411f,"smooth live change "+percent);
            }
            Check(Math.Abs(m.BackgroundGain-goal)<.0001f && Math.Abs(f[100]-(.35f+.2f*goal))<.0001f &&
                Math.Abs(pcSamples[100]-6553)<2 && Math.Abs(phoneSamples[100]-11468)<2,
                "only mixed PC audio is affected at "+percent+"%");
        }
        options.Duck=false;m.Set(options);
        for(int i=0;i<170;i++){Array.Fill(f,.25f);m.Incoming.Push(frame);m.Process(f);}
        Check(m.BackgroundGain==1f && Math.Abs(f[0]-.55f)<.001f,"switch off restores PC while phone continues");
        options.Pc=100;options.Phone=100;

        m.Clear();options.Duck=false;options.PcDelay=15;options.PhoneDelay=0;m.Set(options);
        Array.Clear(f);f[0]=.25f;m.Process(f);
        Check(f[0]==0 && f[1440]==.25f,"15ms PC offset");
        m.Clear();options.PcDelay=0;options.PhoneDelay=10;m.Set(options);
        for(int i=0;i<PlaybackDelay.Blocks(400);i++)m.Incoming.Push(frame);
        Array.Clear(f);f[0]=.2f;m.Process(f);
        Check(f[0]==.2f && f[959]==0 && f[960]==.5f,"10ms independent phone offset");
        string challenge=new('A',24);
        byte[] reply=Encoding.UTF8.GetBytes($"CozyTingPhone/1 {challenge} Test handset");
        Check(FindPhone.Parse(reply,challenge,IPAddress.Parse("10.1.2.3"))?.Name=="Test handset","matching discovery response");
        Check(FindPhone.Parse(reply,"other",IPAddress.Parse("10.1.2.3"))==null,"stale discovery response ignored");
        Check(FindPhone.Parse(reply,challenge,IPAddress.Parse("192.0.2.2"))==null,"non-private peer excluded");
        return 0;
    }
}
