using System.Buffers.Binary;

namespace CozyTing;

// Numbering is scoped to one authenticated phone session. Both TCP readers
// can be active. Publish the first in-order copy immediately, never wait for
// the other lane and never insert a delayed frame into a later passage.
internal sealed class LivePcm
{
    const int Header=24;
    readonly object gate=new();
    readonly Action<byte[]> deliver;
    readonly Func<bool>? waiting;
    readonly Func<int>? deadline;
    int AgeLimit => Math.Clamp(deadline?.Invoke()??95,80,455);
    readonly SortedList<long,byte[]> repairs=new(21);
    long expiredFrames,repairFrames;
    int missedBy;
    long lastAny;
    static long Age(long tick,long now)=>tick==0?-1:Math.Max(0,now-tick);
    internal long MediaIdle=>Age(Volatile.Read(ref lastAny),Now);
    internal string Ages {
        get {
            long now=Now;
            lock(gate)return $"mainIdle={Age(previous[0],now)} copyIdle={Age(previous[1],now)} udpIdle={Age(repairLast,now)} repairRx={repairCount} repaired={repairUsed} seqLost={skipped} expired={expired}";
        }
    }
    readonly long[] tick=new long[30];
    readonly int[] bothGap=new int[30];
    void Arrived(long now) {
        int i=(int)((now/1000)%30);
        if(tick[i]!=now/1000){tick[i]=now/1000;bothGap[i]=0;}
        if(lastAny>0)bothGap[i]=Math.Max(bothGap[i],(int)Math.Clamp(now-lastAny,0,9999));
        Volatile.Write(ref lastAny,Math.Max(lastAny,now));
    }
    internal int JointGap(long now){
        lock(gate){
            int peak=0;
            for(int i=0;i<30;i++)if(now/1000-tick[i] is >=0 and <30)peak=Math.Max(peak,bothGap[i]);
            return peak;
        }
    }
    public static long Now => (long)System.Diagnostics.Stopwatch.GetElapsedTime(0).TotalMilliseconds;
    readonly long[] firstSequence=new long[128], firstTime=new long[128];
    readonly long[] previous=new long[2];
    readonly int[] gap=new int[2];
    long latest, lastCapture, offset, baselineAt;
    long main, spare, slowMain, skipped, expired;
    long repairCount,repairUsed,repairLate,repairLast;
    int repairGap,maxAge;
    internal LivePcm(Action<byte[]> deliver,Func<bool>? waiting=null,Func<int>? deadline=null){
        this.deadline=deadline;
        this.deliver=deliver;
        this.waiting=waiting;
    }
    internal (long Total,long Used,long Late,int Gap,int Age,long ExpiredMs,long RepairMs,int MissedBy) RepairStats(){
        lock(gate){
            var value=(repairCount,repairUsed,repairLate,repairGap,maxAge,expiredFrames/48,repairFrames/48,missedBy);
            missedBy=0;
            repairGap=maxAge=0;
            return value;
        }
    }
    public void ClearRepairs(){
        lock(gate){
            repairs.Clear();repairLast=lastAny=0;repairGap=maxAge=missedBy=0;
            Array.Clear(previous);Array.Clear(gap);Array.Clear(tick);Array.Clear(bothGap);
        }
    }
    // Neither the spare nor the primary ever waits for the other. Hold a
    // compact repair separately, not in the playout FIFO. The exact primary
    // can still replace it right up to the mixer requesting that block.
    public void Repair(byte[] data,long now){
        if(!RepairAudio.Validate(data))return;
        var seq=BinaryPrimitives.ReadInt64BigEndian(data.AsSpan(4));
        var stamp=BinaryPrimitives.ReadInt64BigEndian(data.AsSpan(12));
        if(seq<=0 || stamp<0 || stamp>long.MaxValue/4)return;
        lock(gate){
            Arrived(now);repairCount++;
            if(repairLast!=0)repairGap=Math.Max(repairGap,(int)Math.Clamp(now-repairLast,0,9999));
            repairLast=now;
            if(seq<=latest || repairs.ContainsKey(seq))return;
            repairs.Add(seq,data);
            // About one playout window, capped even if the sender is ahead.
            int capacity=AgeLimit>310?20:16;
            if(repairs.Count>capacity){repairs.RemoveAt(0);repairLate++;}
            if(waiting?.Invoke()==true)PullUnsafe(now);
        }
    }
    public void Pull(long now){
        lock(gate)PullUnsafe(now);
    }
    private void PullUnsafe(long now,long before=long.MaxValue){
        while(repairs.Count>0 && repairs.Keys[0]<before){
            long seq=repairs.Keys[0];
            var frame=repairs.Values[0];repairs.RemoveAt(0);
            if(seq<=latest)continue;
            long stamp=BinaryPrimitives.ReadInt64BigEndian(frame.AsSpan(12));
            if(stamp<lastCapture || (latest!=0 && now-stamp-offset>AgeLimit)){
                repairLate++;
                continue;
            }
            int frames=BinaryPrimitives.ReadUInt16BigEndian(frame.AsSpan(20))/4;
            if(!Advance(seq,stamp,now,frames))continue;
            repairUsed++;repairFrames+=frames;
            deliver(RepairAudio.Decode(frame));
            return;
        }
    }
    internal (int MainGap, int CopyGap, long Primary, long Alternate, long Saved, long Missing, long Old) Sample() {
        lock(gate) {
            var snap=(gap[0],gap[1],main,spare,slowMain,skipped,expired);
            gap[0]=gap[1]=0;
            return snap;
        }
    }
    public void Receive(byte[] payload, bool copy, long now) {
        var b=payload.AsSpan();
        if(b.Length<Header || BinaryPrimitives.ReadUInt32BigEndian(b)!=0x4c504332)
            throw new InvalidDataException("Live PCM header");
        long seq=BinaryPrimitives.ReadInt64BigEndian(b[4..]);
        long stamp=BinaryPrimitives.ReadInt64BigEndian(b[12..]);
        int length=BinaryPrimitives.ReadUInt16BigEndian(b[20..]);
        int kind=BinaryPrimitives.ReadUInt16BigEndian(b[22..]);
        int encoded=kind switch {0=>length,1 when length%8==0 =>length/2,2=>0,_=>-1};
        if(seq<=0 || stamp<0 || stamp>long.MaxValue/4 || length is <4 or >16384 ||
            length%4!=0 || encoded!=b.Length-Header)throw new InvalidDataException("Live PCM length");
        lock(gate) {
            Arrived(now);
            int lane=copy?1:0;
            if(previous[lane]!=0)
                gap[lane]=Math.Max(gap[lane],(int)Math.Clamp(now-previous[lane],0,9999));
            previous[lane]=now;
            int index=(int)(seq%firstSequence.Length);
            if(seq<=latest) {
                // A primary duplicate that trailed the spare by a full frame.
                if(!copy && firstSequence[index]==seq) {
                    if(now-firstTime[index]>=21)slowMain++;
                    firstSequence[index]=0;
                }
                return;
            }
            // A later lossless block proves any preceding gap must be
            // resolved now. Never pull a compressed duplicate of this block.
            while(repairs.Count!=0 && repairs.Keys[0]<seq)PullUnsafe(now,seq);
            repairs.Remove(seq);
            if(!Advance(seq,stamp,now,length/4))return;
            var pcm=new byte[length];
            if(kind==0)b[Header..].CopyTo(pcm);
            else if(kind==1) {
                for(int to=0,from=Header;to<length;to+=4,from+=2) {
                    pcm[to]=pcm[to+2]=b[from];
                    pcm[to+1]=pcm[to+3]=b[from+1];
                }
            }
            if(copy) {
                spare++;
                firstSequence[index]=seq;
                firstTime[index]=now;
            } else main++;
            deliver(pcm);
        }
    }
    private bool Advance(long seq,long stamp,long now,int frames){
            if(seq<=latest || (latest!=0 && stamp<lastCapture))return false;
            // Compare elapsed times only. The two clocks need no wall-clock
            // synchronisation. Let baseline drift very slowly, not in one stall.
            long delta=now-stamp;
            if(latest==0 || stamp-lastCapture>2500) {
                offset=delta;
                baselineAt=now;
            } else if(now-baselineAt>=5000) {
                offset+=Math.Min(2,(now-baselineAt)/5000);
                baselineAt=now;
            }
            offset=Math.Min(offset,delta);
            if(latest!=0)skipped+=seq-latest-1;
            latest=seq;
            lastCapture=stamp;
            // A real Wi-Fi outage can delay both copies. Suppress the stale
            // burst instead of playing old speech and growing the live delay.
            maxAge=Math.Max(maxAge,(int)Math.Clamp(delta-offset,0,9999));
            int allowance=AgeLimit;
            if(delta-offset>allowance){
                expired++;expiredFrames+=frames;
                missedBy=Math.Max(missedBy,(int)Math.Min(9999,delta-offset-allowance));
                return false;
            }
            return true;
    }
}
