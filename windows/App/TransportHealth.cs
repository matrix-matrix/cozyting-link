namespace CozyTing;

// An authenticated frame has one deadline. Crossing a soft threshold must
// never throw away the header of a partially read TLS frame.
internal enum PathState { Ready, Observe, Recovering, Expired }
internal static class PathDeadline
{
    internal const int Watch=3000, Recover=6500, Silent=12000, Maximum=15000;
    internal static PathState State(long idle, bool otherProgress) =>
        idle >= Maximum || (idle >= Silent && !otherProgress) ? PathState.Expired :
        idle >= Recover ? PathState.Recovering :
        idle >= Watch ? PathState.Observe : PathState.Ready;
    internal static bool AudioStarved(bool feeding, bool paused, long audioAge, long controlAge) =>
        feeding && !paused && audioAge>=1000 && controlAge<Watch;
}

// A bounded window of numeric observations. The caller supplies only counters,
// durations and fixed state names. No peer addresses, audio or media titles.
internal sealed class IncidentWindow
{
    readonly Queue<(long Tick,string Line)> recent=new();
    const long Window=30000;
    long through=-1;
    public bool Active(long tick) => tick<=through;
    public string? Add(long tick, string line, bool trigger)
    {
        while(recent.Count>0 && tick-recent.Peek().Tick>Window)recent.Dequeue();
        bool tail=Active(tick);
        if(!tail && !trigger){
            if(recent.Count>=40)recent.Dequeue();
            recent.Enqueue((tick,line));
            return null;
        }
        if(trigger)through=tick+Window;
        if(tail)return line;
        var pre=string.Join("\n",recent.Select(row=>row.Line));
        recent.Clear();
        return "begin\n"+(pre.Length==0?"":pre+"\n")+line;
    }
}

internal sealed partial class MainForm
{
    readonly IncidentWindow incidents=new();
    long traceAt,incidentUnder,previousSkipped;
    bool lostAudio,lastTrouble;
    // Run from the one-second UI sample, also when there are no live receivers.
    // All serialisation and file I/O stay off the PCM and network threads.
    void SampleIncident(long now)
    {
        if(testing || now-traceAt<950)return;
        traceAt=now;
        if(session==null && !incidents.Active(now))return;
        var q=mixer.Incoming;
        bool hungry=PhoneInterrupted;
        var peers=reports.Values.ToArray();
        long skipped=peers.Sum(r=>r.QueueSkips);
        bool trouble=link.Slow || recovery.Status!="" || peers.Any(r=>r.QueueDepth>=12);
        bool trigger=(!lastTrouble && trouble) || (!lostAudio && hungry) || q.ActiveUnderruns>incidentUnder ||
            (skipped>previousSkipped && !incidents.Active(now));
        lastTrouble=trouble;lostAudio=hungry;incidentUnder=q.ActiveUnderruns;previousSkipped=skipped;
        var speaker=string.Join(" ",peers.Select((r,i)=>$"s{i}={r.Streaming}/{r.Written}/{r.Acks}/{r.Reconnects}/{r.QueueDepth}/{r.QueuePeak}/{r.QueueSkips}/{r.MaxWrite}"));
        string row=$"{DateTime.Now:yyyy-MM-dd HH:mm:ss.fff} link={link.Online} mix={feeding} net={recovery.Status} {link.Ages} audioStall={hungry} delay={config.Delay} target={q.TargetMs} buffered={q.Buffered} underActive={q.ActiveUnderruns} sound={q.SoundPackets} screen={Phone.Number("screenMode",-1)} lock={Phone.Yes("wifiHeld")} idle={Phone.Yes("idlePower")} lowEligible={Phone.Yes("lowEligible")} scanEvents={Phone.Number("wifiScans")} writeStalls={Phone.Number("writeStalls")} cap30={Phone.Number("cap30")} send30={Phone.Number("send30")} spare30={Phone.Number("spare30")} txSkip={Phone.Number("txSkip")} {speaker}";
        PersistIncident(incidents.Add(now,row,trigger));
    }
    bool PhoneInterrupted => PathDeadline.AudioStarved(feeding,
        Phone.Yes("suspended") || Phone.Yes("paused") || Phone.Text("inputState") is "idle" or "limited" || BtLive,link.MediaIdle,link.ReadIdle);
    void MarkIncident(string cause) {
        if(testing || session==null)return;
        PersistIncident(incidents.Add(Environment.TickCount64,$"{DateTime.Now:yyyy-MM-dd HH:mm:ss.fff} {cause}",true));
    }
    static void PersistIncident(string? lines) {
        if(lines==null)return;
        try {
            var file=Path.Combine(Settings.Folder,"transport-events.log");
            if(File.Exists(file) && new FileInfo(file).Length>1024*1024)
                File.Move(file,file+".1",true);
            File.AppendAllText(file,lines+"\n");
        } catch(Exception e) when(e is IOException or UnauthorizedAccessException) {}
    }
}
