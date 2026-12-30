using System.Net;
using System.Text.Json.Nodes;
namespace CozyTing;

// All time, LAN events, receivers and replies are simulated. No real WLAN
// change, suspend, ADB command, audio output or socket is needed here.
internal static class ReceiverDiscoveryCheck
{
    static void Check(bool pass,string name)
    {
        if(!pass)throw new Exception(name);
        Console.WriteLine("PASS discovery "+name);
    }
    public static async Task Run()
    {
        var schedule=new DiscoverySchedule();
        schedule.Restart(0);
        for(int t=0;t<=37_000;t+=500)if(schedule.Start(t,false))throw new Exception("premature scan");
        Check(schedule.Pending && schedule.Attempts==0,"37 s late Wi-Fi after resume consumes no attempts");
        schedule.Restart(37_000);
        schedule.Restart(37_300);
        Check(!schedule.Start(37_810,true) && !schedule.Start(37_900,true) &&
              !schedule.Start(38_899,true) && schedule.Start(38_900,true),"address burst coalesces after stable LAN");
        int old=schedule.Generation;
        schedule.Restart(40_000);
        Check(!schedule.Finish(old,41_000,true) && schedule.Pending,"stale worker cannot cancel new network recovery");
        Check(!schedule.Start(40_600,false) && !schedule.Start(42_200,true) &&
              schedule.Start(43_200,true),"idle IP address change triggers recovery");
        int v=schedule.Generation;
        schedule.Finish(v,44_000,false);
        Check(!schedule.Start(46_499,true) && schedule.Start(46_500,true),"empty scan retries");
        schedule.Finish(v,46_600,false);
        Check(schedule.Start(52_100,true),"partial discovery retries");
        schedule.Finish(v,52_100,false);
        Check(schedule.Start(63_100,true) && schedule.Finish(v,63_100,false) &&
              !schedule.Start(100_000,true) && schedule.Attempts==4,"bounded retry budget");
        schedule.Restart(120_000);
        schedule.Start(121_000,true);
        schedule.Start(122_000,true);
        schedule.Finish(schedule.Generation,124_000,true);
        Check(!schedule.Pending,"success ends scheduled discovery");
        schedule.Restart(150_000);v=schedule.Generation;schedule.Cancel();
        Check(!schedule.Finish(v,160_000,false) && !schedule.Pending,"explicit action supersedes background work");

        var a=new Speaker("192.168.55.11","Screen","Living");
        var b=new Speaker("192.168.55.12","Screen","Bedroom");
        var devices=new[]{a,b};
        var ids=devices.Select(d=>d.Id).ToArray();
        var rows=new JsonArray(devices.Select(d=>(JsonNode)new JsonObject{
            ["id"]=d.Id,["roomName"]=d.Room,["deviceName"]=d.Name,["on"]=true }).ToArray());
        var phone=new JsonObject{["rooms"]=rows};
        Check(ReceiverDiscovery.ActiveIds(rows,true).SequenceEqual(ids) &&
              ReceiverDiscovery.Consistent(a,phone) && !ReceiverDiscovery.Consistent(a with {Room=b.Room},phone),
              "paired phone and Windows must agree on identity");
        int broadcast=0;
        Task<List<Speaker>> Browse(){broadcast++;return Task.FromResult(devices.ToList());}
        var fresh=await ReceiverDiscovery.Resolve(devices,ids,id=>devices.Single(d=>d.Id==id),Browse,false);
        Check(broadcast==0 && ReceiverDiscovery.Complete(ids,fresh),"zero cached online speakers, both verified without multicast");
        var fallback=await ReceiverDiscovery.Resolve(devices,ids,id=>id==a.Id?a:null,Browse,false);
        Check(broadcast==1 && ReceiverDiscovery.Complete(ids,fallback),"lost identity reply falls back to discovery");
        var conflict=await ReceiverDiscovery.Resolve(devices,ids,id=>id==a.Id?a:b with {Room="Other"},Browse,false);
        Check(!ReceiverDiscovery.Complete(ids,conflict) && conflict.Count==1,"reused DHCP address blocks full takeover even with stale advertisement");
        var absent=await ReceiverDiscovery.Resolve(devices,ids,id=>id==b.Id?null:a,()=>Task.FromResult(new List<Speaker>{a}),false);
        Check(!ReceiverDiscovery.Complete(ids,absent),"one missing speaker keeps phone direct");
        var unknown=await ReceiverDiscovery.Resolve([],ids,_=>throw new Exception("probe of untrusted peer"),Browse,false);
        Check(ReceiverDiscovery.Complete(ids,unknown),"unknown addresses need independent discovery");
        var dup=new JsonArray(rows[0]!.DeepClone(),rows[0]!.DeepClone());
        Check(ReceiverDiscovery.ActiveIds(dup,false).Length==0 &&
              ReceiverDiscovery.ActiveIds(new JsonArray(new JsonObject{["id"]="203.0.113.8"}),false).Length==0 &&
              ReceiverDiscovery.ActiveIds(new JsonArray(new JsonObject{["id"]="not-ip"}),false).Length==0,
              "duplicate, malformed or public addresses cannot start a group");
        IPAddress Ip(string ip)=>IPAddress.Parse(ip);
        bool Local(string ip)=>MiPlay.OnLink(Ip("192.168.55.4"),Ip("255.255.255.0"),Ip(ip));
        Check(Local(a.Id) && !Local("192.168.55.4") && !Local("192.168.55.0") &&
              !Local("192.168.55.255") && !Local("192.168.56.1"),"direct checks limited to LAN peers");
        Check(ReceiverDiscovery.GiveBack(400,true,true,false) &&
              !ReceiverDiscovery.GiveBack(0,true,true,false) &&
              !ReceiverDiscovery.GiveBack(400,false,true,false) &&
              !ReceiverDiscovery.GiveBack(400,true,false,false) &&
              !ReceiverDiscovery.GiveBack(400,true,true,true),"only the original failed transfer can return to direct");
        var pref=new Settings{Delay=400, Master=55};
        pref.Select(devices);
        pref.SaveLevel(a,55);pref.SaveLevel(b,35);pref.SetTrim(b,60);
        RoomSelection.Match(pref,absent);
        RoomSelection.Match(pref,fresh);
        Check(pref.Targets!.SequenceEqual(devices) && pref.SavedLevel(a)==55 && pref.SavedLevel(b)==35 &&
              pref.Trim(b)==60 && pref.Delay==400 && pref.Master==55,"two-room levels, delay and trim survive partial discovery");
        var keyed=b with { DeviceKey=new string('b',64) };
        var marked=a with { DeviceKey=new string('a',64) };
        pref.Assign(b,1);
        RoomSelection.Match(pref,[marked,keyed]);
        var renamed=keyed with {Name=a.Name,Room=a.Room};
        RoomSelection.Match(pref,[renamed,marked]);
        Check(pref.Assigned(renamed)==1 && pref.Assigned(marked)==3 && pref.Trim(renamed)==60 &&
            pref.SavedLevel(renamed)==35 && pref.SavedLevel(marked)==55 && pref.Targets!.Contains(renamed),
            "rename and duplicate labels preserve real device, mix, levels and trim");
        var replacement=renamed with { DeviceKey=new string('c',64) };
        var legacy=phone.DeepClone().AsObject();
        var peerRow=legacy["rooms"]![1]!.AsObject();
        peerRow["deviceName"]="prior name";
        Check(ReceiverDiscovery.Compare(renamed,legacy,[marked,keyed])==ReceiverDiscovery.Agreement.StaleCaption &&
              ReceiverDiscovery.Consistent(renamed,legacy,[marked,keyed]),
              "fresh local key and pinned selection survive stale mobile label at cold join");
        Check(!ReceiverDiscovery.Consistent(renamed,legacy,[marked]) &&
              !ReceiverDiscovery.Consistent(renamed,legacy,[marked,b]) &&
              !ReceiverDiscovery.Consistent(renamed,legacy,[marked,keyed with {Id=marked.Id}]),
              "old captions alone cannot add or move a destination");
        peerRow["deviceKey"]=replacement.DeviceKey;
        Check(!ReceiverDiscovery.Consistent(renamed,legacy,[marked,keyed]),
              "peer's conflicting stable key always blocks direct join");
        peerRow["deviceKey"]=keyed.DeviceKey;
        Check(ReceiverDiscovery.Compare(renamed,legacy,[marked,keyed])==ReceiverDiscovery.Agreement.Key,
              "fresh phone token takes precedence over both prior names");
        Check(!ReceiverDiscovery.Same(renamed,replacement) && pref.SavedLevel(replacement)==null &&
            pref.Trim(replacement)==0 && pref.Assigned(replacement)==0 &&
            NetworkRecovery.Match(renamed,[renamed],[replacement])==null,
            "unrelated receiver at same address cannot inherit settings");
        var refresh=await ReceiverDiscovery.Resolve([keyed],[keyed.Id],_=>renamed,Browse,false);
        Check(refresh.Single()==renamed && keyed.WithMetadata(renamed.Name,renamed.Room,renamed.DeviceKey)==renamed,
              "verified metadata refresh during handoff");
        Check(keyed.WithMetadata("stranger","",replacement.DeviceKey,true)==keyed &&
            keyed.WithMetadata("","",keyed.DeviceKey,true)==keyed,
            "ignore partial and conflicting live replies");
        var moved=renamed with {Name="North",Id="192.168.100.211"};
        RoomSelection.Match(pref,[moved,marked]);
        Check(pref.Assigned(moved)==1 && pref.SavedLevel(moved)==35 && pref.Trim(moved)==60,
              "verified DHCP move plus simultaneous rename preserves settings");
    }
}
