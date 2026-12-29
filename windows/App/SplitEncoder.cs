namespace CozyTing;

// Each encoder may hold an input block (or occasionally produce two).
// Pair by output ordinal, never by callback time. The native engine stamps
// the assembled group once, including time correction and individual trims.
internal sealed class SplitEncoder : IDisposable
{
    sealed class Lane : IDisposable {
        readonly Aac encoder=new();
        readonly Queue<byte[]> frames=new();
        readonly Action<byte[],int> collect;
        public Lane(){collect=(bytes,n)=>frames.Enqueue(bytes.AsSpan(0,n).ToArray());}
        public void Write(short[] samples)=>encoder.Encode(samples,collect);
        public int Count=>frames.Count;
        public byte[] Next()=>frames.Dequeue();
        public void Dispose()=>encoder.Dispose();
    }
    readonly Lane phone=new(),pc=new(),mixed=new();
    public readonly short[] Phone=new short[Aac.Samples], Computer=new short[Aac.Samples];
    public void Encode(short[] pcm,MiPlay player,string output,bool muted) {
        if(muted){Array.Clear(Phone);Array.Clear(Computer);Array.Clear(pcm);}
        phone.Write(Phone);
        pc.Write(Computer);
        mixed.Write(pcm);
        while(phone.Count>0 && pc.Count>0 && mixed.Count>0)
            player.SendSplit(phone.Next(),pc.Next(),mixed.Next(),output);
        if(Math.Max(phone.Count,Math.Max(pc.Count,mixed.Count))>8)
            throw new InvalidOperationException(Words.Get("QueueClosed",-3));
    }
    public void Dispose(){mixed.Dispose();pc.Dispose();phone.Dispose();}
}
