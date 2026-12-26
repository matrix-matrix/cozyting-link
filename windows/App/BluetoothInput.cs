using NAudio.CoreAudioApi;
using NAudio.CoreAudioApi.Interfaces;
using Windows.Devices.Enumeration;

namespace CozyTing;

// An already enabled A2DP pin with only inactive service sessions can
// survive a change of system output. Waiting longer on that pin cannot
// move its old playback session to the newly selected endpoint.
internal sealed class BluetoothStartup(bool stale)
{
    public enum Stage { Endpoint, Activation, Source, Render, Ambiguous }
    public Stage Waiting { get; private set; }=Stage.Endpoint;
    public int DeadlineMs { get; private set; }=stale?1450:3200;
    public bool Observe(Stage stage,long elapsed) {
        // A real device transition or newly arriving source is progress. Never
        // apply the short stale-pin timeout to a freshly starting audio stack.
        if(stage is Stage.Activation or Stage.Render)
            DeadlineMs=Math.Max(DeadlineMs,3200);
        if(stage==Stage.Render && Waiting!=Stage.Render)
            DeadlineMs=Math.Max(DeadlineMs,(int)Math.Min(4000,elapsed+800));
        bool changed=stage!=Waiting;
        Waiting=stage;
        return changed;
    }
}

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

    static async Task<string?> Resolve(Guid container,CancellationToken token) {
        var items=await DeviceInformation.FindAllAsync(EndpointQuery,[ContainerKey],DeviceInformationKind.Device).AsTask(token);
        return items.SingleOrDefault(x=>Matches(container,ContainerId(x),x.Id,x.Name))?.Id.Split('\\').Last();
    }
    internal static bool IdlePin(bool active,bool hasIdleHost,bool hasLiveStream) =>
        active && hasIdleHost && !hasLiveStream;
    internal static async Task<string?> FindIdlePin(Guid container,CancellationToken token) {
        if(container==Guid.Empty)return null;
        try {
            var id=await Resolve(container,token);
            if(id==null)return null;
            using var devices=new MMDeviceEnumerator();
            using var d=devices.GetDevice(id);
            if(d.State!=DeviceState.Active || d.DataFlow!=DataFlow.Capture ||
               !d.FriendlyName.Contains("A2DP SNK",StringComparison.OrdinalIgnoreCase))return null;
            var sessions=d.AudioSessionManager.Sessions;
            bool idle=false,live=false;
            for(int i=0;i<sessions.Count;i++){
                using var s=sessions[i];
                if(s.State==AudioSessionState.AudioSessionStateActive){live=true;break;}
                if(s.IsSystemSoundsSession || s.GetProcessID==0 || s.State!=AudioSessionState.AudioSessionStateInactive)continue;
                using var process=System.Diagnostics.Process.GetProcessById((int)s.GetProcessID);
                idle|=process.ProcessName.Equals("svchost",StringComparison.OrdinalIgnoreCase);
            }
            return IdlePin(d.State==DeviceState.Active,idle,live)?id:null;
        }catch(OperationCanceledException){throw;}
        catch{return null;} // Uncertain ownership: normal, full connection checks.
    }

    internal static async Task<bool> WaitForRelease(string id,int milliseconds,CancellationToken stop) {
        using var e=new MMDeviceEnumerator();
        var until=Environment.TickCount64+milliseconds;
        do {
            stop.ThrowIfCancellationRequested();
            try {
                using var d=e.GetDevice(id);
                if(d.State!=DeviceState.Active)return true;
            }catch(System.Runtime.InteropServices.COMException){return true;}
            await Task.Delay(35,stop);
        }while(Environment.TickCount64<until);
        return false;
    }

    internal static async Task<BluetoothInput?> Open(Guid container,string expectedRender,bool stale,
        CancellationToken token,Action<string> trace) {
        if(container==Guid.Empty)return null;
        using var devices=new MMDeviceEnumerator();
        var started=System.Diagnostics.Stopwatch.StartNew();
        var window=new BluetoothStartup(stale);
        string? id=null;
        string? lastError=null;
        void Wait(BluetoothStartup.Stage stage) {
            if(window.Observe(stage,started.ElapsedMilliseconds))
                trace($"A2DP awaiting {stage} after profile {started.ElapsedMilliseconds}ms");
        }
        while(started.ElapsedMilliseconds<window.DeadlineMs) {
            token.ThrowIfCancellationRequested();
            MMDevice? d=null,render=null;
            AudioSessionControl? active=null;
            try {
                id??=await Resolve(container,token);
                if(id!=null){
                    // Keep only the verified endpoint ID. Refresh the session enumerators
                    // on each probe: the previous connection's sessions may be inactive.
                    d=devices.GetDevice(id);
                    if(d.State!=DeviceState.Active || d.DataFlow!=DataFlow.Capture ||
                        !d.FriendlyName.Contains("A2DP SNK",StringComparison.OrdinalIgnoreCase)){
                        id=null;
                        Wait(BluetoothStartup.Stage.Activation);
                    }else{
                        render=devices.GetDefaultAudioEndpoint(DataFlow.Render,Role.Multimedia);
                        if(render.ID!=expectedRender)throw new InvalidOperationException(Words.Get("OutputChanged"));
                        active=MatchingPlayback(d,render,out var stage);
                        if(active!=null){
                            token.ThrowIfCancellationRequested();
                            trace($"A2DP sessions matched after profile {started.ElapsedMilliseconds}ms");
                            var result=new BluetoothInput(d,render,active,trace);
                            d=null;render=null;active=null;
                            return result;
                        }
                        Wait(stage);
                    }
                }
                else if(window.Waiting==BluetoothStartup.Stage.Endpoint)Wait(BluetoothStartup.Stage.Activation);
                lastError=null;
            }catch(OperationCanceledException){throw;}
            catch(Exception ex) when(ex is System.Runtime.InteropServices.COMException or ArgumentException){
                id=null;lastError=ex.GetType().Name;
            }finally{active?.Dispose();d?.Dispose();render?.Dispose();}
            await Task.Delay(id==null?100:55,token);
        }
        trace($"A2DP wait expired: {lastError??window.Waiting.ToString()} after {started.ElapsedMilliseconds}ms");
        return null;
    }
    static AudioSessionControl? MatchingPlayback(MMDevice receive,MMDevice render,out BluetoothStartup.Stage stage) {
        stage=BluetoothStartup.Stage.Source;
        var sources=receive.AudioSessionManager.Sessions;
        var pids=new HashSet<uint>();
        for(int i=0;i<sources.Count;i++){
            using var s=sources[i];
            if(s.State!=AudioSessionState.AudioSessionStateActive ||
                s.IsSystemSoundsSession || s.GetProcessID==0)continue;
            using var process=System.Diagnostics.Process.GetProcessById((int)s.GetProcessID);
            if(process.ProcessName.Equals("svchost",StringComparison.OrdinalIgnoreCase))pids.Add(s.GetProcessID);
        }
        if(pids.Count==0)return null;
        if(pids.Count>1){stage=BluetoothStartup.Stage.Ambiguous;return null;}
        stage=BluetoothStartup.Stage.Render;
        var sinks=render.AudioSessionManager.Sessions;
        var matches=new List<AudioSessionControl>();
        for(int i=0;i<sinks.Count;i++){
            var s=sinks[i];
            if(s.State==AudioSessionState.AudioSessionStateActive &&
                !s.IsSystemSoundsSession && pids.Contains(s.GetProcessID) &&
                String.Equals(s.DisplayName,receive.FriendlyName,StringComparison.OrdinalIgnoreCase))matches.Add(s);
            else s.Dispose();
        }
        if(matches.Count==1)return matches[0];
        if(matches.Count>1)stage=BluetoothStartup.Stage.Ambiguous;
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

    // The phone warms the route with silence. Never cycle a healthy session
    // just because the user has not pressed Play yet. A real stalled session
    // gets a bounded recovery only after persistent playback without signal.
    internal static bool NeedsRecovery(bool playing,bool heard,int attempts,long silentMs) =>
        playing && !heard && (attempts==0 && silentMs>=1100 || attempts==1 && silentMs>=4500);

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
            if(!heard && session.AudioMeterInformation.MasterPeakValue>0.00007f){
                heard=true;trace($"A2DP first signal, recoveries={primes}");
            }
            if(!playing || heard)playingSince=0;
            else if(playingSince==0)playingSince=now;
            if(playingSince!=0 && NeedsRecovery(playing,heard,primes,now-playingSince)){
                pulsing=true;
                session.SimpleAudioVolume.Mute=true;
                primes++;
                next=now+(primes==1?180:580);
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
