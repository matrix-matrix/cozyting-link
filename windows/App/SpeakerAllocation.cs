using System.Text.Json.Nodes;
namespace CozyTing;

internal sealed record SpeakerSource(Speaker Device,int Mask);

// Phone=1, desktop=2. Targets is the union. The actual joined set may be
// smaller, so an idle assignment never makes another device play.
internal static class SpeakerAllocation
{
    public static bool Last(int live,int bit,int after,bool another) =>
        (live&bit)!=0 && (after&bit)==0 && !another;
    public static string Encode(IEnumerable<Speaker> targets,Settings config,int live) =>
        string.Join(",",targets.Select(d=>(d.Id,bits:config.Assigned(d)&live))
            .Where(x=>x.bits!=0).Select(x=>x.Id+"="+x.bits));
    public static bool IncludesPhone(Settings config,Speaker d)=>(config.Assigned(d)&1)!=0;
    public static bool IncludesPc(Settings config,Speaker d)=>(config.Assigned(d)&2)!=0;
}

internal sealed partial class MainForm
{
    ActionButton? assignMenu;
    void ShowAssignments(Control button){
        if(!Independent || OutputBusy)return;
        var menu=AssignmentChoices();
        menu.Show(button,0,button.Height);
    }
    internal ContextMenuStrip AssignmentChoices(){
        var menu=new ContextMenuStrip();
        foreach(var (name,operation) in new[]{("AssignPhone",1),("AssignPc",2),("AssignAll",3)}){
            int op=operation;
            menu.Items.Add(Words.Get(name),null,(_,_)=>BulkSources(op));
        }
        DisposeAfterDispatch(menu);
        return menu;
    }
    void BulkSources(int op){
        if(!Independent || OutputBusy || volumeDialog || verifying || BtLive || op is <1 or >3)return;
        var before=Selected.ToList();
        var masks=before.ToDictionary(x=>x.Id,config.Assigned);
        var wanted=(op==3 ? destinations : before.Where(op==1?HasDesktop:HasMobile)).DistinctBy(x=>x.Id).ToList();
        if(wanted.Count==0 || wanted.Count>MiPlay.Capacity || wanted.Any(d=>!destinations.Contains(d))){
            ReportRoute(Words.Get("SelectOnline"));return;
        }
        try {
            if(session!=null && SpeakerFirewall.Check(wanted).Length>0)throw new InvalidOperationException(Words.Get("AddressAccess"));
            if(relayWindow.Interrupted)relayWindow.Clear();
            sourceCycles.Clear();
            ResetRecovery();checkedGroup=[];
            config.Select(wanted);
            config.Sources.Clear();
            ReconcileOutputs(SendingBits);
            config.Save();failed=null;
            TraceRoute($"common speakers op={op} selected={wanted.Count}");
        }catch(Exception ex){
            config.Select(before);
            foreach(var d in before)config.Assign(d,masks[d.Id]);
            try{ReconcileOutputs(SendingBits);}catch{RouteLanes();}
            failed=Nice(ex);
        }
        DisplayList();UpdateUi();Share();
        _=CheckNewRooms();
    }
    bool HasSeparate=>config.Sources.Count!=0;
    bool Independent=>CanSyncRooms && Phone.Number("assignmentV")==1;
    bool HasMobile(Speaker d)=>SpeakerAllocation.IncludesPhone(config,d);
    bool HasDesktop(Speaker d)=>SpeakerAllocation.IncludesPc(config,d);
    string[] MobileIds()=>Selected.Where(HasMobile).Select(x=>x.Id).ToArray();
    string[] OutputIds(int mask)=>Selected.Where(d=>(config.Assigned(d)&mask)!=0).Select(x=>x.Id).ToArray();
    int LiveBits=>session!=null ? (feeding || BtLive ? 3:2) : PhoneOwnsTiming ? 1:0;
    int SendingBits=>feeding || pendingJoin || BtLive || btChanging ? 3:2;
    int WireBits(Speaker d)=>config.Assigned(d)&LiveBits;
    bool ActiveSelection(Speaker d)=>session==null ? HasMobile(d):joined.Contains(d.Id);
    string[] JoinIds(string[] phoneIds){
        if(!Independent)return phoneIds;
        if(!Selected.Any(HasDesktop) || !phoneIds.ToHashSet().SetEquals(MobileIds()) || phoneIds.Length==0)return [];
        return OutputIds(3);
    }

