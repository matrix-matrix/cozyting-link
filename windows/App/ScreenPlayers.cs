using System.Text.Json.Nodes;
using Windows.Media.Control;
using Player = Windows.Media.Control.GlobalSystemMediaTransportControlsSession;
using Status = Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus;

namespace CozyTing;

// A held session is a capability to resume that particular player only.
// No broadcast Play/Pause key. System media keys could start a different app.
internal sealed class ScreenCycle
{
    public readonly string Id = Guid.NewGuid().ToString("N");
    public readonly string Route;
    public readonly string[] Devices;
    public readonly long Started = Environment.TickCount64;
    public readonly List<Player> Players=new();
    public int Sources=3;
    public bool PhoneAsked;
    public bool PhoneHeld;
    public ScreenCycle(string route, IEnumerable<string> devices) {
        Route=route;
        Devices=devices.ToArray();
    }
    public bool Matches(string route,HashSet<string> ids) =>
        Route==route && ids.SetEquals(Devices) && Environment.TickCount64-Started<1800000;
    public bool HasHold => PhoneHeld || Players.Any(Paused);
    internal static bool Paused(Player player) {
        try { return player.GetPlaybackInfo()?.PlaybackStatus==Status.Paused; }
        catch { return false; }
    }
    // A2DP can drain for more than a second after both players acknowledge
    // Pause. A falling peak cannot invalidate a held media session.
    public static bool ReleaseDisplay(bool matches,long ageMs,bool held,bool restarted) =>
        !matches || ageMs>1200 && (!held || restarted);
    public bool Restarted => Players.Any(p=>{
        try { return p.GetPlaybackInfo()?.PlaybackStatus==Status.Playing; }
        catch { return false; }
    }) || PhoneRestarted;
    public bool PhoneRestarted;
    public static int ActionFor(int key,bool held) =>
        key is not (1 or 2) ? 0 : held ? 2 : key==1 ? 1 : 0;
}

internal sealed partial class MainForm
{
    ScreenCycle? screenCycle;
    readonly Dictionary<int,ScreenCycle> sourceCycles=new();
    IEnumerable<ScreenCycle> HeldCycles(){
        if(screenCycle!=null)yield return screenCycle;
        foreach(var cycle in sourceCycles.Values)yield return cycle;
    }
    bool changingPlayers;
    long lastPress=-2000;
    string CurrentScreenRoute => !link.Online || !config.Link.Control || !Phone.Yes("control") ? "" :
        BtLive ? btSession : feeding ? relayWindow.Session : "";

    async Task WakeDisplay(Streamer owner) {
        try { await owner.ReflectPause(false); }
        catch(Exception ex) { TraceRoute("screen wake "+ex.GetType().Name); }
    }

    void PollScreenKey(Streamer owner) {
        if(owner.DisplayPaused && !changingPlayers) {
            var hold=screenCycle;
            if(hold==null || ScreenCycle.ReleaseDisplay(hold.Matches(CurrentScreenRoute,joined),
                Environment.TickCount64-hold.Started,hold.HasHold,hold.Restarted)) {
                // A local Play operation, changed route or released player
                // releases only the receiver pause. Never start a player here.
                screenCycle=null;
                _=WakeDisplay(owner);
            }
        }
        var input=owner.TakeAddressedKey();
        int key=unchecked((int)input);
        if(key==0 || closing || testing || busy || changingPlayers || btChanging ||
            Environment.TickCount64-lastPress<420 || joined.Count==0 || !reports.Values.Any(r=>r.Streaming)) return;
        string route=CurrentScreenRoute;
        var ip=new System.Net.IPAddress(System.Net.IPAddress.HostToNetworkOrder((int)(input>>32)) & 0xffffffffL).ToString();
        var device=Selected.Find(d=>d.Id==ip);
        if(device==null || !joined.Contains(ip))return;
        int bits=WireBits(device);
        if(bits==0)return;
        bool independent=feeding && HasSeparate;
        sourceCycles.TryGetValue(bits,out var isolated);
        if(isolated!=null && !isolated.Matches(route,joined)){sourceCycles.Remove(bits);isolated=null;}
        if(screenCycle is { } prior && !prior.Matches(route,joined))screenCycle=null;
        if(key is 3 or 4) {
            if(owner.DisplayPaused || screenCycle?.HasHold==true)return;
            lastPress=Environment.TickCount64;
            _=SkipFromScreen(owner,route,key,bits);
            return;
        }
        var previous=independent?isolated:screenCycle;
        var action=ScreenCycle.ActionFor(key,previous?.HasHold==true);
        if(action==0)return;
        lastPress=Environment.TickCount64;
        var cycle=action==2 ? previous! : new ScreenCycle(route,joined){Sources=bits};
        if(independent) {
            if(action==2)sourceCycles.Remove(bits);
            else sourceCycles[bits]=cycle;
        }else screenCycle=action==2 ? null : cycle;
        _=ControlScreenPlayers(owner,cycle,action==2);
    }

