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
        "Public"=>Words.Get("PublicNetwork"),
        "DomainAuthenticated"=>Words.Get("Managed"),
        _=>null
    };
}
