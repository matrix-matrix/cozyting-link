using NAudio.CoreAudioApi;

namespace CozyTing;

internal readonly record struct SystemLevel(float Scalar, bool Muted)
{
    public int Percent => Math.Clamp((int)Math.Round(Scalar * 100, MidpointRounding.AwayFromZero), 0, 100);
}

internal interface IRenderLevel : IDisposable
{
    string Id { get; }
    bool IsDefault { get; }
    bool Changed { get; }
    SystemLevel Read();
    void SetVolume(float scalar);
    void SetMute(bool mute);
}

internal sealed class WindowsLevel : IRenderLevel
{
    readonly MMDevice endpoint;
    readonly AudioEndpointVolume volume;
    readonly Guid context = Guid.NewGuid();
    int changed;
    public string Id { get; }
    public bool IsDefault {
        get {
            using var api=new MMDeviceEnumerator();
            if(!api.HasDefaultAudioEndpoint(DataFlow.Render,Role.Multimedia))return false;
            using var current=api.GetDefaultAudioEndpoint(DataFlow.Render,Role.Multimedia);
            return current.ID==Id;
        }
    }
    public bool Changed => Interlocked.Exchange(ref changed, 0) != 0;

    public WindowsLevel(string id)
    {
        Id = id;
        endpoint = Devices.Open(id);
        try {
            volume = endpoint.AudioEndpointVolume;
            volume.NotificationGuid = context;
            volume.OnVolumeNotification += Notify;
        } catch { endpoint.Dispose(); throw; }
    }

    // Core Audio calls back on a different thread. Do not access the mixer,
    // the UI or the endpoint from that callback.
    void Notify(AudioVolumeNotificationData data)
    {
        if (data.EventContext != context) Interlocked.Exchange(ref changed, 1);
    }

    public SystemLevel Read() => new(volume.MasterVolumeLevelScalar, volume.Mute);
    public void SetVolume(float scalar) => volume.MasterVolumeLevelScalar = Math.Clamp(scalar, 0f, 1f);
    public void SetMute(bool mute) => volume.Mute = mute;
    public void Dispose()
    {
        volume.OnVolumeNotification -= Notify;
        endpoint.Dispose();
    }
}

internal sealed record VolumeSnapshot(string Endpoint, SystemLevel Original)
{
    public void Restore(IRenderLevel device)
    {
        if (Endpoint != device.Id || !float.IsFinite(Original.Scalar) || Original.Scalar is < 0 or > 1) return;
        var current = device.Read();
        if (Original.Muted && !current.Muted) device.SetMute(true);
        if (Math.Abs(current.Scalar-Original.Scalar) > .00001f) device.SetVolume(Original.Scalar);
        if (device.Read().Muted != Original.Muted) device.SetMute(Original.Muted);
    }
}

// Scoped to a successful PC stream. Windows mirrors the already chosen group
// volume when attaching. No speaker command is sent until an external edit.
internal sealed class SystemVolume : IDisposable
{
    readonly IRenderLevel device;
    readonly CastSilence silence;
    readonly Func<int,int> changeMaster;
    SystemLevel observed;
    bool closed;
    long nextCheck;
    public VolumeSnapshot Original { get; }
    public bool Muted => !closed && silence.Muted;

    // A Windows hotkey cannot approve a high-volume dialog. Stop at the
    // configured limit if the master or any quieter room would cross it.
    internal static int SafeTarget(int value, RoomMix mix, bool protect, int limit)
    {
        int target=Math.Clamp(value,0,100);
        if(!protect || mix.Master is not int current)return target;
        // Find the closest permitted master, including a louder-than-master room.
        int step=Math.Sign(target-current);
        for(int v=current;v!=target;){
            int next=v+step;
            if(MiPlay.NeedsConfirmation(true,limit,current,next) ||
                mix.Preview(next).Any(g=>g.Crosses(true,limit)))return v;
            v=next;
        }
        return target;
    }

    public SystemVolume(IRenderLevel device, CastSilence silence, Func<int,int> changeMaster)
    {
        this.device = device;
        this.silence = silence;
        this.changeMaster = changeMaster;
        observed = device.Read();
        Original = new(device.Id, observed);
        // Preserve a mute inherited from the phone OR one already on this endpoint.
        if (observed.Muted && device.IsDefault) silence.Set(silence.Id, true);
    }

    SystemLevel WriteMute(SystemLevel state)
    {
        if (state.Muted == silence.Muted) return state;
        device.SetMute(silence.Muted);
        var actual = device.Read();
        if (actual.Muted != silence.Muted)
            throw new InvalidOperationException("Audio endpoint rejected mute change");
        return actual;
    }

