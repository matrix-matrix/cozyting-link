using static CozyTing.Theme;
namespace CozyTing;

internal sealed class Fader:Panel
{
    readonly TrackBar track;
    readonly Label percent;
    readonly ActionButton minus,plus;
    readonly System.Windows.Forms.Timer quiet=new(){Interval=70};
    bool editing;
    public bool Editing=>editing;
    public int Value=>track.Value;
    public event Action<int>? Preview;
    public event Action<int>? Committed;
    public void LabelAs(string title)
    {
        track.AccessibleName=title;
        minus.AccessibleName=title+Words.Get("StepDown");
        plus.AccessibleName=title+Words.Get("StepUp");
    }
    public Fader(string title,int width)
    {
        Size=new(width,34);
        BackColor=White;
        track=new TrackBar {Minimum=0,Maximum=100,SmallChange=1,LargeChange=5,TickStyle=TickStyle.None,
            BackColor=White,AutoSize=false,AccessibleName=title,Cursor=Cursors.Hand};
        percent=new Label {Font=Face(9.5f,true),TextAlign=ContentAlignment.MiddleRight,ForeColor=Blue,Text="—"};
        ActionButton Step(string text,int delta,int x) {
            var button=new ActionButton {Text=text,Font=Face(11,true),
                AccessibleName=title+(delta<0?Words.Get("StepDown"):Words.Get("StepUp"))};
            button.SetBounds(x,1,27,29);
            button.Style(Soft,Blue,Soft);
            button.Click+=(_,_)=>{
                if(!track.Enabled)return;
                int next=Math.Clamp(track.Value+delta,track.Minimum,track.Maximum);
                if(next==track.Value)return;
                track.Value=next;
                percent.Text=$"{next}%";
                editing=true;
                Commit();
            };
            return button;
        }
        minus=Step("−",-1,0);
        plus=Step("+",1,width-73);
        track.SetBounds(27,4,width-100,29);
        percent.SetBounds(width-45,0,45,30);
        Controls.AddRange([minus,track,plus,percent]);
        track.Anchor=AnchorStyles.Top|AnchorStyles.Left|AnchorStyles.Right;
        plus.Anchor=percent.Anchor=AnchorStyles.Top|AnchorStyles.Right;
        track.Scroll+=(_,_)=>{
            editing=true;
            percent.Text=$"{track.Value}%";
            Preview?.Invoke(track.Value);
            quiet.Stop();quiet.Start();
        };
        track.MouseUp+=(_,_)=>{if(editing) Commit();};
        quiet.Tick+=(_,_)=>{if(!track.Capture)Commit();};
    }
    public void Display(int? level,bool enabled,int? threshold)
    {
        if((editing || track.Capture) && enabled) return;
        editing=false;
        quiet.Stop();
        minus.Enabled=plus.Enabled=track.Enabled=enabled;
        track.Value=Math.Clamp(level??0,0,100);
        percent.Text=level==null?"—":$"{level}%";
        percent.ForeColor=!enabled?Muted:level>threshold?Danger:Blue;
    }
    void Commit()
    {
        quiet.Stop();
        if(!editing) return;
        editing=false;
        if(track.Enabled) Committed?.Invoke(track.Value);
    }
    protected override void Dispose(bool disposing){if(disposing) quiet.Dispose();base.Dispose(disposing);}
}

