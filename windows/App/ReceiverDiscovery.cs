using System.Text.Json.Nodes;

namespace CozyTing;

// Use monotonic time. Waiting for DHCP does not spend a discovery attempt.
// A newer request supersedes all old results, including an in-flight browse.
internal sealed class DiscoverySchedule
{
    long due,stableSince=-1;
    public int Generation {get;private set;}
    public int Attempts {get;private set;}
    public bool Pending {get;private set;}
    public void Restart(long now)
    {
        Generation++;
        Attempts=0;
        Pending=true;
        stableSince=-1;
        due=now+600;
    }
    public void Cancel(){Generation++;Pending=false;}
    public bool Due(long now)=>Pending && now>=due;
    public bool Start(long now,bool connected)
    {
        if(!Due(now))return false;
        if(!connected){stableSince=-1;due=now+1500;return false;}
        if(stableSince<0){stableSince=now;due=now+1000;return false;}
        Attempts++;
        Pending=false;
        return true;
    }
    public bool Finish(int version,long now,bool complete)
    {
        if(version!=Generation)return false;
        Pending=!complete && Attempts<4;
        due=now+(Attempts switch {1=>2500,2=>5500,_=>11000});
        return true;
    }
}

internal static class ReceiverDiscovery
{
    public static bool Same(Speaker expected,Speaker actual) =>
        actual.Castable && expected.Id==actual.Id &&
        (expected.Keyed ? expected.DeviceKey==actual.DeviceKey :
        !string.IsNullOrWhiteSpace(expected.Name) && expected.Name!=expected.Id &&
        string.Equals(expected.Name.Trim(),actual.Name?.Trim(),StringComparison.Ordinal) &&
        (string.IsNullOrWhiteSpace(expected.Room) || expected.Room.Trim()==actual.Room?.Trim()));

    public static string[] ActiveIds(JsonArray? rooms,bool selectedOnly)
    {
        if(rooms==null || rooms.Count>MiPlay.Capacity)return [];
        var ids=new List<string>();
        foreach(var item in rooms){
            if(item is not JsonObject room)return [];
            if(selectedOnly && !room.Yes("on"))continue;
            var id=room.Text("id");
            if(!MiPlay.Local(id) || ids.Contains(id))return [];
            ids.Add(id);
        }
        return ids.ToArray();
    }

    // The paired peer may narrow the expected identity but cannot replace a
    // saved identity. Only an independent local discovery can add a new target.
    internal enum Agreement { NoReport, Key, Legacy, StaleCaption, KeyConflict, CaptionConflict }

    public static Agreement Compare(Speaker d,JsonObject? phone,IReadOnlyList<Speaker>? selected=null)
    {
        var item=RoomSync.PhoneRoom(phone,d.Id);
        if(item==null)return Agreement.NoReport;
        var key=item.Text("deviceKey");
        if(d.Keyed && key.Length>0)
            return d.DeviceKey==key?Agreement.Key:Agreement.KeyConflict;
        string name=item.Text("deviceName").Trim(), room=item.Text("roomName").Trim();
        if((name=="" || name==d.Id || name==d.Name?.Trim()) && (room=="" || room==d.Room?.Trim()))
            return Agreement.Legacy;

        // A phone may still have a pre-upgrade caption even though both its
        // view and the PC show the latest report. A caption is not an identity.
        // Only an already-selected, locally pinned key independently verified
        // again at this address can resolve that disagreement.
        if(d.Keyed && key.Length==0 && selected?.Count(s=>s.Keyed && s.DeviceKey==d.DeviceKey)==1 &&
           selected.Any(s=>s.Id==d.Id && s.DeviceKey==d.DeviceKey))
            return Agreement.StaleCaption;
        return Agreement.CaptionConflict;
    }

    public static bool Consistent(Speaker d,JsonObject? phone,IReadOnlyList<Speaker>? selected=null)=>
        Compare(d,phone,selected) is not (Agreement.KeyConflict or Agreement.CaptionConflict);

