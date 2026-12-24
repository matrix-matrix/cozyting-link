using System.Text.Json;

namespace CozyTing;

internal static class UpdatePollerCheck
{
    public static async Task Run()
    {
        static void Expect(bool ok,string what){
            if(!ok)throw new Exception("Automatic update checks: "+what);
        }
        var now=new DateTimeOffset(2026,12,23,21,0,0,TimeSpan.FromHours(8));
        Version installed=new(1,0,9,0);
        WindowsRelease latest=new("1.0.10",1,"","","");
        var settings=JsonSerializer.Deserialize<Settings>("{}")!;
        Expect(settings.AutoWindowsUpdates,"older settings default to enabled");
        int calls=0,notices=0;
        string saved="";
        UpdatePoller Make(Func<CancellationToken,Task<WindowsRelease?>> fetch) =>
            new(settings,installed,token=>{calls++;return fetch(token);},
                ()=>saved=JsonSerializer.Serialize(settings),()=>notices++);
        Task<WindowsRelease?> Newer(CancellationToken token)=>Task.FromResult<WindowsRelease?>(latest);
        using(var first=Make(Newer)){
            await first.CheckIfDue(now);
            Expect(calls==1 && notices==1 && first.Available=="v1.0.10","first check");
            Expect(settings.LastWindowsCheckUtc?.Offset==TimeSpan.Zero,"UTC persisted");
        }
        settings=JsonSerializer.Deserialize<Settings>(saved)!;
        using(var again=Make(Newer)){
            await again.CheckIfDue(now.AddHours(24).AddTicks(-1));
            Expect(calls==1 && again.Available=="v1.0.10","restart and cached badge");
            await again.CheckIfDue(now.AddHours(24));
            Expect(calls==2 && notices==1,"daily check without duplicate notification");
            await again.CheckIfDue(now.AddHours(-30));
            Expect(calls==2 && settings.LastWindowsCheckUtc==now.AddHours(-30),"clock rollback");
            await again.CheckIfDue(now.AddHours(-6));
            Expect(calls==3,"schedule recovers after skew");
            again.Record(latest with{Version="1.0.9"});
            Expect(again.Available==null,"clear when installed");
            again.Record(null);
            again.Record(latest with{Version="1.0.8"});
            Expect(again.Available==null && notices==2,"no phone-only or older prompt");
        }
        settings=new();
        using(var fail=Make(_=>throw new HttpRequestException())){
            await fail.CheckIfDue(now);
            await fail.CheckIfDue(now.AddHours(22));
            Expect(calls==4 && notices==2 && fail.Available==null,"quiet failure is rate limited");
        }
        foreach(bool exit in new[]{false,true}){
            settings=new();
            CancellationToken request=default;
            var done=new TaskCompletionSource<WindowsRelease?>(TaskCreationOptions.RunContinuationsAsynchronously);
            using var slow=Make(t=>{request=t;return done.Task;});
            int before=calls;
            var work=slow.CheckIfDue(now);
            await slow.CheckIfDue(now.AddDays(2));
            Expect(calls==before+1,"no overlapping requests");
            if(exit)slow.Dispose();
            else { settings.AutoWindowsUpdates=false; slow.Cancel(); }
            Expect(request.IsCancellationRequested,"request cancelled");
            done.SetResult(latest);
            await work;
            await slow.CheckIfDue(now.AddDays(3));
            Expect(calls==before+1 && notices==2 && settings.AvailableWindowsVersion==null,
                "no late callback after disable or exit");
        }
        Console.WriteLine("PASS daily Windows-only checks, UTC, restart, clock skew, failure, cancellation and deduplication");
    }

    public static void Layout(MainForm.PreferencesWindow prefs,Label hint,ToolStripItem tray,
                              UpdatePoller poller,System.Windows.Forms.Timer timer)
    {
        var opt=(CheckBox)prefs.Controls.Find("AutoWindowsUpdates",true).Single();
        var about=(Label)prefs.Controls.Find("AboutWindowsUpdate",true).Single();
        if(!opt.Checked || opt.Text!=Words.Get("AutoWindowsUpdates") || about.Text!="")
            throw new Exception("Automatic Windows update preferences");
        poller.Record(new("99.0.1",1,"","",""));
        prefs.RefreshUpdateStatus();
        if(!new[]{hint.Text,about.Text,tray.Text??""}.All(s=>s.Contains("v99.0.1")))
            throw new Exception("Missing passive update indicator");
        opt.Checked=false;
        if(Settings.Load().AutoWindowsUpdates || hint.Text!=Words.Get("GlobalAudio") ||
           tray.Text!=Words.Get("TrayUpdate") || about.Text!="")
            throw new Exception("Disabling automatic checks");
        opt.Checked=true;
        if(!Settings.Load().AutoWindowsUpdates || timer.Enabled)
            throw new Exception("Automatic checks must not run in layout tests");
        poller.Record(null);
        prefs.RefreshUpdateStatus();
        Console.WriteLine("PASS passive version hints, About option and disabled test network");
    }
}
