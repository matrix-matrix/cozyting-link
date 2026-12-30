using System.Net.NetworkInformation;

namespace CozyTing;

// A disconnected LAN costs no retry time. The 60 s budget starts only when the
// sender is back online and none of its intended speakers is playing.
internal sealed class NetworkRecovery
{
    long? since;
    long next;
    int attempts;
    public string Status { get; private set; } = "";
    public void Reset() { since=null; next=0; attempts=0; Status=""; }
    public string Observe(long now,bool lan,int live,int selected)
    {
        if(!lan){Reset();return Status="wifi";}
        if(selected<=0 || live>=selected){Reset();return Status;}
        if(live>0){since=null;return Status="partial";}
        if(!since.HasValue){since=now;attempts=0;next=0;}
        return Status=now-since.Value>=60_000?"local":"retry";
    }
    public void ProbeSoon() => next=0;
    public bool Probe(long now)
    {
        if(Status is not ("retry" or "partial") || now<next)return false;
        next=now+(++attempts switch {1=>4000,2=>7000,_=>Status=="partial"?30000:12000});
        return true;
    }
    public static string? Label(string? status) => status switch {
        "wifi"=>Words.Get("RouteNetwork"),"retry"=>Words.Get("RouteRetry"),"partial"=>Words.Get("RoutePartial"),
        "mix"=>Words.Get("RouteMix"),"local"=>Words.Get("NetworkFallback"),_=>null
    };
    public static Speaker? Match(Speaker old,IReadOnlyList<Speaker> selected,IReadOnlyList<Speaker> available)
    {
        if(string.IsNullOrWhiteSpace(old.Name) || old.Name==old.Id)return null;
        bool Same(Speaker d)=>old.SameReceiver(d) && (!old.Keyed || d.Keyed);
        var matches=available.Where(Same).ToArray();
        var exact=matches.FirstOrDefault(d=>d.Id==old.Id);
        if(exact!=null)return exact;
        return (old.Keyed || !string.IsNullOrWhiteSpace(old.Room)) && matches.Length==1 && selected.Count(Same)==1 &&
            selected.All(d=>d.Id!=matches[0].Id)?matches[0]:null;
    }
}

internal sealed partial class MainForm
{
    readonly NetworkRecovery recovery=new();
    int routeGeneration;
    bool verifying;
    bool RetryMember(Speaker d, string? expected=null) {
        if (closing || testing || busy || OutputBusy || !Chosen(d)) return false;
        if (session==null) {
            // Only a local click may go to the phone. Never echo a remote request.
            return expected==null && PhoneOwnsTiming && Phone.Number("retryReceiverV")==1 &&
                RoomSync.PhoneRoom(Phone,d.Id)!=null && Phone.Text("muteSession").Length>0 &&
                link.Send(new {op="retryReceiver",id=d.Id,sessionId=Phone.Text("muteSession")});
        }
        if ((expected!=null && session.Silence.Id!=expected) || !joined.Contains(d.Id) ||
            !MiPlay.HasLan || !session.Retry(d.Id)) return false;
        health.Remove(d.Id);
        TraceRoute($"retry-one slot={Selected.IndexOf(d)} live={joined.Count}");
        _=ProbeAfterDetach(session,routeGeneration,d.Id);
        return true;
    }
    async Task ProbeAfterDetach(Streamer owner,int generation,string id) {
        await Task.Delay(1250);
        if(!closing && session==owner && generation==routeGeneration && joined.Contains(id))recovery.ProbeSoon();
    }

    void ResetRecovery(){
        ++routeGeneration;
        recovery.Reset();
        verifying=false;
        if(!testing)session?.Verify([]);
    }
    void NetworkChanged(object? sender,EventArgs e)=>OnUi(()=>{
        if(closing || testing)return;
        ChangedLan();
        if(session==null)return;
        ResetRecovery();
        if(!MiPlay.HasLan)recovery.Observe(Environment.TickCount64,false,0,joined.Count);
        UpdateUi();
    });
    void CheckRoutes(int live)
    {
        if(testing || session==null || closing || busy)return;
        var status=recovery.Status;
        long now=Environment.TickCount64;
        var lan=live==joined.Count && live>0 || MiPlay.HasLan;
        var state=recovery.Observe(now,lan,live,joined.Count);
        if(status!=state){
            TraceRoute($"recovery={state} live={live} selected={joined.Count}");
            if(state=="wifi")session.Verify([]);
            UpdateUi();Share();
        }
        if(state=="local"){
            // A discrete PAUSE can never resume an already paused player.
            if(feeding)link.Send(new{op="lostSpeakers"});
            MediaKey("pause");
            _=Disconnect(Words.Get("NetworkFallback"));
            return;
        }
        if(!verifying && !scanning && recovery.Probe(now))
            _=VerifySpeakers(session,routeGeneration);
    }

    async Task VerifySpeakers(Streamer owner,int generation)
    {
        verifying=true;
        var before=Selected.ToList();
        try {
            var found=await Task.Run(MiPlay.Discover);
            if(generation!=routeGeneration || closing || session!=owner || busy || !MiPlay.HasLan ||
                !Selected.SequenceEqual(before))return;
            var permits=new List<string>();
            var refreshed=new List<Speaker>();
            foreach(var old in before){
                if(!joined.Contains(old.Id) || !reports.TryGetValue(old.Id,out var previous) ||
                   previous.Streaming || previous.RestartSuggested || previous.Error=="taken_over")continue;
                var match=NetworkRecovery.Match(old,before,found);
                if(match==null)continue;
                if(match.Id==old.Id) {
                    permits.Add(old.Id);
                    if(old.Keyed && old.DeviceKey==match.DeviceKey && old!=match)refreshed.Add(match);
                    continue;
                }
                // The old address is never reused for a different room. Use
                // the normal per-address firewall check before any new join.
                if(SpeakerFirewall.Check([match]).Length>0){
                    failed=Words.Get("AddressAccess"); UpdateUi(); continue;
                }
                var wanted=Selected.Select(d=>d.Id==old.Id?match:d).ToList();
                owner.Adjust(match.Id,config.Trim(old));
                owner.Leave(old.Id);
                joined.Remove(old.Id);reports.Remove(old.Id);applied.Remove(old.Id);health.Remove(old.Id);
                owner.Join(match.Id);joined.Add(match.Id);
                config.Rebind(old,match);
                config.Select(wanted);config.Save();
                RouteLanes();
                destinations.RemoveAll(d=>d.Id==old.Id || d.Id==match.Id);destinations.Add(match);
                if(relayWindow.Interrupted)relayWindow.Clear();
                DisplayList();Share();
            }
            // Metadata and audio recovery are independent. A speaker may
            // already report a new name while its media callback is pending.
            if(refreshed.Count>0)UpdateReceiverLabels(refreshed);
            if(permits.Count>0) owner.Verify(permits);
        } catch(Exception ex){TraceRoute($"recover-check {ex.GetType().Name}");}
        finally {if(generation==routeGeneration)verifying=false;}
    }
}
