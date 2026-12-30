namespace CozyTing;

// The phone clock may move relative to the render clock. Follow short jitter only
// after repeated pressure. No queue is resized, emptied or re-primed to change depth.
internal sealed class PlayoutWindow {
    private int preset;
    private long lastStress, nextStep, lastGap;
    private int recent;
    internal int Floor {get; private set;}
    internal int Ceiling {get; private set;}
    internal int Blocks {get; private set;}
    internal int WaitCap => preset switch { <150=>0,<200=>76,<350=>90,_=>106 };
    internal int TargetMs => Blocks*Aac.Frames/48;
    internal int Deadline => Math.Clamp(TargetMs + WaitCap - 10, 92, 455);
    internal PlayoutWindow() => Configure(400);
    internal void Configure(int ms) {
        if(ms==preset && Blocks>0)return;
        preset=ms;
        Floor=PlaybackDelay.Blocks(ms);
        // A 400 ms session starts with 7 blocks. Permit up to 14 only after
        // repeated late bursts, letting the same good network step down again.
        Ceiling=ms switch {<150=>2,<200=>4,<350=>6,<700=>14,_=>16};
        Reset();
    }
    internal void Reset(){
        Blocks=Floor;lastStress=nextStep=lastGap=0;recent=0;
    }
    internal void Observe(long now,int gapMs,bool drained=false,bool vulnerable=false){
        if (gapMs>=1000) { Reset(); return; }
        // Keep some reserve for the next frame even when the current
        // burst is barely shorter than an already expanded window.
        int threshold=Math.Max(60,TargetMs*4/5);
        if (drained || gapMs>=threshold) {
            // A late primary and the read miss it caused describe the same stall.
            if(lastGap!=0 && now-lastGap<320)return;
            if(lastStress==0 || now-lastStress>16000) recent=0;
            lastStress=lastGap=now;
            recent=Math.Min(4,recent+1);
            // A dark display or a scan alone does not cost a single block.
            // When that condition coincides with measured jitter we can use
            // one step earlier, within exactly the old floor/ceiling.
            bool firstBurst=vulnerable && Blocks==Floor && (drained || gapMs>=Math.Max(80,TargetMs));
            if((recent>=2 || firstBurst) && now>=nextStep){
                int delta=recent==1 ? 1 : preset>=350 && gapMs>=300 ? 3 :
                    (drained || gapMs>=175) && preset>=350 ? 2 : 1;
                Blocks=Math.Min(Ceiling,Blocks+delta);
                nextStep=now+1200;
            }
        } else if(Blocks>Floor && now-lastStress>=22000 && now>=nextStep){
            Blocks--;
            nextStep=now+6000;
        }
    }
}

// Rolling ranges use the receiver's monotonic clock. No packet contents are logged.
internal sealed class AudioHistory {
    readonly long[] seconds=new long[30];
    readonly int[] delivery=new int[30], read=new int[30], missing=new int[30], trimmed=new int[30];
    internal void Clear(){Array.Fill(seconds,-1L);}
    internal void Record(long millis,int arrival=0,int mix=0,int lostFrames=0,int trimmedFrames=0) {
        long sec=millis/1000;
        int i=(int)(sec%seconds.Length);
        if(seconds[i]!=sec){
            seconds[i]=sec;delivery[i]=read[i]=missing[i]=trimmed[i]=0;
        }
        delivery[i]=Math.Max(delivery[i],arrival);read[i]=Math.Max(read[i],mix);
        missing[i]+=lostFrames;trimmed[i]+=trimmedFrames;
    }
    internal string Recent(long millis) {
        int a=0,m=0,l=0,t=0;
        for(int i=0;i<seconds.Length;i++){
            if(seconds[i]<0 || millis/1000-seconds[i] is <0 or >=30)continue;
            a=Math.Max(a,delivery[i]);m=Math.Max(m,read[i]);l+=missing[i];t+=trimmed[i];
        }
        return $"arrival30={a} mix30={m} emptyMs30={l/48} trimMs30={t/48}";
    }
}
