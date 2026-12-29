namespace CozyTing;

internal record RoomDelay(Speaker Device,int Ms);
internal record RoomLevel(Speaker Device,int Volume);

internal static class RoomSelection
{
    // Prefer the exact device. After a DHCP change, reuse a room only when unambiguous.
    public static void Match(Settings prefs, IReadOnlyList<Speaker> online)
    {
        if(prefs.Targets==null) {
            if(online.Count>0) prefs.Select(online.Take(1));
            return;
        }
        var mapped=new List<Speaker>();
        foreach(var old in prefs.Targets) {
            var same=online.Where(d=>d.Name==old.Name && d.Room==old.Room).ToList();
            var found=same.Find(d=>d.Id==old.Id);
            if(found==null && same.Count==1 && prefs.Targets.Count(d=>d.Name==old.Name && d.Room==old.Room)==1)
                found=same[0];
            if(found==null) { mapped.Add(old);continue; }
            if(found.Id!=old.Id && prefs.Corrections.Any(c=>c.Device.Id==old.Id && c.Device.Name==old.Name)) {
                int v=prefs.Trim(old);
                prefs.SetTrim(old,0);
                prefs.SetTrim(found,v);
            }
            if(found.Id!=old.Id && prefs.SavedLevel(old) is int volume) {
                prefs.Volumes.RemoveAll(v=>v.Device.Id==old.Id);
                prefs.SaveLevel(found,volume);
            }
            if(found.Id!=old.Id)prefs.MoveSources(old,found);
            mapped.Add(found);
        }
        prefs.Select(mapped);
    }
}

internal record Gain(string Ip,int From,int To)
{
    public bool Crosses(bool enabled,int threshold) => MiPlay.NeedsConfirmation(enabled,threshold,From,To);
}


// Baseline captured when the selected rooms or their individual gains change.
// A master gesture never moves its own merge threshold.
internal sealed record Balance(int Master,Dictionary<string,int> Rooms)
{
    public bool Fits(int master,IReadOnlyDictionary<string,int> levels) =>
        Master is >=0 and <=100 && Rooms!=null && Rooms.Count==levels.Count &&
        Rooms.All(p=>p.Value is >=0 and <=100 && levels.TryGetValue(p.Key,out int value) &&
            value==Math.Clamp(p.Value+master-Master,0,100));
    public Dictionary<string,int> Project(int from,int to)
    {
        bool merge=to==0 || (to<from && Rooms.Count>0 && to<Rooms.Values.Min());
        return Rooms.ToDictionary(p=>p.Key,p=>merge?to:Math.Clamp(p.Value+to-Master,0,100));
    }
}

internal sealed class RoomMix(int? initial=null,Balance? restored=null)
{
    readonly Dictionary<string,(int Level,long Until,bool Seen)> pending=new();
    readonly Dictionary<string,int> levels=new();
    public IReadOnlyDictionary<string,int> Levels=>levels;
    public int? Master {get;private set;}=initial;
    public Balance? Origin {get;private set;}=restored;
    public void Update(IEnumerable<Remote> devices)
        => Load(devices.Where(r=>r.Streaming && r.Volume.HasValue).Select(r=>(r.Ip,r.Volume!.Value)));
    public void Load(IEnumerable<(string Ip,int Volume)> devices,long? observedAt=null)
    {
        var now=observedAt??Environment.TickCount64;
        levels.Clear();
        foreach(var r in devices){
            int v=Math.Clamp(r.Volume,0,100);
            // A matching acknowledgement can be followed by an older sample.
            // Keep the last edit through the whole short settling interval.
            if(pending.TryGetValue(r.Ip,out var p) && (p.Until>now || !p.Seen && p.Until+2000>now)){
                if(p.Level==v && !p.Seen)pending[r.Ip]=(v,p.Until,true);
                v=p.Level;
            }
            else pending.Remove(r.Ip);
            levels[r.Ip]=v;
        }
        foreach(var id in pending.Keys.Except(levels.Keys).ToArray())pending.Remove(id);
        if(levels.Count==0)return;
        Master??=levels.Values.Max();
        if(Origin?.Fits(Master.Value,levels)!=true)Origin=new(Master.Value,new(levels));
    }
    public void Expect(string id,int value)
    {
        pending[id]=(value,Environment.TickCount64+1600,false);
        levels[id]=value;
    }
    // A display may settle one point lower after opening a new session.
    // Let its readback settle before persisting it. Never resend a matching
    // level or increase it just to compensate for receiver quantization.
    public int? Restore(string id,int? observed,int target,bool transfer,bool confirmed,
        Func<string,int,bool,int> send)
    {
        if(transfer && observed is int current && (current==target || current==target-1)){
            Expect(id,current);
            return null;
        }
        if(observed==target)return null;
        int queued=send(id,target,confirmed);
        Expect(id,queued);
        return queued;
    }
    public Gain[] Preview(int target)
    {
        if(Master==null || levels.Count==0)return [];
        int next=Math.Clamp(target,0,100);
        var origin=Origin?.Fits(Master.Value,levels)==true?Origin:new Balance(Master.Value,new(levels));
        var plan=origin.Project(Master.Value,next);
        return levels.Select(kv=>new Gain(kv.Key,kv.Value,plan[kv.Key])).ToArray();
    }
    public bool Apply(string? ip,int target,bool protect,int threshold,
        Func<Gain[],bool> approve,Func<string,int,bool,int> send)
    {
        target=Math.Clamp(target,0,100);
        var changes=ip==null?Preview(target):levels.Where(kv=>ip==kv.Key)
            .Select(kv=>new Gain(kv.Key,kv.Value,target)).ToArray();
        if(changes.Length==0)return false;
        bool groupCross=ip==null && MiPlay.NeedsConfirmation(protect,threshold,Master??0,target);
        if((groupCross || changes.Any(c=>c.Crosses(protect,threshold))) && !approve(changes))return false;
        bool merge=ip==null && (target==0 || target<Master && Origin?.Rooms.Count>0 && target<Origin.Rooms.Values.Min());
        foreach(var g in changes){
            if(g.From==g.To)continue;
            int applied=send(g.Ip,g.To,protect && g.To>threshold);
            Expect(g.Ip,applied);
        }
        if(ip==null)Master=target;
        if(ip!=null || merge || Origin?.Fits(Master??target,levels)!=true)
            Origin=new(Master??target,new(levels));
        return true;
    }
}
