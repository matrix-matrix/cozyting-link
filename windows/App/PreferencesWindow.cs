using System.Diagnostics;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    internal sealed class PreferencesWindow : Form
    {
        readonly MainForm app;
        readonly Settings prefs;
        readonly string[] tabs=[Words.Get("General"),Words.Get("Audio"),Words.Get("VolumeProtection"),Words.Get("Advanced"),Words.Get("About")];
        readonly List<ActionButton> nav=[];
        readonly List<Card> pages=[];
        readonly List<RadioButton> modes=[];
        readonly Label audioStatus,driverStatus,portStatus,networkStatus,updateStatus;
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
            Text=Words.Get("SettingsTitle");
            Font=Face();BackColor=Canvas;ShowInTaskbar=false;
            AutoScaleDimensions=new(96,96);AutoScaleMode=AutoScaleMode.Dpi;
            StartPosition=FormStartPosition.CenterParent;
            FormBorderStyle=FormBorderStyle.FixedSingle;
            MaximizeBox=MinimizeBox=false;
            ClientSize=new(714,482);
            AutoScroll=true;
            content=At(this,new Panel{BackColor=Canvas},0,0,714,482);
            TextAt(content,Words.Get("Settings"),24,22,135,40,17,true,Primary);
            for(int i=0;i<tabs.Length;i++){
                int index=i;
                var button=Btn(content,tabs[i],18,82+51*i,143,41,10);
                button.Click+=(_,_)=>Navigate(index);
                nav.Add(button);
                var page=At(content,new Card{AccessibleName=tabs[i]},181,18,514,445);
                TextAt(page,tabs[i],24,16,456,40,14,true,Primary);
                pages.Add(page);
            }
            var close=Btn(content,Words.Get("Done"),18,419,143,41,10);
            close.Style(Blue,White,Blue);close.Click+=(_,_)=>Close();
            CancelButton=close;
            TextAt(content,Words.Get("Autosave"),23,377,148,28,9,false,Muted);
            var general=pages[0];
            var languageTitle=TextAt(general,Words.Get("Language"),25,68,160,34,10.3f,true,Primary);
            var language=At(general,new ComboBox {DropDownStyle=ComboBoxStyle.DropDownList,Font=Face(10),
                AccessibleName=Words.Get("Language"),Name="InterfaceLanguage"},208,69,275,32);
            ChoiceRow(languageTitle,language,31);
            string[] ids=["system","zh-CN","en"];
            language.Items.AddRange([Words.Get("System"),"简体中文","English"]);
            language.SelectedIndex=Math.Max(0,Array.IndexOf(ids,prefs.Language));
            language.SelectedIndexChanged+=(_,_)=>{
                if(language.SelectedIndex<0)return;
                var id=ids[language.SelectedIndex];
                if(prefs.Language==id)return;
                prefs.Language=id;prefs.Save();
                var translate=Words.Switch(id);
                Words.Refresh(this,translate);
                language.Items[0]=Words.Get("System");
                app.LanguageChanged(translate);
                RefreshUpdateStatus();
                RefreshAvailability();
                if(pages[3].Visible)ReadDriver();
            };
            Rule(general,119);
            Option(general,129,Words.Get("LaunchLogin"),Program.LaunchOnLogin,on=>{
                try{Program.LaunchOnLogin=on;}catch(Exception ex){MessageBox.Show(this,ex.Message,Words.Get("Startup"));}
            });
            Note(general,162,Words.Get("StartTray"));
            Rule(general,204);
            Option(general,213,Words.Get("CloseTray"),prefs.CloseToTray,on=>{
                prefs.CloseToTray=on;prefs.Save();app.UpdateUi();
            });
            Note(general,245,Words.Get("CloseTip"),48);
            Rule(general,303);
            Option(general,312,Words.Get("FollowCable"),prefs.Follow,on=>{
                prefs.Follow=on;prefs.Save();app.UpdateUi();
            });
            Note(general,344,Words.Get("FollowTip"),65);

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
            CaptureOption(CapturePreference.Automatic,66,Words.Get("Automatic"),Words.Get("AutoTip"));
            CaptureOption(CapturePreference.Cable,152,Words.Get("Virtual"),Words.Get("VirtualTip"));
            CaptureOption(CapturePreference.Loopback,238,Words.Get("LoopMode"),Words.Get("LoopTip"));
            Rule(audio,329);
            audioStatus=TextAt(audio,"",25,344,295,76,9.4f,false,Secondary);
            var sound=Btn(audio,Words.Get("SoundSettings"),324,359,163,39);
            CenterRow(audioStatus,sound);
            sound.Click+=(_,_)=>OpenFile("ms-settings:sound");

            var volume=pages[2];
            var level=At(volume,new NumericUpDown{Minimum=30,Maximum=90,Value=prefs.Threshold,
                Increment=5,Font=Face(11),AccessibleName=Words.Get("LimitPercent"),
                Enabled=prefs.Protect,TextAlign=HorizontalAlignment.Center},25,241,109,34);
            var percent=TextAt(volume,"%",144,238,53,32,11,true,Primary);
            CenterRow(percent,level);
            level.ValueChanged+=(_,_)=>{prefs.Threshold=(int)level.Value;app.SaveGuard();};
            Option(volume,77,Words.Get("EnableGuard"),prefs.Protect,on=>{
                prefs.Protect=on;level.Enabled=on;app.SaveGuard();
            });
            Note(volume,111,Words.Get("GuardHelp"),55);
            Rule(volume,180);
            Heading(volume,198,Words.Get("Threshold"));
            Note(volume,279,Words.Get("ThresholdTip"),58);
            Rule(volume,351);
            Note(volume,365,Words.Get("SystemControl"),59);

            var advanced=pages[3];
            Heading(advanced,66,Words.Get("SpeakerConnection"));
            networkStatus=TextAt(advanced,"",25,101,270,69,9.3f,false,Secondary);
            firewall=Btn(advanced,Words.Get("RepairConnection"),304,113,180,39);
            CenterRow(networkStatus,firewall);
            firewall.Click+=async(_,_)=>{Close();await app.Network();};
            Rule(advanced,190);
            Heading(advanced,206,Words.Get("VirtualDevice"));
            driverStatus=Note(advanced,244,"");
            portStatus=Note(advanced,279,"",52);
            repair=Btn(advanced,Words.Get("RepairTitle"),25,350,216,40);
            manage=Btn(advanced,Words.Get("DriverTools"),261,350,223,40);
            repair.Click+=(_,_)=>Maintain(true);
            manage.Click+=(_,_)=>Maintain(false);

            var about=pages[4];
            var version=typeof(MainForm).Assembly.GetName().Version!.ToString(3);
            TextAt(about,Words.Get("Brand"),25,74,390,42,18,true,Primary);
            TextAt(about,$"Windows   ·   v{version}   ·   x64",26,122,217,28,10,false,Muted);
            updateStatus=TextAt(about,"",245,122,239,28,9.5f,true,Blue);
            updateStatus.Name="AboutWindowsUpdate";
            updateStatus.TextAlign=ContentAlignment.MiddleRight;
            updateStatus.Cursor=Cursors.Hand;
            updateStatus.AccessibleRole=AccessibleRole.Link;
            updateStatus.Click+=(_,_)=>{Close();app.CheckWindowsUpdate();};
            RefreshUpdateStatus();
            var update=Btn(about,Words.Get("CheckUpdates"),25,174,146,40);
            update.Style(Blue,White,Blue);
            update.Click+=(_,_)=>{Close();app.CheckWindowsUpdate();};
            var getAndroid=Btn(about,Words.Get("GetAndroid"),183,174,172,40);
            getAndroid.Name="AndroidDownload";
            getAndroid.Click+=(_,_)=>CompanionDialog.Open(this);
            Btn(about,Words.Get("UserGuide"),367,174,117,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,Words.Get("GuideFile")));
            Option(about,226,Words.Get("AutoWindowsUpdates"),prefs.AutoWindowsUpdates,on=>{
                app.SetUpdateChecks(on);
                RefreshUpdateStatus();
            }).Name="AutoWindowsUpdates";
            Note(about,256,Words.Get("UpdatePolicy"),44);
            Rule(about,305);
            Note(about,313,Words.Get("Credit"));
            Btn(about,Words.Get("Github"),25,354,92,40).Click+=(_,_)=>OpenFile("https://github.com/matrix-matrix/cozyting-link");
            var privacy=Btn(about,Words.Get("PrivacyPolicy"),127,354,130,40);
            privacy.Name="AndroidPrivacy";
            privacy.Click+=(_,_)=>OpenFile(Words.English
                ? "https://matrix-matrix.github.io/cozyting-link/en/privacy.html"
                : "https://matrix-matrix.github.io/cozyting-link/privacy.html");
            Btn(about,Words.Get("License"),267,354,103,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,"LICENSE.txt"));
            Btn(about,Words.Get("NAudio"),380,354,104,40).Click+=(_,_)=>OpenFile(Path.Combine(AppContext.BaseDirectory,"NAudio-LICENSE.txt"));
            Navigate(0);
            ResumeLayout(true);
        }

        internal void RefreshUpdateStatus()
        {
            var version=app.updatePoller.Available;
            updateStatus.Text=version==null?"":Words.Get("WindowsAvailable",version);
            updateStatus.Visible=version!=null;
        }

        void OpenFile(string path)
        {
            try { Process.Start(new ProcessStartInfo(path){UseShellExecute=true}); }
            catch(Exception ex){MessageBox.Show(this,ex.Message,Words.Get("CannotOpen"));}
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
            string engine=prefs.Virtual?app.cableDevice==null?Words.Get("MissingCable"):app.CableName:Words.Get("Loop");
            audioStatus.Text=Words.Get("Using", engine)+(CanConfigure?"":Words.Get("StopToSwitch"));
            networkStatus.Text=!CanConfigure?Words.Get("StopPc"):!app.Online?Words.Get("ChooseOnline"):Words.Get("FirewallHelp");
            firewall.Enabled=CanConfigure && !app.scanning && app.Online;
            manage.Enabled=CanConfigure;
            repair.Enabled=CanConfigure && app.cableDevice!=null;
        }
        void ReadDriver()
        {
            try{
                var status=DriverSetup.Inspect();
                driverStatus.Text=status.Present
                    ? status.Managed?Words.Get("DriverLink"):Words.Get("DriverExisting")
                    : Words.Get("NoDriver");
                portStatus.Text=status.Detail;
                manage.Text=status.Present?Words.Get("DriverTools"):Words.Get("SetupTitle");
            }catch{driverStatus.Text=Words.Get("NoStatus");portStatus.Text=Words.Get("CheckWindows");}
        }
        void Maintain(bool onlyRepair)
        {
            if(!CanConfigure)return;
            repairing=true;app.busy=true;app.UpdateUi();
            try{
                if(onlyRepair)DriverSetup.Repair(this);
                else DriverSetup.Manage(this);
            }catch(Exception ex){MessageBox.Show(ex.Message,Words.Get("Maintenance"));}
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