    void ScreenResponse(JsonObject msg) {
        if(HeldCycles().FirstOrDefault(s=>s.Id==msg.Text("cycle")) is not {} cycle || !cycle.PhoneAsked ||
           cycle.Route!=msg.Text("session") || !cycle.Matches(CurrentScreenRoute,joined) || msg.Text("action")!="pause")return;
        cycle.PhoneHeld=msg.Number("count")>0;
        TraceRoute($"screen phoneHeld={cycle.PhoneHeld}");
    }

    void ScreenPhoneState(JsonObject msg) {
        foreach(var cycle in HeldCycles())
        if(cycle.PhoneAsked && msg.ContainsKey("screenHold") &&
            Environment.TickCount64-cycle.Started>1400 && cycle.Matches(CurrentScreenRoute,joined)) {
            if(cycle.PhoneHeld && msg.Text("screenHold")!=cycle.Id && msg.Text("trackSession")==cycle.Route &&
                msg.Text("trackKind") is "music" or "speech" or "other")cycle.PhoneRestarted=true;
            cycle.PhoneHeld=msg.Text("screenHold")==cycle.Id;
        }
    }

    async Task ControlScreenPlayers(Streamer owner,ScreenCycle cycle,bool resume) {
        changingPlayers=true;
        int count=0;
        bool sent=false;
        bool Live() => session==owner && !closing && !busy && !btChanging &&
            cycle.Matches(CurrentScreenRoute,joined);
        try {
            if (!Live())return;
            if ((cycle.Sources&1)!=0 && cycle.Route!="" && (!resume || cycle.PhoneAsked)) {
                sent=link.Send(new {op="screenKey",action=resume?"resume":"pause",cycle=cycle.Id,session=cycle.Route});
                if (!resume) {
                    cycle.PhoneAsked=sent;
                    cycle.PhoneHeld=sent; // cleared on an empty acknowledgment or state report
                }
            }
            // Wake the speakers before restarting the players. Resume retains
            // the current sockets, room offsets and volumes.
            if(resume && owner.DisplayPaused) await owner.ReflectPause(false);
            Player[] players;
            if((cycle.Sources&2)==0) players=[];
            else if(resume) players=cycle.Players.ToArray();
            else {
                var manager=await GlobalSystemMediaTransportControlsSessionManager.RequestAsync()
                        .AsTask().WaitAsync(TimeSpan.FromMilliseconds(1300));
                players=manager.GetSessions().ToArray();
            }
            foreach(var player in players){
                if(!Live())break;
                try {
                    var info=player.GetPlaybackInfo();
                    if(info==null)continue;
                    if(resume) {
                        if(info.PlaybackStatus!=Status.Paused || !info.Controls.IsPlayEnabled)continue;
                        if(await player.TryPlayAsync().AsTask().WaitAsync(TimeSpan.FromMilliseconds(1000)))count++;
                    }else{
                        if(info.PlaybackStatus!=Status.Playing || !info.Controls.IsPauseEnabled)continue;
                        if(await player.TryPauseAsync().AsTask().WaitAsync(TimeSpan.FromMilliseconds(1000)) && Live()){
                            cycle.Players.Add(player);
                            count++;
                        }
                    }
                } catch(Exception ex) { TraceRoute("screen player "+ex.GetType().Name); }
            }
        } catch(Exception ex) { TraceRoute("screen service "+ex.GetType().Name); }
        finally{
            if(!resume && Live() && (!feeding || !HasSeparate) && (cycle.Players.Count>0 || cycle.PhoneHeld)){
                try { await owner.ReflectPause(true); }
                catch(Exception ex) { TraceRoute("screen reflect "+ex.GetType().Name); }
            }
            TraceRoute($"screen action={(resume?"resume":"pause")} pc={count} phone={sent}");
            changingPlayers=false;
        }
    }
}
