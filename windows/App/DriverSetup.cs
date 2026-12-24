using System.Diagnostics;
using System.IO.Compression;
using System.Security.Cryptography;
using Microsoft.Win32;
using NAudio.CoreAudioApi;

namespace CozyTing;

// Detection, endpoint preferences and installation provenance are independent.
// An existing VB-CABLE, a custom name or an already disabled port is never claimed.
internal sealed record DriverState(bool Registered, CablePort? Primary, CablePort? Extra, string? Owner,
    bool DeviceFound=false)
{
    internal bool Present=>Registered || DeviceFound || Primary!=null || Extra!=null;
    internal bool Managed=>Primary!=null && Owner==Primary.Id;
    internal bool Ready=>Primary?.State==DeviceState.Active;
    internal string Detail=>!Present?"可在这里安装原厂驱动，安装完成后再开始投送。":
        Primary==null?"未找到立体声输出，请检查设备或重启电脑。":
        $"{Primary.Description}  ·  {(Ready?"可用":"未启用")}    /    16 声道{(Extra==null?"未检测到":Extra.State==DeviceState.Active?"已启用":"已隐藏")}";
    internal bool OfferInstall(bool requested)=>requested && !Present;
    internal static string? OwnerAfter(DriverState before,DriverState after,bool launched) =>
        !before.Present && launched && after.Primary!=null ? after.Primary.Id : before.Owner;
}

internal static class DriverSetup
{
    const string Origin="InstalledCableEndpoint", Pending="CableSetupPending";
    internal const string ZipUrl="https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack46.zip";
    const string PackageHash="BC44E8974191A5A2427D6C979E2DAB08DBB09925F3F435DFA2F0BA3E45B6EB90";
    const string ToolHash="734C35DFA6D98F48782A451633CEB471166EC70D60482FD89A1123D0EE3C4F41";
    const string Tool="VBCABLE_Setup_x64.exe";
    internal static DriverState Inspect()
    {
        using var prefs=Registry.CurrentUser.OpenSubKey(Devices.Key);
        string? owner=prefs?.GetValue(Origin) as string;
        bool registered=false;
        foreach(string folder in new[]{@"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall",@"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall"}){
            using var root=Registry.LocalMachine.OpenSubKey(folder);
            if(root?.GetSubKeyNames().Any(n=>n.StartsWith("VB:VBCABLE {",StringComparison.OrdinalIgnoreCase))==true)registered=true;
        }
        var ports=Devices.CablePorts().Where(c=>c.Driver.Equals("VB-Audio Virtual Cable",StringComparison.OrdinalIgnoreCase)).ToArray();
        var main=ports.Where(c=>!c.IsCable16).ToArray();
        return new(registered,main.Length==1?main[0]:null,ports.FirstOrDefault(c=>c.IsCable16),owner,ports.Length>0);
    }
    static bool Trusted(string path)
    {
        if(!File.Exists(path) || !Path.GetFileName(path).Equals(Tool,StringComparison.OrdinalIgnoreCase))return false;
        using var bytes=File.OpenRead(path);
        return Convert.ToHexString(SHA256.HashData(bytes))==ToolHash;
    }
    // Verify the whole vendor archive before using any of its accompanying files.
    internal static string Unpack(byte[] bytes,string folder)
    {
        if(Convert.ToHexString(SHA256.HashData(bytes))!=PackageHash)
            throw new InvalidDataException("原厂压缩包校验不通过，已停止。请检查窝爱听·Link更新。");
        using var stream=new MemoryStream(bytes,false);
        ZipFile.ExtractToDirectory(stream,folder);
        var tool=Path.Combine(folder,Tool);
        if(!Trusted(tool))throw new InvalidDataException("原厂工具校验不通过。");
        return tool;
    }
    internal static async Task<byte[]> Fetch(Action? retry=null,CancellationToken cancel=default)
    {
        using var http=new HttpClient(new HttpClientHandler{AllowAutoRedirect=false}){
            Timeout=TimeSpan.FromSeconds(35),MaxResponseContentBufferSize=8*1024*1024
        };
        return await FetchWithRetry(()=>http.GetByteArrayAsync(ZipUrl,cancel),retry,cancel);
    }

