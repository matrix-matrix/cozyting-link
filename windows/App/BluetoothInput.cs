using NAudio.CoreAudioApi;
using Windows.Devices.Enumeration;

namespace CozyTing;

// This is the driver's playback sink, not a default recording device.
// Resolve the exact paired device's container. Never open a capture stream.
internal sealed class BluetoothInput : IDisposable
{
    internal const string ContainerKey="System.Devices.ContainerId";
    const string EndpointQuery="System.Devices.ClassGuid:=\"{c166523c-fe0c-4a94-a586-f1a80cfbbf3e}\"";
    const string Prefix=@"SWD\MMDEVAPI\{0.0.1.";
    readonly MMDevice endpoint,output;
    readonly AudioSessionControl session;
    readonly float original;
    readonly float originalDb;
    float last;
    long next,playingSince;
    int primes;
    bool manual,pulsing,heard,finished,changed;
    readonly Action<string> trace;

    internal static bool Matches(Guid source,Guid candidate,string instance,string name)=>
        source!=Guid.Empty && source==candidate && instance.StartsWith(Prefix,StringComparison.OrdinalIgnoreCase) &&
        name.Contains("A2DP SNK",StringComparison.OrdinalIgnoreCase);
    internal static float Target(float baseline,int level) =>
        level switch {100=>Math.Max(baseline,0f),75=>Math.Max(baseline,-6f),_=>baseline};
    internal static bool Owns(float current,float written)=>Math.Abs(current-written)<0.003f;

    internal static async Task<BluetoothInput?> Open(Guid container,string expectedRender,int budgetMs,CancellationToken token,Action<string> trace) {
        if(container==Guid.Empty)return null;
        using var devices=new MMDeviceEnumerator();
        var until=Environment.TickCount64+budgetMs;
        string wait="endpoint";
        for(int attempt=0;Environment.TickCount64<until;attempt++) {
            token.ThrowIfCancellationRequested();
            if(attempt>0)await Task.Delay(100,token);
            MMDevice? d=null,render=null;
            try {
                var items=await DeviceInformation.FindAllAsync(EndpointQuery,[ContainerKey],DeviceInformationKind.Device).AsTask(token);
                var item=items.SingleOrDefault(x=>Matches(container,ContainerId(x),x.Id,x.Name));
                if(item==null)continue;
                wait="activation";
                d=devices.GetDevice(item.Id.Split('\\').Last());
                if(d.State!=DeviceState.Active || d.DataFlow!=DataFlow.Capture ||
                    !d.FriendlyName.Contains("A2DP SNK",StringComparison.OrdinalIgnoreCase))continue;
                // Windows supplies separate source and render sessions. Only
                // the latter restarts the driver when the receive pin stalls.
                render=devices.GetDefaultAudioEndpoint(DataFlow.Render,Role.Multimedia);
                if(render.ID!=expectedRender)return null;
                wait="routing";
                var active=MatchingPlayback(d,render);
                if(active==null)continue;
                var result=new BluetoothInput(d,render,active,trace);
                d=null;render=null;
                return result;
            } catch(OperationCanceledException){throw;}
            catch(Exception ex){wait=ex.GetType().Name;}
            finally{d?.Dispose();render?.Dispose();}
        }
        trace("A2DP wait expired: "+wait);
        return null;
    }
    static AudioSessionControl? MatchingPlayback(MMDevice receive,MMDevice render) {
        var sources=receive.AudioSessionManager.Sessions;
        var pids=new HashSet<uint>();
        for(int i=0;i<sources.Count;i++){
            using var s=sources[i];
            if(s.State!=NAudio.CoreAudioApi.Interfaces.AudioSessionState.AudioSessionStateActive ||
                s.IsSystemSoundsSession || s.GetProcessID==0)continue;
            using var process=System.Diagnostics.Process.GetProcessById((int)s.GetProcessID);
            if(process.ProcessName.Equals("svchost",StringComparison.OrdinalIgnoreCase))pids.Add(s.GetProcessID);
        }
        if(pids.Count!=1)return null;
        var sinks=render.AudioSessionManager.Sessions;
        var matches=new List<AudioSessionControl>();
        for(int i=0;i<sinks.Count;i++){
            var s=sinks[i];
            if(s.State==NAudio.CoreAudioApi.Interfaces.AudioSessionState.AudioSessionStateActive &&
                !s.IsSystemSoundsSession && pids.Contains(s.GetProcessID) &&
                String.Equals(s.DisplayName,receive.FriendlyName,StringComparison.OrdinalIgnoreCase))matches.Add(s);
            else s.Dispose();
        }
        if(matches.Count==1)return matches[0];
        foreach(var s in matches)s.Dispose();
        return null;
    }
    internal static Guid ContainerId(DeviceInformation d) =>
        Guid.TryParse(d.Properties.GetValueOrDefault(ContainerKey)?.ToString(),out var id)?id:Guid.Empty;
    BluetoothInput(MMDevice device,MMDevice render,AudioSessionControl active,Action<string> log) {
        endpoint=device;output=render;session=active;trace=log;
        var v=endpoint.AudioEndpointVolume;
        last=original=v.MasterVolumeLevelScalar;
        originalDb=v.MasterVolumeLevel;
        manual=v.Mute || session.SimpleAudioVolume.Mute || original<0.001f;
        next=Environment.TickCount64+230;
        trace($"A2DP input initial={original:F4} dB={originalDb:F1} guarded={manual}");
    }

