namespace CozyTing;

internal enum Ownership { Normal, Checking, Continuing, Released }

// Notifications in the native report are a sliding history, not new events.
// Confirm loss using the transport before abandoning a still-playing room.
internal sealed class StreamHealth
{
    internal readonly OutputProgress Output = new();
    string? lastSignal;
    long? since;
    long written, timers, acks;
    int generation = -1;
    public Ownership Observe(Remote current, long now)
    {
        Output.Observe(current.Reconnects,current.Written,current.Acks+current.Timers,now);
        var signal = current.Notifies?.LastOrDefault(s => s.Contains("ms seize=", StringComparison.Ordinal));
        if (generation != current.Reconnects) {
            since = null;
            if (generation != -1) lastSignal = signal;
            generation = current.Reconnects;
        }
        if (signal != null && signal != lastSignal) {
            lastSignal = signal;
            if (!signal.EndsWith(" seize=2", StringComparison.Ordinal)) {
                since = null;
                return Ownership.Normal;
            }
            if (!since.HasValue) {
                since = now;
                written = current.Written;
                timers = current.Timers;
                acks = current.Acks;
            }
        }
        if (since is not long started) return Ownership.Normal;
        if (current.Phase is "failed" or "reconnecting") return Ownership.Released;
        bool flowing = current.Phase=="streaming" && current.Written> written &&
            (current.Timers>timers || current.Acks>acks);
        if (now-started >= 1200 && flowing) {
            since = null;
            return Ownership.Continuing;
        }
        // Some receivers do not send timer requests. Allow one full five
        // second control heartbeat and the next UI sample on those devices.
        long grace = timers==0 && current.Timers==0 ? 6800 : 2600;
        return now-started >= grace ? Ownership.Released : Ownership.Checking;
    }
}

// A short link outage may resume only a mix that was already live.
// No SSID, IP, audio or pairing credential is kept here.
internal sealed class RelayWindow
{
    public string Session {get;private set;}="";
    HashSet<string>? previousRooms;
    long deadline;
    public bool Interrupted=>deadline!=0;
    public void Join(string proposed="") {
        Session=Guid.TryParseExact(proposed,"N",out var key) && key!=Guid.Empty ? key.ToString("N") : Guid.NewGuid().ToString("N");
        deadline=0;
    }
    public void Lost(long now,IEnumerable<string>? rooms=null) {
        if(Session=="")return;
        if(deadline==0)previousRooms=rooms?.ToHashSet();
        deadline=now+16000;
    }
    public void Clear() { Session=""; deadline=0; previousRooms=null; }
    public bool Resume(string id,long now,bool live,bool allowed,string[]? requested=null,IEnumerable<string>? current=null) {
        if(!live || !allowed || deadline==0 || id=="" || id!=Session) return false;
        if(requested!=null){
            if(previousRooms is not { Count: >0 } || current==null ||
               !previousRooms.SetEquals(requested) || !previousRooms.SetEquals(current))return false;
        }else if(now>=deadline)return false;
        previousRooms=null;
        deadline=0;
        return true;
    }
}

internal sealed partial class MainForm
{
    readonly Dictionary<string,StreamHealth> health = new();
    readonly RelayWindow relayWindow = new();
    long lastSample;
    long notedUnder;
    int lastEpoch;
    static void TraceRoute(string evt) => WriteStats("playback.log",evt);
    static void WriteStats(string name,string evt) {
        // Small bounded local diagnostic file. Only enumerated events and numbers.
        try {
            var file=Path.Combine(Settings.Folder,name);
            var text=$"{DateTime.Now:yyyy-MM-dd HH:mm:ss.fff} {evt}\n";
            if(File.Exists(file) && new FileInfo(file).Length>131072) File.WriteAllText(file,text);
            else File.AppendAllText(file,text);
        } catch(IOException) {} catch(UnauthorizedAccessException) {}
    }

