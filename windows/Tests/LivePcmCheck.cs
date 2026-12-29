using System.Buffers.Binary;

namespace CozyTing;

internal static class LivePcmCheck
{
    static void Check(bool pass,string message) {
        if(!pass)throw new InvalidOperationException(message);
        Console.WriteLine("PASS "+message);
    }
    internal static byte[] Packet(long seq,long tick,bool silent=false) {
        var p=new byte[24+(silent?0:2048)];
        BinaryPrimitives.WriteUInt32BigEndian(p,0x4c504332);
        BinaryPrimitives.WriteInt64BigEndian(p.AsSpan(4),seq);
        BinaryPrimitives.WriteInt64BigEndian(p.AsSpan(12),tick);
        BinaryPrimitives.WriteUInt16BigEndian(p.AsSpan(20),4096);
        BinaryPrimitives.WriteUInt16BigEndian(p.AsSpan(22),(ushort)(silent?2:1));
        for(int i=24;i<p.Length;i+=2)
            BinaryPrimitives.WriteInt16LittleEndian(p.AsSpan(i),(short)(8000+seq));
        return p;
    }
    public static void Run() {
        RepairCheck.Run();
        var decoded=new List<byte[]>();
        var mux=new LivePcm(decoded.Add);
        var stereo=Convert.FromHexString("4c5043320000000000000007000000000000007b000800000001020304050607");
        mux.Receive(stereo,false,8000);
        mux.Receive(stereo,true,8005);
        mux.Receive(Packet(8,145),true,8027);
        mux.Receive(Packet(9,166,true),true,8048);
        mux.Receive(Packet(8,145),false,8100);
        var stats=mux.Sample();
        Check(decoded.Count==3 && decoded[0].SequenceEqual(new byte[]{0,1,2,3,4,5,6,7}),"Kotlin stereo fixture, late packets and duplicates");
        Check(decoded[1].Length==4096 && decoded[1].Chunk(2).All(p=>BinaryPrimitives.ReadInt16LittleEndian(p)==8008)
            && decoded[2].Length==4096 && decoded[2].All(v=>v==0),"lossless mono and exact silence expansion");
        Check(stats.Primary==1 && stats.Alternate==2 && stats.Saved==1,"primary delayed by one frame or more counted once");
        int invalid=0;
        foreach(var b in new[]{new byte[8],new byte[24],stereo[..26],Packet(0,12),Packet(11,16)[..28]}){
            try{mux.Receive(b,false,8400);}catch(InvalidDataException){invalid++;}
        }
        Check(invalid==5,"reject inconsistent audio headers and payload sizes");
        for(int i=0;i<2;i++) {
            int ms=i==0?150:400;
            var original=Sim(ms,false,false);
            var dual=Sim(ms,true,false);
            var common=Sim(ms,true,true);
            Console.WriteLine($"delay={ms} single-under={original.under} dual-under={dual.under} common-under={common.under} common-expired={common.old} rescued={dual.saved} playout={dual.prime}");
            Check(original.under>0 && dual.under==0 && dual.delivered==190 && dual.saved>=30,
                $"710 ms primary TCP stall, one copy per frame, no starvation at {ms} ms");
            Check(dual.prime==original.prime && dual.prime==(ms==150?42:149) && dual.start==original.start,
                "both lanes use the selected preset and start at the same frame");
            Check(common.under>0 && common.old>=20 && common.recovered && common.prime==dual.prime,
                "shared outage is reported, stale audio dropped and live audio resumes");
        }
        var ring=new NetworkAudio();
        var zeros=new byte[4096];
        ring.Tune(150);
        var f=new float[Aac.Samples];
        ring.Push(zeros);ring.Push(zeros);
        for(int i=0;i<4;i++)ring.Read(f);
        Check(ring.Underruns==1 && ring.ActiveUnderruns==0,"silent transport starvation counted separately");
        var audio=Enumerable.Repeat((byte)62,4096).ToArray();
        ring.Push(audio);ring.Push(audio);
        for(int i=0;i<3;i++)ring.Read(f);
        Check(ring.ActiveUnderruns==1 && f[1]>0 && f[200]==0,"active gap is visible and decays without replay");
        ring.Clear();ring.Read(f);
        Check(f.All(v=>v==0),"no previous stream tail in a fresh session");
        int calls=0;
        int NoLead(int limit){calls++;return 0;}
        ring.TryFill(72,NoLead,CancellationToken.None);
        ring.Push(audio);ring.Push(audio);ring.Read(f);
        ring.TryFill(72,NoLead,CancellationToken.None);
        Check(calls==0,"no wait during startup or normal playout");
        ring.Read(f);
        ring.TryFill(72,NoLead,CancellationToken.None);
        Check(calls==1 && ring.Waits==0,"no borrowing without enough speaker lead");
        using var signal=new ManualResetEventSlim(false);
        var deliver=new Thread(()=>{if(signal.Wait(1500))ring.Push(audio);});
        deliver.Start();
        ring.TryFill(76,max=>{signal.Set();return max;},CancellationToken.None);
        deliver.Join();
        var before=ring.Underruns;
        ring.Read(f);
        Check(ring.Recovered==1 && ring.Underruns==before && f[^1]>.01f && ring.TargetMs==42,
            "late phone packet meets the original play deadline without changing the 150 ms preset");
        ring.TryFill(4,ms=>ms,CancellationToken.None);
        ring.Read(f);
        Check(ring.Underruns==before+1 && ring.Waits==2 && ring.Recovered==1,
            "shared outage stops waiting at the deadline and remains visible");
    }
    static (long under,int prime,int delivered,long saved,long old,int start,bool recovered) Sim(int ms,bool useCopy,bool both) {
        var input=new NetworkAudio();
        input.Tune(ms);
        var sequence=new List<int>();
        var m=new LivePcm(p=>{
            int seq=BinaryPrimitives.ReadInt16LittleEndian(p)-8000;
            if(sequence.Count>0 && sequence[^1]>=seq)throw new Exception("non-monotonic delivery");
            sequence.Add(seq);
            input.Push(p);
        },null,()=>input.DeadlineMs);
        var f=new float[Aac.Samples];
        var events=new List<(int time,int n,int lane)>();
        int Stamp(int n)=>n*1024/48;
        int Delivery(int n)=>n>=24 && n<58?Math.Max(Stamp(n),Stamp(23)+710):Stamp(n);
        for(int i=1;i<=190;i++) {
            events.Add((Delivery(i),i,0));
            if(useCopy) events.Add(((both?Delivery(i):Stamp(i))+5,i,1));
            events.Add((Stamp(i)+10,i,2));
        }
        int start=-1;
        foreach(var (time,n,lane) in events.OrderBy(t=>t.time)) {
            if(lane==2){
                input.Read(f);
                if(start<0 && f[^1]>.1f)start=time;
            } else if(useCopy)m.Receive(Packet(n,Stamp(n)),lane==1,time+1000);
            else input.Push(new byte[4096].Select(_=>(byte)60).ToArray());
        }
        var s=m.Sample();
        bool resumed=f[^1]>.1f && input.Buffered<=input.DeadlineMs;
        var ongoing=Enumerable.Repeat((byte)56,4096).ToArray();
        for(int n=191;n<=800;n++){
            input.Push(ongoing);
            input.Read(f);
        }
        return (input.Underruns,input.TargetMs,sequence.Count,s.Saved,s.Old,start,resumed && f[^1]>.1f && input.Buffered<input.TargetMs+24);
    }
}
