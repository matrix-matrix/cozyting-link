using System.Net;
using System.Net.Sockets;
using System.Net.Security;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;

namespace CozyTing;
internal static class PeerCheck
{
    static void Assert(bool test,string msg){if(!test)throw new Exception(msg);Console.WriteLine("PASS "+msg);}
    public static async Task<int> Run()
    {
        using var limit=new CancellationTokenSource(50000);
        var ct=limit.Token;
        static System.Text.Json.Nodes.JsonObject Json(object o)=>Wire.Parse(System.Text.Json.JsonSerializer.SerializeToUtf8Bytes(o));
        var rich=new PeerCompatibility(Json(new {appVersion="1.3.0",features=new[]{"repairAudio","syncTargets","castMute","other"}}));
        var old=new PeerCompatibility(Json(new {appVersion="0.9.0",features=PeerCompatibility.Advertised}));
        Assert(rich.Version=="1.3.0" && rich.HintKey==null && old.HintKey==null,"no version-only warning");
        foreach(var (feature,key) in new[]{("castMute","PeerMute"),("repairAudio","PeerRepair"),("syncTargets","PeerSync")}){
            var f=new PeerCompatibility(Json(new {appVersion="1.2.3",features=PeerCompatibility.Advertised.Where(s=>s!=feature)}));
            Assert(f.HintKey==key,"targeted hint "+feature);
        }
        var legacy=new PeerCompatibility(new());
        var idle=Json(new {op="state",control=true,direct=false,master=30,delay=150,rooms=Array.Empty<object>()});
        legacy.Observe(idle);
        idle["direct"]=true;idle["control"]=false;
        legacy.Observe(idle);
        Assert(legacy.HintKey==null,"no idle or permission warning");
        idle["control"]=true;
        var partial=new PeerCompatibility(Json(new {features=new object[]{1},appVersion="invalid"}));
        partial.Observe(idle);
        Assert(partial.HintKey==null && partial.Version=="","unknown metadata ignored");
        legacy.Observe(idle);
        Assert(legacy.HintKey=="PeerMute","pre-mute legacy direct state");
        var upgraded=new PeerCompatibility(new());
        idle["muteSession"]="";idle["castMuted"]=false;
        upgraded.Observe(idle);
        Assert(upgraded.HintKey==null,"older compatible release does not need metadata");

        Assert(PhoneNetwork.Warning("Public")!=null && PhoneNetwork.Warning("DomainAuthenticated")!=null &&
            PhoneNetwork.Warning("Private")==null && PhoneNetwork.Warning(null)==null,"per-interface profile guidance");
        bool Valid(byte last)=>LinkServer.ValidDestination([10,1,2,17],[255,255,255,0],[10,1,2,last],24);
        Assert(Valid(23) && !Valid(0) && !Valid(255) && !Valid(17) &&
            !LinkServer.ValidDestination([10,1,2,17],[255,255,255,0],[10,1,1,10],24),"local unicast only");
        using var mockPhone=new UdpClient(new IPEndPoint(IPAddress.Loopback,FindPhone.Port));
        using var host=new LinkServer();
        var permissions=new LinkSettings {Pc=63,Phone=42,Mode=1};
        int enrollments=0;
        void OnNewPairing(){
            permissions.EnablePairedControls();
            Interlocked.Increment(ref enrollments);
        }
        host.NewPairing+=OnNewPairing;
        host.Enroll("127.0.0.1");
        var fingerprint=host.Fingerprint;
        var knock=await mockPhone.ReceiveAsync(ct);
        var enrollment=System.Text.Encoding.ASCII.GetString(knock.Buffer).Split(' ');
        Assert(enrollment.Length==2 && enrollment[0]=="CozyTingKnock/1" && enrollment[1].Length==24,"explicit pairing prompts the selected phone");
        var nonce=new string('B',24);
        var ready=System.Text.Encoding.ASCII.GetBytes($"CozyTingReady/1 {enrollment[1]} {nonce}");
        await mockPhone.SendAsync(ready,knock.RemoteEndPoint,ct);
        var show=await mockPhone.ReceiveAsync(ct);
        Assert(show.RemoteEndPoint.Equals(knock.RemoteEndPoint) &&
            System.Text.Encoding.ASCII.GetString(show.Buffer)==$"CozyTingShow/1 {enrollment[1]} {nonce} {fingerprint}" &&
            !host.Paired && !host.Online,"request bound to this foreground offer, manual code still required");
        async Task<SslStream> Dial(){
            var socket=new TcpClient(AddressFamily.InterNetwork);
            await socket.ConnectAsync(IPAddress.Loopback,Wire.Port,ct);
            var io=new SslStream(socket.GetStream(),false,(_,cert,_,_)=>cert?.GetCertHashString(HashAlgorithmName.SHA256)==fingerprint);
            await io.AuthenticateAsClientAsync(new SslClientAuthenticationOptions{TargetHost="CozyTing Local"},ct);
            return io;
        }
        async Task Send(SslStream io,object value)=>await Wire.Write(io,JsonSerializer.SerializeToUtf8Bytes(value),ct);
        string token;
        await Task.Delay(300,ct);
        using(var wrong=await Dial()){
            await Send(wrong,new{version=1,op="pair",code="invalid"});
            try{await Wire.Read(wrong,ct);throw new Exception("Unexpected reply");}catch(IOException){}
        }
        Assert(!host.Paired && !host.Online,"wrong PIN denied");
        Assert(!permissions.Control && !permissions.Accept && enrollments==0,"discovery and failed PIN grant nothing");
        using(var io=await Dial()){
            await Send(io,new{version=1,op="pair",code=host.Code,name="test"});
            var welcome=Wire.Parse((await Wire.Read(io,ct)).data);
            Assert(welcome.Text("appVersion")==PeerCompatibility.LocalVersion &&
                new PeerCompatibility(welcome).HintKey==null && welcome["features"]!=null,"version and features only in authenticated welcome");
            token=welcome.Text("token");
            Assert(token.Length>30 && host.Paired && host.Code=="","pair and expire code");
            var msg=new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
            host.Message+=j=>msg.TrySetResult(j.Text("op"));
            await Send(io,new{op="state"});
            Assert(await msg.Task.WaitAsync(ct)=="state","authenticated inbound status");
            Assert(permissions.Control && permissions.Accept && enrollments==1 &&
                permissions.Pc==63 && permissions.Phone==42 && permissions.Mode==1,"fresh PIN enables control and incoming audio only");
            permissions.Control=permissions.Accept=false;
            Assert(host.Send(new{op="state",master=32}) && Wire.Parse((await Wire.Read(io,ct)).data).Number("master")==32,"duplex status");
            var pcm=new TaskCompletionSource<int>(TaskCreationOptions.RunContinuationsAsynchronously);
            host.Pcm+=b=>pcm.TrySetResult(b.Length);
            var bytes=new byte[4100];
            System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(bytes,-4096);
            await io.WriteAsync(bytes,ct);
            Assert(await pcm.Task.WaitAsync(ct)==4096,"stereo PCM frame");
            await Send(io,new{op="state",roomSync=1});
            for(int i=0;i<5;i++){
                var pulse=Wire.Parse((await Wire.Read(io,ct)).data);
                Assert(pulse.Text("op")=="ping" && host.Online,"keepalive while UI handoff is pending "+i);
                await Send(io,new{op="pong"});
            }
            Assert(host.Send(new{op="done"}) && Wire.Parse((await Wire.Read(io,ct)).data).Text("op")=="done",
                "same transport survives a handoff longer than the old read deadline");
            Assert(host.MediaIdle==-1 && host.ReadIdle<2500, "legacy control connection does not invent PCM timing");
            var incident=new System.Collections.Concurrent.ConcurrentQueue<string>();
            host.Diagnostic+=incident.Enqueue;
            var arrived=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
            host.Message+=j=>{if(j.Text("op")=="afterPause")arrived.TrySetResult(true);};
            byte[] body=JsonSerializer.SerializeToUtf8Bytes(new {op="afterPause"});
            var header=new byte[4];
            System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(header,body.Length);
            await io.WriteAsync(header,ct);
            await io.WriteAsync(body.AsMemory(0,2),ct);
            await Task.Delay(7300,ct);
            Assert(host.Online && incident.Any(e=>e.Contains("stage=Observe")) &&
                   incident.Any(e=>e.Contains("stage=Recovering")),"7.3s mid-frame silence kept the paired session alive");
            await io.WriteAsync(body.AsMemory(2),ct);
            await arrived.Task.WaitAsync(ct);
            await Task.Delay(600,ct);
            Assert(host.Online && incident.Any(e=>e.Contains("stage=Ready")),"TLS frame completed with original header after congestion");
            // A genuinely dead peer cannot keep a session forever. No audio,
            // pongs or secondary progress after this point.
            var timeout=System.Diagnostics.Stopwatch.StartNew();
            while(host.Online && timeout.ElapsedMilliseconds<16200)await Task.Delay(50,ct);
            Assert(!host.Online && incident.Any(e=>e.Contains("stage=Expired")) &&
                   timeout.ElapsedMilliseconds is >=10500 and <=15800,
                   $"silent peer retired at bounded deadline {timeout.ElapsedMilliseconds+600}ms");


        }
        while(host.Online)await Task.Delay(40,ct);
        host.Dispose();
        await Task.Delay(200,ct);
        using var next=new LinkServer();
        next.NewPairing+=OnNewPairing;
        next.Restore();
        await Task.Delay(400,ct);
        Assert(next.Paired && next.Fingerprint==fingerprint,"Windows user-bound credentials survive restart");
        using(var io=await Dial()){
            using var packets=new UdpClient(new IPEndPoint(IPAddress.Loopback,0));
            next.RepairEnabled=()=>true;
            await Send(io,new{version=1,op="hello",token,audio=2,appVersion="1.1.0",features=PeerCompatibility.Advertised,repairPort=((IPEndPoint)packets.Client.LocalEndPoint!).Port});
            var hello=Wire.Parse((await Wire.Read(io,ct)).data);
            string ticket=hello.Text("audioTicket");
            for(int i=0;i<100 && !next.Online;i++)await Task.Delay(10,ct);
            Assert(next.Details is {Version:"1.1.0",HintKey:null},"different phone version negotiates normally on reconnect");
            Assert(hello.Text("op")=="ok" && ticket.Length==44,"authenticated reconnect with session-bound spare");
            var material=Convert.FromBase64String(hello.Text("repairKeys"));
            Assert(material.Length==64 && hello.Number("repairPort")>0,"repair parameters only sent on paired TLS");
            var firstPing=await packets.ReceiveAsync(ct);
            Assert(firstPing.RemoteEndPoint.Port==hello.Number("repairPort") && firstPing.Buffer.Length==29,"PC originates the LAN datagram path");
            packets.Connect(firstPing.RemoteEndPoint);
            using var tx=new AesGcm(material.AsSpan(0,32),16);
            using var rx=new AesGcm(material.AsSpan(32),16);
            byte Probe(byte[] data){
                var value=new byte[1];
                rx.Decrypt(data.AsSpan(0,12),data.AsSpan(12,1),data.AsSpan(13),value);
                return value[0];
            }
            byte[] Datagram(byte[] payload,long counter){
                var result=new byte[payload.Length+28];
                System.Buffers.Binary.BinaryPrimitives.WriteInt64BigEndian(result.AsSpan(4),counter);
                tx.Encrypt(result.AsSpan(0,12),payload,result.AsSpan(12,payload.Length),result.AsSpan(payload.Length+12));
                return result;
            }
            Assert(Probe(firstPing.Buffer)==0,"original TCP spare used before round trip");
            await packets.SendAsync(Datagram([0],1),ct);
            var readyPing=await packets.ReceiveAsync(ct);
            Assert(Probe(readyPing.Buffer)==1,"encrypted two-way datagram probe, no new listener");
            using(var invalid=await Dial()){
                await Send(invalid,new{op="audioLane",ticket="invalid"});
                try{await Wire.Read(invalid,ct);throw new Exception("unexpected lane");}catch(IOException){}
            }
            Assert(next.Online,"bad spare does not interrupt the authenticated control link");
            var received=new System.Collections.Concurrent.ConcurrentQueue<byte[]>();
            next.Pcm+=received.Enqueue;
            async Task SendAudio(SslStream stream,int n) {
                var data=LivePcmCheck.Packet(n,20*n);
                var frame=new byte[data.Length+4];
                System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(frame,-data.Length);
                data.CopyTo(frame,4);await stream.WriteAsync(frame,ct);
            }
            using(var copy=await Dial()){
                await Send(copy,new{op="audioLane",ticket});
                Assert(Wire.Parse((await Wire.Read(copy,ct)).data).Text("op")=="laneReady","spare established on the same port");
                await SendAudio(copy,1);
                while(received.Count!=1)await Task.Delay(5,ct);
                await SendAudio(io,1);
                await SendAudio(io,2);
                while(received.Count<2)await Task.Delay(5,ct);
                Assert(received.Count==2 && received.All(v=>v.Length==4096),"first copy delivered once over real TLS connections");
            }
            await SendAudio(io,3);
            while(received.Count<3)await Task.Delay(5,ct);
            Assert(received.Count==3 && next.Online,"loss of spare keeps the primary running");
            var spare=Datagram(RepairCheck.Sample(4,80),2);
            await packets.SendAsync(spare,ct);
            await packets.SendAsync(spare,ct);
            while(!next.SampleAudio().Contains("repairRx=1 "))await Task.Delay(5,ct);
            Assert(received.Count==3,"reserve does not preempt exact PCM");
            next.PullRepair();
            Assert(received.Count==4 && next.SampleAudio().Contains("repaired=1 "),"authenticated repair consumed exactly once");
            await SendAudio(io,4);
            await SendAudio(io,5);
            while(received.Count<5)await Task.Delay(5,ct);
            Assert(received.Count==5 && next.Online,"late primary cannot duplicate the repaired audio");
            next.RepairEnabled=()=>false;
            await packets.SendAsync(Datagram(RepairCheck.Sample(6,120),3),ct);
            await Task.Delay(40,ct);
            next.PullRepair();
            Assert(received.Count==5,"a stopped mix cannot receive repair audio");
        }
        next.Forget();
        Assert(!permissions.Control && !permissions.Accept && enrollments==1,"reconnect and restart preserve both opt-outs");
        Assert(!next.Paired && !next.Online,"unpair terminates credentials");
        return 0;
    }
}