    // Invoked only for the current session after an explicit desktop or phone
    // command. Leave any pending hardware volume adjustment for the next Poll.
    public void MirrorMute()
    {
        if (closed || !device.IsDefault) return;
        var actual = WriteMute(device.Read());
        observed = observed with { Muted = actual.Muted };
    }

    // Sample right before a desktop toggle, even if the driver has not notified us.
    public void ReadMute()
    {
        if (closed || !device.IsDefault) return;
        TakeMute(device.Read());
    }

    void TakeMute(SystemLevel state)
    {
        if (observed.Muted == state.Muted) return;
        silence.Set(silence.Id, state.Muted);
        observed = observed with { Muted = state.Muted };
    }

    public void Mirror(int master)
    {
        if (closed || !device.IsDefault) return;
        master = Math.Clamp(master, 0, 100);
        var state = device.Read();
        // A key press can precede its Core Audio callback. Never undo it
        // when an unrelated volume edit reaches us first.
        TakeMute(state);
        if (state.Percent != master) device.SetVolume(master / 100f);
        // Hardware steps are not necessarily multiples of 1%. Record what
        // the driver accepted so a self notification cannot flatten room gains.
        var accepted = device.Read();
        // A hardware mute arriving during the volume write takes priority.
        if (!state.Muted && accepted.Muted) silence.Set(silence.Id, true);
        observed = WriteMute(accepted);
    }

    public void Poll()
    {
        if (closed || (!device.Changed && Environment.TickCount64 < nextCheck)) return;
        nextCheck = Environment.TickCount64 + 850;
        var now = device.Read();
        if (now == observed || !device.IsDefault) return;
        var before = observed;
        TakeMute(now);
        observed = now;
        if (before.Percent == now.Percent) return;
        var applied = changeMaster(now.Percent);
        if (applied != now.Percent) Mirror(applied);
    }

    public void Dispose()
    {
        if (closed) return;
        closed = true;
        try { Original.Restore(device); }
        finally { device.Dispose(); }
    }
}

internal sealed partial class MainForm
{
    readonly System.Windows.Forms.Timer volumeTick = new() { Interval = 65 };
    SystemVolume? systemVolume;
    bool volumeUnavailable;

    void StartSystemVolume(string endpoint, Streamer stream)
    {
        volumeUnavailable = false;
        if (session != stream || testing || mix.Master is not int level) return;
        WindowsLevel? device = null;
        try {
            device = new(endpoint);
            if (!device.IsDefault) throw new InvalidOperationException();
            var binding = new SystemVolume(device, stream.Silence, next => {
                if (session != stream || busy || closing || testing || volumeDialog) return mix.Master ?? level;
                ApplyVolume(null, next, fromSystem:true);
                return mix.Master ?? level;
            });
            systemVolume = binding;
            device = null;
            config.BeforeCast = binding.Original;
            config.Save();
            binding.Mirror(level);
            volumeTick.Start();
            UpdateVolumeLabel();
        } catch {
            device?.Dispose();
            StopSystemVolume();
            volumeUnavailable = true;
        }
    }

    void PollSystemVolume()
    {
        if (session == null || busy || closing || testing || volumeDialog || systemVolume == null) return;
        bool wasMuted = session.Silence.Muted;
        try { systemVolume.Poll(); }
        catch { VolumeLinkFailed(); }
        if (session != null && session.Silence.Muted != wasMuted) {
            UpdateVolumeLabel();
            ShowCastMute();
            Share();
        }
    }

    void VolumeLinkFailed()
    {
        StopSystemVolume();
        // Keep the current cast mute if endpoint linking fails.
        volumeUnavailable = true;
        UpdateVolumeLabel();
    }

    void UpdateVolumeLabel()
    {
        if (session == null || testing) return;
        if (volumeUnavailable) route.Text = Words.Get("NoLink");
        else if (systemVolume != null) {
            var output = config.Virtual ? CableName : Words.Get("LoopLocal");
            route.Text = systemVolume.Muted
                ? Words.Get("SystemMuted", output)
                : Words.Get("SystemMaster", output);
        }
    }

    void StopSystemVolume()
    {
        volumeTick.Stop();
        var old = systemVolume;
        systemVolume = null;
        if (old == null) return;
        try {
            old.Dispose();
            config.BeforeCast = null;
            config.Save();
        } catch { /* The normal output restore also retries the saved endpoint. */ }
    }
}