    void ObservePlayback(Remote[] live,Report report){
        if(live.Length==0 || session==null || testing)return;
        var r=live[0];
        var now=Environment.TickCount64;
        if(now-lastSample>=3000 || lastEpoch!=config.Delay){
            lastEpoch=config.Delay;
            lastSample=now;
            var q=mixer.Incoming;
            // Per-output progress contains no device identifiers. A group
            // counter alone cannot prove that the other stream stayed live.
            foreach (var member in report.Receivers.Where(x=>joined.Contains(x.Ip))) {
                int slot=Selected.FindIndex(d=>d.Id==member.Ip);
                TraceRoute($"receiver slot={slot} live={member.Streaming} frames={member.Written} acks={member.Acks} gapMs={member.MaxGap} reconnect={member.Reconnects} reverse={member.ReverseTimeouts} stalled={member.RestartSuggested} depth={member.QueueDepth} peak={member.QueuePeak} skipped={member.QueueSkips}");
            }
            var peaks=q.SamplePeaks();
            int captureGap=Phone.Number("captureGap"),txSkip=Phone.Number("txSkip");
            var timing=link.SampleAudio()+$" waits={q.Waits} filled={q.Recovered} maxWait={q.LongestWaitMs}";
            timing+=$" appliedMs={report.DelayUs/1000} corrections={report.Corrections} speakerGap={live.Max(s=>s.MaxGap)} writeMax={live.Max(s=>s.MaxWrite)}";
            timing+=" "+q.Recent()+$" cap30={Phone.Number("cap30")} send30={Phone.Number("send30")} spare30={Phone.Number("spare30")} spareDrop30={Phone.Number("spareDrop30")} wifiHeld={(Phone.Yes("wifiHeld")?1:0)} screenMode={Phone.Number("screenMode",-1)} sendLimit={Phone.Number("sendLimit")}";
            int txPeak=Phone.Number("txPeak"),copyPeak=Phone.Number("copyPeak"),copySkip=Phone.Number("copySkip");
            long activeUnder=q.ActiveUnderruns;
            if(activeUnder>notedUnder) {
                // Preserve just the incident intervals when regular samples roll over.
                WriteStats("input-gaps.log",$"new={activeUnder-notedUnder} total={activeUnder} target={q.TargetMs} arrivalMax={peaks.Arrival} mixMax={peaks.Read} captureMax={captureGap} txSkip={txSkip} txPeak={txPeak} {timing}");
                notedUnder=activeUnder;
            }
            TraceRoute($"sample group={config.Delay} linked={feeding} rooms={live.Length} written={r.Written} timers={r.Timers} reconnect={r.Reconnects} drop={session.Dropped} delayAck={r.TimingAcks} estimate={r.Estimate} ahead={r.Ahead} ingress={q.Buffered} phoneWait={q.WaitMs} packets={q.Packets} sound={q.SoundPackets} under={q.Underruns} trim={q.Trims} pcExtra={config.Link.PcDelay} phoneExtra={config.Link.PhoneDelay} target={q.TargetMs} captureMax={captureGap} txSkip={txSkip} arrivalMax={peaks.Arrival} mixMax={peaks.Read} stretched={q.ShortBlocks} audibleFrames={session.Active} muted={session.Silence.Muted} {timing} txPeak={txPeak} copyPeak={copyPeak} copySkip={copySkip} underActive={q.ActiveUnderruns} duckTarget={(config.Link.Duck?config.Link.DuckPercent:100)} duckGainPct={mixer.BackgroundGain*100:F2} pcSignal={mixer.PcPeak>.0005f} phoneSignal={mixer.PhonePeak>.0005f}");
        }
        var estimate=r.Estimate is int ms ? Words.Get("Estimate", ms) : Words.Get("NoTime");
        if(config.Delay<150)estimate=Words.Get("Unstable");
        latencyDetail.Text = feeding ? Words.Get("PhoneQueue", estimate, mixer.Incoming.Buffered) :
            Words.Get("OffsetNote", estimate);
    }

    void ResumeRelay(string requested,string[]? rooms) {
        if (!relayWindow.Resume(requested,Environment.TickCount64,session!=null && !busy && !testing && !closing && !feeding,
                config.Link.Control && config.Link.Accept && config.Link.Mode!=2,rooms,joined)) {
            if(!feeding)link.Send(new{op="endRelay"});
            return;
        }
        mixer.Incoming.Clear();
        feeding=true;
        TraceRoute("relay-resumed");
        Share();
    }
}