    // Some drivers report Opened yet never deliver samples until the playback
    // session is restarted. Prime it while silent, never unmute a muted source.
    public async Task Activate(CancellationToken stop) {
        if(manual || finished)return;
        if(session.AudioMeterInformation.MasterPeakValue>0.00007f) {heard=true;return;}
        if(session.SimpleAudioVolume.Mute || endpoint.AudioEndpointVolume.Mute){manual=true;return;}
        try {
            pulsing=true;
            session.SimpleAudioVolume.Mute=true;
            primes=1;
            await Task.Delay(580,stop);
        } finally {Resume();}
        trace("A2DP playback ready");
        next=Environment.TickCount64+200;
    }
    void Tick(long now,int gain,bool playing) {
        if(finished || now<next || manual)return;
        try {
            var volume=endpoint.AudioEndpointVolume;
            if(pulsing) {
                Resume();
                next=now+360;
                return;
            }
            if(volume.Mute || session.SimpleAudioVolume.Mute){manual=true;return;}
            float current=volume.MasterVolumeLevelScalar;
            if(!Owns(current,last)){manual=true;trace("A2DP manual volume retained");return;}
            if(session.AudioMeterInformation.MasterPeakValue>0.00007f)heard=true;
            if(!playing || heard)playingSince=0;
            else if(playingSince==0)playingSince=now;
            if(!heard && (primes==0 || primes==1 && playingSince!=0 && now-playingSince>4500)){
                pulsing=true;
                session.SimpleAudioVolume.Mute=true;
                primes++;
                next=now+1050;
                trace($"A2DP prime {primes}");
                return;
            }
            if(!float.IsFinite(originalDb) || originalDb>0)return;
            float target=Target(originalDb,gain);
            float db=volume.MasterVolumeLevel;
            if(Math.Abs(target-db)>0.2f){
                float step=Math.Min(db+8f,target);
                float low=volume.VolumeRange.MinDecibels,high=volume.VolumeRange.MaxDecibels;
                if(step>0 || step<low || step>high)return;
                volume.MasterVolumeLevel=step;changed=true;
                // The scalar can update asynchronously. Read back next tick.
                settling=true;
                next=now+360;
                trace($"A2DP input request dB={step:F1}");
            }
        }catch(Exception e){Resume();manual=true;trace("A2DP unavailable "+e.GetType().Name);}
    }
    bool settling;
    public void Poll(long now,int gain,bool playing) {
        if(settling && now>=next){
            try{last=endpoint.AudioEndpointVolume.MasterVolumeLevelScalar;}
            catch{manual=true;}
            settling=false;
        }
        Tick(now,gain,playing);
    }
    void Resume() {
        if(!pulsing)return;
        try {session.SimpleAudioVolume.Mute=false;pulsing=false;}catch{}
    }
    public void Dispose(){
        if(finished)return;
        finished=true;
        Resume();
        try{
            var volume=endpoint.AudioEndpointVolume;
            if(changed && !manual && !volume.Mute && (settling || Owns(volume.MasterVolumeLevelScalar,last))) {
                volume.MasterVolumeLevelScalar=original;
                trace($"A2DP input restored={original:F4}");
            }
        }catch{}
        session.Dispose();
        output.Dispose();
        endpoint.Dispose();
    }
}
