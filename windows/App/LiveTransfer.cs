using System.Diagnostics;
using System.Text.Json.Nodes;

namespace CozyTing;

internal sealed record TransferTicket(string Id,int Peer,int Network,string[] Rooms,long Started)
{
    public bool Valid(string id,int peer,int network,string[] rooms,long now) =>
        Guid.TryParseExact(Id,"N",out var guid) && guid!=Guid.Empty && Id==id &&
        now-Started is >=0 and <12000 && peer==Peer && network==Network && Rooms.Length>0 &&
        Rooms.Length==rooms.Length && Rooms.Distinct().Count()==Rooms.Length &&
        Rooms.ToHashSet().SetEquals(rooms);
}

internal sealed partial class MainForm
{
    TransferTicket? transferTicket;
    Streamer? nextSender;
    TaskCompletionSource<bool>? directAck;
    volatile string incomingSession="";
    bool TransferBusy=>transferTicket!=null;
    bool CanStage=>link.Online && Phone.Number("transferV")==1 && Phone.Yes("control") &&
        config.Link.Control && !testing && !closing && !suspending && !BtLive && !btChanging;
    bool Current(TransferTicket t,string id,string[] ids)=>transferTicket==t && CanStage &&
        t.Valid(id,peerEpoch,lanEpoch,ids,Environment.TickCount64);

    void CancelStage(bool notify=true)
    {
        var old=transferTicket;
        if(old==null)return;
        transferTicket=null;
        directAck?.TrySetResult(false);
        directAck=null;
        if(nextSender is {} unused){nextSender=null;_=Task.Run(unused.Dispose);}
        if(notify && old.Peer==peerEpoch && link.Online)link.Send(new{op="cancelTransfer",@ref=old.Id});
        if(!closing && !IsDisposed)linkView.RefreshState();
    }

    async Task PrepareDesktop(JsonObject msg)
    {
        string id=msg.Text("ref");
        string[] ids=JoinIds(ReceiverDiscovery.ActiveIds(msg["rooms"] as JsonArray,false));
        if(!CanStage || !config.Link.Accept || config.Link.Mode==2 || !Phone.Yes("direct") ||
            session!=null || OutputBusy || !Guid.TryParseExact(id,"N",out _) || ids.Length==0 ||
            !IntendedRooms().ToHashSet().SetEquals(ids)){
            link.Send(new{op="cancelTransfer",@ref=id});return;
        }
        var t=transferTicket=new TransferTicket(id,peerEpoch,lanEpoch,ids,Environment.TickCount64);
        var clock=Stopwatch.StartNew();
        Streamer? preparing=null;
        try{
            var group=await PrepareGroup(ids,true,true);
            if(group==null || !Current(t,id,IntendedRooms()) || !Phone.Yes("direct"))return;
            var dest=config.Virtual?cableDevice:current;
            if(dest==null)return;
            int ms=msg.Number("delay",config.Delay);
            if(ms is <50 or >3000)ms=config.Delay;
            mixer.Clear();
            preparing=new Streamer(dest.Id,ms,mixer:mixer,waitForRoute:true);
            if(!await preparing.Prepare(ids) || !Current(t,id,IntendedRooms()) || !Phone.Yes("direct") ||
                !config.Link.Accept || config.Link.Mode==2 || session!=null)return;
            if(!link.Send(new{op="mixReady",@ref=id}))return;
            nextSender=preparing;
            preparing=null;
            TraceRoute($"transfer prepared pc rooms={group.Count} ms={clock.ElapsedMilliseconds}");
        }catch(Exception ex){TraceRoute("transfer prepare pc "+ex.GetType().Name);}
        finally{
            if(preparing!=null) _=Task.Run(preparing.Dispose);
            if(transferTicket==t && nextSender==null){
                CancelStage();
                if(!closing && !IsDisposed)ReportRoute(Words.Get("GroupNotReady"));
            }
        }
    }

    // Capture a single authoritative value per receiver. Never reconstruct a
    // group by adding an offset to a stale device report or an old preset.
    object TransferSnapshot(string op,TransferTicket t,string active)
    {
        int master=mix.Master??config.Master??35;
        return new{op,@ref=t.Id,session=active,master,delay=config.Delay,castMuted=session?.Silence.Muted==true,
            baseMaster=mix.Origin?.Master??-1,
            rooms=Selected.Where(d=>!Independent||HasMobile(d)).Select(d=>new{id=d.Id,volume=mix.Levels.GetValueOrDefault(d.Id,config.SavedLevel(d)??master),
                basis=mix.Origin?.Rooms?.GetValueOrDefault(d.Id)??-1,trim=config.Trim(d)}).ToArray()};
    }

    async Task ReturnDirect()
    {
        if(!CanStage || OutputBusy || session==null || !feeding || relayWindow.Session=="")return;
        string active=relayWindow.Session;
        var owner=session;
        string[] ids=Selected.Select(s=>s.Id).ToArray();
        if(ids.Length==0 || !joined.SetEquals(ids)){ReportRoute(Words.Get("GroupNotReady"));return;}
        var t=transferTicket=new TransferTicket(Guid.NewGuid().ToString("N"),peerEpoch,lanEpoch,ids,Environment.TickCount64);
        var waiting=directAck=new(TaskCreationOptions.RunContinuationsAsynchronously);
        var clock=Stopwatch.StartNew();
        try{
            Share();linkView.RefreshState();
            if(!link.Send(TransferSnapshot("stageDirect",t,active)))return;
            if(!await waiting.Task.WaitAsync(TimeSpan.FromSeconds(9)) ||
               !Current(t,t.Id,Selected.Select(d=>d.Id).ToArray()) || session!=owner ||
               relayWindow.Session!=active || !feeding || !joined.SetEquals(ids))return;
            TraceRoute($"transfer prepared phone rooms={ids.Length} ms={clock.ElapsedMilliseconds}");
            FlushLevels();
            var commit=TransferSnapshot("commitDirect",t,active);
            foreach(var d in Selected)
                if(mix.Levels.TryGetValue(d.Id,out int level))config.SaveLevel(d,level);
            config.Master=mix.Master??config.Master;config.GroupOrigin=mix.Origin;config.Save();
            feeding=false;phoneStartedHost=false;relayWindow.Clear();
            await Disconnect(afterRelease:()=>{
                if(!Current(t,t.Id,Selected.Select(d=>d.Id).ToArray()))return;
                bool sent=link.Send(commit);
                TraceRoute($"transfer released pc ms={clock.ElapsedMilliseconds} sent={sent}");
                if(sent)CancelStage(false);
            });
        }catch(TimeoutException){ReportRoute(Words.Get("NoResponse"));}
        catch(Exception ex){TraceRoute("transfer return "+ex.GetType().Name);}
        finally{
            if(transferTicket==t)CancelStage();
            Share();
        }
    }
}