    internal static async Task<byte[]> FetchWithRetry(Func<Task<byte[]>> fetch,Action? retry,CancellationToken cancel)
    {
        try{return await fetch();}
        catch(Exception ex) when(!cancel.IsCancellationRequested &&
            (ex is TaskCanceledException || ex is HttpRequestException err &&
             (err.StatusCode is null || (int)err.StatusCode>=500))){
            retry?.Invoke();
            await Task.Delay(600,cancel);
            return await fetch();
        }
    }

    // Wait for the interactive original vendor UI. No silent driver changes.
    internal static bool RunVendor(IWin32Window? owner,bool remove)
    {
        string? temp=null;
        bool launched=false;
        using var prompt=new Form{Text="VB-CABLE  ·  窝爱听·Link",Font=Theme.Face(),
            FormBorderStyle=FormBorderStyle.FixedDialog,StartPosition=FormStartPosition.CenterScreen,
            AutoScaleDimensions=new SizeF(96,96),AutoScaleMode=AutoScaleMode.Dpi,
            ControlBox=false,ClientSize=new Size(490,138)};
        var status=new Label{Text="正在从 VB-Audio 官网下载并校验原厂安装包…",
            Dock=DockStyle.Fill,TextAlign=ContentAlignment.MiddleCenter,Padding=new Padding(15)};
        prompt.Controls.Add(status);
        using var cancel=new CancellationTokenSource();
        var stop=new Button{Text="取消下载",Dock=DockStyle.Bottom,Height=34};
        stop.Click+=(_,_)=>cancel.Cancel();
        prompt.Controls.Add(stop);
        prompt.Shown+=async(_,_)=>{
            try{
                string path=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"VB","CABLE",Tool);
                if(!remove || !Trusted(path)){
                    byte[] bytes=await Fetch(()=>status.Text="网络连接中断，正在重试下载…",cancel.Token);
                    cancel.Token.ThrowIfCancellationRequested();
                    temp=Directory.CreateTempSubdirectory("CozyTing-Cable-").FullName;
                    path=Unpack(bytes,temp);
                }
                stop.Visible=false;
                if(!remove && Inspect().Present){
                    MessageBox.Show(prompt,"已检测到 VB-CABLE，跳过重复安装。","驱动检查");
                    return;
                }
                status.Text=remove?"请在原厂窗口点击 Remove Driver。\n确认其他程序不再需要使用此声卡。":
                    "请在原厂窗口点击 Install Driver。\n建议先完成窝爱听·Link安装，再按原厂提示重启。";
                status.Refresh();
                using var child=Process.Start(new ProcessStartInfo(path){
                    UseShellExecute=true,Verb="runas",WorkingDirectory=Path.GetDirectoryName(path)!
                })??throw new IOException("无法启动原厂工具。");
                await child.WaitForExitAsync();
                launched=true;
            }catch(System.ComponentModel.Win32Exception ex) when(ex.NativeErrorCode==1223){}
            catch(OperationCanceledException) when(cancel.IsCancellationRequested){}
            catch(Exception ex){MessageBox.Show(prompt,ex.Message+"\n可稍后在「设置 → 高级设置」重试。","原厂工具未完成");}
            finally{
                if(temp!=null){
                    // Only the fresh per-run directory created above, never a supplied path.
                    try{Directory.Delete(temp,true);}catch(IOException){}catch(UnauthorizedAccessException){}
                }
                prompt.Close();
            }
        };
        if(owner==null)prompt.ShowDialog();else prompt.ShowDialog(owner);
        return launched;
    }

    static bool Configure(DriverState s,bool rename,bool hide) =>
        Apply(s,rename,hide,Devices.RenameCable,Devices.ConfigureCable16);
    internal static bool Apply(DriverState s,bool rename,bool hide,
        Func<bool,bool> setName,Func<bool,bool> setHidden)
    {
        if(!s.Present)return true;
        bool ok=true;
        // setName(true) only undoes a name previously recorded by Link.
        if(!rename)ok=setName(true);
        else if(s.Primary?.Description==Devices.OriginalName)
            ok=s.Ready && setName(false);
        return setHidden(hide) && ok;
    }
    internal static bool Install(IWin32Window? owner,bool install,bool rename,bool hide)
    {
        var before=Inspect();
        var after=before;
        if(before.OfferInstall(install)){
            if(!RunVendor(owner,false))return false;
            for(int i=0;i<20;i++){
                after=Inspect();
                if(after.Ready && after.Extra!=null)break;
                Thread.Sleep(250);
            }
            if(!after.Present)return false;
            using var record=Registry.CurrentUser.CreateSubKey(Devices.Key);
            var id=DriverState.OwnerAfter(before,after,true);
            if(!string.IsNullOrEmpty(id))record.SetValue(Origin,id);
            // Some versions only enumerate their audio devices after a reboot.
            if(!after.Ready || after.Extra==null){
                record.SetValue(Pending,(rename?1:0)|(hide?2:0)|4);
                record.SetValue("CableSetupTime",DateTime.UtcNow.Ticks,RegistryValueKind.QWord);
            }
        }
        return Configure(after,rename,hide);
    }

    internal static void CompletePending()
    {
        using var key=Registry.CurrentUser.OpenSubKey(Devices.Key,true);
        if(key?.GetValue(Pending) is not int task)return;
        if(key.GetValue("CableSetupTime") is long time && DateTime.UtcNow.Ticks-time<TimeSpan.FromDays(7).Ticks){
            var state=Inspect();
            if(!state.Ready)return;
            // If the driver changed in the meantime, never act on its replacement.
            if(state.Owner!=null && !state.Managed)return;
            if(!Configure(state,(task&1)!=0,(task&2)!=0))return;
            if((task&2)!=0 && state.Extra==null)return;
        }
        key.DeleteValue(Pending,false);key.DeleteValue("CableSetupTime",false);
    }

    internal static void Repair(IWin32Window owner)
    {
        if(MessageBox.Show(owner,"将原名为 CABLE Input 的设备改为「小米妙播」，并隐藏 CABLE In 16ch。其他软件也会看到此变化。已自定义的名称会保留。","修复声卡配置",MessageBoxButtons.OKCancel)!=DialogResult.OK)return;
        bool ok=Install(owner,false,true,true);
        MessageBox.Show(owner,ok?"已检查声卡名称和 16 声道设备。":"配置未全部完成，请检查 Windows 声音设置。","虚拟声卡");
    }

    internal static void OfferRemoval(IWin32Window? owner,bool uninstall)
    {
        var state=Inspect();
        if(!state.Present)return;
        string source=state.Managed?"此驱动由窝爱听·Link引导安装。":"此驱动原已存在或归属未确认，建议保留。";
        string question=uninstall?"是否一并打开原厂工具卸载 VB-CABLE？":"要打开原厂工具移除 VB-CABLE 吗？";
        if(MessageBox.Show(owner,$"{source}\n\n{question}\n其他软件可能依赖该驱动。选择「否」将保留驱动。选择「是」后仍需在原厂窗口点击 Remove Driver。若本机缺少原厂工具，将从官网下载并校验。","共享虚拟声卡",MessageBoxButtons.YesNo,MessageBoxIcon.Question,MessageBoxDefaultButton.Button2)!=DialogResult.Yes)return;
        if(RunVendor(owner,true) && !Inspect().Present){
            using var key=Registry.CurrentUser.OpenSubKey(Devices.Key,true);
            foreach(string n in new[]{Origin,Pending,"CableSetupTime","RenamedEndpoint","HiddenCable16Endpoint"})key?.DeleteValue(n,false);
        }
    }
    internal static void Manage(IWin32Window owner)
    {
        if(Inspect().Present)OfferRemoval(owner,false);
        else if(MessageBox.Show(owner,"从 VB-Audio 官网下载并校验 VB-CABLE，打开原厂安装器？请在原厂窗口选择 Install Driver。安装后将自动改名并隐藏 16 声道设备，可能需要重启。","安装虚拟声卡",MessageBoxButtons.OKCancel)==DialogResult.OK){
            if(!Install(owner,true,true,true))MessageBox.Show(owner,"安装或配置未完成。可以使用系统回环，或重启后再检查声卡。","虚拟声卡");
        }
    }
}
