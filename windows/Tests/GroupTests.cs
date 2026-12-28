using NAudio.MediaFoundation;
using System.Diagnostics;
using System.Text.Json;

namespace CozyTing;
internal static class GroupTests
{
    static void Ensure(bool condition,string name)
    {
        if(!condition) throw new Exception(name);
        Console.WriteLine("PASS "+name);
    }
    static async Task Until(Func<bool> test,int timeout=5500)
    {
        var t=Stopwatch.StartNew();
        while(!test()){
            if(t.ElapsedMilliseconds>timeout) throw new TimeoutException("No receiver progress");
            await Task.Delay(50);
        }
    }
    [STAThread]
    static int Main(string[] args)
    {
        if(args is ["--verify-companion",var phone]) return CompanionCheck.Live(phone).GetAwaiter().GetResult();
        if(args is ["--verify-channels",var version]) return UpdateCheck.Probe(version).GetAwaiter().GetResult();
        if(args is ["--update"]) return UpdateCheck.Run().GetAwaiter().GetResult();
        if(args is ["--verify-release"] or ["--verify-release",_,_]) return UpdateCheck.VerifyBuild(args).GetAwaiter().GetResult();
        if(args is ["--vendor-check"]) return DriverCheck.VerifyVendor().GetAwaiter().GetResult();
        if(args.Contains("--layout")) return LayoutCheck.Run();
        if(args.Contains("--peer")) return PeerCheck.Run().GetAwaiter().GetResult();
        if(args.Contains("--mix")) return MixCheck.Run();
        if(args.Contains("--cable")) return CableVisibilityCheck.Run();
        MediaFoundationApi.Startup();
        try {return Run().GetAwaiter().GetResult();}
        finally {MediaFoundationApi.Shutdown();}
    }
    static async Task<int> Run()
    {
        using var a=new Receiver("127.0.0.2",40);
        using var b=new Receiver("127.0.0.3",60);
        try {
            var left=new Speaker(a.Ip,"Display","A");
            Directory.CreateDirectory(Settings.Folder);
            MiPlay.Diagnostics();
            var right=new Speaker(b.Ip,"Display","B");
            var save=new Settings{Target=left};
            save.Save();
            var migrated=Settings.Load();
            Ensure(migrated.Targets?.Single()==left && migrated.Protect && migrated.Threshold==60,"upgrade selection 0.1.0");
            migrated.Select([left,right]);migrated.SetTrim(right,120);
            migrated.Protect=false;migrated.Threshold=75;migrated.Save();
            var restored=Settings.Load();
            Ensure(restored.Targets?.Count==2 && restored.Trim(right)==120 && restored.Trim(left)==0 && !restored.Protect && restored.Threshold==75,"two selections, guard and room delay persisted");
            var newRight=right with { Id="127.0.0.4" };
            RoomSelection.Match(restored,[left,newRight]);
            Ensure(restored.Trim(newRight)==120 && restored.Targets?.Last().Id==newRight.Id,"delay follows unique room after DHCP");
            MiPlay.Guard(true,60);
            using(var abandoned=new Streamer(null,400,waitForRoute:true)){
                Ensure(await abandoned.Prepare([a.Ip,b.Ip]),"prepare both controls before relinquishing playback");
                Ensure(a.Sessions==0 && b.Sessions==0 && a.Changes.IsEmpty && b.Changes.IsEmpty,
                    "aborted preparation never opens a stream or changes volume");
            }
            using var stream=new Streamer(null,400,waitForRoute:true);
            stream.Adjust(b.Ip,120);
            Ensure(await stream.Prepare([a.Ip,b.Ip]) && a.Sessions==0 && b.Sessions==0,
                "retrying a prepared handoff is silent until commit");
            var start=await stream.Connect([a.Ip,b.Ip,a.Ip],400);
            Ensure(a.Sessions==1 && b.Sessions==1 && a.Volume==40 && b.Volume==60,
                "one commit per receiver preserves independent levels");
            Ensure(start.Receivers.Length==2 && a.Multi && b.Multi,"multi_room handshake and deduplication");
            await Until(()=>a.Offsets.Count>0 && b.Offsets.Count>0);
            Ensure(b.Offsets.Last()-a.Offsets.Last()==120000,"startup offset +120 ms");
            stream.Adjust(b.Ip,0);await Until(()=>b.Offsets.Count>=2);
            Ensure(b.Offsets.Last()==a.Offsets.Last() && a.Offsets.Count==1,"zeroing B leaves A unchanged");
            int connecting=stream.Frames;
            await stream.TestSound();
            Ensure(stream.Active==0 && stream.Frames>connecting+40,
                "pending endpoint binding cannot leak the first audio packets");
            stream.RouteReady();
            await stream.TestSound();
            await Until(()=>a.Packets.Count>=85 && b.Packets.Count>=85);
            a.SignalPause(77);
            await Until(()=>stream.TakeReceiverKey()==1);
            a.SignalPause(77);
            await Task.Delay(90);
            Ensure(stream.TakeReceiverKey()==0,"duplicate screen press is consumed once");
            b.SignalPause(85);
            await Until(()=>stream.TakeReceiverKey()==1);
            Ensure(ScreenCycle.ActionFor(1,false)==1 && ScreenCycle.ActionFor(1,true)==2 &&
                ScreenCycle.ActionFor(2,false)==0 && ScreenCycle.ActionFor(2,true)==2,
                "second key-pause restores only a held player");
            Ensure(ScreenCycle.ActionFor(3,true)==0 && ScreenCycle.ActionFor(4,false)==0,
                "skip keys cannot wake a paused player");
            Ensure(!ScreenCycle.ReleaseDisplay(true,1300,true,false) &&
                !ScreenCycle.ReleaseDisplay(true,7000,true,false) &&
                ScreenCycle.ReleaseDisplay(false,100,true,false) &&
                ScreenCycle.ReleaseDisplay(true,2000,true,true) &&
                ScreenCycle.ReleaseDisplay(true,2000,false,false),
                "a held A2DP group survives the delayed audio tail and releases on direct play");
            string Auto(string pc,string mobile,string recent="") =>
                SpeakerTracks.Resolve(true,"auto",true,pc,mobile,recent);
            Ensure(Auto("music","none","phone")=="pc" && Auto("none","music","pc")=="phone" &&
                Auto("none","none")=="" && Auto("speech","none")=="" && Auto("none","speech")=="",
                "only playing sources are eligible and books stay protected even alone");
            Ensure(Auto("music","music")=="pc" && Auto("music","music","phone")=="phone" &&
                Auto("music","speech","phone")=="pc" && Auto("speech","music","pc")=="phone" &&
                Auto("other","music","pc")=="phone","automatic mode targets one active music player");
            Ensure(SpeakerTracks.Resolve(true,"phone",true,"music","speech","")=="" &&
                SpeakerTracks.Resolve(true,"phone",false,"music","speech","")=="phone" &&
                SpeakerTracks.Resolve(true,"pc",true,"none","music","")=="" &&
                SpeakerTracks.Resolve(false,"phone",true,"music","music","phone")=="pc",
                "a fixed target cannot fall back or override book protection during a mix");
            var prefs=new LinkSettings();
            Ensure(prefs.TrackChoice=="auto" && prefs.SkipBooks && SpeakerTracks.Kind("番茄畅听","Music")=="speech",
                "book protection defaults on for dual casting");
            await Task.Delay(380);
            a.SignalTrack(false,78);
            await Until(()=>stream.TakeReceiverKey()==3);
            b.SignalTrack(true,86);
            await Until(()=>stream.TakeReceiverKey()==4);
            Ensure(stream.TakeReceiverKey()==0,"two receivers preserve previous and next directions");
            var savedCycle=new ScreenCycle("session",new[]{a.Ip,b.Ip});
            Ensure(!savedCycle.Matches("other",new(){a.Ip,b.Ip}) &&
                !savedCycle.Matches("session",new(){a.Ip}) && savedCycle.Matches("session",new(){b.Ip,a.Ip}),
                "route and receiver changes invalidate the screen hold");
            var pa=a.Packets.ToArray();var pb=b.Packets.ToArray();
            Ensure(Enumerable.Range(0,85).All(i=>pa[i].AsSpan(4,4).SequenceEqual(pb[i].AsSpan(4,4)) &&
                pa[i].AsSpan(12).SequenceEqual(pb[i].AsSpan(12))) && stream.Active>30,
                "85 encoded audio packets, same PTS and transport payload with non-silent signal");
            stream.Adjust(a.Ip,-60);await Until(()=>a.Offsets.Count>=2);
            Ensure(b.Offsets.Last()-a.Offsets.Last()==60000 && b.Offsets.Count==2,"A advances 60 ms without modifying B");
            stream.Delay(550);await Until(()=>a.Offsets.Count>=3 && b.Offsets.Count>=3);
            Ensure(b.Offsets.Last()-a.Offsets.Last()==60000,"group rebase keeps room corrections");
            int leftCount=a.Sessions, rightCount=b.Sessions;
            await stream.ReflectPause(true);
            await Until(()=>a.Pauses==1 && b.Pauses==1);
            await Task.Delay(350);
            var stopped=a.Packets.Count;
            await Task.Delay(6000);
            Ensure(a.Packets.Count==stopped && stream.DisplayPaused,"pause stops audio while keeping control alive");
            b.SignalPause(94);
            await Until(()=>stream.TakeReceiverKey()==1);
            await stream.ReflectPause(false);
            await Until(()=>a.Resumes==2 && b.Resumes==2 && a.Packets.Count>stopped);
            Ensure(a.Sessions==leftCount && b.Sessions==rightCount && !stream.DisplayPaused,"both receivers resume without a reconnect");
            var sentChanges=(a.Changes.Count,b.Changes.Count);
            int? ReadGain(Receiver s)=>stream.Stats().Receivers.First(r=>r.Ip==s.Ip).Volume;
            a.PhysicalVolume(35,true);
            await Until(()=>ReadGain(a)==35);
            Ensure(ReadGain(b)==60,"receiver volume notification updates one room");
            b.PhysicalVolume(55,false);
            await Until(()=>ReadGain(b)==55);
            Ensure(ReadGain(a)==35,"missed notification recovered by volume query");
            a.PhysicalVolume(40,true);b.PhysicalVolume(60,true);
            await Until(()=>ReadGain(a)==40 && ReadGain(b)==60);
            Ensure(sentChanges==(a.Changes.Count,b.Changes.Count),"level feedback never writes to either receiver");
            var mixer=new RoomMix();
            mixer.Update(stream.Stats().Receivers);
            Ensure(mixer.Levels[a.Ip]==40 && mixer.Levels[b.Ip]==60,"read current volumes 40/60");
            var id=stream.Silence.Id;
            System.Text.Json.Nodes.JsonObject MuteRequest(string handle,bool value)=>new(){
                ["op"]="castMute",["muteSession"]=handle,["on"]=value};
            Ensure(stream.Silence.Handle(MuteRequest(id,true)),"phone mutes the speaker bus");
            var frames=stream.Frames;
            await Until(()=>stream.Frames>frames+3);
            var quiet=stream.Active;
            var leftSessions=a.Sessions;
            var rightSessions=b.Sessions;
            await stream.TestSound();
            Ensure(stream.Active==quiet && stream.Frames>frames+30 && a.Sessions==leftSessions &&
                b.Sessions==rightSessions && a.Volume==40 && b.Volume==60,
                "muted bus keeps transport and independent speaker gains");
            Ensure(!stream.Silence.Handle(MuteRequest("expired",false)) && stream.Silence.Muted,
                "a stale phone command cannot unmute a new connection");
            Ensure(stream.Silence.Handle(MuteRequest(id,false)),"reconnected phone can restore the current session");
            await stream.TestSound();
            Ensure(stream.Active>quiet && a.Volume==40 && b.Volume==60,"audio resumes without changing gains");
            var health=new StreamHealth();
            a.SignalSeize();
            await Until(()=>stream.Stats().Receivers.Any(r=>r.Notifies?.Any(n=>n.EndsWith(" seize=2"))==true));
            Remote FirstRoom()=>stream.Stats().Receivers.Single(r=>r.Ip==a.Ip);
            var snapshot=FirstRoom();
            var verifying=Stopwatch.StartNew();
            Ensure(health.Observe(snapshot,0)==Ownership.Checking,"wire seize indication starts verification");
            await Task.Delay(1650);
            await Until(()=>FirstRoom().Acks>snapshot.Acks,6000);
            Ensure(health.Observe(FirstRoom(),verifying.ElapsedMilliseconds)==Ownership.Continuing && a.Sessions==1,"healthy real transport survives one seize notification");
            Ensure(health.Observe(FirstRoom(),verifying.ElapsedMilliseconds+4000)==Ownership.Normal,"persisting history is consumed once");
            int asks=0;
            bool Apply(string? ip,int value,bool confirm,bool protection=true) => mixer.Apply(ip,value,protection,60,
                elevated=>{asks++;return confirm;},stream.Volume);
            Ensure(!Apply(null,70,false) && asks==1 && a.Changes.IsEmpty && b.Changes.IsEmpty,"decline high volume before any member changes");
            Ensure(Apply(null,70,true) && asks==2,"one approval covers the group");
            await Until(()=>a.Volume==50 && b.Volume==70);
            Ensure(Apply(b.Ip,80,false) && asks==2,"already above threshold");
            await Until(()=>b.Volume==80);
            Ensure(a.Volume==50 && mixer.Master==70,"per-room volume leaves master and other receiver unchanged");
            Apply(b.Ip,40,false);await Until(()=>b.Volume==40);
            Ensure(!Apply(b.Ip,100,false) && asks==3 && b.Volume==40,"new crossing prompts again");
            Ensure(!Apply(null,85,false) && asks==4 && a.Volume==50 && b.Volume==40,"guard includes low member even with high master");
            Apply(null,50,false);await Until(()=>a.Volume==30 && b.Volume==20);
            Apply(null,39,false);await Until(()=>a.Volume==39 && b.Volume==39);
            Ensure(mixer.Master==39,"below the original minimum both receivers merge");
            MiPlay.Guard(false,60);
            Apply(null,100,false,false);
            await Until(()=>a.Volume==100 && b.Volume==100);
            Ensure(asks==4,"guard off allows 100 percent on both loopback endpoints");
            Apply(null,0,false,false);await Until(()=>a.Volume==0 && b.Volume==0);
            Apply(null,45,false,false);await Until(()=>a.Volume==45 && b.Volume==45);
            Ensure(mixer.Master==45,"master sends exact value to every member");
            await SystemVolumeCheck.Run(a,b,stream,mixer,Ensure);
            MiPlay.Guard(true,60);
            Ensure(stream.Volume(b.Ip,100,false)==60,"native guard clamp");
            await Until(()=>b.Volume==60);
            stream.Adjust(b.Ip,160);await Until(()=>b.Offsets.Last()-a.Offsets.Last()==220000);
            int before=a.Packets.Count;
            stream.Leave(b.Ip);
            await Until(()=>stream.Stats().Receivers.Length==1);
            await Task.Delay(400);
            stream.Join(b.Ip);
            await Until(()=>b.Sessions==2 && stream.Stats().Receivers.Count(x=>x.Streaming)==2,12500);
            Ensure(a.Sessions==1 && a.Packets.Count>before && b.Offsets.Last()-a.Offsets.Last()==220000,"hot leave and join retain offset; A never reconnected");
            b.Drop();
            await Until(()=>b.Sessions>=3 && stream.Stats().Receivers.Count(x=>x.Streaming)==2,14500);
            Ensure(a.Sessions==1 && b.Offsets.Last()-a.Offsets.Last()==220000,"recovery after dropped B connection retains offset");
            var keptA=a.Volume;var keptB=b.Volume;
            stream.Verify([]);
            var first=a.Sessions;var second=b.Sessions;
            a.Drop();b.Drop();
            await Until(()=>stream.Stats().Receivers.Count(r=>r.Phase=="reconnecting")==2);
            await Task.Delay(3300);
            Ensure(first==a.Sessions && second==b.Sessions,"no retry while offline");
            stream.Verify([a.Ip]);
            await Until(()=>a.Sessions==first+1 && stream.Stats().Receivers.Count(r=>r.Streaming)==1,12000);
            Ensure(b.Sessions==second,"only the verified speaker returns");
            stream.Verify([b.Ip]);
            await Until(()=>b.Sessions==second+1 && stream.Stats().Receivers.Count(r=>r.Streaming)==2,12000);
            var sent=a.Packets.Count;
            await Until(()=>a.Packets.Count>sent+20 && stream.Stats().Receivers.All(r=>r.Written>15));
            Ensure(keptA==a.Volume && keptB==b.Volume,"independent room levels survive both reconnects");
            Ensure(a.Sessions==first+1 && b.Sessions==second+1,"both recovered on the original stream");
            return 0;
        } catch(Exception ex){
            Console.Error.WriteLine(ex);
            Console.Error.WriteLine($"A {a.Problem}, B {b.Problem} sessions {a.Sessions}/{b.Sessions}, packets {a.Packets.Count}/{b.Packets.Count}, levels {a.Volume}/{b.Volume}");
            return 1;
        }
    }
}
