namespace CozyTing;

// A source is local until its sender actually starts. Don't report the requested
// destination as the current one while either endpoint is handing over.
internal enum OutputChoice { Both, Computer, Phone, Local }
internal enum RouteStep { None, InviteMix, InvitePhone, HandBack, YieldComputer,
    StartComputer, DropPhone, StopPhone, StopComputer, StopBoth }

internal static class RoutePolicy {
    public static OutputChoice? Current(bool direct, bool relay, bool active, bool feeding) {
        if (feeding || relay) return active && feeding && relay && !direct ? OutputChoice.Both : null;
        if (direct && active) return null;
        if (direct) return OutputChoice.Phone;
        return active ? OutputChoice.Computer : OutputChoice.Local;
    }

    // Keep the other input on its current route. No acoustic volume or
    // player state is involved in switching the destination of one source.
    public static OutputChoice ForSource(OutputChoice from, bool phone, bool cast) {
        bool onPc=phone ? from is OutputChoice.Computer or OutputChoice.Both : cast;
        bool onPhone=phone ? cast : from is OutputChoice.Phone or OutputChoice.Both;
        return onPhone ? (onPc ? OutputChoice.Both : OutputChoice.Phone)
                       : (onPc ? OutputChoice.Computer : OutputChoice.Local);
    }

    public static RouteStep Next(OutputChoice from, OutputChoice goal) => (from,goal) switch {
        _ when from==goal => RouteStep.None,
        (_,OutputChoice.Both) => RouteStep.InviteMix,
        (OutputChoice.Both,OutputChoice.Phone) => RouteStep.HandBack,
        (_,OutputChoice.Phone) => RouteStep.InvitePhone,
        (OutputChoice.Phone,OutputChoice.Computer) => RouteStep.YieldComputer,
        (OutputChoice.Both,OutputChoice.Computer) => RouteStep.DropPhone,
        (_,OutputChoice.Computer) => RouteStep.StartComputer,
        (OutputChoice.Both,OutputChoice.Local) => RouteStep.StopBoth,
        (OutputChoice.Phone,OutputChoice.Local) => RouteStep.StopPhone,
        (OutputChoice.Computer,OutputChoice.Local) => RouteStep.StopComputer,
        _ => RouteStep.None
    };

    public static bool StopOnLeave(string next, bool canControl, bool startedForPhone, bool feeding, bool quiet) =>
        feeding && (next=="local" && canControl || next!="pc" && startedForPhone && quiet);
}