    void RouteLanes(){
        if(session==null || testing)return;
        session.Assign(SpeakerAllocation.Encode(Selected.Where(d=>joined.Contains(d.Id)),config,SendingBits));
    }
    // Install the allow list before adding sockets, and remove an old
    // permission before waiting for a receiver to leave.
    void ReconcileOutputs(int bits) {
        if(session==null || testing)return;
        var desired=Selected.Where(d=>(config.Assigned(d)&bits)!=0).ToArray();
        var ids=desired.Select(d=>d.Id).ToHashSet();
        session.Assign(SpeakerAllocation.Encode(desired,config,bits));
        if(desired.Length==0)return;
        foreach(var d in desired.Where(d=>!joined.Contains(d.Id))){
            if(!destinations.Contains(d))throw new InvalidOperationException(Words.Get("GroupNotReady"));
            session.Adjust(d.Id,config.Trim(d));
            session.Join(d.Id);joined.Add(d.Id);
        }
        foreach(var ip in joined.Except(ids).ToArray()){
            session.Leave(ip);joined.Remove(ip);health.Remove(ip);reports.Remove(ip);applied.Remove(ip);
        }
    }
    void SetSource(Speaker d,int bit,bool add){
        if(bit is not (1 or 2))return;
        if(OutputBusy || volumeDialog || verifying || btChanging || BtLive ||
            bit==1 && !Independent || add && !destinations.Contains(d)){
            if(BtLive)ReportRoute(Words.Get("SeparateBt"));
            RenderLevels();Share();return;
        }
        int old=config.Assigned(d);
        int next=add ? (old|bit):(old&~bit);
        if(old==next){Share();return;}
        if(SpeakerAllocation.Last(LiveBits,bit,next,Selected.Any(other=>other.Id!=d.Id && (config.Assigned(other)&bit)!=0))){
            failed=Words.Get("LastSource");
            UpdateUi();Share();return;
        }
        try{
            if(Selected.Any(x=>x.Id==d.Id && x!=d))throw new InvalidOperationException(Words.Get("GroupNotReady"));
            if(session!=null && (next&LiveBits)!=0 && !joined.Contains(d.Id) && SpeakerFirewall.Check([d]).Length!=0)
                throw new InvalidOperationException(Words.Get("AddressAccess"));
            sourceCycles.Clear();
            config.Assign(d,next);
            if(relayWindow.Interrupted)relayWindow.Clear();
            ResetRecovery();checkedGroup=[];
            ReconcileOutputs(SendingBits);
            config.Save();failed=null;
            TraceRoute($"sources changed bit={bit} selected={add} live={LiveBits} joined={joined.Count}");
        }catch(Exception ex){
            config.Assign(d,old);
            try{ReconcileOutputs(SendingBits);}catch{RouteLanes();}
            failed=Nice(ex);
        }
        DisplayList();UpdateUi();Share();
        if(add)_=CheckNewRooms();
    }
    void RefreshAllocation(SpeakerLine row, bool editable,bool available){
        bool separate=Independent || HasSeparate;
        bool can=editable && available && !TransferBusy && !btChanging && !BtLive && !verifying;
        row.Sources(separate,config.Assigned(row.Device),can);
        row.Mobile.Enabled=can && Independent;
        if(!separate)return;
        var d=row.Device;
        if(!destinations.Contains(d)&&!joined.Contains(d.Id))return;
        int bits=WireBits(d);
        var report=reports.GetValueOrDefault(d.Id);
        string label=bits switch{
            1=>Words.Get("PhoneOnly"), 2=>Words.Get("MapPc"),3=>Words.Get("MapMixed"),
            _=>Words.Get(Chosen(d)?"MapIdle":"MapNone")
        };
        if(session!=null && bits!=0 && report?.Streaming!=true)
            label=Words.Get(report?.Phase=="failed"?"Failed":"Connecting");
        row.State.Text=label;
        row.State.ForeColor=bits==0?CozyTing.Theme.Muted:CozyTing.Theme.Green;
    }
}
