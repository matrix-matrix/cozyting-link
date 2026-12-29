using System.Text.Json.Nodes;
using Windows.Media.Control;
using Player = Windows.Media.Control.GlobalSystemMediaTransportControlsSession;
using Status = Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus;

namespace CozyTing;

// No global media commands here. A key has at most one recipient, even if
// that recipient declines it or its player changes before delivery.
internal static class SpeakerTracks
{
    internal static bool Eligible(string kind, bool skipBooks) =>
        kind is "music" or "other" || kind=="speech" && !skipBooks;

    internal static string Resolve(bool dual, string choice, bool skipBooks,
            string pcKind, string phoneKind, string recent) {
        if (!dual) return Eligible(pcKind,false) ? "pc" : "";
        bool pc=Eligible(pcKind,skipBooks), phone=Eligible(phoneKind,skipBooks);
        if(choice=="pc") return pc ? "pc" : "";
        if(choice=="phone") return phone ? "phone" : "";
        if (!pc || !phone) return pc ? "pc" : phone ? "phone" : "";
        if(pcKind!=phoneKind) {
            if (pcKind=="music" || phoneKind=="speech") return "pc";
            if (phoneKind=="music" || pcKind=="speech") return "phone";
        }
        return recent=="phone" ? "phone" : "pc";
    }

    internal static string Kind(string app, string? type) {
        if (new[]{"番茄小说","番茄免费小说","番茄畅听","喜马拉雅","懒人听书","Audible","Audiobook","Qidian"}
            .Any(x=>app.Contains(x,StringComparison.OrdinalIgnoreCase))) return "speech";
        return type=="Music" ? "music" : "other";
    }
}

internal sealed partial class MainForm
{
    GlobalSystemMediaTransportControlsSessionManager? trackManager;
    bool openingTracks;
    long lastTrackCheck, lastPhoneReport;
    string recentTrackRoute="",recentTrackSide="",pcTrackKind="none";
    string RecentSide => recentTrackRoute==CurrentScreenRoute ? recentTrackSide : "";
    internal void TrackRemoteOperation(string side) {
        recentTrackRoute=CurrentScreenRoute;
        recentTrackSide=recentTrackRoute.Length==0 ? "" : side;
    }

    internal void SetTrackOptions(string choice, bool skipBooks) {
        if(choice is not ("phone" or "pc" or "auto")) return;
        config.Link.TrackChoice=choice;
        config.Link.SkipBooks=skipBooks;
        config.Save();
        Share();
        linkView.RefreshState();
    }

    string PhoneKind(string route) => route!="" && Phone.Text("trackSession")==route &&
        Environment.TickCount64-lastPhoneReport<2500 && Phone.Number("trackSerial")>0 ?
        Phone.Text("trackKind") : "none";

    internal string ResolvedTrack {
        get {
            string route=CurrentScreenRoute;
            return route=="" || session==null || testing ? "" :
                SpeakerTracks.Resolve(true,config.Link.TrackChoice,config.Link.SkipBooks,
                    pcTrackKind,PhoneKind(route),RecentSide);
        }
    }

    async Task<GlobalSystemMediaTransportControlsSessionManager?> OpenTrackManager() {
        if(trackManager!=null)return trackManager;
        var manager=await GlobalSystemMediaTransportControlsSessionManager.RequestAsync()
            .AsTask().WaitAsync(TimeSpan.FromMilliseconds(1100));
        return trackManager=manager;
    }

    static (Player? player,string kind) PlayingTrack(GlobalSystemMediaTransportControlsSessionManager? manager) {
        if(manager==null)return (null,"none");
        var active=new List<(Player player,string kind)>();
        foreach(var item in manager.GetSessions()){
            try {
                var info=item.GetPlaybackInfo();
                if(info?.PlaybackStatus!=Status.Playing)continue;
                string app=item.SourceAppUserModelId;
                if(app.Contains("BluetoothAudio",StringComparison.OrdinalIgnoreCase) ||
                   app.Contains("A2DP",StringComparison.OrdinalIgnoreCase))continue;
                active.Add((item,SpeakerTracks.Kind(app,info.PlaybackType?.ToString())));
            } catch { /* session closed */ }
        }
        if(active.Count==1)return active[0];
        var music=active.Where(t=>t.kind=="music").ToArray();
        return music.Length==1 ? music[0] : (null,"none");
    }

    // A cheap preview for the two settings panels. Resolve again on every key.
    async void TrackPreview() {
        if(CurrentScreenRoute.Length==0 || session==null || testing || closing) {
            pcTrackKind="none";recentTrackRoute="";recentTrackSide="";
            if(!RemoteMediaAllowed)trackManager=null;
            return;
        }
        long now=Environment.TickCount64;
        if(openingTracks || now-lastTrackCheck<950)return;
        lastTrackCheck=now;
        openingTracks=true;
        try { pcTrackKind=PlayingTrack(await OpenTrackManager()).kind; }
        catch { pcTrackKind="none";trackManager=null; }
        finally { openingTracks=false; }
    }

    async Task SkipFromScreen(Streamer owner, string route, int key,int bits) {
        changingPlayers=true;
        var outputs=joined.ToArray();
        try {
            var (player,kind)=PlayingTrack(await OpenTrackManager());
            if(closing || session!=owner || owner.DisplayPaused || busy || testing || btChanging ||
                route!=CurrentScreenRoute || !joined.SetEquals(outputs)) return;
            pcTrackKind=kind;
            bool dual=BtLive || feeding;
            if(dual && route=="")return;
            var options=config.Link;
            var target=SpeakerTracks.Resolve(dual,bits==1?"phone":bits==2?"pc":options.TrackChoice,
                options.SkipBooks,kind,PhoneKind(route),RecentSide);
            bool next=key==4;
            TraceRoute($"screen track key={key} target={(target==""?"none":target)} pc={kind} phone={PhoneKind(route)}");
            if(target=="phone") {
                link.Send(new{op="screenTrack",session=route,serial=Phone.Number("trackSerial"),key,skipBooks=options.SkipBooks});
            } else if(target=="pc" && player!=null) {
                var info=player.GetPlaybackInfo();
                if(info?.PlaybackStatus!=Status.Playing ||
                    !(next?info.Controls.IsNextEnabled:info.Controls.IsPreviousEnabled))return;
                bool accepted=await (next?player.TrySkipNextAsync():player.TrySkipPreviousAsync())
                    .AsTask().WaitAsync(TimeSpan.FromMilliseconds(1100));
                TraceRoute($"screen track pcAccepted={accepted}");
            }
        } catch(Exception ex) {
            trackManager=null;
            TraceRoute("screen track "+ex.GetType().Name);
        } finally { changingPlayers=false; }
    }
}
