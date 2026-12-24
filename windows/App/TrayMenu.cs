using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    PreferencesWindow? preferences;
    void OpenPreferences(int page=0)
    {
        ShowApp();
        if(preferences is null or {IsDisposed:true}) preferences=new(this);
        preferences.Navigate(page);
        if(!preferences.Visible) preferences.Show(this);
        preferences.Activate();
    }

    // The tray can switch routes without opening the settings window.
    internal static string[] TrayLines=>[
        Words.Get("TrayBoth"),
        Words.Get("TrayPc"),
        Words.Get("TrayPhone"),
        Words.Get("TrayLocal")
    ];
    void BuildTrayMenu()
    {
        menu.Font=Face(9.5f);
        menu.Items.Add(Words.Get("OpenApp"),null,(_,_)=>ShowApp());
        menu.Items.Add(new ToolStripSeparator());
        foreach(OutputChoice routeChoice in Enum.GetValues<OutputChoice>()){
            var item=new ToolStripMenuItem(TrayLines[(int)routeChoice]){Tag=routeChoice};
            item.Click+=async(_,_)=>await ChooseOutput(routeChoice);
            menu.Items.Add(item);
        }
        foreach(bool toSpeaker in new[]{true,false}){
            var item=new ToolStripMenuItem(toSpeaker?Words.Get("CastPc"):Words.Get("LocalPc")){Tag=toSpeaker};
            item.Click+=async(_,_)=>{
                if(link.Online || OutputBusy || toSpeaker==(session!=null))return;
                if(toSpeaker) await Connect(); else await Disconnect();
            };
            menu.Items.Add(item);
        }
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(Words.Get("TraySettings"),null,(_,_)=>OpenPreferences());
        menu.Items.Add(Words.Get("TrayUpdate"),null,(_,_)=>CheckWindowsUpdate()).Name="TrayWindowsUpdate";
        menu.Items.Add(Words.Get("Quit"),null,(_,_)=>ExitApp());
        menu.Opening+=(_,_)=>RefreshTray(link.Online);
    }
    void RefreshTray(bool linked)
    {
        foreach(var item in menu.Items.OfType<ToolStripMenuItem>()){
            if(item.Tag is OutputChoice dest){
                item.Available=linked;
                item.Checked=linked && OutputNow==dest;
                item.Enabled=linked && !item.Checked && AllowOutput(dest);
            }else if(item.Tag is bool send){
                item.Available=!linked;
                item.Checked=!testing && send==(session!=null);
                item.Enabled=!linked && !item.Checked && !OutputBusy && (!send || cast.Enabled);
            }
        }
    }
}