    public static async Task<List<Speaker>> Resolve(
        IReadOnlyList<Speaker> known, string[] requested,
        Func<string,Speaker?> identify, Func<Task<List<Speaker>>> browse, bool full)
    {
        var expected=known.Where(d=>d.Castable && MiPlay.Local(d.Id))
            .DistinctBy(d=>d.Id).ToDictionary(d=>d.Id);
        var verified=new List<Speaker>();
        var conflicts=new HashSet<string>();
        // Bound fan-out even for large groups. For the remaining targets use
        // normal discovery; never connect based on a cached IP alone.
        var probes=requested.Where(expected.ContainsKey).Distinct().Take(8)
            .Select(async id=>(id,info:await Task.Run(()=>identify(id)))).ToArray();
        foreach(var (id,info) in await Task.WhenAll(probes)){
            if(info==null || string.IsNullOrWhiteSpace(info.Name))continue;
            var d=expected[id];
            if(Same(d,info))verified.Add(info);
            else if(d.Conflicts(info.DeviceKey) || d.Name!=info.Name || !string.IsNullOrWhiteSpace(info.Room))conflicts.Add(id);
        }
        if(full || verified.Count!=requested.Length){
            var rows=await browse();
            foreach(var d in rows.Where(d=>d.Castable && MiPlay.Local(d.Id))){
                if(conflicts.Contains(d.Id) || verified.Any(x=>x.Id==d.Id))continue;
                if(expected.TryGetValue(d.Id,out var old) && !Same(old,d))continue;
                verified.Add(d);
            }
        }
        return verified;
    }

    public static bool Complete(string[] requested,IEnumerable<Speaker> verified)=>
        requested.Length>0 && requested.All(id=>verified.Any(d=>d.Castable && d.Id==id));

    public static bool GiveBack(int transferDelay, bool startedHere, bool stillOwner, bool active) =>
        transferDelay is >=50 and <=3000 && startedHere && stillOwner && !active;
}

internal sealed partial class MainForm
{
    readonly DiscoverySchedule discovery=new();
    bool automaticBrowse,checkingGroup;
    int lanEpoch,peerEpoch;
    string phoneGroup="";
    long checkedAt;
    Speaker[] checkedGroup=[];
    Task<List<Speaker>>? multicast;

    // Scans never own a cast. Any transition to another LAN, peer, selection
    // or sender invalidates a pending result before it can update the UI.
    void ChangedLan()
    {
        CancelStage();
        ++lanEpoch;
        multicast=null;
        checkedGroup=[];
        discovery.Restart(Environment.TickCount64);
    }
    void ObservePhoneGroup(JsonObject state)
    {
        var key=CanSyncRooms && state.Yes("direct")
            ?string.Join(",",ReceiverDiscovery.ActiveIds(state["rooms"] as JsonArray,true).Order()):"";
        if(key==phoneGroup)return;
        phoneGroup=key;
        if(key!="" && session==null && !closing && !suspending)
            discovery.Restart(Environment.TickCount64);
    }
    Task<List<Speaker>> BrowseOnce()
    {
        if(multicast==null || multicast.IsCompleted)multicast=Task.Run(MiPlay.Discover);
        return multicast;
    }
    void InstallDiscovery(List<Speaker> devices)
    {
        // A failed identity lookup must not cause a stale mDNS row to
        // replace a verified selection, even when it has the same address.
        destinations=devices.Where(d=>d.Keyed || !Selected.Any(old=>old.Id==d.Id && old.Keyed))
            .OrderBy(d=>d.Room).ThenBy(d=>d.Name).ThenBy(d=>d.Id).ToList();
        RoomSelection.Match(config,destinations);
        config.Save();
        DisplayList();
    }
    bool CanBrowseIdle=>started && !suspending && !closing && !testing && !busy && !scanning &&
        !checkingGroup && !TransferBusy && !pendingJoin && !awaitingYield && !btChanging && !networkPrompt &&
        !volumeDialog && session==null && phoneRequest==0;

