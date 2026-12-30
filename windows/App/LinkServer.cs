using System.Buffers.Binary;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading.Channels;

namespace CozyTing;

internal static class Wire
{
    public const int Port=49761;
    public static string Text(this JsonObject? j,string key,string or="")=>
        j?[key] is JsonValue n && n.TryGetValue<string>(out var v)?v:or;
    public static int Number(this JsonObject? j,string key,int or=0)=>
        j?[key] is JsonValue n && n.TryGetValue<int>(out var v)?v:or;
    public static bool Yes(this JsonObject? j,string key)=>
        j?[key] is JsonValue n && n.TryGetValue<bool>(out var v) && v;
    public static JsonObject Parse(byte[] data) =>
        JsonNode.Parse(data,null,new JsonDocumentOptions{MaxDepth=10}) as JsonObject ?? throw new InvalidDataException();
    public static async Task<(bool audio,byte[] data)> Read(Stream io,CancellationToken token,bool numbered=false,bool established=false)
    {
        using var deadline=CancellationTokenSource.CreateLinkedTokenSource(token);
        deadline.CancelAfter(established?PathDeadline.Maximum:6500);
        byte[] h=new byte[4];
        await io.ReadExactlyAsync(h,deadline.Token);
        int n=BinaryPrimitives.ReadInt32BigEndian(h);
        if(n==0 || n>65536 || n< (numbered ? -16408 : -16384) || (n<0 && n%4!=0)) throw new InvalidDataException();
        byte[] bytes=new byte[Math.Abs(n)];
        await io.ReadExactlyAsync(bytes,deadline.Token);
        return(n<0,bytes);
    }
    public static async Task Write(Stream io,byte[] data,CancellationToken token,bool established=false)
    {
        using var deadline=CancellationTokenSource.CreateLinkedTokenSource(token);
        deadline.CancelAfter(established?PathDeadline.Maximum:3000);
        if(data.Length is <1 or >65536) throw new InvalidDataException();
        byte[] packet=new byte[data.Length+4];
        BinaryPrimitives.WriteInt32BigEndian(packet,data.Length);
        data.CopyTo(packet,4);
        await io.WriteAsync(packet,deadline.Token);
    }
}

