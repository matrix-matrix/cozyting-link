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
    readonly long[] firstSequence=new long[128], firstTime=new long[128];
    readonly long[] previous=new long[2];
    readonly int[] gap=new int[2];
    long latest, lastCapture, offset, baselineAt;
    long main, spare, slowMain, skipped, expired;
    internal LivePcm(Action<byte[]> deliver) => this.deliver=deliver;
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
            if(latest!=0 && stamp<lastCapture)return;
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
            if(delta-offset>95){expired++;return;}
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
}