    async Task BrowseIdle()
    {
        long now=Environment.TickCount64;
        if(automaticBrowse || !discovery.Due(now) || !CanBrowseIdle || !discovery.Start(now,MiPlay.HasLan))return;
        int revision=discovery.Generation;
        var selected=Selected.ToArray();
        string[] ids=Phone.Yes("direct") && CanSyncRooms
            ?ReceiverDiscovery.ActiveIds(Phone!["rooms"] as JsonArray,true):selected.Select(d=>d.Id).ToArray();
        bool complete=false;
        automaticBrowse=true;
        try {
            // Verify the current phone destinations first. A regular browse
            // also populates the rest of the device list after an address change.
            var devices=await ReceiverDiscovery.Resolve(selected.Concat(destinations).ToArray(),ids,
                MiPlay.Identity,BrowseOnce,full:true);
            if(revision!=discovery.Generation || !CanBrowseIdle || !Selected.SequenceEqual(selected))return;
            if(devices.Count>0 || discovery.Attempts==4)InstallDiscovery(devices);
            complete=devices.Count>0 && Selected.All(d=>devices.Contains(d)) &&
                (!Phone.Yes("direct") || ReceiverDiscovery.Complete(ids,devices));
            TraceRoute($"discovery auto attempt={discovery.Attempts} found={devices.Count} complete={complete}");
            UpdateUi(); Share();
        } catch(Exception ex){TraceRoute("discovery auto "+ex.GetType().Name);}
        finally {
            automaticBrowse=false;
            discovery.Finish(revision,Environment.TickCount64,complete);
        }
    }

    // The current sender owns live labels. A paired peer can only refresh a
    // device we already identified locally. Do not rebuild rows or audio lanes.
    void UpdateReceiverLabels(IEnumerable<Speaker> readings,bool live=false,bool peer=false)
    {
        bool changed=false;
        foreach(var value in readings){
            var old=Selected.Find(d=>d.Id==value.Id)??destinations.Find(d=>d.Id==value.Id);
            if(old==null || peer && (!old.Keyed || old.DeviceKey!=value.DeviceKey))continue;
            var next=old.WithMetadata(value.Name,value.Room,value.DeviceKey,live);
            if(old==next)continue;
            config.Rebind(old,next);
            int i=destinations.FindIndex(d=>d.Matches(old));
            if(i>=0)destinations[i]=next;
            foreach(var line in lines.Where(l=>l.Device.Matches(old))){
                line.Device=next;
                RefreshCaption(line);
                line.Reconnect.AccessibleName=Words.Get("RetryName",next);
            }
            changed=true;
        }
        if(!changed)return;
        checkedGroup=[];
        config.Save();
        Share();
    }

    long nextLabelCheck;
    async Task RefreshIdleLabels()
    {
        long now=Environment.TickCount64;
        if(now<nextLabelCheck || !CanBrowseIdle || automaticBrowse || Phone.Yes("direct") || discovery.Pending)return;
        nextLabelCheck=now+30000;
        int epoch=lanEpoch;
        var previous=destinations.ToArray();
        try {
            foreach(var batch in previous.Where(d=>d.Castable).Chunk(4)){
                var result=await Task.WhenAll(batch.Select(d=>Task.Run(()=>MiPlay.Identity(d.Id))));
                if(epoch!=lanEpoch || !CanBrowseIdle || Phone.Yes("direct") || automaticBrowse || IsDisposed)return;
                UpdateReceiverLabels(result.OfType<Speaker>().Where(d=>destinations.Any(s=>s.Id==d.Id && batch.Contains(s))));
            }
        } catch(Exception ex){TraceRoute("labels "+ex.GetType().Name);}
    }

