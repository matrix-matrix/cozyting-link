using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    // Like the tray, allow independent PC control when there is no companion.
    // A connected peer with an incomplete handshake must not be treated as idle.
    OutputChoice? BadgeState(bool phone) {
        if(OutputBusy || phoneRequest!=0)return null;
        if(link.Online)return OutputNow;
        if(phone)return null;
        return session==null?OutputChoice.Local:OutputChoice.Computer;
    }

    internal ContextMenuStrip SourceMenu(bool phone) {
        var popup=new ContextMenuStrip { Font=Face(9.5f),ShowImageMargin=false,ShowCheckMargin=true };
        bool linked=link.Online;
        if(BadgeState(phone) is not OutputChoice before) {
            popup.Items.Add(new ToolStripMenuItem(Words.Get(!linked && phone?"ConnectPaired":"Syncing")){Enabled=false});
            return popup;
        }
        var source=Words.Get(phone?"Phone":"Pc");
        foreach(bool send in new[]{true,false}) {
            var choice=RoutePolicy.ForSource(before,phone,send);
            bool current=choice==before;
            var item=new ToolStripMenuItem(Words.Get(send?"SourceToSpeaker":current?"SourceLocal":"SourceStop",source)){
                Name=send?"SourceCast":"SourceLocal",Checked=current,
                Enabled=!current && (linked?AllowOutput(choice):!send || cast.Enabled)
            };
            item.Click+=async(_,_)=>{
                // A menu left open across a handoff cannot undo a newer change.
                if(linked!=link.Online || BadgeState(phone)!=before)return;
                if(linked)await ChooseOutput(choice);
                else if(!phone){
                    if(send && cast.Enabled)await Connect();
                    else if(!send && session!=null)await Disconnect();
                }
            };
            popup.Items.Add(item);
        }
        return popup;
    }

    void ShowSourceMenu(RouteBadge badge,bool phone) {
        var popup=SourceMenu(phone);
        DisposeAfterDispatch(popup);
        popup.Show(badge,new Point(0,badge.Height+2));
    }

    void DisposeAfterDispatch(ContextMenuStrip popup) {
        popup.Closed+=(_,_)=>{
            // WinForms closes the popup before it delivers the item click.
            if(!IsDisposed && IsHandleCreated)BeginInvoke((Action)popup.Dispose);
            else popup.Dispose();
        };
    }
}
