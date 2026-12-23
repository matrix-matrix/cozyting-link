using System.Text.Json.Nodes;

namespace CozyTing;

internal static class LinkedRoutes {
    internal static string? Failure(string code) => code switch {
        "control" => "请先允许双向遥控",
        "mix" => "请允许接收手机声音并退出独占",
        "changed" => "播放状态已变化，请重新选择",
        "paused" => "请先恢复手机投送",
        "busy" => "手机正在切换，请稍后重试",
        "projection" => "兼容模式需在手机上确认共享",
        "rooms" => "手机未找到所选音箱，请在手机上刷新",
        "setup" => "请检查手机无感配对、无线调试和音源",
        "blocked" => "系统限制后台启动，请打开手机端重试",
        "timeout" => "手机未返回结果，请检查连接",
        "ok" or "starting" => null,
        _ => "手机未能启动，请检查音源和音箱"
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
        if (!Visible) tray.ShowBalloonTip(3200, "播放去向", text, ToolTipIcon.Info);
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
            ReportRoute("未能发送，请检查手机连接");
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
                if (!Online && Selected.Count > 0) await Discover(false);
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
