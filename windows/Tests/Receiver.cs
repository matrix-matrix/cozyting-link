using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Text;
namespace CozyTing;

// Only binds to the two loopback addresses. No discovery or actual audio hardware.
internal sealed class Receiver : IDisposable
{
    public readonly string Ip;
    readonly TcpListener listener;
    readonly CancellationTokenSource stop=new();
    public readonly ConcurrentQueue<long> Offsets=new();
    public readonly ConcurrentQueue<byte[]> Packets=new();
    public readonly ConcurrentQueue<int> Changes=new();
    public volatile int Volume;
    public volatile string? DisplayName;
    byte[] Info() {
        var caption=DisplayName;
        if (caption==null)return [0,0,0];
        static byte[] Field(string k,string v){
            byte[] value=Encoding.UTF8.GetBytes(v);
            return [(byte)k.Length,..Encoding.ASCII.GetBytes(k),12,0,(byte)value.Length,..value];
        }
        return [..Field("miName",caption),..Field("roomName","模拟房间"),..Field("miotDid","1200000"+Ip[^1])];
    }
    public volatile int Sessions, Pauses, Resumes;
    public volatile bool IgnoreOpen;
    public volatile bool HoldAudio,LimitAudio;
    public volatile int Opens, Closes;
    public volatile bool Multi;
    public volatile string? Problem;
    TcpClient? control;
    public Receiver(string ip,int initial)
    {
        if(!IPAddress.IsLoopback(IPAddress.Parse(ip))) throw new ArgumentException();
        Ip=ip;Volume=initial;
        listener=new(IPAddress.Parse(ip),8899);
        listener.Start();
        _=Monitor(Accept);
    }
    async Task Monitor(Func<Task> work)
    {
        try {await work();}
        catch(Exception e) when(e is IOException or ObjectDisposedException or OperationCanceledException) {}
        catch(Exception e) { if(!stop.IsCancellationRequested) Problem=e.ToString(); }
    }
    async Task Accept()
    {
        while(!stop.IsCancellationRequested) {
            var c=await listener.AcceptTcpClientAsync(stop.Token);
            c.NoDelay=true;
            control=c;
            _=Monitor(()=>Run(c));
        }
    }
    static void Reply(Stream s,int cmd,int seq,byte[]? payload=null)
    {
        var body=payload??Array.Empty<byte>();
        var buffer=new byte[9+body.Length];
        buffer[0]=0x24;
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(1),(ushort)cmd);
        BinaryPrimitives.WriteUInt16BigEndian(buffer.AsSpan(3),(ushort)seq);
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(5),body.Length);
        body.CopyTo(buffer,9);
        lock(s) s.Write(buffer);
    }
    public void PhysicalVolume(int level,bool notify) {
        Volume=level;
        if(notify) Reply(control!.GetStream(),0x22,81,[6,..Encoding.ASCII.GetBytes("volume"),7,0,0,0,(byte)level]);
    }
    public void SignalPause(int sequence) => Reply(control!.GetStream(),0x22,sequence,
        [9,..Encoding.ASCII.GetBytes("key-pause"),0,0]);
    public void SignalTrack(bool next,int sequence) => Reply(control!.GetStream(),0x22,sequence,
        [8,..Encoding.ASCII.GetBytes(next?"key-next":"key-prev"),0,0]);
    public void SignalSeize() => Reply(control!.GetStream(),0x22,19,[5,115,101,105,122,101,3,2]);
    async Task Run(TcpClient c)
    {
        var handles=new List<TcpClient>{c};
        try {
            var s=c.GetStream();
            Reply(s,0x28,0,Encoding.ASCII.GetBytes("1234567890123456"));
            while(!stop.IsCancellationRequested){
                var h=new byte[9]; await s.ReadExactlyAsync(h,stop.Token);
                int cmd=BinaryPrimitives.ReadUInt16BigEndian(h.AsSpan(1));
                int seq=BinaryPrimitives.ReadUInt16BigEndian(h.AsSpan(3));
                int len=BinaryPrimitives.ReadInt32BigEndian(h.AsSpan(5));
                if(h[0]!=36 || len is <0 or >65535) throw new InvalidDataException();
                var body=new byte[len]; await s.ReadExactlyAsync(body,stop.Token);
                switch(cmd){
                    case 0x04: Pauses++; Reply(s,0x05,seq);break;
                    case 0x06: Resumes++; Reply(s,0x07,seq);break;
                    case 0x29:case 0x14:case 0x12:break;
                    case 0x40:Multi=Encoding.UTF8.GetString(body).Contains("multi_room");break;
                    case 0x36:case 0x58:case 0x1A: Reply(s,cmd+1,seq);break;
                    case 0x1E:Reply(s,cmd+1,seq,Info());break;
                    case 0x34:case 0x1C:case 0x0E:
                        Reply(s,cmd+1,seq,[0,0,0,0,(byte)(cmd==0x0E?Volume:0)]);break;
                    case 0x0C:
                        Volume=BinaryPrimitives.ReadInt32BigEndian(body);
                        Changes.Enqueue(Volume);
                        Reply(s,cmd+1,seq,body);break;
                    case 0x00:{
                        Opens++;
                        if(IgnoreOpen) break; // Control remains healthy, no reverse RTSP connection.
                        var endpoint=new Uri(Encoding.ASCII.GetString(body).TrimEnd('\0'));
                        if(!IPAddress.IsLoopback(IPAddress.Parse(endpoint.Host))) throw new InvalidDataException();
                        for(int i=0;i<3;i++){
                            var client=new TcpClient(new IPEndPoint(IPAddress.Parse(Ip),0)){NoDelay=true};
                            if(i==2 && LimitAudio)client.ReceiveBufferSize=4096;
                            handles.Add(client);
                            await client.ConnectAsync(IPAddress.Parse(endpoint.Host),endpoint.Port,stop.Token);
                        }
                        Sessions++;
                        _=Monitor(()=>Rtsp(handles[1].GetStream()));
                        _=Monitor(()=>Audio(handles[3].GetStream()));
                        break;
                    }
                    case 2:Closes++;return;
                    default: throw new InvalidDataException($"Unexpected command {cmd}");
                }
            }
        } finally { foreach(var h in handles)h.Dispose(); }
    }
    async Task Audio(NetworkStream s)
    {
        while(!stop.IsCancellationRequested){
            while(HoldAudio)await Task.Delay(10,stop.Token);
            var head=new byte[4]; await s.ReadExactlyAsync(head,stop.Token);
            int n=(head[1]<<16)+(head[2]<<8)+head[3];
            if(head[0]!=36 || n<12 || n>65535) throw new InvalidDataException();
            var bytes=new byte[n];await s.ReadExactlyAsync(bytes,stop.Token);
            Packets.Enqueue(bytes);
        }
    }
    async Task Rtsp(NetworkStream s)
    {
        using var r=new StreamReader(s,Encoding.ASCII,leaveOpen:true);
        void Send(string msg)=>s.Write(Encoding.ASCII.GetBytes(msg));
        void Ok(int seq,string body="")=>Send($"RTSP/1.0 200 OK\r\nCSeq: {seq}\r\nContent-Length: {body.Length}\r\n\r\n{body}");
        while(await r.ReadLineAsync(stop.Token) is string first){
            var headers=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
            while(await r.ReadLineAsync(stop.Token) is string line && line.Length!=0) {
                var kv=line.Split(':',2);headers[kv[0]]=kv[1].Trim();
            }
            int seq=int.Parse(headers["CSeq"]);
            if(headers.TryGetValue("Content-Length",out var count) && int.Parse(count)>0){
                var chars=new char[int.Parse(count)];
                if(await r.ReadBlockAsync(chars,stop.Token)!=chars.Length) return;
            }
            if(first.StartsWith("RTSP/")) continue;
            if(first.StartsWith("TIME_OFFSET")){
                Offsets.Enqueue(long.Parse(headers["TimeOffset"]));Ok(seq);continue;
            }
            switch(seq){
                case 1: Ok(seq);Send("OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n");break;
                case 2: Ok(seq,"wfd_audio_codecs: AAC 00000001 00\r\n");break;
                case 3: Ok(seq);break;
                case 4: Ok(seq);Send("SETUP rtsp://localhost/wfd1.0 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/TCP;interleaved=0-1\r\n\r\nPLAY rtsp://localhost/wfd1.0 RTSP/1.0\r\nCSeq: 3\r\n\r\n");break;
                default:throw new InvalidDataException($"Unexpected RTSP sequence {seq}");
            }
        }
    }
    public void Drop()=>control?.Dispose();
    public void Dispose(){stop.Cancel();listener.Stop();Drop();}
}
