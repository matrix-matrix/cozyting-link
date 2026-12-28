using System.Text.Json.Nodes;

namespace CozyTing;

internal static class LinkedRoutes {
    internal static string? Failure(string code) => code switch {
        "control" => Words.Get("NeedControl"),
        "mix" => Words.Get("NeedMix"),
        "changed" => Words.Get("ChangedRoute"),
        "paused" => Words.Get("ResumePhone"),
        "busy" => Words.Get("PhoneSwitching"),
        "projection" => Words.Get("ConfirmSharing"),
        "rooms" => Words.Get("PhoneMissingSpeakers"),
        "setup" => Words.Get("PhoneCaptureError"),
        "blocked" => Words.Get("ForegroundNeeded"),
        "timeout" => Words.Get("NoResponse"),
        "ok" or "starting" => null,
        _ => Words.Get("CheckMobile")
    };

    internal static bool CanRelease(int current, int incoming, OutputChoice? source,
        OutputChoice? goal, bool control, bool busy) =>
        current > 0 && incoming == current && source == OutputChoice.Computer &&
        goal == OutputChoice.Phone && control && !busy;
}

internal sealed partial class MainForm {
    int nextRequest, phoneRequest;
    OutputChoice? phoneSource, phoneGoal;
    bool releasedForPhone;
    long phoneDeadline, messageUntil;
    string routeMessage = "";

    void ClearRemote() {
        phoneRequest = 0;
        phoneSource = phoneGoal = null;
        releasedForPhone = false;
    }

    void ReportRoute(string text) {
        routeMessage = text;
        messageUntil = Environment.TickCount64 + 8000;
        linkView.RefreshState();
        if (!Visible) tray.ShowBalloonTip(3200, Words.Get("PlaybackRoute"), text, ToolTipIcon.Info);
    }

    // Only an explicit click on a direction button sends this command.
    // Startup, discovery and the existing invitation flow never start capture.
    void StartPhoneRoute(OutputChoice source, OutputChoice goal) {
        if (phoneRequest != 0) return;
        routeMessage = "";
        phoneRequest = ++nextRequest;
        phoneSource = source;
        phoneGoal = goal;
        phoneDeadline = Environment.TickCount64 + 27000;
        Share();
        if (!link.Send(new {op="choosePhone", request=phoneRequest, from=source.ToString(), to=goal.ToString()})) {
            ClearRemote();
            ReportRoute(Words.Get("SendError"));
        }
        linkView.RefreshState();
    }

    void RouteTick() {
        if (phoneRequest != 0 && Environment.TickCount64 >= phoneDeadline)
            _ = CompletePhoneRoute(phoneRequest, "timeout");
    }

    async Task CompletePhoneRoute(int id, string result) {
        if (id == 0 || id != phoneRequest || result == "starting") return;
        bool restore = releasedForPhone && result == "failed";
        ClearRemote();
        if (LinkedRoutes.Failure(result) is string error) {
            ReportRoute(error);
            if (restore) {
                // Wait for the phone to report release of the failed session.
                var expected = nextRequest;
                for (int i=0; i<16 && Phone.Yes("direct"); ++i) await Task.Delay(150);
                if (expected == nextRequest && link.Online && Phone != null && !Phone.Yes("direct") &&
                    !Phone.Yes("relay") && !OutputBusy && session == null && Online && config.Link.Control)
                    await Connect();
            }
        }
        linkView.RefreshState();
    }

    async Task SetComputerFromPhone(JsonObject msg) {
        var id = msg.Number("request");
        if (id <= 0 || msg["on"] is not JsonValue value || !value.TryGetValue<bool>(out bool on)) return;
        string result = "failed";
        try {
            if (!config.Link.Control) { result = "control"; return; }
            if (OutputBusy || phoneRequest != 0 || volumeDialog) { result = "busy"; return; }
            if (on && session == null) {
                if (Phone == null || Phone.Yes("direct") || Phone.Yes("relay")) { result = "busy"; return; }
                if (await PrepareGroup(IntendedRooms(),true,false)==null){ result="rooms";return; }
                if (!Online) { result = "rooms"; return; }
                if (!link.Online || !config.Link.Control || Phone == null || Phone.Yes("direct") ||
                    Phone.Yes("relay") || OutputBusy) { result = "busy"; return; }
                await Connect();
            } else if (!on && session != null) {
                if (feeding) { result = "busy"; return; }
                await Disconnect();
            }
            if ((session != null) == on) result = "ok";
        } finally {
            Share();
            link.Send(new {op="computerResult", request=id, result});
        }
    }
}
