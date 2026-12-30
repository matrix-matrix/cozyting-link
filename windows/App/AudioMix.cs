using System.Runtime.InteropServices;

namespace CozyTing;

internal static class PlaybackDelay
{
    public const int Minimum=50;
    public static int Value(int preset) => preset switch { 0=>800,1=>400,2=>250,3=>150,_=>0 };
    public static int Preset(int ms) => ms switch { 800 or 1000=>0,400=>1,250=>2,150=>3,_=>4 };
    public static int Blocks(int ms) => ms switch { <200=>2,<350=>3,<700=>7,_=>8 };
    public static string Hint(int ms) => ms switch {
        <150=>Words.Get("Experimental"),
        150=>Words.Get("FastAdvice"),
        _=>Words.Get("DelayFormula")
    };
}

// All buffers hold interleaved stereo at 48 kHz. The Windows encoder owns the clock.
internal sealed class NetworkAudio
{
    const int Slots=Aac.Frames*28;
    readonly PlayoutWindow depth=new();
    readonly AudioHistory history=new();
    int overfull;
    bool rebuffering;
    long emptyFrames, clippedFrames;
    internal int DeadlineMs {get{lock(gate)return depth.Deadline;}}
    internal int WaitCapMs {get{lock(gate)return depth.WaitCap;}}
    internal string Recent(){
        lock(gate)return history.Recent(LivePcm.Now)+$" deadline={depth.Deadline} waitCap={depth.WaitCap} emptyMs={emptyFrames/48} trimMs={clippedFrames/48}";
    }
    void Missing(int n){
        emptyFrames+=n;
        history.Record(LivePcm.Now,lostFrames:n);
    }
    void Discard(int skip){
        if(skip<=0)return;
        clippedFrames+=skip;
        history.Record(LivePcm.Now,trimmedFrames:skip);
        head=(head+skip)%Slots;count-=skip;Trims++;
    }
    long sensitiveUntil;
    int? lastScan;
    // This is only a hint. Real packet timing remains authoritative.
    internal void RadioHint(int screen,bool idle,int scans,bool hasLowLatency) {
        bool changed=lastScan.HasValue && scans>lastScan.Value;
        lastScan=scans;
        var now=LivePcm.Now;
        if(screen==0 || idle || changed || (screen==1 && !hasLowLatency))
            Volatile.Write(ref sensitiveUntil,now+(changed?6000:2500));
    }
    void Observe(long ms,int gap,bool drained=false){
        depth.Observe(ms,gap,drained,ms<Volatile.Read(ref sensitiveUntil));
        prime=depth.Blocks*Aac.Frames;
    }
    readonly short[] ring=new short[Slots*2];
    readonly long[] arrival=new long[Slots];
    int prime=PlaybackDelay.Blocks(400)*Aac.Frames;
    // Telemetry counts only timing and frames. No PCM from a previous session
    // is used to fill gaps in a new session.
    int arrivalGap,readGap;
    long lastRead;
    public long ShortBlocks {get;private set;}
    public (int Arrival,int Read) SamplePeaks(){
        lock(gate){
            var peaks=(arrivalGap,readGap);
            arrivalGap=readGap=0;
            return peaks;
        }
    }
    internal int TargetMs { get { lock(gate)return prime/48; } }
    public int WaitMs {get; private set;}=-1;
    public void Tune(int ms) {
        lock(gate) {
            depth.Configure(ms);
            prime=depth.Blocks*Aac.Frames;
            // Live retuning should not discard speech already in the ring.
            // Read's small clock correction moves the queue toward the new target.
        }
    }
    readonly object gate=new();
    int head,count;
    bool primed,briefGap;
    long last;
    public long Packets {get;private set;}
    public long SoundPackets {get;private set;}
    public long Trims {get;private set;}
    public long Underruns {get;private set;}
    public long ActiveUnderruns {get;private set;}
    public long Waits {get;private set;}
    public long Recovered {get;private set;}
    public int LongestWaitMs {get;private set;}
    bool waiting;
    public bool Waiting => Volatile.Read(ref waiting);
    public Action? PullRepair;
    private void FillFromRepair(){
        var pull=PullRepair;
        if(pull==null)return;
        lock(gate) {
            if(count>=(primed?Aac.Frames-96:prime))return;
        }
        // LivePcm can call Push while holding its own lock. Never acquire it
        // with the ring lock held. Normal full blocks skip this path.
        pull();
    }
    int recentSound;
    float lastLeft,lastRight;
    public int Buffered {get{lock(gate)return count/48;}}
    public void Clear(){
        lock(gate){primed=briefGap=false;head=count=arrivalGap=readGap=0;lastRead=0;Array.Clear(ring);last=0;WaitMs=-1;
            recentSound=0;lastLeft=lastRight=0;
            depth.Reset();prime=depth.Floor*Aac.Frames;overfull=0;history.Clear();rebuffering=false;
            if(waiting)Monitor.PulseAll(gate);}
    }
    public void Push(ReadOnlySpan<byte> bytes)
    {
        if(bytes.Length is <4 or >16384 || bytes.Length%4!=0)return;
        var values=MemoryMarshal.Cast<byte,short>(bytes);
        lock(gate){
            var now=System.Diagnostics.Stopwatch.GetTimestamp();
            if(last!=0){
                int gap=(int)Math.Min(9999,System.Diagnostics.Stopwatch.GetElapsedTime(last,now).TotalMilliseconds);
                arrivalGap=Math.Max(arrivalGap,gap);
                long tick=LivePcm.Now;
                history.Record(tick,arrival:gap);
                Observe(tick,gap);
                if(gap>450){
                    if(count>0)Discard(count);
                    primed=briefGap=false;rebuffering=true;head=0;WaitMs=-1;
                }
            }
            last=now;
            int frames=values.Length/2;
            // Accommodate a catch-up burst, but never queue unbounded stale audio.
            int capacity=Math.Min(Slots,Math.Max(16*Aac.Frames,prime+10*Aac.Frames));
            if(count+frames>capacity)Discard(count-prime);
            int at=(head+count)%Slots,first=Math.Min(Slots-at,frames);
            Array.Fill(arrival,now,at,first);
            Array.Fill(arrival,now,0,frames-first);
            values[..(2*first)].CopyTo(ring.AsSpan(at*2));
            values[(2*first)..].CopyTo(ring);
            count+=frames;Packets++;
            if(waiting)Monitor.Pulse(gate);
            foreach(short v in values)if(v is >50 or < -50){SoundPackets++;break;}
        }
    }
    // Never delay a complete block, a new stream, or an empty peer link.
    // Monitor.Wait releases the queue lock while the two receiver tasks run.
    public void TryFill(int limitMs,Func<int,int> reserve,CancellationToken cancel)
    {
        FillFromRepair();
        lock(gate) {
            if(limitMs<=0 || !primed || count>=Aac.Frames-96 || cancel.IsCancellationRequested)return;
            long start=System.Diagnostics.Stopwatch.GetTimestamp();
            int grant=Math.Min(limitMs,reserve(limitMs));
            if(grant<=0)return;
            waiting=true;Waits++;
            try {
                while(primed && count<Aac.Frames-96 && !cancel.IsCancellationRequested) {
                    var left=grant-System.Diagnostics.Stopwatch.GetElapsedTime(start).TotalMilliseconds;
                    if(left<1)break;
                    Monitor.Wait(gate,(int)left);
                }
                if(primed && count>=Aac.Frames-96)Recovered++;
            } finally {
                waiting=false;
                LongestWaitMs=Math.Max(LongestWaitMs,(int)System.Diagnostics.Stopwatch.GetElapsedTime(start).TotalMilliseconds);
            }
        }
    }
    public void Read(Span<float> dest)
    {
        FillFromRepair();
        lock(gate){
            dest.Clear();
            long now=System.Diagnostics.Stopwatch.GetTimestamp();
            if(lastRead!=0){
                int gap=(int)Math.Min(9999,System.Diagnostics.Stopwatch.GetElapsedTime(lastRead,now).TotalMilliseconds);
                readGap=Math.Max(readGap,gap);
                history.Record(LivePcm.Now,mix:gap);
            }
            lastRead=now;
            if(!primed){
                // A single late burst can resume on the next deadline. If it
                // does not arrive, resume on a small prefix, then top up gradually.
                int need=briefGap ? Math.Min(2*Aac.Frames,prime) :
                    rebuffering ? Math.Min(3*Aac.Frames,prime) : prime;
                briefGap=false;
                if(count<need){if(rebuffering)Missing(Aac.Frames);return;}
                primed=true;rebuffering=false;
            }
            // Correct small packet/clock jitter within the existing budget.
            // For a genuine loss play the valid tail once and fade toward zero;
            // do not repeat stale words or grow the input queue after a stall.
            if(count<Aac.Frames-96){
                int fade=Math.Min(144,count);
                if(recentSound>0)ActiveUnderruns++;
                Missing(Aac.Frames-count);
                rebuffering=true;
                Observe(LivePcm.Now,0,true);
                if(count>0)for(int i=0;i<count;i++){
                    float gain=Math.Min(1f,(count-1-i)/(float)fade)/32768f;
                    int index=((head+i)%Slots)*2;
                    dest[i*2]=ring[index]*gain;dest[i*2+1]=ring[index+1]*gain;
                } else {
                    // Only de-click the edge. Never replay a block of speech.
                    for(int i=0;i<96;i++){
                        float gain=(95-i)/96f;
                        dest[2*i]=lastLeft*gain;dest[2*i+1]=lastRight*gain;
                    }
                }
                recentSound=0;lastLeft=lastRight=0;
                head=count=0;primed=false;briefGap=true;Underruns++;WaitMs=-1;
                return;
            }
            if(count<Aac.Frames)ShortBlocks++;
            WaitMs=(int)Math.Clamp(System.Diagnostics.Stopwatch.GetElapsedTime(arrival[head]).TotalMilliseconds,0,10000);
            // Smooth small clock differences without inserting/dropping whole packets.
            // Move gently towards the learned depth. Never insert silence just
            // because the new target increased. Stay below 1% rate correction.
            int error=count-prime-Aac.Frames/2;
            int take=Aac.Frames+Math.Clamp(error/(Math.Abs(error)>Aac.Frames?165:260),-10,10);
            take=Math.Min(count,take);
            for(int i=0;i<Aac.Frames;i++){
                float point=(float)i*take/Aac.Frames;
                int n=(int)point;
                int a=((head+n)%Slots)*2,b=((head+Math.Min(n+1,take-1))%Slots)*2;
                float f=point-n;
                dest[2*i]=(ring[a]*(1-f)+ring[b]*f)/32768f;
                dest[2*i+1]=(ring[a+1]*(1-f)+ring[b+1]*f)/32768f;
            }
            count-=take;head=(head+take)%Slots;
            lastLeft=dest[Aac.Samples-2];lastRight=dest[Aac.Samples-1];
            if(recentSound>0)recentSound--;
            foreach(var value in dest)if(Math.Abs(value)>50f/32768){recentSound=3;break;}
            // Catch-up callbacks often burst together. Give the absolute render
            // clock time to drain these before trimming persistent excess.
            overfull=count>prime+6*Aac.Frames?overfull+1:0;
            if(overfull>=48){Discard(count-prime-2*Aac.Frames);overfull=0;}
        }
    }
}

