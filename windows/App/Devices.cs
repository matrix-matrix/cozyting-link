using System.Runtime.InteropServices;
using System.Text.Json;
using NAudio.CoreAudioApi;
using NAudio.CoreAudioApi.Interfaces;
using Microsoft.Win32;

namespace CozyTing;

internal record Endpoint(string Id, string Name, bool IsCable);
internal static partial class Devices
{
    public static Endpoint Describe(MMDevice d) => new(d.ID, d.FriendlyName,
        d.DeviceFriendlyName.Contains("VB-Audio Virtual Cable",StringComparison.OrdinalIgnoreCase)
        || d.FriendlyName.Contains("VB-Audio Virtual Cable",StringComparison.OrdinalIgnoreCase));

    public static Endpoint? Default(DataFlow flow=DataFlow.Render,Role role=Role.Multimedia)
    {
        using var e=new MMDeviceEnumerator();
        if(!e.HasDefaultAudioEndpoint(flow,role)) return null;
        using var d=e.GetDefaultAudioEndpoint(flow,role);
        return Describe(d);
    }

    public const string CableAlias="小米妙播";
    internal const string OriginalName="CABLE Input";
    internal const string Key=@"Software\CozyTing.Windows";
    public static Endpoint? Cable() => Active().Where(x=>x.IsCable && !x.Name.StartsWith("CABLE In 16ch",StringComparison.OrdinalIgnoreCase))
        .OrderByDescending(x=>x.Name.StartsWith(CableAlias,StringComparison.Ordinal))
        .ThenByDescending(x=>x.Name.StartsWith(OriginalName,StringComparison.OrdinalIgnoreCase))
        .ThenBy(x=>x.Name.Contains("16ch",StringComparison.OrdinalIgnoreCase))
        .FirstOrDefault();

    public static bool RenameCable(bool undo=false)
    {
        using var reg=Registry.CurrentUser.CreateSubKey(Key);
        var owned=reg.GetValue("RenamedEndpoint") as string;
        if(undo && owned==null) return true;
        var target=undo?Active().FirstOrDefault(e=>e.Id==owned && e.IsCable):Cable();
        if(target==null || (!undo && owned!=null && target.Id!=owned)) return false;
        using var device=Open(target.Id);
        device.GetPropertyInformation(StorageAccessMode.ReadWrite);
        var key=PropertyKeys.PKEY_Device_DeviceDesc;
        var old=device.Properties[key].Value as string;
        if(old!=(undo?CableAlias:OriginalName)) {
            if(undo) reg.DeleteValue("RenamedEndpoint",false);
            return true; // Already configured or renamed by the user.
        }
        var newName=undo?OriginalName:CableAlias;
        if(!undo){reg.SetValue("RenamedEndpoint",target.Id);reg.Flush();}
        var value=new PropVariant {vt=(short)VarEnum.VT_LPWSTR, pointerValue=Marshal.StringToCoTaskMemUni(newName)};
        try { device.Properties.SetValue(key,value); device.Properties.Commit(); }
        finally { Marshal.FreeCoTaskMem(value.pointerValue); }
        using var check=Open(target.Id);
        if(check.Properties[key].Value as string!=newName) return false;
        if(undo) reg.DeleteValue("RenamedEndpoint",false);
        return true;
    }

    public static List<Endpoint> Active(DataFlow flow=DataFlow.Render)
    {
        var devices=new List<Endpoint>();
        using var e=new MMDeviceEnumerator();
        foreach(var d in e.EnumerateAudioEndPoints(flow,DeviceState.Active))
            using(d) devices.Add(Describe(d));
        return devices;
    }

    public static MMDevice Open(string id)
    {
        using var e=new MMDeviceEnumerator();
        var d=e.GetDevice(id);
        if(d.DataFlow!=DataFlow.Render || d.State!=DeviceState.Active) {
            d.Dispose();
            throw new InvalidOperationException("播放设备已断开，请重新选择输出设备");
        }
        return d;
    }

