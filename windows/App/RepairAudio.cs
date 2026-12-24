using System.Buffers.Binary;

namespace CozyTing;

// Standalone IMA blocks use network byte order for predictors, low nibble
// first for deltas. Decode only if the mixer needs a missing primary frame.
internal static class RepairAudio {
    static readonly int[] Step=[7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767];
    static readonly int[] Change=[-1,-1,-1,-1,2,4,6,8];

    public static bool Validate(ReadOnlySpan<byte> wire){
        if(wire.Length<24 || BinaryPrimitives.ReadUInt32BigEndian(wire)!=0x4c504332)return false;
        int length=BinaryPrimitives.ReadUInt16BigEndian(wire[20..]);
        int kind=BinaryPrimitives.ReadUInt16BigEndian(wire[22..]);
        if(length is <4 or >4096 || length%4!=0)return false;
        if(kind==2)return wire.Length==24;
        if(kind is not (3 or 4))return false;
        int stride=4+length/8;
        return wire.Length==24+stride*(5-kind) && wire[26]<=88 && wire[27]==0 &&
            (kind==4 || (wire[26+stride]<=88 && wire[27+stride]==0));
    }

    public static byte[] Decode(ReadOnlySpan<byte> wire){
        if(!Validate(wire))throw new InvalidDataException("Invalid audio repair block");
        int length=BinaryPrimitives.ReadUInt16BigEndian(wire[20..]);
        int kind=BinaryPrimitives.ReadUInt16BigEndian(wire[22..]);
        var pcm=new byte[length];
        if(kind==2)return pcm;
        int stride=4+length/8;
        for(int ch=0;ch<5-kind;ch++){
            var src=wire.Slice(24+ch*stride,stride);
            int predictor=BinaryPrimitives.ReadInt16BigEndian(src),index=src[2];
            for(int i=0;i<length/4;i++) {
                if(i>0){
                    int code=(src[4+(i-1)/2]>>(((i-1)&1)*4))&15;
                    int step=Step[index];
                    int v=(step>>3)+((code&4)!=0?step:0)+((code&2)!=0?step>>1:0)+((code&1)!=0?step>>2:0);
                    predictor=Math.Clamp(predictor+((code&8)!=0?-v:v),short.MinValue,short.MaxValue);
                    index=Math.Clamp(index+Change[code&7],0,88);
                }
                BinaryPrimitives.WriteInt16LittleEndian(pcm.AsSpan(i*4+2*ch),(short)predictor);
                if(kind==4)BinaryPrimitives.WriteInt16LittleEndian(pcm.AsSpan(i*4+2),(short)predictor);
            }
        }
        return pcm;
    }
}