internal sealed class LinkServer : IDisposable
{
    sealed record Peer(string Address,string Name,string Secret);
    static string PathFor(string name)=>Path.Combine(Settings.Folder,name);
    readonly object gate=new();
    static byte[] Unseal(string path)=>ProtectedData.Unprotect(File.ReadAllBytes(path),null,DataProtectionScope.CurrentUser);
    static void Seal(string path,byte[] bytes)
    {
        Directory.CreateDirectory(Settings.Folder);
        File.WriteAllBytes(path+".tmp",ProtectedData.Protect(bytes,null,DataProtectionScope.CurrentUser));
        File.Move(path+".tmp",path,true);
    }
    static X509Certificate2 Certificate()
    {
        string file=PathFor("host.bin");
        // Schannel needs a temporary user key container. The PFX on disk is protected by DPAPI.
        if(File.Exists(file)) return new X509Certificate2(Unseal(file),(string?)null,X509KeyStorageFlags.UserKeySet);
        using var signing=RSA.Create(2048);
        var req=new CertificateRequest("CN=CozyTing Local",signing,HashAlgorithmName.SHA256,RSASignaturePadding.Pkcs1);
        req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false,false,0,true));
        req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection{new Oid("1.3.6.1.5.5.7.3.1")},false));
        using var cert=req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1),DateTimeOffset.UtcNow.AddYears(5));
        var pfx=cert.Export(X509ContentType.Pfx);
        Seal(file,pfx);
        return new X509Certificate2(pfx,(string?)null,X509KeyStorageFlags.UserKeySet);
    }
    readonly Lazy<X509Certificate2> identity=new(Certificate);
    public string Fingerprint=>identity.Value.GetCertHashString(HashAlgorithmName.SHA256);
    string pin="";
    long until;
    int attempts;
    volatile Peer? peer;
    volatile string address="";
    volatile string error="";
    CancellationTokenSource? lifetime;
    sealed class Client:IDisposable
    {
        public readonly Channel<byte[]> Tx=Channel.CreateBounded<byte[]>(32);
        public readonly TcpClient Tcp;
        public LivePcm? Audio;
        public PeerCompatibility? Details;
        public RepairLane? Repairs;
        public volatile bool CopyReady;
        public volatile bool PingReady;
        public long LastRead,LastWrite,LastControl,WriteStart;
        public volatile PathState Stage;
        public long ReadAge(long now)=>Math.Max(0,now-Volatile.Read(ref LastRead));
        public long WriteAge(long now) {
            long start=Volatile.Read(ref WriteStart);
            return start==0 ? 0 : Math.Max(0,now-start);
        }
        public long MediaAge=>Audio?.MediaIdle??-1;
        public string Ages(long now)=>$"stage={Stage} rxIdle={ReadAge(now)} ctrlIdle={Math.Max(0,now-Volatile.Read(ref LastControl))} writeWait={WriteAge(now)} txIdle={Math.Max(0,now-Volatile.Read(ref LastWrite))} mediaIdle={MediaAge} {Audio?.Ages}";
        public Client(TcpClient tcp){Tcp=tcp;}
        public void Dispose(){Tx.Writer.TryComplete();Tcp.Dispose();}
    }
    volatile Client? active;
    internal long ReadIdle=>active?.ReadAge(Environment.TickCount64)??long.MaxValue;
    internal long MediaIdle=>active?.MediaAge??-1;
    internal string Ages=>active?.Ages(Environment.TickCount64)??"stage=offline";
    internal bool Slow=>active is {Stage:>=PathState.Observe};
    internal bool MayRefresh=>active is { } c && !c.Tx.Reader.TryPeek(out _);
    async Task MonitorPeer(Client client,CancellationTokenSource life){
        var token=life.Token;
        using var timer=new PeriodicTimer(TimeSpan.FromMilliseconds(400));
        try{
            while(await timer.WaitForNextTickAsync(token)){
                long now=Environment.TickCount64;
                long rx=client.ReadAge(now), write=client.WriteAge(now);
                var stage=PathDeadline.State(Math.Max(rx,write),client.MediaAge is >=0 and <1500 || (write>0 && rx<1500));
                if(stage==client.Stage)continue;
                client.Stage=stage;
                Diagnostic?.Invoke("transport "+client.Ages(now));
                if(stage==PathState.Expired){
                    life.Cancel();
                    client.Dispose();
                    return;
                }
                if(stage==PathState.Recovering && client.PingReady && write==0 && !client.Tx.Reader.TryPeek(out _))
                    client.Tx.Writer.TryWrite(Heartbeat);
            }
        }catch(OperationCanceledException) when(token.IsCancellationRequested){}
    }
    internal Func<bool>? RepairEnabled,MixerWaiting;
    internal Func<int>? AudioDeadline;
    internal void PullRepair()=>active?.Audio?.Pull(LivePcm.Now);
    internal void ClearRepairs()=>active?.Audio?.ClearRepairs();
    internal string SampleAudio() {
        var client=active;
        if(client?.Audio is not LivePcm stream)return "lanes=1";
        var s=stream.Sample();
        var r=stream.RepairStats();
        bool ready=client.Repairs?.Ready==true;
        return $"lanes={(ready || client.CopyReady?2:1)} mainGap={s.MainGap} copyGap={s.CopyGap} mainFirst={s.Primary} copyFirst={s.Alternate} mainLate={s.Saved} seqLost={s.Missing} expired={s.Old} udp={(ready?1:0)} repairRx={r.Total} repaired={r.Used} repairOld={r.Late} udpGap={r.Gap} lagMax={r.Age} expiredMs={r.ExpiredMs} repairedMs={r.RepairMs} lateBy={r.MissedBy} jointGap30={stream.JointGap(LivePcm.Now)}";
    }
    internal event Action<string>? Diagnostic;
    static readonly byte[] Heartbeat=JsonSerializer.SerializeToUtf8Bytes(new{op="ping"});
    static async Task KeepAlive(Client client,CancellationToken token){
        using var timer=new PeriodicTimer(TimeSpan.FromMilliseconds(1550));
        try {
            while(await timer.WaitForNextTickAsync(token)){
                // Never block playback or fill the queue with redundant probes.
                if(!client.Tx.Reader.TryPeek(out _))client.Tx.Writer.TryWrite(Heartbeat);
            }
        } catch(OperationCanceledException) when(token.IsCancellationRequested){}
    }
    internal PeerCompatibility? Details=>active?.Details;
    public bool Online=>active!=null;
    public bool Paired=>peer!=null;
    public string Address=>address;
    public string Name=>peer?.Name??Words.Get("NotPaired");
    public int Seconds=>Math.Max(0,(int)((Interlocked.Read(ref until)-Environment.TickCount64+999)/1000));
    public string Code=>Seconds>0?pin:"";
    public string Error=>error;
    public string LocalIp=>LocalFor(address)?.ToString()??Words.Get("WaitLan");
    public event Action<JsonObject>? Message;
    public event Action<bool>? Connection;
    public event Action? NewPairing;
    public event Action<byte[]>? Pcm;
    public void Restore()
    {
        try{
            if(!File.Exists(PathFor("peer.bin")))return;
            peer=JsonSerializer.Deserialize<Peer>(Unseal(PathFor("peer.bin")));
            if(peer!=null && MiPlay.Local(peer.Address)) Listen(peer.Address);
        }catch{error=Words.Get("InvalidPair");}
    }
    public static IPAddress? LocalFor(string remote)
    {
#if GROUP_TEST
        if(remote=="127.0.0.1")return IPAddress.Loopback;
#endif
        if(!MiPlay.Local(remote))return null;
        try{
            var target=IPAddress.Parse(remote).GetAddressBytes();
            foreach(var n in NetworkInterface.GetAllNetworkInterfaces().Where(n=>n.OperationalStatus==OperationalStatus.Up &&
                n.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet))
            foreach(var a in n.GetIPProperties().UnicastAddresses.Where(x=>x.Address.AddressFamily==AddressFamily.InterNetwork)){
                var ip=a.Address.GetAddressBytes();var mask=a.IPv4Mask.GetAddressBytes();
                if(ValidDestination(ip,mask,target,a.PrefixLength))return a.Address;
            }
        }catch(NetworkInformationException){}
        return null;
    }
    internal static bool ValidDestination(byte[] ip,byte[] mask,byte[] target,int prefix)
    {
        if(prefix is <8 or >31 || ip.SequenceEqual(target))return false;
        bool network=true,broadcast=true;
        for(int i=0;i<4;i++){
            if((ip[i]&mask[i])!=(target[i]&mask[i]))return false;
            network&=(target[i]&~mask[i])==0;
            broadcast&=(target[i]|mask[i])==255;
        }
        return prefix==31 || !(network || broadcast);
    }
    public void Enroll(string ip)
    {
        if(LocalFor(ip)==null)throw new ArgumentException(Words.Get("EnterIpv4"));
        if(peer!=null)throw new InvalidOperationException(Words.Get("AlreadyPaired"));
        _=identity.Value;
        lock(gate){
            pin=RandomNumberGenerator.GetInt32(1000000).ToString("D6");
            attempts=0;Interlocked.Exchange(ref until,Environment.TickCount64+120000);
        }
        Listen(ip,Convert.ToHexString(RandomNumberGenerator.GetBytes(12)));
    }
    public void Move(string ip)
    {
        if(peer==null || LocalFor(ip)==null) throw new ArgumentException(Words.Get("CheckPair"));
        Save(peer with{Address=ip}); Listen(ip);
    }
    void Save(Peer p){Seal(PathFor("peer.bin"),JsonSerializer.SerializeToUtf8Bytes(p));peer=p;}
    public void CancelPairing(){lock(gate){pin="";until=0;if(!Paired)Stop();}}
    public void Forget()
    {
        lock(gate){Stop();peer=null;pin="";until=0;address="";File.Delete(PathFor("peer.bin"));}
    }
    void Stop()
    {
        lifetime?.Cancel();lifetime=null;
        var c=Interlocked.Exchange(ref active,null);
        if(c!=null){c.Dispose();Connection?.Invoke(false);}
    }
    void Listen(string ip,string? request=null)
    {
        Stop();address=ip;error="";
        var life=lifetime=new CancellationTokenSource();
        var ct=life.Token;
        _=Task.Run(async()=>{
            while(!ct.IsCancellationRequested && (Paired||Seconds>0)){
                try{
                    var host=LocalFor(ip)??throw new IOException(Words.Get("NetworkCheck"));
                    using var tcp=new TcpListener(host,Wire.Port);
                    tcp.Start(3);error="";
                    using var inviting=CancellationTokenSource.CreateLinkedTokenSource(ct);
                    if(request!=null && !Paired)
                        _=PromptPhone(host,IPAddress.Parse(ip),request,inviting.Token);
                    using var udp=new UdpClient(new IPEndPoint(host,0));
                    var dst=new IPEndPoint(IPAddress.Parse(ip),Wire.Port);
                    var beacon=Encoding.ASCII.GetBytes("CozyTing/1 "+Fingerprint);
                    var accepting=tcp.AcceptTcpClientAsync(ct).AsTask();
                    try{while(!ct.IsCancellationRequested && (Paired || Seconds>0)){
                        if(!Online) await udp.SendAsync(beacon,dst,ct);
                        if(await Task.WhenAny(accepting,Task.Delay(1650,ct))==accepting){
                            var socket=await accepting;
                            if(((IPEndPoint)socket.Client.RemoteEndPoint!).Address.Equals(dst.Address) && !Online)
                                await Serve(socket,tcp,ct);
                            else socket.Dispose();
                            accepting=tcp.AcceptTcpClientAsync(ct).AsTask();
                        }
                    }}finally{inviting.Cancel();}
                }catch(Exception){if(!ct.IsCancellationRequested)error=Words.Get("ReconnectingNetwork");}
                if(!ct.IsCancellationRequested)await Task.Delay(1500);
            }
        });
    }
    // Only an explicit enrollment may ask the selected phone to open its page.
    // Discovery, saved-peer reconnects and address updates never do so.
    async Task PromptPhone(IPAddress local,IPAddress remote,string request,CancellationToken ct)
    {
        try{
            using var udp=new UdpClient(new IPEndPoint(local,0));
            udp.Connect(remote,FindPhone.Port);
            var knock=Encoding.ASCII.GetBytes("CozyTingKnock/1 "+request);
            var expected="CozyTingReady/1 "+request+" ";
            using var timer=new PeriodicTimer(TimeSpan.FromMilliseconds(1650));
            do{
                if(ct.IsCancellationRequested || Paired || Seconds==0)return;
                using var limit=CancellationTokenSource.CreateLinkedTokenSource(ct);
                limit.CancelAfter(1150);
                try{
                    await udp.SendAsync(knock,limit.Token);
                    var reply=await udp.ReceiveAsync(limit.Token);
                    if(reply.Buffer.Length!=expected.Length+24)continue;
                    var line=Encoding.ASCII.GetString(reply.Buffer);
                    if(!line.StartsWith(expected,StringComparison.Ordinal))continue;
                    var nonce=line[expected.Length..];
                    if(nonce.All(char.IsAsciiHexDigitUpper) && !Paired && Seconds>0 && !ct.IsCancellationRequested)
                        await udp.SendAsync(Encoding.ASCII.GetBytes($"CozyTingShow/1 {request} {nonce} {Fingerprint}"),ct);
                }catch(Exception e) when(e is OperationCanceledException or SocketException){}
            }while(await timer.WaitForNextTickAsync(ct));
        }catch(Exception e)when(e is OperationCanceledException or SocketException or ObjectDisposedException){}
    }
    // A second, audio-only TLS connection to the existing listener. An
    // ephemeral credential is issued only after successful primary login.
    // This reader can never pair, send commands or replace the primary.
    async Task ServeCopies(TcpListener listener, Client owner, IPAddress peerIp, string ticket, CancellationToken ct)
    {
        while(!ct.IsCancellationRequested && active==owner) {
            try {
                using var sock=await listener.AcceptTcpClientAsync(ct);
                if(!((IPEndPoint)sock.Client.RemoteEndPoint!).Address.Equals(peerIp))continue;
                sock.NoDelay=true;
                using var limit=CancellationTokenSource.CreateLinkedTokenSource(ct);
                limit.CancelAfter(4500);
                using var io=new SslStream(sock.GetStream());
                await io.AuthenticateAsServerAsync(new SslServerAuthenticationOptions{ServerCertificate=identity.Value},limit.Token);
                var packet=await Wire.Read(io,limit.Token);
                if(packet.audio)continue;
                var login=Wire.Parse(packet.data);
                if(login.Text("op")!="audioLane" || !CryptographicOperations.FixedTimeEquals(
                    Encoding.UTF8.GetBytes(ticket),Encoding.UTF8.GetBytes(login.Text("ticket"))))continue;
                if(active!=owner || ct.IsCancellationRequested)return;
                await Wire.Write(io,JsonSerializer.SerializeToUtf8Bytes(new{op="laneReady"}),limit.Token);
                limit.CancelAfter(Timeout.Infinite);
                owner.CopyReady=true;
                long start=Environment.TickCount64;
                int count=0,bytes=0;
                while(active==owner && !ct.IsCancellationRequested) {
                    var frame=await Wire.Read(io,ct,true,established:true);
                    long now=Environment.TickCount64;
                    if(now-start>=1000){start=now;count=bytes=0;}
                    bytes+=frame.data.Length;
                    if(++count>300 || bytes>900000)break;
                    if(frame.audio)owner.Audio!.Receive(frame.data,true,LivePcm.Now);
                    else if(frame.data.Length>64 || Wire.Parse(frame.data).Text("op")!="idle")break;
                }
            } catch(Exception ex) {
                if(ct.IsCancellationRequested)return;
                Diagnostic?.Invoke("copy="+ex.GetType().Name);
                if(ex is ObjectDisposedException)return;
            } finally {owner.CopyReady=false;}
        }
    }
    async Task Serve(TcpClient tcp,TcpListener listener,CancellationToken ct)
    {
        using var client=new Client(tcp);
        using var life=CancellationTokenSource.CreateLinkedTokenSource(ct);
        tcp.NoDelay=true;
        using var io=new SslStream(tcp.GetStream());
        try{
            life.CancelAfter(9000);
            await io.AuthenticateAsServerAsync(new SslServerAuthenticationOptions{ServerCertificate=identity.Value},life.Token);
            var first=await Wire.Read(io,life.Token);
            if(first.audio)return;
            var login=Wire.Parse(first.data);
            if(login.Number("version")!=1)return;
            bool enrolling=false;
            string? issued=null;
            lock(gate){
                if(ct.IsCancellationRequested)return;
                if(peer==null && Code.Length==6 && attempts<5 && login.Text("op")=="pair"){
                    attempts++;
                    if(!CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(login.Text("code")),Encoding.ASCII.GetBytes(pin))){
                        if(attempts>=5){until=0;error=Words.Get("TooMany");}
                        return;
                    }
                    issued=Convert.ToBase64String(RandomNumberGenerator.GetBytes(32));
                    string name=new(login.Text("name","Android").Where(c=>!char.IsControl(c)).Take(32).ToArray());
                    Save(new(address,name,issued));
                    pin="";until=0;enrolling=true;
                }
                if(!enrolling && (peer==null || login.Text("op")!="hello" ||
                    !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(login.Text("token")),Encoding.UTF8.GetBytes(peer.Secret))))return;
            }
            client.Details=new PeerCompatibility(login);
            var ticket=login.Number("audio")==2 ? Convert.ToBase64String(RandomNumberGenerator.GetBytes(32)) : null;
            if(ticket!=null)client.Audio=new LivePcm(data=>{
                if(active==client && !life.IsCancellationRequested)Pcm?.Invoke(data);
            },()=>MixerWaiting?.Invoke()==true,()=>AudioDeadline?.Invoke()??95);
            await using var repairs=client.Audio==null?null:RepairLane.Open(tcp,login.Number("repairPort"),client.Audio,
                ()=>active==client && !life.IsCancellationRequested && RepairEnabled?.Invoke()==true);
            client.Repairs=repairs;
            await Wire.Write(io,JsonSerializer.SerializeToUtf8Bytes(new{op="ok",token=issued,audio=ticket==null?1:2,audioTicket=ticket,
                appVersion=PeerCompatibility.LocalVersion,features=PeerCompatibility.Advertised,
                repairPort=repairs?.Port,repairKeys=repairs?.Keys}),life.Token);
            life.CancelAfter(Timeout.Infinite);
            client.LastRead=client.LastWrite=client.LastControl=Environment.TickCount64;
            lock(gate){if(ct.IsCancellationRequested)return; active=client;}
            repairs?.Start();
            error="";
            if(enrolling)NewPairing?.Invoke();
            Connection?.Invoke(true);
            bool supportsPing=false;
            Task heartbeat=Task.CompletedTask;
            var copy=ticket==null?Task.CompletedTask:ServeCopies(listener,client,((IPEndPoint)tcp.Client.RemoteEndPoint!).Address,ticket,life.Token);
            var monitor=MonitorPeer(client,life);
            var writer=Task.Run(async()=>{
                try{
                    await foreach(var data in client.Tx.Reader.ReadAllAsync(life.Token)){
                        Volatile.Write(ref client.WriteStart,Environment.TickCount64);
                        await Wire.Write(io,data,life.Token,established:true);
                        Volatile.Write(ref client.LastWrite,Environment.TickCount64);
                        Volatile.Write(ref client.WriteStart,0);
                    }
                }
                catch(Exception ex){
                    if(!life.IsCancellationRequested)Diagnostic?.Invoke("tx="+ex.GetType().Name+" "+client.Ages(Environment.TickCount64));
                    client.Dispose();
                }
            });
            try{
                var clock=Environment.TickCount64;int count=0,bytes=0;
                while(!ct.IsCancellationRequested){
                    var frame=await Wire.Read(io,life.Token,client.Audio!=null,established:true);
                    var received=Environment.TickCount64;
                    Volatile.Write(ref client.LastRead,received);
                    if(!frame.audio)Volatile.Write(ref client.LastControl,received);
                    if(Environment.TickCount64-clock>1000){clock=Environment.TickCount64;count=bytes=0;}
                    bytes+=frame.data.Length;
                    if(++count>300 || bytes>900000){Diagnostic?.Invoke("frame-limit");break;}
                    if(frame.audio) {
                        if(client.Audio is LivePcm a)a.Receive(frame.data,false,LivePcm.Now);
                        else Pcm?.Invoke(frame.data);
                    }
                    else {
                        var message=Wire.Parse(frame.data);
                        if(message.Text("op")=="pong")continue;
                        client.Details.Observe(message);
                        if(!supportsPing && message.Text("op")=="state" && message.Number("roomSync")==1){
                            supportsPing=client.PingReady=true;
                            heartbeat=KeepAlive(client,life.Token);
                        }
                        Message?.Invoke(message);
                    }
                }
            }finally{life.Cancel();client.Dispose();await Task.WhenAll(writer,heartbeat,copy,monitor);}
        }catch(Exception ex){
            if(!ct.IsCancellationRequested && active==client)Diagnostic?.Invoke("rx="+ex.GetType().Name+" "+client.Ages(Environment.TickCount64));
            if(!ct.IsCancellationRequested && !Paired && attempts>0 && attempts<5)error=Words.Get("WrongCode");}
        finally{
            if(Interlocked.CompareExchange(ref active,null,client)==client)Connection?.Invoke(false);
        }
    }
    public bool Send(object msg)
    {
        var client=active;
        if(client==null)return false;
        if(client.Tx.Writer.TryWrite(JsonSerializer.SerializeToUtf8Bytes(msg)))return true;
        Diagnostic?.Invoke("control-queue-full");client.Dispose(); return false;
    }
    public void Dispose(){Stop();if(identity.IsValueCreated)identity.Value.Dispose();}
}
