using System.Diagnostics;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;

namespace CozyTing;

// PCM comes from render loopback only. No capture stream is opened, including CABLE Output.
internal sealed class Loop : IDisposable
{
    readonly MMDevice device;
    readonly WasapiLoopbackCapture capture;
    readonly BufferedWaveProvider buffer;
    readonly ISampleProvider source;
    volatile Exception? fault;
    bool stopping;
    public Loop(string id)
    {
        device=Devices.Open(id);
        capture=new WasapiLoopbackCapture(device);
        try {
            var f=capture.WaveFormat;
            WaveFormat input=f is WaveFormatExtensible ext ? ext.ToStandardWaveFormat() : f;
            buffer=new(input){BufferDuration=TimeSpan.FromMilliseconds(500),ReadFully=true,DiscardOnBufferOverflow=true};
            ISampleProvider samples=buffer.ToSampleProvider();
            if(f.Channels==1) samples=samples.ToStereo();
            else if(f.Channels>2) samples=new Downmix(samples);
            if(f.SampleRate!=Aac.Rate) samples=new WdlResamplingSampleProvider(samples,Aac.Rate);
            source=samples;
            capture.DataAvailable+=Receive;
            capture.RecordingStopped+=(_,e)=>{ if(!stopping) fault=e.Exception??new InvalidOperationException(Words.Get("AudioLost")); };
            capture.StartRecording();
        } catch { capture.Dispose(); device.Dispose(); throw; }
    }
    void Receive(object? sender,WaveInEventArgs audio)
    {
        if(buffer.BufferedDuration.TotalMilliseconds>220) buffer.ClearBuffer();
        buffer.AddSamples(audio.Buffer,0,audio.BytesRecorded);
    }
    // The WASAPI callback flushes above 220 ms. Reserve room for its
    // next callback and recheck the queue before borrowing speaker time.
    public int MixHeadroom => Math.Max(0,175-(int)Math.Ceiling(buffer.BufferedDuration.TotalMilliseconds));
    public void Read(float[] pcm)
    {
        if(fault!=null) throw fault;
        int n=source.Read(pcm,0,pcm.Length);
        if(n<pcm.Length) Array.Clear(pcm,n,pcm.Length-n);
    }
    public void Dispose()
    {
        stopping=true;
        capture.DataAvailable-=Receive;
        capture.StopRecording();
        capture.Dispose();
        device.Dispose();
    }
    sealed class Downmix(ISampleProvider input) : ISampleProvider
    {
        float[] data=[];
        public WaveFormat WaveFormat { get; }=WaveFormat.CreateIeeeFloatWaveFormat(input.WaveFormat.SampleRate,2);
        public int Read(float[] dest,int offset,int count)
        {
            int stride=input.WaveFormat.Channels;
            int requested=count/2*stride;
            if(data.Length<requested) data=new float[requested];
            int frames=input.Read(data,0,requested)/stride;
            for(int i=0;i<frames;i++) {
                var n=i*stride;
                float l=data[n],r=data[n+1],centre=stride==4?0:data[n+2]*.707f;
                for(int c=stride==4?2:4;c<stride;c++){
                    if((c&1)==0) l+=data[n+c]*.5f;
                    else r+=data[n+c]*.5f;
                }
                dest[offset++]=(l+centre)*.6f;
                dest[offset++]=(r+centre)*.6f;
            }
            return frames*2;
        }
    }
}

// A short, softly enveloped ascending triad. No audio file or microphone needed.
internal sealed class Chime : ISampleProvider
{
    static readonly double[] Notes=[523.25,659.25,783.99];
    int frame;
    public WaveFormat WaveFormat {get;}=WaveFormat.CreateIeeeFloatWaveFormat(Aac.Rate,2);
    public int Read(float[] buffer,int offset,int count)
    {
        int start=offset;
        while(offset+1<start+count && frame<2*Aac.Rate) {
            int note=frame/(Aac.Rate/2);
            double t=(frame%(Aac.Rate/2))/(double)Aac.Rate;
            float v=note>=3 || t>.39 ? 0f : (float)(.092*Math.Sin(2*Math.PI*Notes[note]*t)*Math.Min(1,t/.025)*Math.Min(1,(.39-t)/.08));
            buffer[offset++]=v; buffer[offset++]=v;
            frame++;
        }
        return offset-start;
    }
    public static async Task Play(string id)
    {
        using var endpoint=Devices.Open(id);
        using var output=new WasapiOut(endpoint,AudioClientShareMode.Shared,true,60);
        var done=new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        output.PlaybackStopped+=(_,e)=>{if(e.Exception!=null) done.TrySetException(e.Exception); else done.TrySetResult();};
        output.Init(new Chime().ToWaveProvider());
        output.Play();
        await done.Task.WaitAsync(TimeSpan.FromSeconds(5));
    }
}

