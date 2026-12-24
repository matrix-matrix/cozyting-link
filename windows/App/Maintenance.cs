using System.Diagnostics;
using Microsoft.Win32;

namespace CozyTing;

internal static class Maintenance
{
    public static bool Network(string? ip,bool phone=false)
    {
        if(ip!=null) ip=string.Join(",",MiPlay.Members(ip.Split(',')));
        var p=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"WindowsPowerShell\v1.0\powershell.exe")){
            UseShellExecute=true, Verb="runas", WindowStyle=ProcessWindowStyle.Hidden,
            WorkingDirectory=AppContext.BaseDirectory
        };
        p.ArgumentList.Add("-NoProfile");
        p.ArgumentList.Add("-NonInteractive");
        p.ArgumentList.Add("-File");
        p.ArgumentList.Add(Path.Combine(AppContext.BaseDirectory,"Network.ps1"));
        if(ip==null) p.ArgumentList.Add(phone?"-RemovePhone":"-Cleanup");
        else{ p.ArgumentList.Add(phone?"-Phone":"-Speaker");p.ArgumentList.Add(ip); }
        using var task=Process.Start(p)!;
        task.WaitForExit();
        return task.ExitCode==0;
    }

    static bool HasRules()
    {
        using var k=Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Services\SharedAccess\Parameters\FirewallPolicy\FirewallRules");
        if(k==null) return false;
        string app="|App="+Environment.ProcessPath+"|";
        return k.GetValueNames().Any(name=>(name.StartsWith("CozyTing.Windows.") || name.Contains("Query User",StringComparison.OrdinalIgnoreCase))
            && k.GetValue(name) is string text && text.Contains(app,StringComparison.OrdinalIgnoreCase));
    }

    public static void Uninstall()
    {
        try {
            if(HasRules()) {
                var yes=MessageBox.Show("要一并清理此程序的 Windows 防火墙规则吗？需要确认一次管理员请求。","窝爱听·Link卸载",MessageBoxButtons.YesNo,MessageBoxIcon.Question);
                if(yes==DialogResult.Yes && !Network(null)) MessageBox.Show("网络规则未清理，请在高级防火墙中检查 CozyTing 的规则。");
            }
        } catch { MessageBox.Show("网络规则可能保留，请在高级防火墙中检查 CozyTing 的规则。"); }
        try { DriverSetup.OfferRemoval(null,true); }
        catch { MessageBox.Show("已保留 VB-CABLE。可在 Windows「已安装的应用」中单独卸载。"); }
    }
}
