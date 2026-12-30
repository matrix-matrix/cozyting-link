namespace CozyTing;

// Inputs are measured before summing. A loud PC must never turn the phone
// indicator green, and a paired idle phone is not an audio source.
internal static class InputStatus
{
    internal static string Pc(bool active, bool ready, bool muted, bool signal) =>
        !active ? "local" : !ready ? "checking" : muted ? "muted" : signal ? "signal" : "idle";

    internal static string Phone(bool online, bool granted, bool active, bool retry, bool paused,
        bool mixing, bool muted, bool arrived, string input)
    {
        if(!online) return "offline";
        if(!granted && !mixing) return "private";
        if(!active && !mixing) return "local";
        if(retry) return "checking";
        if(paused) return "idle";
        if(muted) return "muted";
        if(mixing && arrived) return "signal";
        if(!granted) return "idle";
        return input switch {
            "signal" when mixing => "checking",
            "signal" or "idle" or "quiet" or "limited" or "checking" or "stalled" or "muted" => input,
            _ => "unknown"
        };
    }

    internal static string Caption(string code) => code switch {
        "signal" => Words.Get("InPlaying"),
        "idle" => Words.Get("InIdle"),
        "quiet" => Words.Get("InQuiet"),
        "limited" => Words.Get("InLimited"),
        "muted" => Words.Get("InMuted"),
        "stalled" => Words.Get("InStalled"),
        "checking" => Words.Get("InChecking"),
        "offline" => Words.Get("InOffline"),
        "local" => Words.Get("InLocal"),
        _ => Words.Get("InUnknown")
    };
}

// A session is live only after both sender progress and a fresh reply.
// Some receivers use timers, some use heartbeat acknowledgements.
internal sealed class OutputProgress
{
    long lastWrite, lastReply, total, replies;
    int generation = -1;
    public bool Current(long now,bool paused=false) =>
        lastWrite>0 && lastReply>0 && (paused || now-lastWrite<4500) && now-lastReply<9000;

    public void Observe(int epoch,long written,long answered,long now)
    {
        if(generation!=epoch || written<total || answered<replies) {
            generation=epoch;
            lastWrite=lastReply=0;
        } else {
            if(written>total) lastWrite=now;
            if(answered>replies) lastReply=now;
        }
        total=written;
        replies=answered;
    }
}

internal sealed partial class MainForm
{
    internal bool OutputHealthy => session!=null && !testing && joined.Count!=0 &&
        joined.All(id=>reports.TryGetValue(id,out var r) && r.Streaming &&
            health.TryGetValue(id,out var monitor) && monitor.Output.Current(Environment.TickCount64,session.DisplayPaused));
    internal string PcInput => InputStatus.Pc(session!=null && !testing,
        OutputHealthy && recovery.Status=="",session?.Silence.Muted==true || config.Link.Pc==0,mixer.PcPeak>.0003f);
    internal string PhoneInput => PhoneInterrupted ? "stalled" : InputStatus.Phone(link.Online,Phone.Yes("control"),
        Phone.Yes("direct") || Phone.Yes("relay"),
        Phone.Text("networkStatus")!="" || (feeding && !OutputHealthy),
        Phone.Yes("paused") || Phone.Yes("suspended"),
        feeding,feeding && (session?.Silence.Muted==true || config.Link.Phone==0),
        mixer.PhonePeak>.0003f,Phone.Text("inputState"));
}
