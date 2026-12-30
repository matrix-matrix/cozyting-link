using System.Reflection;
namespace CozyTing;

// Exercise the production form in memory. It is never shown and no discovery is started.
internal static class LayoutCheck
{
    public static int Run()
    {
        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        using var stop=new EventWaitHandle(false,EventResetMode.AutoReset);
        using var open=new EventWaitHandle(false,EventResetMode.AutoReset);
        var a=new Speaker("127.0.0.2","Xiaomi 智能家庭屏 10","客厅");
        var b=new Speaker("127.0.0.3","Xiaomi 智能家庭屏 10","卧室");
        var config=new Settings {Master=45};
        config.Select([a,b]);
        config.SaveLevel(a,45);config.SaveLevel(b,30);
        config.SetTrim(b,120);
        config.Save();
        void PreviewDownloads(string language)
        {
            var apk=new AndroidDownload("1.0.8",100,"");
            var cn=new CompanionAsset(apk.Version,apk.Url(true));
            var gh=new CompanionAsset(apk.Version,apk.Url(false));
            foreach (var variant in new[]{"both","github","error"}){
                var available=new CompanionChoices(variant=="both"?cn:null,variant=="error"?null:gh);
                using var view=new CompanionDialog(available);
                Realize(view);view.PerformLayout();
                var field=view.Controls.Find("AndroidUrl",true).Single();
                var picture=(PictureBox)view.Controls.Find("AndroidQr",true).Single();
                var expected=available.Cnb??available.GitHub;
                if(field.Text!=(expected?.Url??"") || (picture.Image!=null)!=(expected!=null) ||
                    view.Controls.Find("CopyLink",true).Single().Enabled!=(expected!=null))
                    throw new Exception("QR source selection "+variant);
                if(picture.Image!=null && !picture.ClientSize.IsEmpty && picture.Image.Width>picture.ClientSize.Width)
                    throw new Exception("QR cropped");
                using var canvas=new Bitmap(view.Width,view.Height);
                view.DrawToBitmap(canvas,new Rectangle(Point.Empty,view.Size));
                canvas.Save(Path.Combine(Settings.Folder,$"qr-{language}-{variant}.png"));
                if(variant=="both"){
                    var click=typeof(Control).GetMethod("OnClick",BindingFlags.Instance|BindingFlags.NonPublic)!;
                    foreach (string name in new[]{"GitHubSource","CnbSource"}){
                        click.Invoke(view.Controls.Find(name,true).Single(),[EventArgs.Empty]);
                        if(field.Text!=(name=="GitHubSource"?gh:cn).Url || picture.Image==null)
                            throw new Exception("Manual QR source change");
                    }
                }
            }
            Console.WriteLine("PASS Android downloads dialog, both sources and offline · "+language);
        }
        PreviewDownloads("zh");
        foreach(var variant in new[]{"first","retry","move","code"}){
            using var preview=new LinkServer();
            using var guide=new PairingGuide(variant=="move",variant=="code"?preview:null,variant=="retry");
            Realize(guide);guide.PerformLayout();
            using var canvas=new Bitmap(guide.Width,guide.Height);
            guide.DrawToBitmap(canvas,new Rectangle(Point.Empty,guide.Size));
            canvas.Save(Path.Combine(Settings.Folder,$"pairing-{variant}.png"));
            var panel=guide.Controls.OfType<Card>().Single();
            foreach(Control c in panel.Controls)
                if(!panel.ClientRectangle.Contains(c.Bounds))throw new InvalidOperationException("Guide overflow "+variant);
        }
        Console.WriteLine("PASS first pairing, retry, address update and code dialog layouts");
        using var form=new MainForm(stop,open,false);
        var hwnd=form.Handle;
        const BindingFlags hidden=BindingFlags.Instance|BindingFlags.NonPublic;
        var formType=typeof(MainForm);
        T Field<T>(string name)=>(T)formType.GetField(name,hidden)!.GetValue(form)!;
        void Call(string method,params object?[] args)=>formType.GetMethod(method,hidden)!.Invoke(form,args);
        Field<List<Speaker>>("destinations").AddRange([a,b]);
        Call("Observe");Call("DisplayList");Call("UpdateUi");
        var lines=Field<List<SpeakerLine>>("lines");
        using(var testRow=new SpeakerLine(a,true)){
            int sent=0;
            testRow.RetryRequested+=()=>sent++;
            testRow.Sources(true,3,true);
            testRow.ShowReconnect(true,true,false);
            int fullHeight=testRow.Timing.Height;
            var actions=testRow.Title.ContextMenuStrip!;
            if(testRow.More.Visible || testRow.Reconnect.Visible || actions.Items.Count!=1 ||
               actions!=testRow.Pick.ContextMenuStrip)throw new Exception("Reconnect must be quiet while healthy");
            typeof(Control).GetMethod("OnMouseEnter",hidden)!.Invoke(testRow.Title,[EventArgs.Empty]);
            if(!testRow.More.Visible || testRow.Title.Right>=testRow.More.Left || sent!=0 ||
               testRow.More.Right>testRow.Gain.Left || testRow.Timing.Height!=fullHeight)
                throw new Exception("Hover must reveal only the scoped menu");
            // Moving over a different control or dismissing with the pointer
            // outside must not pin the button because of keyboard focus.
            var pointer=typeof(SpeakerLine).GetMethod("UpdatePointer",hidden)!;
            pointer.Invoke(testRow,[new Point(testRow.Width+5,12)]);
            if(testRow.More.Visible || testRow.Title.Right<=testRow.More.Left)throw new Exception("Stale ellipsis");
            pointer.Invoke(testRow,[new Point(testRow.More.Left+3,12)]);
            if(!testRow.More.Visible)throw new Exception("Pointer over the menu anchor");
            var toggle=(PopupAnchor)typeof(SpeakerLine).GetField("menuToggle",hidden)!.GetValue(testRow)!;
            toggle.Closing(ToolStripDropDownCloseReason.AppClicked,true);
            testRow.More.PerformClick();
            if(actions.Visible || sent!=0 || toggle.Consume())throw new Exception("Menu must close on second press");
            pointer.Invoke(testRow,[new Point(testRow.Gain.Left+3,10)]);
            if(testRow.More.Visible)throw new Exception("Focus must not keep the menu visible");
            actions.Items[0].PerformClick();
            if(sent!=1)throw new Exception("One retry per selection");
            testRow.ShowReconnect(true,true,true);
            if(!testRow.Reconnect.Visible || testRow.More.Visible ||
                testRow.Timing.Bottom>testRow.Reconnect.Top || testRow.Timing.Height>=fullHeight)
                throw new Exception("Timed-out device must show inline retry");
            testRow.Reconnect.PerformClick();
            if(sent!=2)throw new Exception("Inline retry must use the same action");
            testRow.ShowReconnect(false,false,false);
            actions.Items[0].PerformClick();
            if(sent!=2 || testRow.More.Visible || testRow.Reconnect.Visible || testRow.Timing.Height!=fullHeight)
                throw new Exception("Stale retry after stop");
        }
        Console.WriteLine("PASS hidden reconnect, hover, right-click command, timeout retry and stale menu guard");
        if(lines.Count!=2 || !lines.All(l=>l.Pick.Checked)) throw new InvalidOperationException("Selection");
        if(lines[0].Pick.Text!="客厅·Xiaomi 智能家庭屏 10" || lines[1].Pick.Text!="卧室·Xiaomi 智能家庭屏 10")
            throw new InvalidOperationException("Missing room or altered model");
        var custom=new Speaker("127.0.0.4","Hi-Fi · Studio 3","书房");
        if(custom.ToString()!="书房·Hi-Fi · Studio 3" || (custom with {Room=""}).ToString()!=custom.Name)
            throw new InvalidOperationException("Nonstandard name changed");
        Console.WriteLine("PASS room-first speaker labels preserve reported names");
        var list=Field<Panel>("list");
        if(lines.Any(l=>l.Bottom>list.ClientSize.Height || l.Right>list.ClientSize.Width))
            throw new InvalidOperationException("Room list does not fit");
        int Dip(int value)=>(int)Math.Round(value*form.DeviceDpi/96d);
        var columns=Field<FlowLayoutPanel>("columns");
        void FitViewport(Rectangle area){
            columns.Dock=DockStyle.Fill;
            var (client,narrow)=form.MeasureWorkspace(area);
            if(client.Width+form.Width-form.ClientSize.Width>area.Width ||
               client.Height+form.Height-form.ClientSize.Height>area.Height)
                throw new InvalidOperationException("Requested client exceeds work area");
            Call("FitWorkspace",area);
            form.PerformLayout();
            // On small hosts WinForms may report the requested ClientSize even
            // though the native window was capped. Measure the actual docked
            // panel as well. Only detach for simulations larger than the host.
            var host=Screen.FromControl(form).Bounds.Size;
            bool capped=client.Width>Math.Min(host.Width,form.Width) ||
                        client.Height>Math.Min(host.Height,form.Height);
            if(form.ClientSize!=client || (capped && columns.Size!=client)){
                columns.Dock=DockStyle.None;
                columns.Size=client;
            }
            columns.PerformLayout();
            if(columns.Size!=client || (columns.FlowDirection==FlowDirection.TopDown)!=narrow)
                throw new InvalidOperationException($"Viewport {area}: wanted {client} stacked={narrow}, form {form.Size} client {form.ClientSize}, panel {columns.Size} {columns.FlowDirection}");
        }
        FitViewport(new Rectangle(0,0,Dip(1920),Dip(1200)));
        using var image=new Bitmap(form.Width,form.Height);
        static void Realize(Control parent){
            _=parent.Handle;
            foreach(Control c in parent.Controls) Realize(c);
        }
        Realize(form);
        using(var testFader=new Fader("test",207)){
            var actions=testFader.Controls.OfType<ActionButton>().OrderBy(b=>b.Left).ToArray();
            var commits=new List<int>();
            testFader.Committed+=commits.Add;
            testFader.Display(50,true,null);
            actions[1].PerformClick();actions[0].PerformClick();
            testFader.Display(0,true,null);actions[0].PerformClick();
            testFader.Display(100,true,null);actions[1].PerformClick();
            testFader.Display(30,false,null);actions[0].PerformClick();
            if(!commits.SequenceEqual([51,50]))throw new InvalidOperationException("Volume step");
            Console.WriteLine("PASS volume buttons commit one point with limits and disabled state");
        }
        // Measure colored pixels, not just the rectangle of the text control.
        static void CheckInk(ActionButton button,int tolerance){
            using var preview=new Bitmap(button.Width,button.Height);
            button.DrawToBitmap(preview,button.ClientRectangle);
            var xs=new List<int>();var ys=new List<int>();
            for(int y=0;y<preview.Height;y++)for(int x=0;x<preview.Width;x++){
                var color=preview.GetPixel(x,y);
                if(color.B-color.R<=95)continue;
                xs.Add(x);ys.Add(y);
            }
            if(xs.Count==0)throw new Exception("Missing control ink");
            int l=xs.Min(),r=preview.Width-1-xs.Max(),t=ys.Min(),b=preview.Height-1-ys.Max();
            if(Math.Abs(l-r)>tolerance || Math.Abs(t-b)>tolerance || Math.Min(l,r)<2 || Math.Min(t,b)<2)
                throw new Exception($"Off-center {button.Text} {button.Size} L/R={l}/{r} T/B={t}/{b}");
        }
        void CheckMasterClearance(){
            var master=Field<Fader>("master");
            var label=master.Parent!.Controls.OfType<Label>().Single(l=>l.Text==Words.Get("Master"));
            if(master.Left-label.Right<Dip(3) || label.PreferredWidth>label.Width ||
               master.Bounds.IntersectsWith(Field<ActionButton>("guardButton").Bounds))
                throw new Exception($"Clipped master controls: title {label.Bounds} desired={label.PreferredWidth}, level {master.Bounds}");
        }
        CheckMasterClearance();
        foreach(var size in new[]{new Size(27,29),new Size(34,36),new Size(40,44),new Size(54,58)})
            foreach(int delta in new[]{-1,1}){
                using var step=new ActionButton{Size=size,VolumeStep=delta,Text=delta<0?"−":"+"};
                step.Style(Theme.Soft,Theme.Blue,Theme.Soft);
                CheckInk(step,1);
            }
        Console.WriteLine("PASS clear master edges and centered volume signs at 100, 125, 150 and 200 percent sizes");
        var preset=Field<ComboBox>("preset");
        var delay=Field<NumericUpDown>("delay");
        foreach(var ms in new[]{800,250,150,50,400}){
            delay.Value=ms;
            if(preset.SelectedIndex!=PlaybackDelay.Preset(ms) || string.IsNullOrWhiteSpace(preset.Text) ||
               preset.Bounds.IntersectsWith(delay.Bounds)) throw new InvalidOperationException("Delay controls");
        }
        Console.WriteLine("PASS delay presets follow custom input and fit in the desktop panel");
        form.DrawToBitmap(image,new Rectangle(Point.Empty,image.Size));
        // DrawToBitmap skips the selected text for native drop-downs on a hidden form.
        // Use the control's real value and metrics in the off-screen test preview.
        using(var g=Graphics.FromImage(image)){
            var mixerMode=(ComboBox)typeof(LinkPanel).GetField("mode",hidden)!.GetValue(Field<LinkPanel>("linkView"))!;
            foreach(var box in new[]{preset,mixerMode}){
                var origin=box.PointToScreen(Point.Empty);
                var area=new Rectangle(origin.X-form.Left+Dip(4),origin.Y-form.Top+2,
                    box.Width-SystemInformation.VerticalScrollBarWidth-Dip(9),box.Height-4);
                TextRenderer.DrawText(g,box.Text,box.Font,area,box.ForeColor,box.BackColor,
                    TextFormatFlags.SingleLine|TextFormatFlags.VerticalCenter|TextFormatFlags.Left);
            }
        }
        image.Save(Path.Combine(Settings.Folder,"layout.png"));
        var collaboration=Field<LinkPanel>("linkView");
        static void SameCenter(string name,params Control[] parts){
            var centers=parts.Select(c=>c.Top+c.Bottom).ToArray();
            if(centers.Max()-centers.Min()>1)
                throw new Exception($"Misaligned {name}: "+string.Join(" / ",parts.Select(c=>$"{c.Name} {c.Bounds}")));
        }
        static void FollowsCaption(ComboBox box){
            var title=box.Parent!.Controls.OfType<Label>().Where(l=>l.Left<box.Left && l.Bottom>box.Top && l.Top<box.Bottom)
                .MaxBy(l=>l.Left)??throw new Exception($"No title on {box.AccessibleName}");
            SameCenter("label and field",title,box);
            if(title.TextAlign!=ContentAlignment.MiddleLeft || Math.Abs(title.PreferredWidth-title.Width)>1 ||
                Math.Abs(box.Left-title.Right-box.LogicalToDeviceUnits(12))>1)
                throw new Exception($"Caption spacing {title.Text} {title.Bounds} / {box.Bounds}");
        }
        void CheckFormRows(){
            T Remote<T>(string key)=>(T)typeof(LinkPanel).GetField(key,hidden)!.GetValue(collaboration)!;
            var policy=Remote<ComboBox>("mode");
            FollowsCaption(policy);
            SameCenter("mixer",policy,Remote<Label>("level"));
            SameCenter("latency",preset,delay,Field<Label>("levelText"));
            foreach(var name in new[]{"pcDelay","mobileDelay"}){
                var numeric=Remote<NumericUpDown>(name);
                var units=numeric.Parent!.Controls.OfType<Label>().Where(l=>l.Left>numeric.Right && l.Top<numeric.Bottom && l.Bottom>numeric.Top).Single();
                var label=numeric.Parent.Controls.OfType<Label>().Single(l=>l.Text==Words.Get("Delay") && l.Bottom>numeric.Top && l.Top<numeric.Bottom);
                SameCenter(name,numeric,label,units);
            }
            var idle=Remote<CheckBox>("control");
            SameCenter("idle",idle,Remote<CheckBox>("accept"),idle.Parent!.Controls.OfType<NumericUpDown>().Single());
        }
        CheckFormRows();
        using(var adjust=new TimingDialog(a,250,0,_=>{},null)){
            Realize(adjust);
            var numeric=adjust.Controls.OfType<NumericUpDown>().Single();
            SameCenter("offset",adjust.Controls.OfType<ActionButton>().Where(c=>c.Bottom>numeric.Top && c.Top<numeric.Bottom)
                .Cast<Control>().Append(numeric).ToArray());
        }
        Console.WriteLine("PASS centered native editors for delay, mix policy, PC and phone offsets, idle and device adjustment");
        void CheckPairLine(){
            var find=collaboration.Controls.Find("SearchPhone",true).Single();
            var input=collaboration.Controls.Find("PhoneAddress",true).Single();
            var enroll=(Control)typeof(LinkPanel).GetField("pair",hidden)!.GetValue(collaboration)!;
            if(find.Right>=input.Left || input.Right>=enroll.Left ||
               Math.Abs((find.Top+find.Bottom)-(input.Top+input.Bottom))>1 ||
               Math.Abs((enroll.Top+enroll.Bottom)-(input.Top+input.Bottom))>1 ||
               input is not ComboBox {DropDownStyle:ComboBoxStyle.DropDown})
                throw new InvalidOperationException($"Search and phone address order: {find.Bounds} {input.Bounds} {enroll.Bounds}");
        }
        CheckPairLine();
        Console.WriteLine("PASS search phone before editable address with native drop-down centered");
        var desktop=Field<Panel>("desktop");
        if(collaboration.Parent!=columns || desktop.Parent!=columns || collaboration.Left<desktop.Right ||
            collaboration.Top!=desktop.Top || collaboration.Right>columns.ClientSize.Width || collaboration.Bottom>columns.ClientSize.Height)
            throw new InvalidOperationException($"Desktop must contain both panels: {desktop.Bounds} {collaboration.Bounds} {form.ClientSize}");
        var tiles=(ActionButton[])typeof(LinkPanel).GetField("choices",hidden)!.GetValue(collaboration)!;
        if(tiles.Length!=4 || tiles.Any(t=>t.Left<0 || t.Right>t.Parent!.ClientSize.Width ||
            t.Bottom>t.Parent.ClientSize.Height || tiles.Any(k=>k!=t && k.Bounds.IntersectsWith(t.Bounds))))
            throw new InvalidOperationException("Route buttons");
        var lamp=Field<RouteBadge>("status");
        var peerLamp=Field<RouteBadge>("mobileStatus");
        if(new[]{lamp,peerLamp}.Any(x=>!x.TabStop || x.AccessibleRole!=AccessibleRole.ButtonDropDown))
            throw new InvalidOperationException("Status menus must be keyboard accessible");
        using(var pcMenu=form.SourceMenu(false))
        using(var phoneMenu=form.SourceMenu(true)){
            if(pcMenu.Items.Count!=2 || phoneMenu.Items.Count!=1 || phoneMenu.Items[0].Enabled ||
                pcMenu.Items["SourceLocal"] is not ToolStripMenuItem { Checked:true,Enabled:false })
                throw new InvalidOperationException("Independent badge menus with the phone offline");
        }
        using(var choices=form.AssignmentChoices()){
            bool invoked=false;
            var option=choices.Items[0];
            option.Click+=(_,_)=>invoked=true;
            // Simulate WinForms closing the menu before dispatching the pending click.
            typeof(ToolStripDropDown).GetMethod("OnClosed",hidden,null,
                [typeof(ToolStripDropDownClosedEventArgs)],null)!.Invoke(choices,
                [new ToolStripDropDownClosedEventArgs(ToolStripDropDownCloseReason.ItemClicked)]);
            if(choices.IsDisposed)throw new InvalidOperationException("Speaker menu disposed before click");
            option.PerformClick();
            if(!invoked)throw new InvalidOperationException("Speaker assignment click was lost");
            Application.DoEvents();
            if(!choices.IsDisposed)throw new InvalidOperationException("Menu remained allocated after dispatch");
            Console.WriteLine("PASS speaker assignment click before deferred disposal");
        }
        var brand=desktop.Controls.OfType<PictureBox>().Single();
        var autoBt=collaboration.Controls.Find("BluetoothAuto",true).Single();
        var tracks=(ComboBox)collaboration.Controls.Find("TrackChoice",true).Single();
        var books=(CheckBox)collaboration.Controls.Find("SkipBooks",true).Single();
        var trackLabel=collaboration.Controls.Find("TrackLabel",true).Single();
        void VerifyTrackLine(){
            var line=new Control[]{trackLabel,tracks,books};
            var centers=line.Select(c=>c.Top+c.Bottom).ToArray();
            if(Math.Abs(tracks.Left-trackLabel.Right-Dip(12))>1 || Math.Abs(books.Left-tracks.Right-Dip(12))>1 ||
                Math.Abs(trackLabel.Width-((Label)trackLabel).PreferredWidth)>1)
                throw new InvalidOperationException($"Track row gaps: {trackLabel.Bounds} {tracks.Bounds} {books.Bounds}");
            if(centers.Max()-centers.Min()>1 || trackLabel.Right>=tracks.Left || tracks.Right>=books.Left ||
               line.Any(c=>c.Bottom>=autoBt.Top || c.Top<=tiles.Max(x=>x.Bottom)))
                throw new InvalidOperationException("Track row misaligned: "+string.Join(",",centers));
        }
        VerifyTrackLine();
        Console.WriteLine($"PASS track row centers {trackLabel.Top+trackLabel.Height*.5}/{tracks.Top+tracks.Height*.5}/{books.Top+books.Height*.5}");
        if(tracks.Items.Count!=3 || tracks.Left>=tracks.Right || tracks.Bottom>autoBt.Top ||
           tracks.Top<tiles.Max(x=>x.Bottom) || tracks.Right>books.Left ||
           TextRenderer.MeasureText(books.Text,books.Font).Width+Dip(25)>books.Width ||
           books.Right>books.Parent!.ClientSize.Width || books.Bottom>autoBt.Top)
            throw new InvalidOperationException("Speaker track controls must fit in the routes panel");
        Console.WriteLine("PASS speaker skip target and book protection fit the routing card");
        var btSettings=collaboration.Controls.Find("TransportMode",true).Single();
        if(btSettings is not ActionButton { GearLink:true } gear || gear.Font.Bold ||
           gear.Background!=Theme.White || gear.ForeColor!=Theme.Blue || gear.Height<Dip(32) ||
           TextRenderer.MeasureText(gear.Text,gear.Font).Width+Dip(25)>gear.Width)
            throw new InvalidOperationException("Bluetooth settings should be a compact text link with a full hit target");
        var tips=(ToolTip)typeof(LinkPanel).GetField("help",hidden)!.GetValue(collaboration)!;
        string explanation=tips.GetToolTip(autoBt)??"";
        if(!explanation.Contains("Spotify") || !explanation.Contains("Wi-Fi") ||
            TextRenderer.MeasureText(autoBt.Text,autoBt.Font).Width+Dip(25)>autoBt.Width)
            throw new InvalidOperationException("Bluetooth auto checkbox copy or help missing");
        void CheckGearHover(){
            using(var pixels=new Bitmap(gear.Width,gear.Height)){
                bool before=gear.Enabled;gear.Enabled=true;
                using var idle=new Bitmap(gear.Width,gear.Height);
                gear.DrawToBitmap(idle,new Rectangle(Point.Empty,idle.Size));
                typeof(ActionButton).GetMethod("OnMouseEnter",hidden)!.Invoke(gear,[EventArgs.Empty]);
                gear.DrawToBitmap(pixels,new Rectangle(Point.Empty,pixels.Size));
                int first=gear.Width,last=-1;
                for(int y=1;y<gear.Height-1;y++)
                    for(int x=0;x<gear.Width;x++){
                        var c=pixels.GetPixel(x,y);
                        if(c.B-c.R<80 || c.B-c.G<40)continue;
                        first=Math.Min(first,x);last=Math.Max(last,x);
                    }
                pixels.Save(Path.Combine(Settings.Folder,Words.English?"bluetooth-hover-en.png":"bluetooth-hover.png"));
                bool Filled(int x)=>pixels.GetPixel(x,gear.Height/2).ToArgb()==Theme.Soft.ToArgb();
                var xs=Enumerable.Range(0,gear.Width);
                int start=xs.First(Filled),end=xs.Last(Filled);
                int left=first-start,right=end-last;
                int idleFirst=xs.First(x=>Enumerable.Range(1,gear.Height-2).Any(y=>{
                    Color c=idle.GetPixel(x,y);return c.B-c.R>=80 && c.B-c.G>=40;
                }));
                Console.WriteLine($"Gear hover insets {left}/{right} pixels, highlight {start}..{end}, ink {first}..{last}, idle {idleFirst}, width {gear.Width}, dpi {gear.DeviceDpi}");
                if(last<first || left<Dip(4) || Math.Abs(left-right)>Dip(1) ||
                   !Words.English && Math.Abs(first-Dip(40))>Dip(1) ||
                   Math.Abs(first-idleFirst)>1 || end<gear.Width-2 || start<=0)
                    throw new InvalidOperationException("Unbalanced Bluetooth hover margins or displaced caption");
                typeof(ActionButton).GetMethod("OnMouseLeave",hidden)!.Invoke(gear,[EventArgs.Empty]);
                gear.Enabled=before;
            }
        }
        CheckGearHover();
        Console.WriteLine("PASS Bluetooth settings link fits without a permanent fill");
        if(lamp.Top!=peerLamp.Top || lamp.Right>=peerLamp.Left || autoBt.Parent!=tiles[0].Parent ||
           autoBt.Parent!=btSettings.Parent || autoBt.Right>btSettings.Left || autoBt.Top<tiles.Max(x=>x.Bottom) ||
           btSettings.Bottom>btSettings.Parent!.ClientSize.Height || Math.Abs(autoBt.Top-btSettings.Top)>Dip(4) ||
           collaboration.Controls.Find("PhoneTransport",true).Length!=0)
            throw new InvalidOperationException("Route lamps or Bluetooth row");
        void CheckRouteHeader(){
            var title=desktop.Controls.Find("BrandTitle",true).Single();
            var subtitle=Field<Label>("updateHint");
            var captionWidth=TextRenderer.MeasureText(title.Text,title.Font).Width;
            if(captionWidth+title.Padding.Horizontal>title.Width)
                throw new InvalidOperationException($"Title clipped: {captionWidth}+{title.Padding.Horizontal} > {title.Width}");
            var settings=Field<ActionButton>("more");
            if(title.Right>subtitle.Left || subtitle.Right>settings.Left || title.Bottom>lamp.Top ||
               lamp.Left<brand.Right || lamp.Top!=peerLamp.Top || lamp.Bottom>Dip(66) ||
               Math.Abs(title.Top+lamp.Bottom-brand.Top-brand.Bottom)>Dip(5) ||
               Math.Abs(settings.Top+settings.Bottom-brand.Top-brand.Bottom)>2 ||
               lamp.Font.Bold || peerLamp.Font.Bold || subtitle.Text.Length!=0)
                throw new InvalidOperationException("Badges or title misaligned");
            string all=Words.Get("GlobalAudio"),one=Words.Get("RouteOneApp");
            if(!MainForm.ActiveRoute(false,true).StartsWith(one) ||
               !MainForm.ActiveRoute(false,false).StartsWith(all) ||
               !MainForm.ActiveRoute(true,true).StartsWith(all) ||
               MainForm.ActiveRoute(false,null)!=Words.Get("RouteWifi"))
                throw new InvalidOperationException("Invalid active scope");
            foreach(var key in new[]{"local","wifi","bluetooth","global"}){
                bool blue=key=="bluetooth",local=key=="local";
                lamp.Set(Words.Get("Pc"),local?Words.Get("InLocal"):MainForm.ActiveRoute(false,false),
                    local?Theme.Secondary:Theme.Green);
                peerLamp.Set(Words.Get("Phone"),local?Words.Get("InLocal"):MainForm.ActiveRoute(blue,key=="wifi"),
                    local?Theme.Secondary:blue?Theme.Blue:Theme.Green);
                Call("FitBadges");
                if(lamp.Right+Dip(7)>peerLamp.Left || peerLamp.Right+Dip(8)>settings.Left ||
                   new[]{lamp,peerLamp}.Any(v=>v.Width<v.IdealWidth || v.Height<v.Font.Height ||
                       v.Text.IndexOfAny(['●','○','台'])>=0 || v.Text.Any(char.IsDigit) || !v.Text.Contains(" | ")))
                    throw new InvalidOperationException($"Badges clipped: {lamp.Text} {peerLamp.Text}");
                using var preview=new Bitmap(desktop.Width+Dip(22),Dip(74));
                using(var graph=Graphics.FromImage(preview))graph.Clear(Theme.Canvas);
                foreach(Control item in new Control[]{brand,title,lamp,peerLamp,settings})
                    item.DrawToBitmap(preview,item.Bounds);
                var language=Words.English?"en":"zh";
                preview.Save(Path.Combine(Settings.Folder,$"header-{key}-{language}.png"));
            }
            Call("ShowRouteStatus",0);
            Console.WriteLine("PASS aligned regular-weight route badges under title, actual scope, no duplicate counts");
        }
        CheckRouteHeader();
        Console.WriteLine("PASS inline status labels and Bluetooth row below the four routes");
        var phone=collaboration.Controls.OfType<Card>().Single(c=>c.AccessibleName=="遥控手机");
        var duckAmount=phone.Controls.OfType<ActionButton>().Single(b=>b.Name=="DuckPercent");
        var playback=phone.Controls.OfType<ActionButton>().Where(b=>b!=duckAmount).OrderBy(b=>b.Left).ToArray();
        if(!playback.Select(b=>b.Text).SequenceEqual(["上一曲","播放 / 暂停","下一曲"]) ||
            playback.Max(b=>b.Width)-playback.Min(b=>b.Width)>1 || playback.Last().Right>phone.ClientSize.Width ||
            playback.Any(b=>playback.Any(other=>other!=b && other.Bounds.IntersectsWith(b.Bounds))))
            throw new InvalidOperationException("Phone player actions");
        Console.WriteLine("PASS remote phone has three equal media keys and no duplicate cast actions");
        var testPlayer = new PlayerTarget();
        if (testPlayer.Select([("first","paused"),("A2DP","playing"),("music","playing")],"first") != 2)
            throw new InvalidOperationException("Single active PC player");
        int mediaSerial = testPlayer.Serial;
        if (testPlayer.Action("pause",mediaSerial)!="pause" || testPlayer.Action("play",mediaSerial)!="" ||
            testPlayer.Select([("first","paused"),("music","paused")],"first") != 1 ||
            testPlayer.Action("play",mediaSerial)!="play" || testPlayer.Action("pause",mediaSerial)!="" ||
            testPlayer.Action("prev",mediaSerial)!="prev" || testPlayer.Action("next",mediaSerial)!="next")
            throw new InvalidOperationException("Control the same player after pause");
        testPlayer.Select([("another","playing")],"another");
        if (testPlayer.Action("next",mediaSerial)!="" || testPlayer.Action("pause",mediaSerial)!="")
            throw new InvalidOperationException("Stale PC player press");
        Console.WriteLine("PASS player selection, explicit play/pause, next, previous and stale-command rejection");
        foreach (var (status,key,label) in new[] {
            ("playing","pause","暂停"), ("paused","play","播放"), ("","toggle","播放 / 暂停"), ("idle","toggle","播放 / 暂停")
        }) {
            var peer = new System.Text.Json.Nodes.JsonObject { ["control"]=true, ["mediaState"]=status,
                ["paused"]=status=="playing", ["mediaSerial"]=7 };
            collaboration.RenderRemote(peer, true);
            if (playback[1].AccessibleName!=label || playback[1].MediaAction!=key ||
                playback[0].MediaAction!="prev" || playback[2].MediaAction!="next" ||
                playback.Any(b=>b.Enabled==(status=="idle")))
                throw new InvalidOperationException("Remote action should follow media state");
            using var keys=new Bitmap(phone.Width,phone.Height);
            phone.DrawToBitmap(keys,phone.ClientRectangle);
            keys.Save(Path.Combine(Settings.Folder,"player-"+key+"-"+status+".png"));
            collaboration.RenderRemote(peer,false);
            if (playback.Any(b=>b.Enabled))throw new InvalidOperationException("Keys active offline");
        }
        Console.WriteLine("PASS dynamic phone control glyphs, action labels, missing player and disconnect");
        var duckKey=phone.Controls.OfType<CheckBox>().Single();
        if(phone.Controls.OfType<Fader>().Any() || duckKey.Name!="PhoneDucking" ||
           collaboration.Controls.Find("PhoneDucking",true).Length!=1)
            throw new InvalidOperationException("Duplicate remote speaker controls");
        var state=new System.Text.Json.Nodes.JsonObject();
        state["sources"]=new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject {["id"]="music"});
        if(LinkPanel.OfferSources(state,true))throw new InvalidOperationException("Global source list");
        state["singleApp"]=true;
        if(LinkPanel.OfferSources(state,false) || !LinkPanel.OfferSources(state,true))
            throw new InvalidOperationException("Active single-app source list");
        state["sources"]=new System.Text.Json.Nodes.JsonArray();
        if(LinkPanel.OfferSources(state,true))throw new InvalidOperationException("Empty source list");
        Console.WriteLine("PASS sources appear only for active single-app casting with saved sources");
        if(phone.Controls.OfType<NumericUpDown>().Any() || phone.Controls.OfType<ComboBox>().Count()!=1)
            throw new InvalidOperationException("Duplicate remote timing or device fields");
        // All controls occupy space together only with the single-app picker open.
        collaboration.RenderRemote(new System.Text.Json.Nodes.JsonObject {
            ["control"]=true,["direct"]=true,["singleApp"]=true,
            ["sources"]=new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject {["id"]="item"})
        },true);
        foreach(Control c in phone.Controls) if(!phone.ClientRectangle.Contains(c.Bounds) ||
            phone.Controls.Cast<Control>().Any(x=>x!=c && x.Bounds.IntersectsWith(c.Bounds)))
            throw new InvalidOperationException($"Phone controls overlap {c.Bounds}");
        collaboration.RenderRemote(null,false);
        Console.WriteLine("PASS phone remote uses only the player and optional favorite sources");
        var panels=collaboration.Controls.OfType<Card>().OrderBy(c=>c.Top).ToArray();
        if(panels.Length!=4 || panels.Zip(panels.Skip(1),(above,below)=>below.Top-above.Bottom)
            .Any(gap=>Math.Abs(gap-Dip(12))>1) || phone.Height>Dip(130) ||
            phone.Height-playback[0].Bottom>Dip(16))
            throw new InvalidOperationException("Remote section spacing");
        Console.WriteLine("PASS compact phone remote and equal gaps between all sections");
        var remoteLabel=(Label)typeof(LinkPanel).GetField("remoteState",hidden)!.GetValue(collaboration)!;
        var sourceTitle=(Label)typeof(LinkPanel).GetField("sourceTitle",hidden)!.GetValue(collaboration)!;
        var pick=phone.Controls.OfType<ComboBox>().Single();
        void CheckSourceRow(){
            FollowsCaption(pick);
            if(Math.Abs(sourceTitle.Left-playback.First().Left)>1 || Math.Abs(pick.Right-playback.Last().Right)>1)
                throw new Exception($"App field alignment {sourceTitle.Bounds} / {pick.Bounds} vs {playback.First().Left},{playback.Last().Right}");
        }
        var example=System.Text.Json.Nodes.JsonNode.Parse("""
            {"control":true,"singleApp":true,"relay":true,"sourceId":"book","source":"番茄小说",
             "sources":[{"id":"music","name":"Poweramp"},{"id":"book","name":"番茄小说"}]}
            """)!.AsObject();
        collaboration.RenderRemote(example,true);
        CheckSourceRow();
        if(remoteLabel.Text!="单APP模式 · 番茄小说 · 混音中" || pick.SelectedIndex!=1 ||
            !pick.Enabled || sourceTitle.Text!="选择投送音源App" || pick.AccessibleName!=sourceTitle.Text ||
            sourceTitle.PreferredWidth>sourceTitle.Width || sourceTitle.Right>=pick.Left)
            throw new InvalidOperationException($"Single app display {remoteLabel.Text} {sourceTitle.PreferredWidth}/{sourceTitle.Width}");
        Console.WriteLine("PASS remote mode, live Android source, mix state, source selector name and width");
        using(var sample=new Bitmap(phone.Width,phone.Height)){
            phone.DrawToBitmap(sample,new Rectangle(Point.Empty,sample.Size));
            // Native drop-down text is omitted when rendering a hidden window.
            using var g=Graphics.FromImage(sample);
            var textBounds=new Rectangle(pick.Left+Dip(4),pick.Top+2,
                pick.Width-SystemInformation.VerticalScrollBarWidth-Dip(9),pick.Height-4);
            TextRenderer.DrawText(g,pick.Text,pick.Font,textBounds,pick.ForeColor,pick.BackColor,
                TextFormatFlags.SingleLine|TextFormatFlags.VerticalCenter|TextFormatFlags.Left);
            sample.Save(Path.Combine(Settings.Folder,"remote-source.png"));
        }
        example["direct"]=true;example["relay"]=false;
        example["source"]="Poweramp";example["sourceId"]="music";
        collaboration.RenderRemote(example,true);
        if(remoteLabel.Text!="单APP模式 · Poweramp · 手机直投" || pick.SelectedIndex!=0)
            throw new InvalidOperationException($"Changed source or direct route {remoteLabel.Text} / {remoteLabel.Width}");
        example["source"]="";
        collaboration.RenderRemote(example,true);
        if(remoteLabel.Text!="单APP模式 · Poweramp · 手机直投")throw new InvalidOperationException("Source lookup");
        example["sources"]=new System.Text.Json.Nodes.JsonArray();
        example["source"]="番茄小说";
        collaboration.RenderRemote(example,true);
        if(pick.Enabled || remoteLabel.Text!="单APP模式 · 番茄小说 · 手机直投")
            throw new InvalidOperationException("No presets should not hide the actual source");
        Console.WriteLine("PASS direct casting, changed app, fallback label and empty favorites");
        example["source"]=new string('音',60)+"🎧";
        collaboration.RenderRemote(example,true);
        if(!remoteLabel.Text.StartsWith("单APP模式 · 音") || !remoteLabel.Text.EndsWith("… · 手机直投") ||
            remoteLabel.PreferredWidth>remoteLabel.Width) throw new InvalidOperationException("Long label hid the route");
        Console.WriteLine("PASS long application label leaves both mode and route visible");
        example["singleApp"]=false;example["relay"]=true;example["direct"]=false;
        collaboration.RenderRemote(example,true);
        if(pick.Enabled || remoteLabel.Text!="全局媒体 · 混音中")throw new InvalidOperationException("Stale app label in global mode");
        example["paused"]=true;
        collaboration.RenderRemote(example,true);
        if(!remoteLabel.Text.StartsWith("传输已暂停"))throw new InvalidOperationException("Paused indication");
        example["control"]=false;
        collaboration.RenderRemote(example,true);
        if(!remoteLabel.Text.Contains("授权") || pick.Enabled)throw new InvalidOperationException("Control revoked");
        collaboration.RenderRemote(null,false);
        if(remoteLabel.Text!="请先连接手机" || pick.Enabled)throw new InvalidOperationException("Disconnected");
        Console.WriteLine("PASS global mode, paused, no permission and disconnected states clear stale source text");
        var heading=phone.Controls.OfType<Label>().Single(l=>l.Text==Words.Get("RemotePhone"));
        void CheckRetryMenu(){
            using var popup=new ReconnectMenu();
            var handle=popup.Handle;
            popup.SetLayout();popup.PerformLayout();
            var bounds=popup.Command.Bounds;
            // The Chinese menu is 152 DIP wide, not a fixed minimum in pixels.
            var expected=new Size(popup.LogicalToDeviceUnits(Words.English?213:152),
                popup.LogicalToDeviceUnits(58));
            if(bounds.Size!=expected || popup.ClientSize!=expected+new Size(0,4) ||
                !popup.ClientRectangle.Contains(bounds) || popup.Region==null ||
                popup.ShowImageMargin || popup.Items.Count!=1)
                throw new Exception($"Reconnect layout {popup.ClientSize}, item {bounds}");
            using var preview=new Bitmap(popup.Width,popup.Height);
            popup.DrawToBitmap(preview,popup.ClientRectangle);
            preview.Save(Path.Combine(Settings.Folder,Words.English?"retry-menu-en.png":"retry-menu.png"));
            popup.Command.Select();
            popup.DrawToBitmap(preview,popup.ClientRectangle);
            preview.Save(Path.Combine(Settings.Folder,Words.English?"retry-hot-en.png":"retry-hot.png"));
            if(Math.Abs(bounds.Left-(popup.Width-bounds.Right))>2 || Math.Abs(bounds.Top-(popup.Height-bounds.Bottom))>2)
                throw new Exception("Reconnect command off center");
            Console.WriteLine($"PASS rounded reconnect menu, icon and hint {popup.ClientSize} / {bounds}");
        }
        CheckRetryMenu();
        var presses=new PopupAnchor();
        presses.Closing(ToolStripDropDownCloseReason.AppClicked,true);
        if(!presses.Consume() || presses.Consume())throw new Exception("Repeated click must close once and re-arm");
        presses.Closing(ToolStripDropDownCloseReason.AppClicked,false);
        if(presses.Consume())throw new Exception("Outside click must not block re-open");
        presses.Closing(ToolStripDropDownCloseReason.Keyboard,true);
        if(presses.Consume())throw new Exception("Esc must not block re-open");
        Console.WriteLine("PASS duck menu closes on second click, third click can open it again");
        void CheckDuckEditor(){
            var opts=new LinkSettings{Duck=true,Pc=80};
            using var editor=new DuckLevelPanel((v,commit)=>opts.DuckPercent=v);
            editor.Scale(new SizeF(form.DeviceDpi/96f,form.DeviceDpi/96f));
            editor.Display(opts);
            if(editor.Gain.Value!=32 || editor.Presets.Length!=3)throw new Exception("Duck default");
            for(int i=0;i<3;i++){
                editor.Presets[i].PerformClick();editor.Display(opts);
                if(opts.DuckPercent!=new[]{15,32,60}[i])throw new Exception("Ducking preset");
            }
            foreach(int n in new[]{0,100,41,32}){
                opts.DuckPercent=n;editor.Display(opts);
                if(editor.Gain.Value!=n || opts.Pc!=80)throw new Exception("Remote live duck settings");
            }
            foreach(Control element in editor.Controls)
                if(element.Right>editor.Width+1 || element.Bottom>editor.Height+1 ||
                    element is Label l && l.PreferredWidth>l.Width+1)throw new Exception("Duck panel fit: "+element.Text);
            using var sample=new Bitmap(editor.Width,editor.Height);
            editor.DrawToBitmap(sample,editor.ClientRectangle);
            sample.Save(Path.Combine(Settings.Folder,Words.English?"duck-editor-en.png":"duck-editor.png"));
            using(var caption=new ActionButton{Font=duckAmount.Font,CornerRadius=duckAmount.CornerRadius,
                DropArrow=true,Size=duckAmount.Size}){
                caption.Style(Theme.Soft,Theme.Blue,Theme.Soft);
                foreach(int pct in new[]{0,15,32,60,100}){
                    caption.Text=Words.Get("DuckValue",pct);
                    CheckInk(caption,3);
                }
            }
            Console.WriteLine("PASS percent text and arrow centered as one group");
            using var menu=editor.MakeMenu(Dip(11));
            if(!duckAmount.DropArrow || duckAmount.CornerRadius!=8 || menu.Region==null || editor.Region==null ||
                menu.Region.IsVisible(0,0) || menu.Region.IsVisible(menu.Width-1,0) ||
                !menu.Region.IsVisible(menu.Width/2,menu.Height/2))
                throw new Exception("Ducking button and menu rounding");
        }
        CheckDuckEditor();
        Console.WriteLine("PASS local ducking presets, live edits, defaults and independent source level");
        void VerifyDuckHeader(){
            CheckFormRows();
            CheckSourceRow();
            CheckMasterClearance();
            CheckPairLine();
            VerifyTrackLine();
            var desired=TextRenderer.MeasureText(duckKey.Text,duckKey.Font,Size.Empty,
                TextFormatFlags.SingleLine|TextFormatFlags.NoPrefix).Width+Dip(17);
            if(duckKey.AccessibleName!=Words.Get("Duck") || duckKey.Width<desired ||
               Math.Abs((duckAmount.Top+duckAmount.Bottom)-(heading.Top+heading.Bottom))>1 ||
               duckKey.Right>=duckAmount.Left || !duckAmount.Text.Contains("%") ||
               Math.Abs((duckKey.Top+duckKey.Bottom)-(heading.Top+heading.Bottom))>1 ||
               remoteLabel.Right+Dip(8)>duckKey.Left || Math.Abs(phone.ClientSize.Width-duckAmount.Right-Dip(15))>2 ||
               heading.Right>=remoteLabel.Left || remoteLabel.Width<Dip(155))
                throw new InvalidOperationException($"Phone header title={heading.Bounds} state={remoteLabel.Bounds} duck={duckKey.Bounds} need={desired}");
        }
        VerifyDuckHeader();
        Console.WriteLine("PASS single phone ducking checkbox aligned in title row");
        foreach(bool showPicker in new[]{false,true,false}){
            var display = new System.Text.Json.Nodes.JsonObject {
                ["control"]=true,["direct"]=true,["singleApp"]=showPicker,
                ["sources"]=new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject {["id"]="book"}),
                ["source"]="番茄小说"
            };
            collaboration.RenderRemote(display,true);
            if(heading.Top!=remoteLabel.Top || heading.Height!=remoteLabel.Height ||
               heading.Right>=remoteLabel.Left || remoteLabel.PreferredWidth>remoteLabel.Width ||
               playback.Any(button=>button.Top<remoteLabel.Bottom || button.Bottom>phone.Height ||
                    (showPicker && button.Top<=pick.Bottom) || (!showPicker && button.Height<Dip(44))) ||
               (!showPicker && remoteLabel.Text!="全局媒体 · 手机直投"))
               throw new InvalidOperationException("Inline phone transport heading");
        }
        Console.WriteLine("PASS inline global and app status, optional source, larger unobstructed media keys");
        var directState=new System.Text.Json.Nodes.JsonObject{["delay"]=250,["rooms"]=new System.Text.Json.Nodes.JsonArray(
            new System.Text.Json.Nodes.JsonObject{["id"]=a.Id,["on"]=true,["trim"]=-25},
            new System.Text.Json.Nodes.JsonObject{["id"]=b.Id,["on"]=true,["trim"]=75})};
        if(RoomSync.PhoneDelay(directState,800)!=250 || RoomSync.PhoneTrim(directState,a.Id,250)!=-25 ||
           RoomSync.PhoneTrim(directState,b.Id,250)!=75 || RoomSync.PhoneTrim(directState,"unknown",250)!=null)
            throw new InvalidOperationException("Timing route");
        directState["delay"]=0;
        if(RoomSync.PhoneDelay(directState,800)!=800 || RoomSync.PhoneTrim(directState,a.Id,50)!=0)
            throw new InvalidOperationException("Timing bounds");
        Console.WriteLine("PASS main timing follows the active phone, identifies individual rooms and bounds effective delay");
        if(tiles.Any(t=>t.Text.Contains("✓")))throw new InvalidOperationException("Route labels must stay centered");
        if(!tiles.Select(t=>t.AccessibleName).SequenceEqual(new[]{
            "双端投送 · 按各自选择投送","仅电脑投送 · 手机本机播放","仅手机投送 · 电脑本机播放","各自本地 · 停止音箱投送"}))
            throw new InvalidOperationException("Home route wording changed");
        var tray=Field<ContextMenuStrip>("menu");
        if(Field<NotifyIcon>("tray").Visible)throw new InvalidOperationException("Test tray entry");
        Console.WriteLine("PASS layout checks do not register a notification icon");
        foreach(var connected in new[]{true,false}){
            Call("RefreshTray",connected);
            var trayRoutes=tray.Items.OfType<ToolStripMenuItem>().Where(x=>x.Tag!=null && x.Available).ToList();
            if(trayRoutes.Count!=(connected?4:2) || trayRoutes.Any(r=>(r.Tag is OutputChoice)!=connected))
                throw new InvalidOperationException("Wrong tray entries");
            Console.WriteLine("PASS tray and home choices, connected="+connected);
        }
        if(list.Height<Dip(260) || desktop.Controls.OfType<Card>().Any(x=>x.Controls.OfType<ActionButton>()
           .Any(b=>b.Text is "虚拟声卡" or "系统回环")))throw new InvalidOperationException("Desktop not simplified");
        Console.WriteLine("PASS one-line output and expanded room list");
        using(var prefsWindow=new MainForm.PreferencesWindow(form)){
            Realize(prefsWindow);
            var content=prefsWindow.Controls.OfType<Panel>().Single();
            var tabs=new[]{"常规","音频","音量与保护","高级设置","关于"};
            for(int i=0;i<tabs.Length;i++){
                prefsWindow.Navigate(i);
                var page=content.Controls.OfType<Card>().First();
                if(page.AccessibleName!=tabs[i] || page.Bottom>content.Height || page.Right>content.Width ||
                    page.Controls.OfType<Control>().Any(c=>c.Bottom>page.Height || c.Right>page.Width))
                    throw new InvalidOperationException("Settings layout "+tabs[i]);
                if(i==0)FollowsCaption(page.Controls.OfType<ComboBox>().Single());
                if(i==2)SameCenter("warning level",page.Controls.OfType<NumericUpDown>().Single(),
                    page.Controls.OfType<Label>().Single(l=>l.Text=="%"));
                if(i==4 && (page.Controls.Find("AndroidPrivacy",true).Length!=1 || page.Controls.Find("AndroidDownload",true).Length!=1))
                    throw new Exception("About download and privacy shortcuts");
                using var preview=new Bitmap(prefsWindow.Width,prefsWindow.Height);
                prefsWindow.DrawToBitmap(preview,new Rectangle(Point.Empty,preview.Size));
                preview.Save(Path.Combine(Settings.Folder,$"settings-{i}.png"));
                Console.WriteLine("PASS settings "+i);
            }
            void CheckUpdateHints()=>UpdatePollerCheck.Layout(prefsWindow,Field<Label>("updateHint"),
                tray.Items["TrayWindowsUpdate"]!,Field<UpdatePoller>("updatePoller"),
                Field<System.Windows.Forms.Timer>("updateTimer"));
            CheckUpdateHints();
            prefsWindow.Navigate(1);
            var radios=content.Controls.OfType<Card>().First().Controls.OfType<RadioButton>().OrderBy(r=>r.Top).ToArray();
            if(radios.Length!=3 || !radios[0].Checked)throw new Exception("capture defaults");
            radios[2].Checked=true;
            if(Settings.Load().Capture!=CapturePreference.Loopback)throw new Exception("save");
            radios[0].Checked=true;
            if(Settings.Load().Capture!=CapturePreference.Automatic)throw new Exception("restore");
            Console.WriteLine("PASS settings persist automatic and loopback choice");
            prefsWindow.Navigate(0);
            var languages=(ComboBox)prefsWindow.Controls.Find("InterfaceLanguage",true).Single();
            if(languages.Items.Count!=3 || languages.SelectedIndex!=0 || new Settings().Language!="system")
                throw new Exception("Language defaults");
            foreach(string culture in new[]{"zh-SG","zh-CN","zh-Hans","en-US","fr-FR","ja-JP","zh-TW","zh-HK","zh-Hant"}){
                var system=System.Globalization.CultureInfo.GetCultureInfo(culture);
                var en=culture is not ("zh-SG" or "zh-CN" or "zh-Hans");
                if(Words.UseEnglish("system",system)!=en || Words.UseEnglish("zh-CN",system) || !Words.UseEnglish("en",system))
                    throw new Exception("System language: "+culture);
            }
            string? NameChange(string current,string? alias,bool owned,bool undo=false,bool follow=true)=>
                Devices.CableNameChange(current,alias,owned,undo,follow,Devices.CableAlias);
            languages.SelectedIndex=2;
            if(languages.Text!="English" || Devices.CableAlias!="Mi Play" ||
                NameChange("小米妙播",null,true)!="Mi Play" ||
                NameChange("Mi Play","Mi Play",true,true)!="CABLE Input" ||
                NameChange("My studio","小米妙播",true)!=null ||
                NameChange("My studio","小米妙播",true,true)!=null ||
                NameChange("小米妙播",null,false)!=null ||
                NameChange("CABLE Input",null,false)!=null ||
                NameChange("CABLE Input",null,false,follow:false)!="Mi Play")
                throw new Exception("Alias ownership and restoration");
            if(!Words.English || Settings.Load().Language!="en" || form.Text!="CozyTing Link" ||
                prefsWindow.Text!="Settings  ·  CozyTing Link" || !lines[0].Pick.Text.Contains("客厅"))
                throw new Exception("Live English translation / device name");
            VerifyDuckHeader();
            CheckUpdateHints();
            CheckDuckEditor();
            CheckRetryMenu();
            CheckRouteHeader();
            PreviewDownloads("en");
            CheckGearHover();
            var gate=new CastSilence();
            if(gate.Muted || !gate.Set(gate.Id,true) || gate.Set("",false) || !gate.Muted)
                throw new Exception("Session gate");
            var replacement=new CastSilence();
            if(replacement.Muted || replacement.Set(gate.Id,true) || !gate.Set(gate.Id,false) || gate.Muted)
                throw new Exception("Stale command or new session");
            var toggle=Field<SpeakerToggle>("speakerToggle");
            if(toggle.Enabled || toggle.AccessibleName!=Words.Get("MuteHint"))throw new Exception("Idle mute");
            void SaveImage(Control view,string file){
                using var bitmap=new Bitmap(view.Width,view.Height);
                view.DrawToBitmap(bitmap,new Rectangle(Point.Empty,view.Size));
                bitmap.Save(Path.Combine(Settings.Folder,file+".png"));
            }
            for(int i=0;i<tabs.Length;i++){
                prefsWindow.Navigate(i);
                SaveImage(prefsWindow,"en-settings-"+i);
            }
            SaveImage(desktop,"en-desktop");
            SaveImage(collaboration,"en-link");
            foreach(var variant in new[]{"first","code","retry","move"}){
                using var server=new LinkServer();
                using var guide=new PairingGuide(variant=="move",variant=="code"?server:null,variant=="retry");
                Realize(guide);guide.PerformLayout();
                SaveImage(guide,"en-pair-"+variant);
            }
            languages.SelectedIndex=1;
            if(NameChange("Mi Play","Mi Play",true)!="小米妙播" ||
                NameChange("小米妙播",null,true,true)!="CABLE Input")throw new Exception("Legacy alias");
            if(Words.English || Settings.Load().Language!="zh-CN" || form.Text!="窝爱听·Link")
                throw new Exception("Return to Chinese");
            Console.WriteLine("PASS language choices and session-scoped speaker mute");
        }
        using var snapshot=new Bitmap(collaboration.Width,collaboration.Height);
        collaboration.DrawToBitmap(snapshot,new Rectangle(Point.Empty,snapshot.Size));
        snapshot.Save(Path.Combine(Settings.Folder,"link-panel.png"));
        Console.WriteLine("PASS four distinct output buttons embedded in main window");
        foreach (var area in new[]{new Rectangle(0,0,Dip(960),Dip(660)),new Rectangle(0,0,Dip(1366),Dip(720)),new Rectangle(0,0,Dip(1920),Dip(1040))}) {
            FitViewport(area);
            if(!area.Contains(form.Bounds) || desktop.Bounds.IntersectsWith(collaboration.Bounds) ||
                (area.Width<Dip(1000) && collaboration.Top<desktop.Bottom) ||
                (area.Width>Dip(1200) && collaboration.Left<desktop.Right) ||
                (collaboration.Bottom>columns.ClientSize.Height && columns.DisplayRectangle.Height<collaboration.Bottom))
                throw new InvalidOperationException($"Panel overflow in {area} {form.Bounds} {desktop.Bounds} {collaboration.Bounds} {columns.DisplayRectangle}");
            Console.WriteLine($"PASS screen {area.Size} stacked={collaboration.Top>=desktop.Bottom}");
        }
        var primary=new Rectangle(0,0,Dip(1707),Dip(1019));
        var portrait=new Rectangle(Dip(1707),-Dip(289),Dip(1067),Dip(1659));
        if(form.StartupArea(portrait,primary)!=primary || form.StartupArea(primary,portrait)!=primary ||
           form.StartupArea(portrait)!=portrait)throw new InvalidOperationException("Multi-monitor launch");
        var reference=list.Parent!;
        Rectangle[]? baseline=null;
        for(int cycle=0;cycle<4;cycle++){
            foreach(var viewport in new[]{primary,portrait}){
                FitViewport(viewport);
                var stacked=viewport==portrait;
                VerifyDuckHeader();
                var bounds=panels.Select(p=>p.Bounds).Concat(tiles.Select(btn=>btn.Bounds))
                    .Concat(playback.Select(btn=>btn.Bounds)).ToArray();
                if(stacked){
                    if(collaboration.Top<desktop.Bottom || panels.Any(p=>p.Left!=reference.Left || p.Right!=reference.Right))
                        throw new InvalidOperationException("Unequal stacked cards");
                    if(baseline!=null && !baseline.SequenceEqual(bounds))throw new InvalidOperationException("Repeated move drift");
                    baseline=bounds;
                }else if(collaboration.Top!=desktop.Top || collaboration.Left<desktop.Right)
                    throw new InvalidOperationException("Did not return to horizontal layout");
                foreach(var section in panels){
                    if(section.Controls.Cast<Control>().Any(child=>child.Left<0 || child.Right>section.ClientSize.Width+1 ||
                        child.Height<=0 || child.Width<=0 || child.Bottom>section.ClientSize.Height+1))
                        throw new InvalidOperationException("Layout overflow "+section.AccessibleName);
                }
                foreach(var row in new[]{tiles,playback})
                    if(row.Max(r=>r.Width)-row.Min(r=>r.Width)>1 || row.Zip(row.Skip(1),(l,r)=>r.Left-l.Right).Any(v=>v<3))
                        throw new InvalidOperationException("Uneven keys");
                if(cycle==0){
                    using var preview=new Bitmap(collaboration.Width,collaboration.Height);
                    collaboration.DrawToBitmap(preview,new Rectangle(Point.Empty,preview.Size));
                    preview.Save(Path.Combine(Settings.Folder,stacked?"upright.png":"landscape.png"));
                }
            }
        }
        FitViewport(primary);
        Console.WriteLine("PASS prefer landscape at launch and reflow on equal-DPI monitor moves");
        Console.WriteLine("PASS 4 portrait/landscape round trips, aligned cards and keys without drift");
        // Move only this invisible test HWND to exercise the OS monitor lookup.
        var screens=Screen.AllScreens.Select(s=>s.WorkingArea).ToArray();
        var wide=screens.FirstOrDefault(s=>!form.MeasureWorkspace(s).Narrow);
        var tall=screens.FirstOrDefault(s=>s.Height>s.Width && s.Width>=Dip(720));
        if (!wide.IsEmpty && !tall.IsEmpty) {
            foreach (var area in new[]{wide,tall,wide}) {
                form.Location=new Point(area.Left+(area.Width-form.Width)/2,area.Top+(area.Height-form.Height)/2);
                if (Screen.FromControl(form).WorkingArea!=area) throw new Exception("Monitor selection");
                Call("ApplyCurrentMonitor");
                columns.PerformLayout();
                bool stacked=area==tall;
                if (!area.Contains(form.Bounds) || stacked!=(columns.FlowDirection==FlowDirection.TopDown) ||
                    (stacked && panels.Any(c=>c.Right!=reference.Right || c.Left!=reference.Left)) ||
                    (!stacked && collaboration.Left<desktop.Right))
                    throw new Exception($"Monitor reflow: {form.Bounds} / {area}, stacked={stacked}");
            }
            Console.WriteLine("PASS invisible HWND traverses physical landscape, portrait and landscape monitors");
        }
        lines[1].Pick.Checked=false;
        if(Settings.Load().Targets?.Count!=1) throw new InvalidOperationException("Uncheck");
        lines[1].Pick.Checked=true;
        Call("ChangeVolume",null,42);
        Call("ChangeVolume",b.Id,27);
        var prefs=Settings.Load();
        if(prefs.Master!=42 || prefs.SavedLevel(a)!=42 || prefs.SavedLevel(b)!=27 || prefs.Trim(b)!=120)
            throw new InvalidOperationException("Room edits");
        Call("ChangeVolume",null,38);
        prefs=Settings.Load();
        if(prefs.Targets?.Count!=2 || prefs.SavedLevel(a)!=38 || prefs.SavedLevel(b)!=23)
            throw new InvalidOperationException("Master");
        Console.WriteLine("PASS form layout, multi-select, per-room edit, independent timing and second master change");
        var devices=Field<List<Speaker>>("destinations");
        var masterPosition=Field<Fader>("master").Bounds;
        foreach(int count in new[]{4,5,12,2}){
            devices.Clear();
            devices.AddRange([a,b]);
            for(int i=2;i<count;i++)devices.Add(new Speaker($"127.0.0.{i+2}","模拟音箱",$"房间 {i+1}"));
            Call("DisplayList");
            Realize(list);
            list.PerformLayout();
            bool scroll=count>4;
            Console.WriteLine($"list rows={count} client={list.ClientSize} area={list.DisplayRectangle.Size} vertical={list.VerticalScroll.Visible} horizontal={list.HorizontalScroll.Visible}");
            if(lines.Count!=count || list.VerticalScroll.Visible!=scroll || list.HorizontalScroll.Visible ||
               lines.Any(r=>r.Right>list.ClientSize.Width || r.Timing.Right>r.ClientSize.Width))
                throw new InvalidOperationException("Wrong speaker scrollbar or clipping");
            // AutoScrollPosition's setter is a no-op on a hidden form. Use
            // the panel's mouse-wheel handler, as on a physical scroll.
            var wheel=typeof(ScrollableControl).GetMethod("OnMouseWheel",hidden)!;
            if(scroll)for(int i=0;i<count;i++)
                wheel.Invoke(list,[new MouseEventArgs(MouseButtons.None,0,0,0,-120)]);
            if(lines[^1].Bottom>list.ClientSize.Height || lines[^1].Top<0 || Field<Fader>("master").Bounds!=masterPosition)
                throw new InvalidOperationException($"Last room or master: row={lines[^1].Bounds} scroll={list.AutoScrollPosition} display={list.DisplayRectangle} actual={Field<Fader>("master").Bounds} expected={masterPosition}");
            if(scroll)for(int i=0;i<count;i++)
                wheel.Invoke(list,[new MouseEventArgs(MouseButtons.None,0,0,0,120)]);
            if(lines[0].Top!=0)throw new InvalidOperationException("Unable to return to the first room");
        }
        Console.WriteLine("PASS speaker list grows and shrinks with vertical scrolling only, master stays fixed");
        return 0;
    }
}
