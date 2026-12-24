using System.Diagnostics;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    internal sealed class PreferencesWindow : Form
    {
        readonly MainForm app;
        readonly Settings prefs;
        readonly string[] tabs=["常规","音频","音量与保护","高级设置","关于"];
        readonly List<ActionButton> nav=[];
        readonly List<Card> pages=[];
        readonly List<RadioButton> modes=[];
        readonly Label audioStatus,driverStatus,portStatus,networkStatus;
        readonly ActionButton manage,repair,firewall;
        readonly Panel content;
        bool repairing;

        static CheckBox Option(Control parent,int y,string text,bool value,Action<bool> change)
        {
            var c=At(parent,new CheckBox{Text=text,Checked=value,Font=Face(10.3f,true),
                ForeColor=Primary,AutoSize=false,Cursor=Cursors.Hand},25,y,452,30);
            c.CheckedChanged+=(_,_)=>change(c.Checked);
            return c;
        }
        static Label Note(Control p,int y,string text,int height=33)
            =>TextAt(p,text,25,y,454,height,9.4f,false,Secondary);
        static void Rule(Control p,int y)=>At(p,new Panel{BackColor=Edge},25,y,452,1);
        static void Heading(Control p,int y,string name)=>TextAt(p,name,25,y,450,32,11,true,Primary);
        internal PreferencesWindow(MainForm main)
        {
            app=main;prefs=main.config;
            SuspendLayout();
            Icon=main.Icon;
            Text="设置  ·  窝爱听·Link";
            Font=Face();BackColor=Canvas;ShowInTaskbar=false;
            AutoScaleDimensions=new(96,96);AutoScaleMode=AutoScaleMode.Dpi;
            StartPosition=FormStartPosition.CenterParent;
            FormBorderStyle=FormBorderStyle.FixedSingle;
            MaximizeBox=MinimizeBox=false;
            ClientSize=new(714,482);
            AutoScroll=true;
            content=At(this,new Panel{BackColor=Canvas},0,0,714,482);
            TextAt(content,"设置",24,22,135,40,17,true,Primary);
            for(int i=0;i<tabs.Length;i++){
                int index=i;
                var button=Btn(content,tabs[i],18,82+51*i,143,41,10);
                button.Click+=(_,_)=>Navigate(index);
                nav.Add(button);
                var page=At(content,new Card{AccessibleName=tabs[i]},181,18,514,445);
                TextAt(page,tabs[i],24,16,456,40,14,true,Primary);
                pages.Add(page);
            }
            var close=Btn(content,"完成",18,419,143,41,10);
            close.Style(Blue,White,Blue);close.Click+=(_,_)=>Close();
            CancelButton=close;
            TextAt(content,"更改自动保存",23,377,148,28,9,false,Muted);
            var general=pages[0];
            Option(general,76,"登录 Windows 时启动",Program.LaunchOnLogin,on=>{
                try{Program.LaunchOnLogin=on;}catch(Exception ex){MessageBox.Show(this,ex.Message,"启动设置");}
            });
            Note(general,108,"自动启动时在系统托盘运行。");
            Rule(general,161);
            Option(general,186,"关闭主窗口后继续在托盘运行",prefs.CloseToTray,on=>{
                prefs.CloseToTray=on;prefs.Save();app.UpdateUi();
            });
            Note(general,218,"关闭此选项后，点主窗口的关闭按钮将停止电脑投送并退出。",48);
            Rule(general,283);
            Option(general,308,"选中「小米妙播」时自动投送",prefs.Follow,on=>{
                prefs.Follow=on;prefs.Save();app.UpdateUi();
            });
            Note(general,342,"在 Windows 输出设备中选中虚拟声卡时，自动投送到已勾选的在线音箱。系统回环模式下不触发。",65);

            var audio=pages[1];
            void CaptureOption(CapturePreference mode,int y,string name,string tip)
            {
                var r=At(audio,new RadioButton{Text=name,Font=Face(10.3f,true),ForeColor=Primary,
                    Checked=prefs.Capture==mode,AutoSize=false,Cursor=Cursors.Hand},25,y,455,30);
                modes.Add(r);
                Note(audio,y+31,tip,42);
                r.CheckedChanged+=(_,_)=>{
                    if(!r.Checked || !CanConfigure)return;
                    prefs.Capture=mode;app.Observe();prefs.Save();app.UpdateUi();
                };
            }
            CaptureOption(CapturePreference.Automatic,66,"自动选择（推荐）","优先使用小米妙播。没有虚拟声卡时，使用系统回环。");
            CaptureOption(CapturePreference.Cable,152,"虚拟声卡  ·  仅音箱播放","使用小米妙播。停止投送后恢复原来的电脑输出。");
            CaptureOption(CapturePreference.Loopback,238,"系统回环  ·  电脑和音箱同时播放","采集默认播放设备的声音。两边同时听时可能有回声。");
            Rule(audio,329);
            audioStatus=TextAt(audio,"",25,344,295,76,9.4f,false,Secondary);
            Btn(audio,"Windows 声音设置",324,359,163,39).Click+=(_,_)=>OpenFile("ms-settings:sound");

            var volume=pages[2];
            var level=At(volume,new NumericUpDown{Minimum=30,Maximum=90,Value=prefs.Threshold,
                Increment=5,Font=Face(11),AccessibleName="高音量保护阈值百分比",
                Enabled=prefs.Protect,TextAlign=HorizontalAlignment.Center},25,241,109,34);
            TextAt(volume,"%",144,238,53,32,11,true,Primary);
            level.ValueChanged+=(_,_)=>{prefs.Threshold=(int)level.Value;app.SaveGuard();};
            Option(volume,77,"启用高音量保护",prefs.Protect,on=>{
                prefs.Protect=on;level.Enabled=on;app.SaveGuard();
            });
            Note(volume,111,"开启后，调高音量超过设定值时需要确认。关闭后可以直接调到 100%。",55);
            Rule(volume,180);
            Heading(volume,198,"保护阈值");
            Note(volume,279,"可设为 30% 至 90%。更改阈值不会立即调整正在播放的音量。",58);
            Rule(volume,351);
            Note(volume,365,"电脑投送期间，Windows 音量控制音箱总音量。手机直投期间，Windows 音量只控制电脑。",59);

            var advanced=pages[3];
            Heading(advanced,66,"音箱连接");
            networkStatus=TextAt(advanced,"",25,101,270,69,9.3f,false,Secondary);
            firewall=Btn(advanced,"修复连接（防火墙）",304,113,180,39);
            firewall.Click+=async(_,_)=>{Close();await app.Network();};
            Rule(advanced,190);
            Heading(advanced,206,"虚拟声卡");
            driverStatus=Note(advanced,244,"");
            portStatus=Note(advanced,279,"",52);
            repair=Btn(advanced,"修复声卡配置",25,350,216,40);
            manage=Btn(advanced,"驱动维护",261,350,223,40);
            repair.Click+=(_,_)=>Maintain(true);
            manage.Click+=(_,_)=>Maintain(false);

            var about=pages[4];
            var version=typeof(MainForm).Assembly.GetName().Version!.ToString(3);
            TextAt(about,"窝爱听·Link",25,74,390,42,18,true,Primary);
            TextAt(about,$"Windows   ·   v{version}   ·   x64",26,122,445,28,10,false,Muted);
            var update=Btn(about,"检查更新",25,174,208,40);
            update.Style(Blue,White,Blue);
            update.Click+=(_,_)=>{Close();app.CheckWindowsUpdate();};
            Btn(about,"使用说明",248,174,236,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,"使用说明.txt"));
            Note(about,224,"仅手动检查 Windows 更新。Android 单独更新时不会提示。",44);
            Rule(about,285);
            Note(about,300,"基于 JasirVoriya/cozyting  ·  AGPL-3.0-only");
            Btn(about,"GitHub 项目",25,354,146,40).Click+=(_,_)=>OpenFile("https://github.com/matrix-matrix/cozyting-link");
            Btn(about,"开源许可",183,354,145,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,"LICENSE.txt"));
            Btn(about,"NAudio 许可",340,354,144,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,"NAudio-LICENSE.txt"));
            Navigate(0);
            ResumeLayout(true);
        }

        void OpenFile(string path)
        {
            try { Process.Start(new ProcessStartInfo(path){UseShellExecute=true}); }
            catch(Exception ex){MessageBox.Show(this,ex.Message,"无法打开");}
        }
        protected override void OnShown(EventArgs e)
        {
            base.OnShown(e);
            var area=Screen.FromControl(app).WorkingArea;
            Size=new(Math.Min(Width,area.Width),Math.Min(Height,area.Height));
            Location=new(area.Left+(area.Width-Width)/2,area.Top+(area.Height-Height)/2);
        }
        internal void Navigate(int index)
        {
            for(int i=0;i<nav.Count;i++){
                pages[i].Visible=i==index;
                if(i==index)nav[i].Style(Soft,Blue,Blue);
                else nav[i].Style(Canvas,Secondary,Canvas);
            }
            pages[index].BringToFront();
            if(index==3) ReadDriver();
            RefreshAvailability();
        }
        bool CanConfigure=>!app.busy && !app.testing && !app.closing && app.session==null && !repairing;
        internal void RefreshAvailability()
        {
            if(IsDisposed)return;
            for(int i=0;i<modes.Count;i++) {
                modes[i].Enabled=CanConfigure;
                if(i==(int)prefs.Capture && !modes[i].Checked)modes[i].Checked=true;
            }
            string engine=prefs.Virtual?app.cableDevice==null?"缺少虚拟声卡":app.CableName:"系统回环";
            audioStatus.Text=$"当前使用  ·  {engine}"+(CanConfigure?"":"\n请先停止电脑投送再切换。");
            networkStatus.Text=!CanConfigure?"请先停止电脑投送。":!app.Online?"先在主窗口勾选在线音箱。":"能发现音箱却连接超时？\n仅放行选中音箱的专用网络连接。";
            firewall.Enabled=CanConfigure && !app.scanning && app.Online;
            manage.Enabled=CanConfigure;
            repair.Enabled=CanConfigure && app.cableDevice!=null;
        }
        void ReadDriver()
        {
            try{
                var status=DriverSetup.Inspect();
                driverStatus.Text=status.Present
                    ? status.Managed?"已安装  ·  由窝爱听·Link引导安装":"已安装  ·  现有共享驱动"
                    : "未检测到 VB-CABLE，自动模式可使用系统回环。";
                portStatus.Text=status.Detail;
                manage.Text=status.Present?"驱动维护":"安装虚拟声卡";
            }catch{driverStatus.Text="无法读取声卡状态";portStatus.Text="请在 Windows 声音设置中检查。";}
        }
        void Maintain(bool onlyRepair)
        {
            if(!CanConfigure)return;
            repairing=true;app.busy=true;app.UpdateUi();
            try{
                if(onlyRepair)DriverSetup.Repair(this);
                else DriverSetup.Manage(this);
            }catch(Exception ex){MessageBox.Show(ex.Message,"声卡维护");}
            finally{
                repairing=false;app.busy=false;app.Observe();app.UpdateUi();
                if(!IsDisposed)ReadDriver();
                if(app.closing)app.ExitApp();
            }
        }
        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if(repairing && e.CloseReason==CloseReason.UserClosing)e.Cancel=true;
            base.OnFormClosing(e);
        }
    }
}
