using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace CozyTing;

// Descriptive metadata, sent inside the existing authenticated session. It
// grants no controls and never changes the negotiated wire or audio protocol.
internal sealed class PeerCompatibility
{
    public static string LocalVersion => typeof(LinkServer).Assembly.GetName().Version!.ToString(3);
    public static string[] Advertised => ["castMute","repairAudio","syncTargets"];
    public string Version { get; }
    public string? HintKey => hint;
    volatile string? hint;
    bool inspectLegacy;

    internal PeerCompatibility(JsonObject login)
    {
        var value=login.Text("appVersion");
        Version=value.Length<=64 && Regex.IsMatch(value,
            @"\A(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?\z") ? value : "";
        inspectLegacy=!login.ContainsKey("features") && !login.ContainsKey("appVersion");
        if(login["features"] is not JsonArray items || items.Count>64)return;
        var declared=new HashSet<string>(StringComparer.Ordinal);
        foreach(var feature in items){
            if(feature is not JsonValue n || !n.TryGetValue<string>(out var name) ||
                !Regex.IsMatch(name,@"\A[A-Za-z][A-Za-z0-9._-]{0,63}\z"))return;
            declared.Add(name);
        }
        hint=Advertised.Where(f=>!declared.Contains(f)).ToArray() switch{
            [] => null,
            ["castMute"] => "PeerMute",
            ["repairAudio"] => "PeerRepair",
            ["syncTargets"] => "PeerSync",
            _ => "PeerMultiple"
        };
    }

    public void Observe(JsonObject state)
    {
        // Older phones don't advertise a feature list. Missing volume, disabled
        // control or an idle session aren't evidence of an outdated client.
        if(!inspectLegacy || state.Text("op")!="state" || !state.Yes("direct") || !state.Yes("control") ||
            state["rooms"] is not JsonArray || state.Number("master",-1)<0 || state.Number("delay",-1)<0)return;
        inspectLegacy=false;
        if(!state.ContainsKey("castMuted") && !state.ContainsKey("muteSession"))
            hint="PeerMute";
    }
}