internal sealed class SpeakerLine:Panel
{
    public Speaker Device {get; internal set;}
    public readonly CheckBox Pick;
    public readonly CheckBox Mobile,Computer;
    public readonly Label Title;
    bool binding;
    public event Action<int,bool>? SourceEdit;
    public void Sources(bool show,int mask,bool editable){
        binding=true;
        try{
            Pick.Visible=!show;
            Title.Visible=Mobile.Visible=Computer.Visible=show;
            Mobile.Enabled=Computer.Enabled=editable;
            Mobile.Checked=(mask&1)!=0;Computer.Checked=(mask&2)!=0;
            Title.ForeColor=mask!=0?Blue:Primary;
            Title.Text=Pick.Text;
            Title.AccessibleName=Pick.Text;
            Mobile.Text=Words.Get("Phone");Computer.Text=Words.Get("Pc");
            Mobile.AccessibleName=Pick.Text+" · "+Mobile.Text;
            Computer.AccessibleName=Pick.Text+" · "+Computer.Text;
            int x=LogicalToDeviceUnits(show?125:20);
            State.SetBounds(x,State.Top,LogicalToDeviceUnits(217)-x,State.Height);
        }finally{binding=false;}
    }
    public readonly ActionButton Timing;
    public readonly ActionButton Reconnect;
    public readonly ActionButton More;
    readonly ContextMenuStrip actions=new(){ShowImageMargin=false};
    readonly ToolStripMenuItem retryItem=new();
    public event Action? RetryRequested;
    bool retryAvailable,hovered,exposed,showRetry;
    void RevealActions(){
        if(IsDisposed || Disposing)return;
        bool reveal=retryAvailable && !showRetry && (hovered || ContainsFocus || actions.Visible);
        if(exposed==reveal)return;
        exposed=reveal;
        More.Visible=reveal;
        int edge=reveal ? More.Left-LogicalToDeviceUnits(2) : Gain.Left;
        Pick.Width=Math.Max(1,edge-Pick.Left);
        Title.Width=Math.Max(1,edge-Title.Left-LogicalToDeviceUnits(3));
    }
    void RequestRetry(){
        if(!IsDisposed && retryAvailable && retryItem.Enabled)RetryRequested?.Invoke();
    }
    void OpenActions(){
        if(!retryAvailable || !retryItem.Enabled || actions.Visible)return;
        actions.Show(More,0,More.Height);
    }
    protected override bool ProcessCmdKey(ref Message msg, Keys keyData){
        if(retryAvailable && retryItem.Enabled && (keyData==Keys.Apps || keyData==(Keys.Shift|Keys.F10))){
            OpenActions();return true;
        }
        return base.ProcessCmdKey(ref msg,keyData);
    }
    public void ShowReconnect(bool show, bool enabled, bool stalled) {
        retryAvailable=show;
        showRetry=show && stalled;
        if(!show && actions.Visible)actions.Close();
        retryItem.Enabled=More.Enabled=Reconnect.Enabled=show && enabled;
        var caption=Words.Get("RetryName",Pick.Text);
        retryItem.Text=Words.Get("RetryMenu");
        retryItem.AccessibleName=caption;
        retryItem.ToolTipText=Words.Get("RetryOnlyHint");
        More.AccessibleName=Words.Get("DeviceMenu",Pick.Text);
        Reconnect.AccessibleName=caption;
        Reconnect.Visible=showRetry;
        Timing.SetBounds(Timing.Left,LogicalToDeviceUnits(showRetry?3:12),Timing.Width,LogicalToDeviceUnits(showRetry?27:36));
        if(showRetry){
            Reconnect.SetBounds(Timing.Left,LogicalToDeviceUnits(33),Timing.Width,LogicalToDeviceUnits(27));
            Reconnect.Text=Words.Get("RetryOne");
            Reconnect.Style(Soft,Danger,Edge);
        }
        RevealActions();
    }
    public readonly Label State;
    public readonly Fader Gain;
    public void SetCaption(string caption)
    {
        if(Pick.Text==caption)return;
        Pick.Text=Pick.AccessibleName=Title.Text=Title.AccessibleName=caption;
        Mobile.AccessibleName=caption+" · "+Mobile.Text;
        Computer.AccessibleName=caption+" · "+Computer.Text;
        Gain.LabelAs(caption+Words.Get("VolumeSuffix"));
        Timing.AccessibleName=caption+Words.Get("OffsetSuffix");
    }
    public SpeakerLine(Speaker d,bool selected)
    {
        Device=d;
        Size=new(548,65);
        BackColor=White;
        Pick=new CheckBox{Text=d.ToString(),Checked=selected,Font=Face(9.7f,true),AutoEllipsis=true,
            UseMnemonic=false,ForeColor=Primary,AccessibleName=d.ToString(),Cursor=Cursors.Hand};
        Pick.SetBounds(3,5,215,29);
        State=new Label{Font=Face(8.7f),ForeColor=Muted,TextAlign=ContentAlignment.MiddleLeft,AutoEllipsis=true};
        State.SetBounds(20,31,197,23);
        Gain=new Fader(Words.Get("DeviceVolume", d),207){Location=new Point(218,14)};
        Timing=new ActionButton {Font=Face(9,true),AccessibleName=Words.Get("DeviceOffset", d)};
        Timing.SetBounds(435,12,109,36);
        Reconnect=new ActionButton {Font=Face(8.7f,true),Visible=false,AccessibleName=Words.Get("RetryName",d)};
        Reconnect.SetBounds(435,33,109,27);
        Title=new Label{Font=Pick.Font,Text=d.ToString(),AutoEllipsis=true,TextAlign=ContentAlignment.MiddleLeft,UseMnemonic=false,Visible=false};
        Title.SetBounds(3,4,212,26);
        CheckBox Source(int x,int bit,string word,int width){
            var box=new CheckBox{Text=Words.Get(word),Font=Face(8.7f),UseMnemonic=false,Cursor=Cursors.Hand,Visible=false,ForeColor=Primary};
            box.SetBounds(x,30,width,25);
            box.CheckedChanged+=(_,_)=>{if(!binding)SourceEdit?.Invoke(bit,box.Checked);};
            return box;
        }
        Mobile=Source(3,1,"Phone",67);
        Computer=Source(71,2,"Pc",54);
        More=new ActionButton{Text="⋯",Name="DeviceMore",Visible=false,Font=Face(11,true),Cursor=Cursors.Hand};
        More.SetBounds(190,4,24,24);
        More.Style(White,Blue,White);
        More.Click+=(_,_)=>OpenActions();
        actions.Items.Add(retryItem);
        actions.Opening+=(_,args)=>args.Cancel=!retryAvailable || !retryItem.Enabled;
        actions.Opened+=(_,_)=>RevealActions();
        actions.Closed+=(_,_)=>RevealActions();
        retryItem.Click+=(_,_)=>RequestRetry();
        Reconnect.Click+=(_,_)=>RequestRetry();
        Controls.AddRange([Pick,State,Gain,Timing,Title,Mobile,Computer,Reconnect,More]);
        More.BringToFront();
        foreach(var part in new Control[]{Title,Pick,State,More}){
            part.ContextMenuStrip=actions;
            part.MouseEnter+=(_,_)=>{hovered=true;RevealActions();};
            part.MouseLeave+=(_,_)=>{
                if(IsDisposed || Disposing)return;
                var point=PointToClient(Cursor.Position);
                hovered=ClientRectangle.Contains(point) && point.X<Gain.Left && point.Y<Math.Max(Pick.Bottom,Title.Bottom);
                RevealActions();
            };
        }
        MouseMove+=(_,e)=>{
            hovered=e.X<Gain.Left && e.Y<Math.Max(Pick.Bottom,Title.Bottom);
            RevealActions();
        };
        MouseLeave+=(_,_)=>{
            if(!IsDisposed && !Disposing && !ClientRectangle.Contains(PointToClient(Cursor.Position))){
                hovered=false;RevealActions();
            }
        };
        Enter+=(_,_)=>{if(IsHandleCreated)BeginInvoke((Action)RevealActions);};
        Leave+=(_,_)=>{if(IsHandleCreated)BeginInvoke((Action)RevealActions);};
        Disposed+=(_,_)=>actions.Dispose();
        DoubleBuffered=true;
    }
    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        using var pen=new Pen(Edge);
        e.Graphics.DrawLine(pen,0,Height-1,Width,Height-1);
    }
}

