using static CozyTing.Theme;

namespace CozyTing;

// All calls and continuations run on the UI thread, like the other Settings writers.
// Persist only a display version. A manual check always fetches a fresh signed manifest
// before the installer can be downloaded.
internal sealed class UpdatePoller(Settings settings, Version installed,
    Func<CancellationToken, Task<WindowsRelease?>> check, Action save, Action changed) : IDisposable
{
    CancellationTokenSource? pending;
    bool stopped;

    internal string? Available => settings.AutoWindowsUpdates &&
        Version.TryParse(settings.AvailableWindowsVersion,out var v) && v.Build>=0 && v.Revision<0 &&
        v.ToString(3)==settings.AvailableWindowsVersion && v>new Version(installed.Major,installed.Minor,Math.Max(0,installed.Build))
            ? "v"+v : null;

    bool Persist()
    {
        try { save();return true; }
        catch(Exception ex) when(ex is IOException or UnauthorizedAccessException) {return false;}
    }

    internal async Task CheckIfDue(DateTimeOffset now)
    {
        if(stopped || !settings.AutoWindowsUpdates || pending!=null)return;
        now=now.ToUniversalTime();
        if(settings.LastWindowsCheckUtc is {} last){
            if(last>now){
                // A clock correction must neither trigger a burst nor defer checks for years.
                settings.LastWindowsCheckUtc=now;
                Persist();
                return;
            }
            if(now-last<TimeSpan.FromHours(24))return;
        }
        // Reserve the interval even on network failure, cancellation or early restart.
        settings.LastWindowsCheckUtc=now;
        if(!Persist())return;
        using var request=new CancellationTokenSource();
        pending=request;
        try {
            WindowsRelease? release;
            try { release=await check(request.Token); }
            catch(Exception) { return; } // Background failures stay silent. Manual checks show diagnostics.
            if(!request.IsCancellationRequested)Record(release);
        } finally {pending=null;}
    }

    internal void Record(WindowsRelease? release)
    {
        if(stopped || !settings.AutoWindowsUpdates)return;
        var next=release!=null && release.NewerThan(installed)?release.Version:null;
        if(settings.AvailableWindowsVersion==next)return;
        settings.AvailableWindowsVersion=next;
        Persist();
        changed();
    }

    internal void Cancel()=>pending?.Cancel();

    public void Dispose()
    {
        stopped=true;
        Cancel();
    }
}

internal sealed partial class MainForm
{
    readonly Label updateHint;
    readonly UpdatePoller updatePoller;
    readonly System.Windows.Forms.Timer updateTimer=new();

    void ScheduleUpdateCheck()
    {
#if !GROUP_TEST
        if(!config.AutoWindowsUpdates || closing)return;
        updateTimer.Interval=15_000;
        updateTimer.Start();
#endif
    }

    void StopUpdateChecks()
    {
        updateTimer.Stop();
        updatePoller.Dispose();
    }

    void SetUpdateChecks(bool enabled)
    {
        config.AutoWindowsUpdates=enabled;
        if(enabled) ScheduleUpdateCheck();
        else {
            updateTimer.Stop();
            updatePoller.Cancel();
        }
        RefreshUpdateHints();
        config.Save();
    }

    void RefreshUpdateHints()
    {
        var available=updatePoller.Available;
        updateHint.Text=available!=null?Words.Get("WindowsAvailable",available):Words.Get("GlobalAudio");
        updateHint.ForeColor=available!=null?Blue:Muted;
        updateHint.Cursor=available!=null?Cursors.Hand:Cursors.Default;
        updateHint.AccessibleRole=available!=null?AccessibleRole.Link:AccessibleRole.StaticText;
        tips.SetToolTip(updateHint,available!=null?Words.Get("CheckUpdates"):"");
        menu.Items["TrayWindowsUpdate"]!.Text=available!=null
            ? Words.Get("UpdateFound",available)+"…" : Words.Get("TrayUpdate");
        if(preferences is {IsDisposed:false})preferences.RefreshUpdateStatus();
    }
}
