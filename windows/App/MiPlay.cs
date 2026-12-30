using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace CozyTing;

internal record Speaker(string Id, string Name, [property: JsonPropertyName("room_name")] string Room, bool Castable = true,
    [property: JsonPropertyName("device_key")] string DeviceKey = "")
{
    internal static bool ValidKey(string? value)=>value is {Length:64} && value.All(char.IsAsciiHexDigit);
    internal bool Keyed=>ValidKey(DeviceKey);
    internal bool SameReceiver(Speaker other) => Keyed && other.Keyed ? DeviceKey==other.DeviceKey :
        !string.IsNullOrWhiteSpace(Name) && Name!=Id && Name==other.Name && Room==other.Room;
    internal bool Matches(Speaker other)=>Id==other.Id && SameReceiver(other);
    internal bool Conflicts(string? key)=>Keyed && ValidKey(key) && DeviceKey!=key;
    // Only use the unkeyed rename fallback on the original open socket.
    internal Speaker WithMetadata(string? name,string? room,string? key,bool sameSocket=false)
    {
        if(Conflicts(key) || string.IsNullOrWhiteSpace(name) || name==Id || name.Length>256 || room?.Length>256)
            return this;
        var next=this with { Name=name.Trim(), Room=string.IsNullOrWhiteSpace(room)?Room:room.Trim(),
            DeviceKey=ValidKey(key)?key!:DeviceKey };
        if(sameSocket || (Keyed && ValidKey(key)) ||
           (Name==next.Name && (string.IsNullOrWhiteSpace(Room) || Room==next.Room)))return next;
        return this;
    }
    public override string ToString()
    {
        var room=Room?.Trim()??"";
        var name=Name?.Trim()??"";
        if (room.Length==0) return name;
        return name.Length==0 || name==Id || name==room ? room : $"{room}·{name}";
    }
}
internal record Remote(string Ip, string Phase, string? Error, string[]? Notifies,
    [property: JsonPropertyName("volume_now")] int? Volume,
    [property: JsonPropertyName("volume_original")] int? Original,
    [property: JsonPropertyName("aus_written")] long Written,
    [property: JsonPropertyName("heartbeat_acks")] long Acks,
    [property: JsonPropertyName("timer_requests")] long Timers,
    [property: JsonPropertyName("time_offset_us")] long? Offset,
    [property: JsonPropertyName("runtime_time_offsets_acked")] int TimingAcks,
    [property: JsonPropertyName("reconnects")] int Reconnects,
    [property: JsonPropertyName("latency_e2e_est_ms")] int? Estimate=null,
    [property: JsonPropertyName("latency_schedule_ahead_ms")] int? Ahead=null,
    [property: JsonPropertyName("max_send_gap_ms")] long MaxGap=0,
    [property: JsonPropertyName("max_write_ms")] long MaxWrite=0,
    [property: JsonPropertyName("reverse_timeouts")] int ReverseTimeouts=0,
    [property: JsonPropertyName("restart_suggested")] bool RestartSuggested=false,
    [property: JsonPropertyName("queue_depth")] int QueueDepth=0,
    [property: JsonPropertyName("queue_peak")] int QueuePeak=0,
    [property: JsonPropertyName("queue_skips")] long QueueSkips=0,
    [property: JsonPropertyName("mi_name")] string MiName="",
    [property: JsonPropertyName("room_name")] string RoomName="",
    [property: JsonPropertyName("device_key")] string DeviceKey="")
{
    public bool Streaming => Phase=="streaming";
}
internal record Report(Remote[] Receivers, string? Error,
    [property: JsonPropertyName("playback_delay_us")] long? DelayUs=null,
    [property: JsonPropertyName("timeline_corrections")] long Corrections=0)
{
    public Remote? First => Receivers?.FirstOrDefault();
}
internal sealed class MiPlay : IDisposable
{
    const string Lib = "cozyting_core.dll";
    const CallingConvention C = CallingConvention.Cdecl;
    const UnmanagedType U = UnmanagedType.LPUTF8Str;
    [DllImport(Lib,CallingConvention=C)] static extern void cozyting_string_free(nint p);
    [DllImport(Lib,CallingConvention=C)] static extern void cozyting_init_log_file([MarshalAs(U)] string path, ulong size,int offset);
    internal static void Diagnostics() => cozyting_init_log_file(Path.Combine(Settings.Folder,"core.log"),262144,0);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_discover_json([MarshalAs(U)] string ip,int ms,[MarshalAs(U)] string cache);
    [DllImport(Lib,CallingConvention=C)] static extern long cozyting_engine_create([MarshalAs(UnmanagedType.I1)] bool silent);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_connect(long h,[MarshalAs(U)] string ips, int delay, int premute, int after, [MarshalAs(U)] string mode,[MarshalAs(U)] string source);
    [DllImport(Lib,CallingConvention=C)] static extern int cozyting_engine_push_aac(long h, byte[] data,nuint len);
    [DllImport(Lib,CallingConvention=C)] static extern int cozyting_engine_mix_wait_ms(long h,int requested);
    public int MixWait(int requested)=>cozyting_engine_mix_wait_ms(handle,requested);
    [DllImport(Lib,CallingConvention=C)] static extern int cozyting_startup_runway_aus(int delay);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_stats_json(long h);
    [DllImport(Lib,CallingConvention=C)] static extern void cozyting_engine_verify_routes(long h,[MarshalAs(U)] string ips);
    [DllImport(Lib,CallingConvention=C)]
    [return:MarshalAs(UnmanagedType.I1)]
    static extern bool cozyting_engine_retry_receiver(long h,[MarshalAs(U)] string ip);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_add_receiver(long h,[MarshalAs(U)] string ip);
    [DllImport(Lib,CallingConvention=C)]
    [return:MarshalAs(UnmanagedType.I1)]
    static extern bool cozyting_engine_remove_receiver(long h,[MarshalAs(U)] string ip);
    [DllImport(Lib,CallingConvention=C)] static extern void cozyting_set_volume_guard_policy([MarshalAs(UnmanagedType.I1)] bool enabled,int limit);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_volume_guard_evaluate_json([MarshalAs(UnmanagedType.I1)] bool enabled,int limit,int current,int target);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_set_volume_checked(long h,[MarshalAs(U)] string ip, int value, [MarshalAs(UnmanagedType.I1)] bool confirmed);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_set_playback_delay(long h, int delay);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_set_receiver_adjustment(long h,[MarshalAs(U)] string ip,int ms);
    [DllImport(Lib,CallingConvention=C)] static extern void cozyting_engine_stop(long h);
    static readonly JsonSerializerOptions Json = new() { PropertyNameCaseInsensitive = true };
    static string Take(nint p)
    {
        if(p==0) throw new InvalidOperationException(Words.Get("NoData"));
        try { return Marshal.PtrToStringUTF8(p) ?? ""; }
        finally { cozyting_string_free(p); }
    }
    static Report Read(nint p)
    {
        var r = JsonSerializer.Deserialize<Report>(Take(p), Json)!;
        if (!string.IsNullOrEmpty(r.Error)) throw new InvalidOperationException(r.Error);
        return r;
    }
    public static bool Local(string? address)
    {
        if(!IPAddress.TryParse(address, out var ip) || ip.AddressFamily != AddressFamily.InterNetwork || ip.ToString()!=address) return false;
#if GROUP_TEST
        if(IPAddress.IsLoopback(ip)) return true;
#endif
        var b=ip.GetAddressBytes();
        return b[0]==10 || b[0]==172 && b[1] is >=16 and <32 || b[0]==192 && b[1]==168;
    }
    static IEnumerable<UnicastIPAddressInformation> Bindings()
    {
        foreach(var nic in NetworkInterface.GetAllNetworkInterfaces()
            .Where(n=>n.OperationalStatus==OperationalStatus.Up && n.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet)
            .OrderByDescending(n=>n.NetworkInterfaceType==NetworkInterfaceType.Wireless80211)) {
            var props=nic.GetIPProperties();
            if(!props.GatewayAddresses.Any(a=>a.Address.AddressFamily==AddressFamily.InterNetwork)) continue;
            foreach(var uni in props.UnicastAddresses)
                if(Local(uni.Address.ToString())) yield return uni;
        }
    }
    static IEnumerable<string> Interfaces()=>Bindings().Select(u=>u.Address.ToString());
    // Only previously known speakers on a directly attached LAN are eligible.
    // The phone cannot supply a port, a public address or an arbitrary host to probe.
    internal static bool OnLink(IPAddress local, IPAddress mask, IPAddress peer) {
        if (local.Equals(peer)) return false;
        var a=local.GetAddressBytes();var b=peer.GetAddressBytes();var m=mask.GetAddressBytes();
        if(a.Length!=4 || b.Length!=4 || m.Length!=4 || m[0]!=255)return false;
        bool anyHost=false,anyZero=false;
        for(int i=0;i<4;i++){
            if(((a[i]^b[i]) & m[i])!=0)return false;
            anyHost|=(b[i]&~m[i])!=0;
            anyZero|=(b[i]|m[i])!=255;
        }
        return anyHost && anyZero;
    }
    [DllImport(Lib,CallingConvention=C)]
    static extern nint cozyting_receiver_identity_json([MarshalAs(U)] string address,int timeout);
    public static Speaker? Identity(string id)
    {
        if(!Local(id) || !IPAddress.TryParse(id,out var peer))return null;
        try {
            if(!Bindings().Any(u=>OnLink(u.Address,u.IPv4Mask,peer)))return null;
            using var doc=JsonDocument.Parse(Take(cozyting_receiver_identity_json(id,850)));
            var row=doc.RootElement;
            return row.ValueKind==JsonValueKind.Object
                ?new Speaker(id,row.GetProperty("name").GetString()??"",row.GetProperty("room_name").GetString()??"",
                    DeviceKey:row.TryGetProperty("device_key",out var key)?key.GetString()??"":"")
                :null;
        }catch(NetworkInformationException){return null;}
    }
    internal static bool HasLan {
        get { try {return Interfaces().Any();} catch(NetworkInformationException){return false;} }
    }
    public static List<Speaker> Discover()
    {
        var list = new List<Speaker>();
        foreach(var address in Interfaces().Distinct().Take(4)) {
            using var doc = JsonDocument.Parse(Take(cozyting_discover_json(address,2200,"[]")));
            if(!doc.RootElement.TryGetProperty("rows", out var rows)) continue;
            foreach(var row in rows.EnumerateArray()){
                var d = row.GetProperty("device").Deserialize<Speaker>(Json)!;
                if(d.Castable && Local(d.Id) && list.All(x=>x.Id!=d.Id)) list.Add(d);
            }
        }
        return list;
    }
    [DllImport(Lib,CallingConvention=C)] static extern int cozyting_engine_take_receiver_key(long h);
    public int TakeReceiverKey()=>cozyting_engine_take_receiver_key(handle);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_pause(long h);
    [DllImport(Lib,CallingConvention=C)] static extern nint cozyting_engine_resume(long h);
    public void DisplayPause(bool hold) {
        var h=Interlocked.Read(ref handle);
        if(h!=0) _=Take(hold ? cozyting_engine_pause(h) : cozyting_engine_resume(h));
    }
    long handle;
    int dropped;
    public int Dropped => Volatile.Read(ref dropped);
    public MiPlay(int delay)
    {
        handle = cozyting_engine_create(false);
        if(handle<=0) throw new InvalidOperationException(Words.Get("NoSession"));
        byte[] silence = [0x21,0x10,0x04,0x60,0x8c,0x1c];
        for(int i=0;i<cozyting_startup_runway_aus(delay);i++) Send(silence,silence.Length);
    }
    public const int Capacity=63;
    public static string[] Members(IEnumerable<string> ips)
    {
        var members=ips.Distinct().ToArray();
        if(members.Length is <1 or >Capacity || members.Any(ip=>!Local(ip)))
            throw new ArgumentException(Words.Get("PrivateSpeaker"));
        return members;
    }
    [DllImport(Lib,CallingConvention=C)]
    [return:MarshalAs(UnmanagedType.I1)]
    static extern bool cozyting_stage_transfer(long handle,[MarshalAs(U)] string ips,[MarshalAs(U)] string name);
    public bool Prepare(IEnumerable<string> ips) =>
        cozyting_stage_transfer(handle,string.Join(",",Members(ips)),"CozyTing Windows");
    public Report Connect(IEnumerable<string> ips,int delay)
    {
        var members=Members(ips);
        return Read(cozyting_engine_connect(handle,string.Join(",",members),delay,-1,-1,
            members.Length>1?"multi_room":"single_room","CozyTing Windows"));
    }
    public void Join(string ip)
    {
        if(!Local(ip)) throw new ArgumentException(Words.Get("InvalidSpeaker"));
        Read(cozyting_engine_add_receiver(handle,ip));
    }
    public bool Retry(string ip)=>Local(ip) && cozyting_engine_retry_receiver(handle,ip);
    public void Verify(IEnumerable<string> ids)=>cozyting_engine_verify_routes(handle,string.Join(",",ids.Where(Local)));
    public void Leave(string ip)
    {
        if(!Local(ip) || !cozyting_engine_remove_receiver(handle,ip)) throw new InvalidOperationException(Words.Get("RemoveFailed"));
    }
    [DllImport(Lib,CallingConvention=C)]
    static extern int cozyting_engine_push_split(long h,byte[] phone,nuint np,byte[] pc,nuint nc,
        byte[] both,nuint nb,[MarshalAs(U)] string routes);
    [DllImport(Lib,CallingConvention=C)]
    static extern ulong cozyting_engine_take_addressed_key(long h);
    public ulong TakeAddressedKey()=>cozyting_engine_take_addressed_key(handle);
    public void SendSplit(byte[] phone,byte[] pc,byte[] mix,string routes)
    {
        int result=cozyting_engine_push_split(handle,phone,(nuint)phone.Length,pc,(nuint)pc.Length,
            mix,(nuint)mix.Length,routes);
        if(result==-4) Interlocked.Increment(ref dropped);
        else if(result!=0) throw new InvalidOperationException(Words.Get("QueueClosed",result));
    }
    public void Send(byte[] data,int len)
    {
        int result=cozyting_engine_push_aac(handle,data,(nuint)len);
        if(result==-4) Interlocked.Increment(ref dropped);
        else if(result!=0) throw new InvalidOperationException(Words.Get("QueueClosed", result));
    }
    public Report Stats() => Read(cozyting_engine_stats_json(handle));
    public static void Guard(bool enabled,int limit) => cozyting_set_volume_guard_policy(enabled,limit);
    public static bool NeedsConfirmation(bool enabled,int limit,int current,int target)
    {
        using var doc=JsonDocument.Parse(Take(cozyting_volume_guard_evaluate_json(enabled,limit,current,target)));
        return doc.RootElement.GetProperty("decision").GetString()=="require_confirm";
    }
    public int Volume(string ip,int value,bool confirmed)
    {
        if(ip.Length!=0 && !Local(ip)) throw new ArgumentException(Words.Get("InvalidSpeaker"));
        using var doc=JsonDocument.Parse(Take(cozyting_engine_set_volume_checked(handle,ip,Math.Clamp(value,0,100),confirmed)));
        if(!doc.RootElement.TryGetProperty("volume",out var applied)) throw new InvalidOperationException(Words.Get("VolumeError"));
        return applied.GetInt32();
    }
    public void Delay(int delay) => Read(cozyting_engine_set_playback_delay(handle,delay));
    public void Adjust(string ip,int ms)
    {
        if(!Local(ip)) throw new ArgumentException(Words.Get("InvalidSpeaker"));
        Read(cozyting_engine_set_receiver_adjustment(handle,ip,ms));
    }
    public void Dispose()
    {
        long prev=Interlocked.Exchange(ref handle,0);
        if(prev>0) cozyting_engine_stop(prev);
    }
}