internal sealed class Streamer : IDisposable
{
    readonly MiPlay player;
    readonly CancellationTokenSource end = new();
    readonly TaskCompletionSource ready=new(TaskCreationOptions.RunContinuationsAsynchronously);
    readonly Task pump;
    readonly string? endpoint;
    volatile Exception? fault;
    volatile Chime? chime;
    volatile float level;
    // Post-mix mute covers the phone as well as the PC. Never replace
    // room volume settings with zero or pause the shared stream.
    public CastSilence Silence {get;}=new();
    int frames,active;
    public int Frames => Volatile.Read(ref frames);
    public int Active => Volatile.Read(ref active);
    public float Level => level;
    public int Dropped => player.Dropped;
    readonly bool silentTest;
    readonly AudioMix? mixer;
    // Keep the connection warm with silence until the UI has routed the
    // endpoint and checked its mute. Volume control stays on the UI thread.
    volatile bool waitingForRoute;
    public void RouteReady() => waitingForRoute=false;
    public Streamer(string? id,int delay,bool silent=false,AudioMix? mixer=null,bool waitForRoute=false)
    {
        waitingForRoute=waitForRoute;
        endpoint=id;silentTest=silent;this.mixer=mixer;
        player=new(delay);
        pump=Task.Factory.StartNew(Feed,CancellationToken.None,TaskCreationOptions.LongRunning,TaskScheduler.Default);
    }
    internal string? EndpointId=>endpoint;
    public async Task<bool> Prepare(string[] ips)
    {
        // Prime WASAPI, the encoder and control sessions while the original
        // sender is still streaming. Only Connect may claim the speakers.
        var group=Task.Run(()=>player.Prepare(ips));
        await Task.WhenAll(ready.Task,group).WaitAsync(TimeSpan.FromSeconds(7)).ConfigureAwait(false);
        return group.Result && fault==null;
    }
    public async Task<Report> Connect(IEnumerable<string> ips,int delay)
    {
        await ready.Task.WaitAsync(TimeSpan.FromSeconds(6)).ConfigureAwait(false);
        var info=await Task.Run(()=>player.Connect(ips,delay)).ConfigureAwait(false);
        if(fault!=null) throw fault;
        if(info.First==null) throw new InvalidOperationException(Words.Get("ScreenNoResponse"));
        return info;
    }
    public Task TestSound()
    {
        if(endpoint!=null) return Chime.Play(endpoint);
        chime=new();
        return Task.Delay(2100);
    }
    public int TakeReceiverKey()=>player.TakeReceiverKey();
    public ulong TakeAddressedKey()=>player.TakeAddressedKey();
    volatile string? routes;
    public void Assign(string value)=>routes=value;
    volatile bool displayPaused;
    public bool DisplayPaused => displayPaused;
    readonly SemaphoreSlim displayLock = new(1,1);
    public async Task ReflectPause(bool hold) {
        await displayLock.WaitAsync().ConfigureAwait(false);
        try {
            if (displayPaused == hold || end.IsCancellationRequested) return;
            if (hold) displayPaused=true;
            try { await Task.Run(()=>player.DisplayPause(hold)).ConfigureAwait(false); }
            catch { displayPaused=false; throw; }
            if (!hold) displayPaused=false;
        } finally { displayLock.Release(); }
    }
    public Report Stats()
    {
        if(fault!=null) throw fault;
        return player.Stats();
    }
    public int Volume(string ip,int v,bool confirmed)=>player.Volume(ip,v,confirmed);
    public bool Retry(string ip)=>player.Retry(ip);
    public void Join(string ip)=>player.Join(ip);
    public void Verify(IEnumerable<string> ids)=>player.Verify(ids);
    public void Leave(string ip)=>player.Leave(ip);
    public void Adjust(string ip,int ms)=>player.Adjust(ip,ms);
    public void Delay(int ms)=>player.Delay(ms);
    void Feed()
    {
        try {
            using var enc=mixer==null?new Aac():null;
            using var split=mixer!=null?new SplitEncoder():null;
            using var input=endpoint==null?null:new Loop(endpoint);
            var pcm=new float[Aac.Samples];
            var data=new short[pcm.Length];
            var timer=Stopwatch.StartNew();
            Action<byte[],int> send=player.Send;
            Func<int,int> reserve=player.MixWait;
            double next=65;
            ready.TrySetResult();
            while(!end.IsCancellationRequested) {
                while(next-timer.Elapsed.TotalMilliseconds>1) {
                    if(end.Token.WaitHandle.WaitOne(Math.Max(1,(int)(next-timer.Elapsed.TotalMilliseconds)))) return;
                }
                // Borrow only available receiver lead for a missing phone
                // block. "next" remains on the original absolute clock.
                if(mixer is { Enabled:true } && !silentTest) {
                    var late=(int)Math.Max(0,timer.Elapsed.TotalMilliseconds-next);
                    int request=mixer.Incoming.WaitCapMs-late;
                    if(input!=null)request=Math.Min(request,input.MixHeadroom);
                    if(request>0)mixer.Incoming.TryFill(request,reserve,end.Token);
                }
                if(input!=null) input.Read(pcm);
                else {
                    Array.Clear(pcm);
                    chime?.Read(pcm,0,pcm.Length);
                }
                if(split!=null)mixer!.Process(pcm,split.Phone,split.Computer);
                bool mute=waitingForRoute || Silence.Muted;
                if (mute) Array.Clear(pcm);
                float peak=0;
                for(int k=0;k<pcm.Length;k++){
                    float v=Math.Clamp(pcm[k],-1,1);
                    peak=Math.Max(peak,Math.Abs(v));
                    data[k]=(short)(v*32767);
                }
                level=Math.Max(peak,level*.87f);
                // Meter the live inputs for a manual restart. Never queue stale AAC while paused.
                if(!displayPaused) {
                    if(silentTest) send([0x21,0x10,0x04,0x60,0x8c,0x1c],6);
                    else if(split!=null)split.Encode(data,player,routes??"",mute);
                    else enc!.Encode(data,send);
                }
                Interlocked.Increment(ref frames);
                if(peak>.0003f) Interlocked.Increment(ref active);
                if(timer.Elapsed.TotalMilliseconds-next>120) next=timer.Elapsed.TotalMilliseconds;
                next+=1000.0*Aac.Frames/Aac.Rate;
            }
        } catch(Exception ex) { fault=ex; ready.TrySetException(ex); }
    }
    public void Dispose()
    {
        end.Cancel();
        try { pump.GetAwaiter().GetResult(); }
        finally { player.Dispose(); end.Dispose(); }
    }
}
