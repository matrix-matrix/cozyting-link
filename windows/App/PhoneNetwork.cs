using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;

namespace CozyTing;

internal static class PhoneNetwork
{
    // Query only the selected adapter. Never change the network category.
    internal static async Task<string?> Profile(IPAddress local){
        try{
            var nic=NetworkInterface.GetAllNetworkInterfaces()
                .FirstOrDefault(n=>n.GetIPProperties().UnicastAddresses.Any(a=>a.Address.Equals(local)));
            var index=nic?.GetIPProperties().GetIPv4Properties()?.Index;
            if(index is not >0)return null;
            var start=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"WindowsPowerShell\v1.0\powershell.exe")){
                UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,RedirectStandardError=true
            };
            start.ArgumentList.Add("-NoProfile");start.ArgumentList.Add("-NonInteractive");
            start.ArgumentList.Add("-Command");
            start.ArgumentList.Add($"Get-NetConnectionProfile -InterfaceIndex {index.Value} -ErrorAction Stop | ForEach-Object {{ $_.NetworkCategory.ToString() }}");
            using var check=Process.Start(start);
            if(check==null)return null;
            using var deadline=new CancellationTokenSource(4500);
            try{
                var output=check.StandardOutput.ReadToEndAsync(deadline.Token);
                var error=check.StandardError.ReadToEndAsync(deadline.Token);
                await check.WaitForExitAsync(deadline.Token);
                await error;
                return check.ExitCode==0?(await output).Trim() switch {
                    "Private"=>"Private","Public"=>"Public","DomainAuthenticated"=>"DomainAuthenticated",_=>null
                }:null;
            }catch(OperationCanceledException){if(!check.HasExited)check.Kill();return null;}
        }catch(Exception){return null;}
    }

    internal static string? Warning(string? category)=>category switch {
        "Public"=>"当前连接使用公用网络。窝爱听·Link只为专用网络添加手机连接规则。请在可信的家庭网络中检查 Windows 的网络配置文件后重试。",
        "DomainAuthenticated"=>"当前连接由组织管理。窝爱听·Link的回连规则仅对专用网络生效，请联系网络管理员或使用家庭网络。",
        _=>null
    };
}
