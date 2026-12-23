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
        using var limit=new CancellationTokenSource(25000);
        var ct=limit.Token;
        using var host=new LinkServer();
        host.Enroll("127.0.0.1");
        var fingerprint=host.Fingerprint;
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
        using(var io=await Dial()){
            await Send(io,new{version=1,op="pair",code=host.Code,name="test"});
            var welcome=Wire.Parse((await Wire.Read(io,ct)).data);
            token=welcome.Text("token");
            Assert(token.Length>30 && host.Paired && host.Code=="","pair and expire code");
            var msg=new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
            host.Message+=j=>msg.TrySetResult(j.Text("op"));
            await Send(io,new{op="state"});
            Assert(await msg.Task.WaitAsync(ct)=="state","authenticated inbound status");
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
        }
        while(host.Online)await Task.Delay(40,ct);
        host.Dispose();
        await Task.Delay(200,ct);
        using var next=new LinkServer();
        next.Restore();
        await Task.Delay(400,ct);
        Assert(next.Paired && next.Fingerprint==fingerprint,"Windows user-bound credentials survive restart");
        using(var io=await Dial()){
            await Send(io,new{version=1,op="hello",token});
            Assert(Wire.Parse((await Wire.Read(io,ct)).data).Text("op")=="ok","authenticated reconnect");
        }
        next.Forget();
        Assert(!next.Paired && !next.Online,"unpair terminates credentials");
        return 0;
    }
}
