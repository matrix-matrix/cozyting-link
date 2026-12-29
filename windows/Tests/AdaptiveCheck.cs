using System.Buffers.Binary;
namespace CozyTing;
internal static class AdaptiveCheck {
    static void Check(bool success,string message) {
        if(!success)throw new InvalidOperationException(message);
        Console.WriteLine("PASS "+message);
    }
    public static void Run() {
        var w=new PlayoutWindow();
        foreach(var (preset,min,max) in new[]{(50,2,2),(150,2,4),(250,3,6),(400,7,14),(800,8,16)}){
            w.Configure(preset);
            w.Observe(1000,322);
            Check(w.Blocks==min,"single outlier keeps startup depth "+preset);
            w.Observe(1050,0,true);
            Check(w.Blocks==min,"read and receive count the same stall once "+preset);
            for(int i=1;i<14;i++)w.Observe(i*2000+1000,334);
            Check(w.Blocks==max && w.Deadline<=455,"bounded growth "+preset);
            w.Observe(42000,22);
            Check(w.Blocks==max,"no premature step down "+preset);
            for(int i=0;i<13;i++)w.Observe(50000+i*6100,22);
            Check(w.Blocks==min,"quiet route returns to floor "+preset);
        }
        w.Configure(400);
        Check(w.TargetMs==149 && w.WaitCap==106 && w.Deadline==245,"400 ms input floor, late limit and shared credit");
        w.Observe(1000,201);w.Observe(2600,342);
        Check(w.TargetMs>149,"repeated pressure expands playout");
        w.Observe(4700,1300);
        Check(w.TargetMs==149,"outage ends the adaptation epoch");
        var delivered=new List<int>();
        var mux=new LivePcm(bytes=>delivered.Add(BinaryPrimitives.ReadInt16LittleEndian(bytes)-8000),null,()=>w.Deadline);
        mux.Receive(LivePcmCheck.Packet(1,21),false,1021);
        mux.Receive(LivePcmCheck.Packet(2,42),false,1172);
        mux.Repair(RepairCheck.Sample(3,63),1193);
        mux.Pull(1195);
        mux.Receive(LivePcmCheck.Packet(3,63),false,1220);
        mux.Receive(LivePcmCheck.Packet(4,84),false,1470);
        Check(delivered.SequenceEqual([1,2,3]) && mux.Sample().Old==1,"late within budget delivered and duplicate or stale block excluded");
        Check(mux.JointGap(1470)==250 && mux.JointGap(34000)==0,"joint arrival gaps age out in 30 seconds");
        var stats=mux.RepairStats();
        Check(stats.Used==1 && stats.ExpiredMs==21 && stats.RepairMs==21 && stats.MissedBy>0,"repair and expired durations kept separately");
        var spare=new LivePcm(bytes=>delivered.Add(BinaryPrimitives.ReadInt16LittleEndian(bytes)-8000),null,()=>w.Deadline);
        for(int i=1;i<=16;i++)spare.Repair(RepairCheck.Sample(i,i*21),1000+i*21);
        Check(spare.RepairStats().Late==0,"16 pending repairs fit without eviction");
        var history=new AudioHistory();
        history.Record(1000,723,55,4800,960);
        history.Record(1700,20,2);
        history.Record(32000,42,9);
        Check(history.Recent(32001)=="arrival30=42 mix30=9 emptyMs30=0 trimMs30=0","30-second history has no old maxima");
        var q=new NetworkAudio();
        q.Tune(400);
        var f=new float[Aac.Samples];var block=new byte[4096];Array.Fill(block,(byte)13);
        for(int i=0;i<6;i++){q.Push(block);q.Read(f);}
        Check(q.Buffered==128 && f[^1]==0,"holds six blocks for a clean first start");
        q.Push(block);q.Read(f);
        Check(f[^1]>0 && q.ActiveUnderruns==0,"starts on seventh block");
        q.Tune(800);q.Read(f);
        Check(f[^1]>0 && q.TargetMs==170,"live depth change does not insert silence");
        q.Clear();q.Read(f);
        Check(q.Buffered==0 && f[^1]==0,"no previous audio or timing crosses a reset");
    }
}