    string[] IntendedRooms()=>Independent?OutputIds(3):Phone.Yes("direct") && CanSyncRooms
        ?ReceiverDiscovery.ActiveIds(Phone!["rooms"] as JsonArray,true):Selected.Select(d=>d.Id).ToArray();

    void RouteFailure(string message)
    {
        failed=message;
        ReportRoute(message);
        UpdateUi();
    }

    // Only an explicit operation may initiate a handoff. Discovery alone
    // cannot change the output, create a session or prompt for permissions.
    async Task<List<Speaker>?> PrepareGroup(string[] ids,bool phone,bool transferring)
    {
        if(checkingGroup || closing || suspending || session!=null || busy || testing)return null;
        if(ids.Length==0){RouteFailure(Words.Get("SelectOnline"));return null;}
        int epoch=lanEpoch,peer=peerEpoch;
        var original=Selected.ToArray();
        bool Valid()=>!closing && !IsDisposed && !suspending && !busy && !testing && session==null &&
            epoch==lanEpoch && original.SequenceEqual(Selected) &&
            (!phone || peer==peerEpoch && link.Online && config.Link.Control && Phone.Yes("control"));
        checkingGroup=true;
        discovery.Cancel();
        try {
            UpdateUi();linkView.RefreshState();
            if(!MiPlay.HasLan){RouteFailure(Words.Get("RouteNetwork"));return null;}
            var known=original.Concat(destinations).DistinctBy(d=>d.Id).ToList();
            // A PC-initiated handoff and the following phone join are one
            // operation. Reuse only a recent match for the exact same group.
            bool recent=transferring && Environment.TickCount64-checkedAt<8000 &&
                ids.Length==checkedGroup.Length && ReceiverDiscovery.Complete(ids,checkedGroup) &&
                checkedGroup.All(d=>known.Contains(d));
            List<Speaker> verified=recent?checkedGroup.ToList():
                await ReceiverDiscovery.Resolve(known,ids,MiPlay.Identity,BrowseOnce,full:false)
                    .WaitAsync(TimeSpan.FromSeconds(5));
            if(!Valid())return null;
            var group=ids.Select(id=>verified.Find(d=>id==d.Id)).OfType<Speaker>().ToList();
            if(phone){
                var checks=group.Select(d=>ReceiverDiscovery.Compare(d,Phone,original)).ToArray();
                TraceRoute($"discovery peer={string.Join(",",checks)}");
            }
            if(group.Count!=ids.Length || phone && group.Any(d=>!ReceiverDiscovery.Consistent(d,Phone,original))){
                TraceRoute($"discovery reject required={ids.Length} verified={group.Count}");
                RouteFailure(Words.Get("GroupNotReady"));return null;
            }
            if(!recent){
                foreach(var updated in group)
                    if(known.Find(d=>d.Id==updated.Id) is {} old && old!=updated && ReceiverDiscovery.Same(old,updated))
                        config.Rebind(old,updated);
                destinations.RemoveAll(d=>ids.Contains(d.Id));
                destinations.AddRange(group);
                DisplayList();
            }
            if(transferring){
                if(config.Virtual?cableDevice==null:current==null){
                    RouteFailure(Words.Get("BadOutput"));return null;
                }
                if(SpeakerFirewall.Check(group).Length>0){
                    RouteFailure(Words.Get("AddressAccess"));return null;
                }
                if(!recent){checkedAt=Environment.TickCount64;checkedGroup=group.ToArray();}
            }
            TraceRoute($"discovery verified={group.Count} reuse={recent} transfer={transferring}");
            return group;
        }catch(Exception ex){
            TraceRoute("discovery check "+ex.GetType().Name);
            if(Valid())RouteFailure(Words.Get("GroupNotReady"));
            return null;
        }finally{
            checkingGroup=false;
            if(!closing && !IsDisposed){UpdateUi();linkView.RefreshState();}
        }
    }
}
