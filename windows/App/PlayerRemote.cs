using System.Text.Json.Nodes;
using Windows.Media.Control;
using Player = Windows.Media.Control.GlobalSystemMediaTransportControlsSession;
using Status = Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus;

namespace CozyTing;

// The local app identity is never included in a Link packet. A serial guards
// commands issued from an older view of the media controls.
internal sealed class PlayerTarget
{
    public string State { get; private set; } = "";
    public int Serial { get; private set; }
    string last = "";

    public int Select(IReadOnlyList<(string app, string state)> candidates, string current) {
        static int Priority(string app, string state, string current, string last) => state switch {
            "playing" => app == current ? 6 : app == last ? 5 : 4,
            "paused" => app == last ? 3 : app == current ? 2 : 1,
            _ => 0
        };
        int best = -1, rank = 0;
        for (int i = 0; i < candidates.Count; i++) {
            var (app, state) = candidates[i];
            if (app.Length == 0 || app.Contains("BluetoothAudio", StringComparison.OrdinalIgnoreCase)
                || app.Contains("A2DP", StringComparison.OrdinalIgnoreCase)) continue;
            int score = Priority(app, state, current, last);
            if (score > rank) { rank = score; best = i; }
        }
        string id = best < 0 ? "" : candidates[best].app;
        if (id != last) Serial = Serial == int.MaxValue ? 1 : Serial + 1;
        last = id;
        State = best < 0 ? "idle" : candidates[best].state;
        return best;
    }

    public string Action(string key, int expected) {
        if (last == "" || (expected != 0 && expected != Serial)) return "";
        return key switch {
            "prev" or "next" => key,
            "toggle" => State == "playing" ? "pause" : "play",
            "play" when State == "paused" => key,
            "pause" when State == "playing" => key,
            _ => ""
        };
    }
}

internal sealed partial class MainForm
{
    readonly PlayerTarget pcPlayer = new();
    bool readingMedia, sendingMedia;
    long nextMediaRead;

    // Independent of the cast. This row also controls the PC when the
    // phone casts directly or both outputs are local.
    Player? ReadPlayer(GlobalSystemMediaTransportControlsSessionManager manager) {
        var candidates = new List<(string,string)>();
        var sessions = new List<Player>();
        string current = manager.GetCurrentSession()?.SourceAppUserModelId ?? "";
        foreach (var player in manager.GetSessions()) {
            try {
                string state = player.GetPlaybackInfo()?.PlaybackStatus switch {
                    Status.Playing => "playing",
                    Status.Paused => "paused",
                    _ => ""
                };
                if (state == "") continue;
                candidates.Add((player.SourceAppUserModelId, state));
                sessions.Add(player);
            } catch { /* A player closed during enumeration. */ }
        }
        int index = pcPlayer.Select(candidates,current);
        return index < 0 ? null : sessions[index];
    }

    bool RemoteMediaAllowed => !closing && !testing && link.Online && config.Link.Control;
    async void PreviewPlayer() {
        if (!RemoteMediaAllowed) {
            pcPlayer.Select([], "");
            if (session == null) trackManager = null;
            return;
        }
        if (readingMedia || sendingMedia || Environment.TickCount64 < nextMediaRead) return;
        readingMedia = true;
        var previous = (pcPlayer.State, pcPlayer.Serial);
        try {
            var manager = await OpenTrackManager();
            if (manager != null && RemoteMediaAllowed) ReadPlayer(manager);
        } catch {
            pcPlayer.Select([], "");
            trackManager = null;
        } finally {
            nextMediaRead = Environment.TickCount64 + 480;
            readingMedia = false;
        }
        if (RemoteMediaAllowed && previous != (pcPlayer.State, pcPlayer.Serial)) Share();
    }

    async Task SendPlayerKey(JsonObject msg) {
        if (!RemoteMediaAllowed || sendingMedia) return;
        sendingMedia = true;
        try {
            var manager = await OpenTrackManager();
            if (!RemoteMediaAllowed || manager == null) return;
            var player = ReadPlayer(manager);
            if (player == null) return;
            var action = pcPlayer.Action(msg.Text("key"), msg.Number("mediaSerial"));
            var op = action switch {
                "play" => player.TryPlayAsync(),
                "pause" => player.TryPauseAsync(),
                "prev" => player.TrySkipPreviousAsync(),
                "next" => player.TrySkipNextAsync(),
                _ => null
            };
            if (op != null && await op.AsTask().WaitAsync(TimeSpan.FromMilliseconds(1000)) && RemoteMediaAllowed)
                TrackRemoteOperation("pc");
        } catch {
            // Never substitute a global toggle after a timeout or session switch.
            trackManager = null;
        } finally {
            sendingMedia = false;
            nextMediaRead = 0;
        }
    }
}