    // Windows 11 PolicyConfig. Only switch an endpoint at explicit request.
    [ComImport, Guid("F8679F50-850A-41CF-9C72-430F290290C8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IPolicyConfig
    {
        void GetMixFormat(); void GetDeviceFormat(); void ResetDeviceFormat(); void SetDeviceFormat();
        void GetProcessingPeriod(); void SetProcessingPeriod(); void GetShareMode(); void SetShareMode();
        void GetPropertyValue(); void SetPropertyValue();
        void SetDefaultEndpoint([MarshalAs(UnmanagedType.LPWStr)] string id,Role role);
        void SetEndpointVisibility([MarshalAs(UnmanagedType.LPWStr)] string id,
            [MarshalAs(UnmanagedType.Bool)] bool visible);
    }
    public static void SetDefault(string id,Role role)
        => WithPolicy(cfg => cfg.SetDefaultEndpoint(id,role));
    static void WithPolicy(Action<IPolicyConfig> change)
    {
        var cls=Type.GetTypeFromCLSID(new Guid("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9"),true)!;
        var cfg=(IPolicyConfig)Activator.CreateInstance(cls)!;
        try { change(cfg); }
        finally { Marshal.ReleaseComObject(cfg); }
    }
    public static readonly Role[] MediaRoles=[Role.Console,Role.Multimedia];
    public static void Switch(string id)
    {
        if(!Active().Any(d=>d.Id==id)) throw new InvalidOperationException("指定的播放设备已断开");
        foreach(var r in MediaRoles) if(Default(DataFlow.Render,r)?.Id!=id) SetDefault(id,r);
    }
}

internal enum CapturePreference { Automatic, Cable, Loopback }

internal sealed class Settings
{
#if GROUP_TEST
    public static string Folder => Path.Combine(AppContext.BaseDirectory,"test-settings");
#else
    public static string Folder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"CozyTing.Windows");
#endif
    static string FileName => Path.Combine(Folder,"options.json");
    public Speaker? Target {get;set;}
    public List<Speaker>? Targets {get;set;}
    public bool Protect {get;set;}=true;
    public int Threshold {get;set;}=60;
    public int? Master {get;set;}
    public Balance? GroupOrigin {get;set;}
    public LinkSettings Link {get;set;}=new();
    public List<RoomLevel> Volumes {get;set;}=new();
    public int? SavedLevel(Speaker s)=>Volumes.FirstOrDefault(x=>x.Device.Id==s.Id && x.Device.Name==s.Name)?.Volume;
    public void SaveLevel(Speaker s,int v)
    {
        Volumes.RemoveAll(x=>x.Device.Id==s.Id);
        Volumes.Add(new(s,Math.Clamp(v,0,100)));
    }
    public List<RoomDelay> Corrections {get;set;}=new();
    public int Trim(Speaker s) => Math.Clamp(Corrections.FirstOrDefault(c=>c.Device.Id==s.Id &&
        c.Device.Name==s.Name)?.Ms??0,50-Delay,5000-Delay);
    public void SetTrim(Speaker s,int value)
    {
        Corrections.RemoveAll(c=>c.Device.Id==s.Id);
        if(value!=0) Corrections.Add(new(s,Math.Clamp(value,50-Delay,5000-Delay)));
    }
    public void Select(IEnumerable<Speaker> speakers)
    {
        Targets=speakers.Where(s=>s!=null && s.Castable && MiPlay.Local(s.Id)).DistinctBy(s=>s.Id).Take(MiPlay.Capacity).ToList();
        Target=Targets.FirstOrDefault();
    }
    public int Delay {get;set;}=400;
    public CapturePreference Capture {get;set;}=CapturePreference.Automatic;
    public bool CloseToTray {get;set;}=true;
    [System.Text.Json.Serialization.JsonIgnore]
    public bool Virtual {get;private set;}=true;
    public void SelectCapture(bool hasCable) => Virtual=Capture switch {
        CapturePreference.Cable => true,
        CapturePreference.Loopback => false,
        _ => hasCable
    };
    public bool Follow {get;set;}=true;
    public string? Previous {get;set;}
    public string? PreviousConsole {get;set;}
    public bool Routed {get;set;}
    public VolumeSnapshot? BeforeCast {get;set;}
    public static Settings Load()
    {
        try {
            var o=JsonSerializer.Deserialize<Settings>(File.ReadAllText(FileName))!;
            if(!Enum.IsDefined(o.Capture)) o.Capture=CapturePreference.Automatic;
            o.Link??=new(); o.Link.Normalize();
            o.Delay=Math.Clamp(o.Delay,50,3000);
            o.Threshold=Math.Clamp(o.Threshold,30,90);
            if(o.Master is int m) o.Master=Math.Clamp(m,0,100);
            o.Volumes=(o.Volumes??new()).Where(v=>v?.Device!=null && MiPlay.Local(v.Device.Id)).ToList();
            o.Corrections=(o.Corrections??new()).Where(c=>c?.Device!=null && MiPlay.Local(c.Device.Id)).ToList();
            if(o.Targets!=null) o.Select(o.Targets);
            else if(MiPlay.Local(o.Target?.Id)) o.Select([o.Target!]);
            else o.Target=null;
            return o;
        } catch { return new(); }
    }
    public void Save()
    {
        Directory.CreateDirectory(Folder);
        File.WriteAllText(FileName+".tmp",JsonSerializer.Serialize(this));
        File.Move(FileName+".tmp",FileName,true);
    }
    public void Remember()
    {
        var media=Devices.Default();
        var console=Devices.Default(DataFlow.Render,Role.Console);
        if(media is { IsCable:false }) Previous=media.Id;
        if(console is { IsCable:false }) PreviousConsole=console.Id;
    }
    public void Route(Endpoint cable)
    {
        if(!cable.IsCable) throw new InvalidOperationException("没有可用的虚拟声卡");
        Remember();
        Routed=true;
        Save();
        Devices.Switch(cable.Id);
    }
    public void Restore()
    {
        // Also called at startup and by --quit after an interrupted cast.
        if (BeforeCast is { } saved) {
            try {
                using var endpoint = new WindowsLevel(saved.Endpoint);
                saved.Restore(endpoint);
            } catch { /* The old audio device may have been unplugged. */ }
            BeforeCast=null;
            if (!Routed) Save();
        }
        if(!Routed) return;
        var available=Devices.Active().Where(x=>!x.IsCable).ToList();
        foreach(var r in Devices.MediaRoles) {
            if(Devices.Default(DataFlow.Render,r)?.IsCable!=true) continue;
            string? old=r==Role.Console?PreviousConsole:Previous;
            var dest=available.Find(d=>d.Id==old) ?? available.Find(d=>d.Id==Previous) ?? available.FirstOrDefault();
            if(dest!=null) Devices.SetDefault(dest.Id,r);
        }
        Routed=false;
        Save();
    }
}