internal sealed class TimingDialog:Form
{
    public TimingDialog(Speaker speaker,int group,int initial,Action<int> apply,Func<Task>? test)
    {
        SuspendLayout();
        Text=Words.Get("OffsetTitle");
        BackColor=Canvas;
        Font=Face();
        FormBorderStyle=FormBorderStyle.FixedDialog;
        MinimizeBox=MaximizeBox=ShowInTaskbar=false;
        StartPosition=FormStartPosition.CenterParent;
        AutoScaleDimensions=new SizeF(96,96); AutoScaleMode=AutoScaleMode.Dpi;
        ClientSize=new(422,283);
        Label LabelAt(string t,int y,float pt,bool bold=false)
        {
            var label=new Label{Text=t,ForeColor=bold?Primary:Secondary,Font=Face(pt,bold),AutoEllipsis=true,UseMnemonic=false,
                TextAlign=ContentAlignment.MiddleLeft};
            label.SetBounds(23,y,378,30);
            Controls.Add(label);return label;
        }
        ActionButton ButtonAt(string text,int x,int y,int width)
        {
            var b=new ActionButton{Text=text,Font=Face(10,true)};
            b.SetBounds(x,y,width,37);Controls.Add(b);return b;
        }
        LabelAt(speaker.ToString(),14,12,true);
        LabelAt(Words.Get("OffsetHelp"),49,10);
        var minus=ButtonAt("− 10",23,91,75);
        var input=new NumericUpDown{Minimum=50-group,Maximum=5000-group,Value=initial,Increment=10,
            Font=Face(12,true),TextAlign=HorizontalAlignment.Center,AccessibleName=Words.Get("OffsetMs")};
        input.SetBounds(107,94,116,33);Controls.Add(input);
        var plus=ButtonAt("＋ 10",232,91,75);
        var clear=ButtonAt(Words.Get("Reset"),316,91,82);
        var total=LabelAt("",137,10,true);
        var bounds=LabelAt(Words.Get("OffsetRange", 50-group, 5000-group),171,9.1f);
        var tone=ButtonAt(Words.Get("TestAudio"),23,222,150);
        var close=ButtonAt(Words.Get("Done"),242,222,156);
        close.Style(Blue,White,Blue);
        AcceptButton=close;CancelButton=close;
        int saved=initial;
        var timer=new System.Windows.Forms.Timer{Interval=300};
        void ShowValue(){
            int v=(int)input.Value;
            total.Text=Words.Get("OffsetFormula", group, (v>=0?"+":"−"), Math.Abs(v), group+v);
            minus.Enabled=input.Value>input.Minimum;plus.Enabled=input.Value<input.Maximum;
            clear.Enabled=v!=0;
        }
        bool Commit(){
            timer.Stop();
            int value=(int)input.Value;
            if(value==saved)return true;
            try{apply(value);saved=value;return true;}
            catch(Exception ex){MessageBox.Show(this,ex.Message,Words.Get("OffsetFailed"));input.Value=saved;return false;}
        }
        input.ValueChanged+=(_,_)=>{ShowValue();timer.Stop();timer.Start();};
        plus.Click+=(_,_)=>input.Value=Math.Min(input.Value+10,input.Maximum);
        minus.Click+=(_,_)=>input.Value=Math.Max(input.Value-10,input.Minimum);
        clear.Click+=(_,_)=>input.Value=0;
        timer.Tick+=(_,_)=>Commit();
        tone.Enabled=test!=null;
        tone.Click+=async(_,_)=>{
            if(!Commit()||test==null)return;
            tone.Enabled=false;
            try {await test();} catch(Exception ex){if(!IsDisposed)MessageBox.Show(this,ex.Message,Words.Get("Test"));}
            finally {if(!IsDisposed)tone.Enabled=true;}
        };
        close.Click+=(_,_)=>Close();
        FormClosing+=(_,_)=>{ValidateChildren();Commit();};
        FormClosed+=(_,_)=>timer.Dispose();
        ShowValue();ResumeLayout(true);
    }
}
