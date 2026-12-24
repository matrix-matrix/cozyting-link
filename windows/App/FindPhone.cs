using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace CozyTing;
internal record PhoneChoice(string Address,string Name)
{
    public override string ToString()=>$"{Name}  ·  {Address}";
}
internal static class FindPhone
{
    internal const int Port=49762;
    internal static PhoneChoice? Parse(ReadOnlySpan<byte> response,string challenge,IPAddress source)
    {
        if(!MiPlay.Local(source.ToString()) || response.Length is <42 or >200)return null;
        var text=Encoding.UTF8.GetString(response);
        string expected="CozyTingPhone/1 "+challenge+" ";
        if(!text.StartsWith(expected,StringComparison.Ordinal))return null;
        string name=new(text[expected.Length..].Where(c=>!char.IsControl(c)).Take(36).ToArray());
        return new(source.ToString(),string.IsNullOrWhiteSpace(name)?"Android":name);
    }
    public static async Task<PhoneChoice[]> Search()
    {
        var nics=NetworkInterface.GetAllNetworkInterfaces().Where(n=>n.OperationalStatus==OperationalStatus.Up &&
            n.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet)
            .Select(n=>n.GetIPProperties()).OrderByDescending(p=>p.GatewayAddresses.Any(g=>g.Address.AddressFamily==AddressFamily.InterNetwork))
            .SelectMany(p=>p.UnicastAddresses).Where(a=>a.Address.AddressFamily==AddressFamily.InterNetwork &&
                 a.PrefixLength is >=8 and <=30 && MiPlay.Local(a.Address.ToString())).DistinctBy(a=>a.Address).Take(8);
        var batches=await Task.WhenAll(nics.Select(Probe));
        return batches.SelectMany(x=>x).DistinctBy(x=>x.Address).OrderBy(x=>x.Name).ToArray();
    }
    static async Task<List<PhoneChoice>> Probe(UnicastIPAddressInformation a){
        List<PhoneChoice> result=new();
        try{
            byte[] ip=a.Address.GetAddressBytes(),mask=a.IPv4Mask.GetAddressBytes();
            for(int i=0;i<4;i++)ip[i]|=(byte)~mask[i];
            var destination=new IPEndPoint(new IPAddress(ip),Port);
            using var udp=new UdpClient(new IPEndPoint(a.Address,0)){EnableBroadcast=true};
            var challenge=Convert.ToHexString(RandomNumberGenerator.GetBytes(12));
            byte[] query=Encoding.ASCII.GetBytes("CozyTingFind/1 "+challenge);
            for(int attempt=0;attempt<3;attempt++){
                using var stop=new CancellationTokenSource(740);
                await udp.SendAsync(query,destination,stop.Token);
                try{
                    while(!stop.IsCancellationRequested && result.Count<32){
                        var packet=await udp.ReceiveAsync(stop.Token);
                        var r=Parse(packet.Buffer,challenge,packet.RemoteEndPoint.Address);
                        if(r!=null && LinkServer.LocalFor(r.Address)?.Equals(a.Address)==true) result.Add(r);
                    }
                }catch(OperationCanceledException){}
            }
        }catch(Exception e) when(e is SocketException or OperationCanceledException or NetworkInformationException){}
        return result;
    }
}
