using System.Text.Json.Nodes;

namespace CozyTing;

// The PC serializes explicit edits for the connected session. Selection does
// not own an audio session: while idle it only prepares the next route.
internal sealed class RoomSync
{
    public int Ack { get; private set; }
    public int Revision { get; private set; }
    public bool Ready { get; private set; }
    string? previous;
    public void Reset(){ Ready=false;Ack=0;previous=null; }
    public void Publish(IEnumerable<string> ids)
    {
        var value=string.Join(",",ids.OrderBy(x=>x,StringComparer.Ordinal));
        if(previous==value)return;
        previous=value; Revision++;
    }
    public bool Next(int serial)
    {
        if(!Ready || serial<=Ack)return false;
        Ack=serial;
        return true;
    }
    public static List<Speaker>? Match(JsonArray? rooms,IEnumerable<Speaker> known,bool selectedOnly)
    {
        if(rooms==null || rooms.Count>MiPlay.Capacity)return null;
        var found=known.Where(d=>d.Castable).DistinctBy(d=>d.Id).ToDictionary(d=>d.Id);
        var result=new List<Speaker>();
        foreach(var value in rooms){
            if(value is not JsonObject row)return null;
            if(selectedOnly && !row.Yes("on"))continue;
            if(!found.TryGetValue(row.Text("id"),out var d) || d.Conflicts(row.Text("deviceKey")) || result.Contains(d))return null;
            result.Add(d);
        }
        return result;
    }
    public static int PhoneDelay(JsonObject? state,int fallback)
    {
        int value=state.Number("delay",0);
        return value is >=50 and <=3000?value:fallback;
    }
    public static JsonObject? PhoneRoom(JsonObject? state,string id) =>
        (state?["rooms"] as JsonArray)?.OfType<JsonObject>().FirstOrDefault(r=>r.Yes("on") && r.Text("id")==id);
    public static int? PhoneTrim(JsonObject? state,string id,int group) =>
        PhoneRoom(state,id) is JsonObject room ? Math.Clamp(room.Number("trim"),50-group,5000-group) : null;
    public void Begin()=>Ready=true;
}