internal sealed partial class MainForm {
    OutputChoice? requestedOutput;
    long outputDeadline;
    internal OutputChoice? OutputNow => link.Online && Phone!=null ?
        (BtLive && session!=null ? OutputChoice.Both :
        RoutePolicy.Current(Phone.Yes("direct"),Phone.Yes("relay"),session!=null && !testing,feeding)) : null;
    internal bool OutputBusy => TransferBusy || btChanging || busy || scanning || checkingGroup || testing || closing || pendingJoin || awaitingYield || suspending;
    internal bool AllowOutput(OutputChoice value) {
        if (!link.Online || Phone==null || OutputBusy || OutputNow==null || phoneRequest!=0) return false;
        if (value==OutputNow) return true;
        var action=RoutePolicy.Next(OutputNow.Value,value);
        return action switch {
            RouteStep.InviteMix => config.Link.Control && config.Link.Accept &&
                config.Link.Mode!=2 && Phone.Yes("control"),
            RouteStep.InvitePhone => Phone.Yes("routes") && Phone.Yes("control") && config.Link.Control,
            RouteStep.StartComputer or RouteStep.StopComputer => true,
            _ => Phone.Yes("control")
        };
    }
    internal string OutputHint {
        get {
            if(!link.Online || Phone==null) return Words.Get("ConnectPaired");
            if(checkingGroup)return Words.Get("CheckingGroup");
            if(btChanging || BtLive)return BtStatus;
            if(phoneRequest!=0) return phoneGoal==OutputChoice.Both?Words.Get("StartingMix"):Words.Get("StartingDirect");
            if(routeMessage!="" && Environment.TickCount64 < messageUntil) return routeMessage;
            if(OutputBusy || OutputNow==null) return Words.Get("Syncing");
            if(requestedOutput==OutputNow || Environment.TickCount64>outputDeadline) requestedOutput=null;
            if(requestedOutput!=null) return Words.Get("ConfirmRoute");
            if(!Phone.Yes("control") || !config.Link.Control) return Words.Get("TwoWay");
            if(config.Link.Mode==2 || !config.Link.Accept) return Words.Get("BothNeedsMix");
            return config.Virtual?Words.Get("LocalHint"):Words.Get("LoopHint");
        }
    }
    internal async Task ChooseOutput(OutputChoice choice) {
        if(!AllowOutput(choice) || OutputNow is not OutputChoice current)return;
        if(choice==current)return;
        if(Independent && ((choice is OutputChoice.Phone or OutputChoice.Both) && !Selected.Any(HasMobile) ||
           (choice is OutputChoice.Computer or OutputChoice.Both) && !Selected.Any(HasDesktop))){
            ReportRoute(Words.Get("SelectOnline"));return;
        }
        if(session==null && choice is OutputChoice.Computer or OutputChoice.Both){
            var ids=IntendedRooms();
            bool direct=current==OutputChoice.Phone;
            var group=await PrepareGroup(ids,true,direct);
            if(group==null || !AllowOutput(choice) || OutputNow!=current ||
                !ids.Order().SequenceEqual(IntendedRooms().Order()))return;
            if(direct && choice==OutputChoice.Computer){
                config.Select(group);config.Save();DisplayList();UpdateUi();
            }
        }
        if (BtLive || (choice==OutputChoice.Both && BtPreferred)) {
            if (choice==OutputChoice.Both && !BtBound) {
                ReportRoute(Words.Get("BtNeedPair"));
                ShowBluetooth();return;
            }
            await ChangeBluetoothRoute(choice);return;
        }
        if(relayWindow.Interrupted)relayWindow.Clear();
        var next=RoutePolicy.Next(current,choice);
        routeMessage="";
        requestedOutput=null;
        if(next is RouteStep.StartComputer or RouteStep.YieldComputer && !Online) {
            MessageBox.Show(this,Words.Get("SelectOnline"),Words.Get("PlaybackRoute"));return;
        }
        switch(next) {
            case RouteStep.InviteMix:
            case RouteStep.InvitePhone:
                if (Phone.Yes("directRoutes")) {
                    StartPhoneRoute(current, choice);
                    break;
                }
                // Older peers only handle invitations.
                if(link.Send(new{op=next==RouteStep.InviteMix?"invite":"askPhone"})){
                    requestedOutput=choice;outputDeadline=Environment.TickCount64+30000;
                    tray.ShowBalloonTip(3000,Words.Get("PlaybackRoute"),Words.Get("ConfirmOnPhone"),ToolTipIcon.Info);
                }
                break;
            case RouteStep.HandBack:
                await ReleaseHost(true);break;
            case RouteStep.YieldComputer:
                awaitingYield=link.Send(new{op="yield"});inviteExpiry=Environment.TickCount64+10000;
                break;
            case RouteStep.StartComputer:
                await Connect();break;
            case RouteStep.DropPhone:
                // Preserve the live PC session even if both sources are currently quiet.
                if(link.Send(new{op="stopPhone"})) {relayWindow.Clear();phoneStartedHost=false;feeding=false;}
                break;
            case RouteStep.StopBoth:
                if(link.Send(new{op="stopPhone"}))await ReleaseHost(false);
                break;
            case RouteStep.StopPhone:
                link.Send(new{op="stopPhone"});break;
            case RouteStep.StopComputer:
                await ReleaseHost(false);break;
        }
        Share();
    }
}
