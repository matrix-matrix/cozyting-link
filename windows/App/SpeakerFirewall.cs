using Microsoft.Win32;
using System.Security.Principal;

namespace CozyTing;

// Check only the two inbound rules created by our own Network.ps1. This is
// a coverage check, not a claim that every firewall will allow a connection.
internal static class SpeakerFirewall
{
    internal static string[] Missing(IEnumerable<string> ids,string executable,params string?[] rules)
    {
        var remaining=ids.Where(MiPlay.Local).Distinct().ToArray();
        HashSet<string> Allowed(string proto)
        {
            var addresses=new HashSet<string>();
            foreach(string? rule in rules){
                if(rule==null)continue;
                var fields=rule.Split('|').ToHashSet(StringComparer.OrdinalIgnoreCase);
                if(!fields.IsSupersetOf(["Dir=In","Action=Allow","Active=TRUE","Profile=Private",
                    "App="+executable,"Protocol="+proto]))continue;
                foreach(var value in fields.Where(f=>f.StartsWith("RA4=",StringComparison.OrdinalIgnoreCase)))
                    addresses.Add(value[4..]);
            }
            return addresses;
        }
        var both=Allowed("6");both.IntersectWith(Allowed("17"));
        return remaining.Where(id=>!both.Contains(id)).ToArray();
    }

    internal static string[] Check(IEnumerable<Speaker> rooms)
    {
#if GROUP_TEST
        return [];
#else
        try{
            using var user=WindowsIdentity.GetCurrent();
            if(user.User==null || Environment.ProcessPath is not string app)return [];
            using var key=Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Services\SharedAccess\Parameters\FirewallPolicy\FirewallRules");
            if(key==null)return [];
            string prefix="CozyTing.Windows."+user.User.Value+".";
            return Missing(rooms.Select(d=>d.Id),app,key.GetValue(prefix+"TCP") as string,
                key.GetValue(prefix+"UDP") as string);
        }catch(System.Security.SecurityException){return [];}
        catch(UnauthorizedAccessException){return [];}
        catch(IOException){return [];}
#endif
    }
}

internal sealed partial class MainForm
{
    readonly HashSet<string> askedRules=new();
    bool networkPrompt;
    int roomChange;

    async Task CheckNewRooms()
    {
        int change=++roomChange;
        await Task.Delay(700);
        if(change!=roomChange || IsDisposed || closing || testing || busy || scanning || networkPrompt ||
           !Online || session==null && Phone.Yes("direct"))return;
        var selected=Available;
        var ids=SpeakerFirewall.Check(selected).Where(id=>!askedRules.Contains(id)).ToArray();
        if(ids.Length==0)return;
        var prior=session;
        if(!await UpdateFirewall(selected,ids) || closing || prior==null || prior!=session)return;

        // Reopen only missing rooms. Do not tear down the healthy players.
        foreach(string id in ids){
            if(closing || prior!=session || !joined.Contains(id) || reports.GetValueOrDefault(id)?.Streaming==true)continue;
            try{
                prior.Leave(id);
                health.Remove(id);reports.Remove(id);applied.Remove(id);
                await Task.Delay(500);
                if(!closing && session==prior && joined.Contains(id) && Selected.Any(d=>d.Id==id))
                    prior.Join(id);
            }catch(Exception ex){if(session==prior)failed=Nice(ex);}
        }
        if(!closing && !IsDisposed)UpdateUi();
    }

    async Task<bool> UpdateFirewall(Speaker[] members,string[] missing)
    {
        if(networkPrompt || members.Length==0)return false;
        networkPrompt=true;
        try{
            string details=string.Join("\n",members.Select(d=>$"{d}（{d.Id}）"+(missing.Contains(d.Id)?"  ·  待放行":"")));
            string reason=missing.Length==0?"更新音箱连接规则？":$"有 {missing.Length} 台音箱不在窝爱听·Link的防火墙放行列表中，可能无法连接。";
            if(!Visible) ShowApp();
            askedRules.UnionWith(missing);
            if(MessageBox.Show(this,$"{reason}\n\n{details}\n\n只允许以上设备在专用网络连接本程序，替换本程序原有的音箱列表。确认后需要 Windows 管理员授权。取消可保留现有规则。",
                "音箱连接  ·  窝爱听·Link",MessageBoxButtons.OKCancel,MessageBoxIcon.Information)!=DialogResult.OK)return false;
            if(closing || !members.Select(d=>d.Id).ToHashSet().SetEquals(Available.Select(d=>d.Id)))return false;
            bool ok=await Task.Run(()=>Maintenance.Network(string.Join(",",members.Select(d=>d.Id))));
            if(ok)askedRules.Clear();
            failed=ok?null:"未完成放行，可在设置 → 高级设置中修复音箱连接。";
            return ok;
        }catch(Exception ex){failed=Nice(ex);return false;}
        finally{networkPrompt=false;}
    }
}