internal sealed class AudioMix
{
    sealed class DelayLine{
        readonly float[] data=new float[Aac.Rate*2+2];
        int write,previous=-1;
        public void Reset(){Array.Clear(data);write=0;previous=-1;}
        public void Apply(Span<float> samples,int ms){
            int shift=ms*(Aac.Rate/1000)*2;
            if(previous<0)previous=shift;
            for(int i=0;i<samples.Length;i++){
                data[write]=samples[i];
                float target=data[(write+data.Length-shift)%data.Length];
                if(previous!=shift){
                    float old=data[(write+data.Length-previous)%data.Length];
                    target=old+(target-old)*(i/(float)samples.Length);
                }
                samples[i]=target;
                if(++write==data.Length)write=0;
            }
            previous=shift;
        }
    }
    readonly DelayLine pcLine=new(),phoneLine=new();
    int hold;
    float bed=1;
    public float BackgroundGain=>Volatile.Read(ref bed);
    internal readonly NetworkAudio Incoming=new();
    readonly float[] mobile=new float[Aac.Samples];
    readonly object gate=new();
    public volatile float PcPeak,PhonePeak;
    public volatile bool Enabled;
    public long Both {get;private set;}
    float compression=1f;
    volatile LinkSettings settings=new();
    public void Set(LinkSettings next)=>settings=next.Copy();
    public void Clear()
    {
        lock(gate){
            Incoming.Clear();Array.Clear(mobile);
            pcLine.Reset();phoneLine.Reset();hold=0;bed=1;
            PcPeak=PhonePeak=0;compression=1;
        }
    }
    // Read the input ring once. All three variants use the same sample
    // boundaries and per-source delays. Duck and limit apply to the mix only.
    public void Process(Span<float> pcm,Span<short> phoneOnly=default,Span<short> pcOnly=default)
    {
        lock(gate){
            var opt=settings;
            if(Enabled)Incoming.Read(mobile);else Array.Clear(mobile);
            pcLine.Apply(pcm,opt.PcDelay);
            phoneLine.Apply(mobile,opt.PhoneDelay);
            float pc=0,phone=0,peak=0;
            float left=opt.Pc*.01f,right=opt.Phone*.01f;
            float energy=0;
            foreach(var v in mobile) energy+=v*v;
            if(!Enabled || !opt.Duck || right<=0)hold=0;
            else if(energy>mobile.Length*.000016f)hold=19;
            else if(hold>0)hold--;
            // Relative to the PC source fader, on the mixed lane only. Keep the
            // original 19-block hold and smooth gain without buffering samples.
            float goal=hold>0 ? Math.Clamp(opt.DuckPercent,0,100)*.01f : 1f;
            float start=bed;
            float end=start+(goal-start)*(goal<start?.41f:.074f);
            if(Math.Abs(end-goal)<.00001f)end=goal;
            float inc=(end-start)/Aac.Frames;
            for(int i=0;i<pcm.Length;i++){
                pc=Math.Max(pc,Math.Abs(pcm[i]));
                phone=Math.Max(phone,Math.Abs(mobile[i]));
                if(!phoneOnly.IsEmpty)phoneOnly[i]=(short)(Math.Clamp(mobile[i]*right,-1,1)*32767);
                if(!pcOnly.IsEmpty)pcOnly[i]=(short)(Math.Clamp(pcm[i]*left,-1,1)*32767);
                float gain=start+inc*((i>>1)+1);
                pcm[i]=pcm[i]*left*gain+mobile[i]*right;
                peak=Math.Max(peak,Math.Abs(pcm[i]));
            }
            Volatile.Write(ref bed,end);
            if(pc>.0005f && phone>.0005f)Both++;
            PcPeak=Math.Max(pc,PcPeak*.92f);PhonePeak=Math.Max(phone,PhonePeak*.92f);
            float requested=opt.Limit && peak>.96f?.96f/peak:1;
            compression=opt.Limit?Math.Min(requested,compression+.045f):1;
            for(int i=0;i<pcm.Length;i++)pcm[i]=Math.Clamp(pcm[i]*compression,-1,1);
        }
    }
}
