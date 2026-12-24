using System.Buffers.Binary;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;

namespace CozyTing;

// No listener or new firewall rule. The PC originates traffic on a connected
// UDP socket to the same private address already authenticated over TLS.
internal sealed class RepairLane : IAsyncDisposable
{
    private readonly UdpClient udp;
    private readonly Func<bool> enabled;
    private readonly LivePcm audio;
    private readonly CancellationTokenSource stop=new();
    private readonly byte[] material=RandomNumberGenerator.GetBytes(64);
    private readonly AesGcm send,receive;
    private long sent,latest,confirmed;
    private ulong recent;
    private Task? worker;
    public int Port=>((IPEndPoint)udp.Client.LocalEndPoint!).Port;
    public byte[] Keys=>material;
    public bool Ready=>Volatile.Read(ref confirmed)>Environment.TickCount64 && enabled();
    public static RepairLane? Open(TcpClient peer,int port,LivePcm audio,Func<bool> enabled)
    {
        if(port is <1024 or >65535 || !AesGcm.IsSupported)return null;
        try{
            var local=((IPEndPoint)peer.Client.LocalEndPoint!).Address;
            var remote=((IPEndPoint)peer.Client.RemoteEndPoint!).Address;
            if(!MiPlay.Local(remote.ToString()))return null;
            return new RepairLane(local,remote,port,audio,enabled);
        }catch(Exception e)when(e is SocketException or CryptographicException or NotSupportedException){return null;}
    }
    private RepairLane(IPAddress local,IPAddress remote,int port,LivePcm audio,Func<bool> enabled)
    {
        this.enabled=enabled;this.audio=audio;
        receive=new AesGcm(material.AsSpan(0,32),16);
        send=new AesGcm(material.AsSpan(32),16);
        udp=new UdpClient(new IPEndPoint(local,0));
        try{udp.Connect(remote,port);}
        catch{udp.Dispose();receive.Dispose();send.Dispose();throw;}
    }
    public void Start() => worker=Task.Run(Run);
    private async Task Run(){
        try {await Task.WhenAll(Probe(stop.Token),Listen(stop.Token));}
        catch(OperationCanceledException)when(stop.IsCancellationRequested){}
        catch(ObjectDisposedException){}
        catch(CryptographicException){}
    }
    private async Task Probe(CancellationToken ct){
        using var tick=new PeriodicTimer(TimeSpan.FromMilliseconds(700));
        do{
            if(!enabled()){Volatile.Write(ref confirmed,0);continue;}
            var wire=new byte[29];
            BinaryPrimitives.WriteInt64BigEndian(wire.AsSpan(4),checked(++sent));
            send.Encrypt(wire.AsSpan(0,12),new byte[]{Ready?(byte)1:(byte)0},wire.AsSpan(12,1),wire.AsSpan(13,16));
            try {await udp.SendAsync(wire,ct);}
            catch(SocketException){Volatile.Write(ref confirmed,0);}
        }while(await tick.WaitForNextTickAsync(ct));
    }
    private bool Accept(long n) {
        // Permit out-of-order data only within this connection's short window.
        if(n<=0)return false;
        if(n>latest){
            recent=n-latest>=64?1UL:(recent<<(int)(n-latest))|1UL;
            latest=n;
            return true;
        }
        if(latest-n>=64)return false;
        var mask=1UL<<(int)(latest-n);
        if((recent&mask)!=0)return false;
        recent|=mask;return true;
    }
    private async Task Listen(CancellationToken ct){
        long window=Environment.TickCount64;int count=0;
        while(!ct.IsCancellationRequested){
            UdpReceiveResult msg;
            try{msg=await udp.ReceiveAsync(ct);}
            catch(SocketException){await Task.Delay(50,ct);continue;}
            var now=Environment.TickCount64;
            if(now-window>=1000){window=now;count=0;}
            var wire=msg.Buffer;
            if(!enabled() || ++count>300 || wire.Length is <29 or >1084 ||
                BinaryPrimitives.ReadInt32BigEndian(wire)!=0)continue;
            var data=new byte[wire.Length-28];
            try{
                receive.Decrypt(wire.AsSpan(0,12),wire.AsSpan(12,data.Length),wire.AsSpan(wire.Length-16),data);
            }catch(CryptographicException){continue;}
            if(!Accept(BinaryPrimitives.ReadInt64BigEndian(wire.AsSpan(4))))continue;
            if(data.Length==1 && data[0]==0){
                Volatile.Write(ref confirmed,now+2400); continue;
            }
            if(!enabled())continue;
            audio.Repair(data,LivePcm.Now);
        }
    }
    public async ValueTask DisposeAsync(){
        stop.Cancel();udp.Dispose();
        if(worker!=null)await worker;
        stop.Dispose();send.Dispose();receive.Dispose();
        CryptographicOperations.ZeroMemory(material);
    }
}
