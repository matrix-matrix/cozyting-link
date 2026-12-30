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

    // Reading device names opens each driver's property store. Use the live
    // endpoint ID for a route check, and only query properties for a new device.
    public static string? OutputId(Role role=Role.Multimedia) {
        using var e=new MMDeviceEnumerator();
        if(!e.HasDefaultAudioEndpoint(DataFlow.Render,role))return null;
        using var d=e.GetDefaultAudioEndpoint(DataFlow.Render,role);
        return d.ID;
    }
    internal const string ChineseAlias="小米妙播", EnglishAlias="Mi Play";
    public static string CableAlias => Words.English ? EnglishAlias : ChineseAlias;
    internal const string OriginalName="CABLE Input";
    internal const string Key=@"Software\CozyTing.Windows";
    public static Endpoint? Cable() => Active().Where(x=>x.IsCable && !x.Name.StartsWith("CABLE In 16ch",StringComparison.OrdinalIgnoreCase))
        .OrderByDescending(x=>x.Name.StartsWith(ChineseAlias,StringComparison.Ordinal) || x.Name.StartsWith(EnglishAlias,StringComparison.Ordinal))
        .ThenByDescending(x=>x.Name.StartsWith(OriginalName,StringComparison.OrdinalIgnoreCase))
        .ThenBy(x=>x.Name.Contains("16ch",StringComparison.OrdinalIgnoreCase))
        .FirstOrDefault();

    // Only the installer may claim a stock endpoint. An ownership record
    // predating bilingual aliases always referred to the Chinese default.
    internal static string? CableNameChange(string? current,string? lastAlias,
        bool owned,bool undo,bool managedOnly,string desired)
    {
        if(!owned)return !managedOnly && !undo && current==OriginalName ? desired : null;
        if(current!=(lastAlias??ChineseAlias) || current is not (ChineseAlias or EnglishAlias))return null;
        return undo?OriginalName:current==desired?null:desired;
    }

    public static bool RenameCable(bool undo=false) => WriteAlias(undo,false);
    internal static bool FollowLanguage()
    {
#if GROUP_TEST
        // Layout tests must never touch the user's audio settings.
        return true;
#else
        try { return WriteAlias(false,true); }
        catch { return false; }
#endif
    }

    static bool WriteAlias(bool undo,bool managedOnly)
    {
        using var reg=Registry.CurrentUser.CreateSubKey(Key);
        var owned=reg.GetValue("RenamedEndpoint") as string;
        var last=reg.GetValue("RenamedAlias") as string;
        if((undo || managedOnly) && owned==null)return true;
        var target=owned!=null ? Active().FirstOrDefault(e=>e.Id==owned && e.IsCable) : Cable();
        if(target==null)return false;
        using var device=Open(target.Id);
        var key=PropertyKeys.PKEY_Device_DeviceDesc;
        var old=device.Properties[key].Value as string;
        var newName=CableNameChange(old,last,owned!=null,undo,managedOnly,CableAlias);
        void ForgetName(){
            reg.DeleteValue("RenamedEndpoint",false);
            reg.DeleteValue("RenamedAlias",false);
        }
        if(newName==null){
            if(owned!=null && (undo || old!=null && old!=(last??ChineseAlias)))ForgetName();
            return old!=null;
        }
        device.GetPropertyInformation(StorageAccessMode.ReadWrite);
        if(device.Properties[key].Value as string!=old)return false;
        // Keep the restore record if Windows closes the process during a rename.
        if(!undo){reg.SetValue("RenamedEndpoint",target.Id);reg.SetValue("RenamedAlias",newName);reg.Flush();}
        try {
            var value=new PropVariant {vt=(short)VarEnum.VT_LPWSTR, pointerValue=Marshal.StringToCoTaskMemUni(newName)};
            try { device.Properties.SetValue(key,value); device.Properties.Commit(); }
            finally { Marshal.FreeCoTaskMem(value.pointerValue); }
            using var check=Open(target.Id);
            if(check.Properties[key].Value as string!=newName)return false;
            if(undo)ForgetName();
            return true;
        } finally {
            if(!undo){
                using var verify=Open(target.Id);
                if(verify.Properties[key].Value as string==old){
                    if(owned==null)ForgetName();
                    else reg.SetValue("RenamedAlias",old!);
                }
            }
        }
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
            throw new InvalidOperationException(Words.Get("Reselect"));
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
        if(!Active().Any(d=>d.Id==id)) throw new InvalidOperationException(Words.Get("OutputGone"));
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
    public List<SpeakerSource> Sources {get;set;}=new();
    public int Assigned(Speaker d) => Targets?.Contains(d)==true ?
        Sources.FirstOrDefault(x=>x.Device==d)?.Mask??3 : 0;
    public void Assign(Speaker d,int value){
        if(value is <0 or >3 || !MiPlay.Local(d.Id) || !d.Castable)throw new ArgumentException(nameof(value));
        var items=Targets??[];
        if(value!=0 && !items.Contains(d) && items.Count>=MiPlay.Capacity)
            throw new InvalidOperationException(Words.Get("Capacity"));
        Select(value==0?items.Where(s=>s.Id!=d.Id):items.Append(d));
        Sources.RemoveAll(s=>s.Device.Id==d.Id);
        if(value is 1 or 2)Sources.Add(new(d,value));
    }
    // Replace every reference together. Do not write volume or timing commands
    // on a label-only change, including the first upgrade of a legacy entry.
    public void Rebind(Speaker before,Speaker after)
    {
        if(before==after)return;
        if(Targets!=null)for(int i=0;i<Targets.Count;i++)
            if(Targets[i].Matches(before))Targets[i]=after;
        if(Target?.Matches(before)==true)Target=after;
        for(int i=0;i<Sources.Count;i++)
            if(Sources[i].Device.Matches(before))Sources[i]=Sources[i] with {Device=after};
        for(int i=0;i<Volumes.Count;i++)
            if(Volumes[i].Device.Matches(before))Volumes[i]=Volumes[i] with {Device=after};
        for(int i=0;i<Corrections.Count;i++)
            if(Corrections[i].Device.Matches(before))Corrections[i]=Corrections[i] with {Device=after};
        if(before.Id!=after.Id && GroupOrigin?.Rooms.Remove(before.Id,out var level)==true)
            GroupOrigin.Rooms[after.Id]=level;
    }
    public void MoveSources(Speaker before,Speaker after){
        var chosen=Sources.FindIndex(s=>s.Device==before);
        if(chosen>=0)Sources[chosen]=new(after,Sources[chosen].Mask);
    }
    public string Language {get;set;}="system";
    public bool Protect {get;set;}=true;
    public int Threshold {get;set;}=60;
    public int? Master {get;set;}
    public Balance? GroupOrigin {get;set;}
    public LinkSettings Link {get;set;}=new();
    public List<RoomLevel> Volumes {get;set;}=new();
    public int? SavedLevel(Speaker s)=>Volumes.FirstOrDefault(x=>x.Device.Matches(s))?.Volume;
    public void SaveLevel(Speaker s,int v)
    {
        Volumes.RemoveAll(x=>x.Device.Id==s.Id);
        Volumes.Add(new(s,Math.Clamp(v,0,100)));
    }
    public List<RoomDelay> Corrections {get;set;}=new();
    public int Trim(Speaker s) => Math.Clamp(Corrections.FirstOrDefault(c=>c.Device.Matches(s))?.Ms??0,50-Delay,5000-Delay);
    public void SetTrim(Speaker s,int value)
    {
        Corrections.RemoveAll(c=>c.Device.Id==s.Id);
        if(value!=0) Corrections.Add(new(s,Math.Clamp(value,50-Delay,5000-Delay)));
    }
    public void Select(IEnumerable<Speaker> speakers)
    {
        Targets=speakers.Where(s=>s!=null && s.Castable && MiPlay.Local(s.Id)).DistinctBy(s=>s.Id).Take(MiPlay.Capacity).ToList();
        Target=Targets.FirstOrDefault();
        Sources=(Sources??[]).Where(s=>s!=null && s.Mask is 1 or 2 && Targets.Contains(s.Device))
            .DistinctBy(s=>s.Device.Id).ToList();
    }
    public int Delay {get;set;}=400;
    public CapturePreference Capture {get;set;}=CapturePreference.Automatic;
    public bool CloseToTray {get;set;}=true;
    public bool AutoWindowsUpdates {get;set;}=true;
    public DateTimeOffset? LastWindowsCheckUtc {get;set;}
    public string? AvailableWindowsVersion {get;set;}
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
            if(o.Language is not ("zh-CN" or "en"))o.Language="system";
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
    public void RouteForHandoff(Endpoint cable,Endpoint? observed) {
        using var device=Devices.Open(cable.Id);
        if(!cable.IsCable || !Devices.Describe(device).IsCable)
            throw new InvalidOperationException(Words.Get("NoCable"));
        var media=Devices.OutputId();
        var console=Devices.OutputId(Role.Console);
        bool Local(string? id) {
            if(id==null || id==cable.Id)return false;
            if(observed?.Id==id)return !observed.IsCable;
            using var other=Devices.Open(id);
            return !Devices.Describe(other).IsCable;
        }
        bool keep=Local(media);
        if(keep)Previous=media;
        if(console==media?keep:Local(console))PreviousConsole=console;
        Routed=true;
        Save();
        if(console!=cable.Id)Devices.SetDefault(cable.Id,Role.Console);
        if(media!=cable.Id)Devices.SetDefault(cable.Id,Role.Multimedia);
    }
    public void Route(Endpoint cable)
    {
        if(!cable.IsCable) throw new InvalidOperationException(Words.Get("NoCable"));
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
