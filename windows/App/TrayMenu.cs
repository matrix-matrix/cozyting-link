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
    internal static readonly string[] TrayLines=[
        "双端投送　　手机和电脑同时投到音箱",
        "仅电脑投送　手机本地播放",
        "仅手机投送　电脑本地播放",
        "各自本地　　停止音箱投送"
    ];
    void BuildTrayMenu()
    {
        menu.Font=Face(9.5f);
        menu.Items.Add("打开窝爱听·Link",null,(_,_)=>ShowApp());
        menu.Items.Add(new ToolStripSeparator());
        foreach(OutputChoice routeChoice in Enum.GetValues<OutputChoice>()){
            var item=new ToolStripMenuItem(TrayLines[(int)routeChoice]){Tag=routeChoice};
            item.Click+=async(_,_)=>await ChooseOutput(routeChoice);
            menu.Items.Add(item);
        }
        foreach(bool toSpeaker in new[]{true,false}){
            var item=new ToolStripMenuItem(toSpeaker?"电脑投送":"电脑本地"){Tag=toSpeaker};
            item.Click+=async(_,_)=>{
                if(link.Online || OutputBusy || toSpeaker==(session!=null))return;
                if(toSpeaker) await Connect(); else await Disconnect();
            };
            menu.Items.Add(item);
        }
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("设置…",null,(_,_)=>OpenPreferences());
        menu.Items.Add("检查更新…",null,(_,_)=>CheckWindowsUpdate());
        menu.Items.Add("退出窝爱听·Link",null,(_,_)=>ExitApp());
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