internal sealed partial class MainForm
{
    readonly RoomSync shared=new();
    bool CanSyncRooms=>link.Online && config.Link.Control && Phone.Yes("control") && Phone.Number("roomSync")==1;
    bool PhoneOwnsTiming=>session==null && Phone.Yes("direct") && CanSyncRooms;
    bool syncingDelay;
    int ActiveDelay=>PhoneOwnsTiming ? RoomSync.PhoneDelay(Phone,config.Delay) : config.Delay;
    int? ActiveTrim(Speaker room)=>PhoneOwnsTiming ? RoomSync.PhoneTrim(Phone,room.Id,ActiveDelay) : config.Trim(room);
    // Display-only fallback. Never use labels as routing or settings keys.
    Speaker DisplaySpeaker(Speaker device)
    {
        if(!CanSyncRooms || !string.IsNullOrWhiteSpace(device.Room) || Phone?["rooms"] is not JsonArray items)
            return device;
        var matching=items.OfType<JsonObject>().FirstOrDefault(r=>r.Text("id")==device.Id);
        var room=matching.Text("roomName").Trim();
        return room.Length==0 ? device : device with { Room=room };
    }
    void SyncTiming()
    {
        if(!started || closing || IsDisposed)return;
        syncingDelay=true;
        try {
            int value=ActiveDelay;
            if(delay.Value!=value)delay.Value=value;
            DisplayPreset();
        } finally {syncingDelay=false;}
    }
    void ReceivePhoneState(JsonObject state)
    {
        // Do not let older phone snapshots roll back rapid remote edits.
        if(state.Yes("direct") && state.ContainsKey("volumeAck") && state.Number("volumeAck")<phoneVolumeEdit &&
            Environment.TickCount64-lastPhoneEdit<1800 && Phone.Yes("direct")) {
            state["master"]=Phone.Number("master");
            state["rooms"]=Phone!["rooms"]?.DeepClone();
        }
        var wasDirect=Phone.Yes("direct");
        Phone=state;
        ObservePhoneGroup(state);
        if(CanSyncRooms && state.Yes("direct") && session==null && !busy && !testing && !checkingGroup &&
           state["rooms"] is JsonArray metadata)
            UpdateReceiverLabels(metadata.OfType<JsonObject>().Where(r=>r.Yes("on") && r.Text("phase")=="streaming")
                .Select(r=>new Speaker(r.Text("id"), r.Text("deviceName"),r.Text("roomName"),DeviceKey:r.Text("deviceKey"))),peer:true);

        foreach(var line in lines) RefreshCaption(line);
        if(wasDirect!=Phone.Yes("direct") || lines.Any(l=>l.Mobile.Visible!=(Independent||HasSeparate)))RenderLevels();
        if(session==null && (wasDirect || Phone.Yes("direct"))){SyncTiming();RenderLevels();}
        if(!CanSyncRooms){shared.Reset();return;}
        if(state.Yes("direct") && session==null && !busy && !testing)
            RememberPhoneLevels(state);
        if(shared.Ready || busy || scanning || checkingGroup || pendingJoin || testing || !started)return;
        // Respect an already playing phone on initial link. Never import
        // an arbitrary network target or silently drop one member of a group.
        if(state.Yes("direct") && session==null){
            var active=RoomSync.Match(state["rooms"] as JsonArray,destinations,true);
            if(active==null || active.Count==0)return;
            if(Independent && HasSeparate){
                var previously=Selected.ToList();
                var pc=previously.Where(HasDesktop).ToList();
                var union=pc.Concat(active).DistinctBy(d=>d.Id).ToList();
                if(union.Count>MiPlay.Capacity)return;
                config.Select(union);
                foreach(var d in union)config.Assign(d,(active.Contains(d)?1:0)|(pc.Contains(d)?2:0));
            }else config.Select(active);
            config.Save();
            DisplayList();UpdateUi();
        }
        shared.Begin();
        Share();
    }
    // Keep the last real values instead of replaying a desktop preset after handoff.
    void RememberPhoneLevels(JsonObject state) {
        if(state["rooms"] is not JsonArray items || state.Number("master",-1) is <0 or >100)return;
        var live=items.OfType<JsonObject>().Where(s=>s.Yes("on") && s.Text("phase")=="streaming").ToArray();
        if(live.Length==0 || live.Any(s=>!Selected.Any(d=>d.Id==s.Text("id"))))return;
        int limit=config.Protect?config.Threshold:100;
        int value=Math.Min(state.Number("master"),limit);
        bool changed=config.Master!=value;
        int delay=state.Number("delay",-1);
        if(delay>=50 && delay<=3000 && delay!=config.Delay){config.Delay=delay;changed=true;}
        config.Master=value;
        foreach(var room in live) {
            var d=Selected.First(x=>x.Id==room.Text("id"));
            if(d.Conflicts(room.Text("deviceKey")))continue;
            int v=room.Number("volume",-1);
            if(v is <0 or >100)continue;
            v=Math.Min(v,limit);
            if(config.SavedLevel(d)!=v){config.SaveLevel(d,v);changed=true;}
        }
        if(changed){config.GroupOrigin=null;config.Save();}
    }

    internal bool SelectRoom(string id,bool on)
    {
        var row=lines.Find(x=>x.Device.Id==id);
        if(row==null || !row.Pick.Enabled || (on && !destinations.Contains(row.Device)))return false;
        if(row.Pick.Checked!=on)row.Pick.Checked=on;
        return Chosen(row.Device)==on;
    }
    void ReceivePick(JsonObject msg)
    {
        if(!CanSyncRooms || !shared.Next(msg.Number("edit")))return;
        if(!busy && !scanning && !checkingGroup && !pendingJoin && !testing && !volumeDialog &&
           msg["on"] is JsonValue v && v.TryGetValue<bool>(out var enabled))
        {
            if(Independent && msg.Number("preset") is >=1 and <=3) {
                BulkSources(msg.Number("preset")); Share();return;
            }
            string id=msg.Text("id");
            if(Independent && msg.Number("source") is 1 or 2 && lines.Find(l=>l.Device.Id==id) is {} line) {
                SetSource(line.Device,msg.Number("source"),enabled);return;
            }
            if(!HasSeparate && !msg.ContainsKey("source"))SelectRoom(id,enabled);
        }
        Share();
    }
}
