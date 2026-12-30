using static CozyTing.Theme;
namespace CozyTing;

// Popup content is kept separate from the audio state. A slider preview
// never changes the user's PC fader, speaker volumes or source assignment.
internal sealed class DuckLevelPanel : Panel
{
    readonly Label summary;
    internal readonly Fader Gain;
    internal readonly ActionButton[] Presets;
    static readonly (int value,string word)[] levels=[(15,"DuckBooks"),(32,"DuckStandard"),(60,"DuckLight")];
    internal DuckLevelPanel(Action<int,bool> changed){
        SuspendLayout();
        BackColor=White;
        Size=new Size(354,201);
        AccessibleName=Words.Get("DuckRetain");
        Label Caption(string text,int x,int y,int w,int h,bool strong=false){
            var label=new Label{Text=text,Font=Face(strong?10.3f:9f,strong),ForeColor=strong?Primary:Secondary,
                TextAlign=ContentAlignment.MiddleLeft,UseMnemonic=false};
            label.SetBounds(x,y,w,h);Controls.Add(label);return label;
        }
        Caption(Words.Get("DuckRetain"),15,9,325,28,true);
        Gain=new Fader(Words.Get("DuckRetain"),324){Location=new Point(15,43)};
        Controls.Add(Gain);
        Gain.Preview+=v=>changed(v,false);
        Gain.Committed+=v=>changed(v,true);
        Caption(Words.Get("DuckZero"),15,75,100,21);
        Caption(Words.Get("DuckFull"),117,75,222,21).TextAlign=ContentAlignment.MiddleRight;
        Presets=new ActionButton[levels.Length];
        for(int i=0;i<levels.Length;i++){
            var (value,key)=levels[i];
            var b=new ActionButton{Text=$"{Words.Get(key)} {value}%",Font=Face(9.3f,true),Name="DuckPreset"+value};
            b.SetBounds(15+i*111,107,102,35);
            b.Click+=(_,_)=>changed(value,true);
            Controls.Add(b);Presets[i]=b;
        }
        summary=Caption("",15,153,324,32);
        summary.TextAlign=ContentAlignment.MiddleCenter;
        summary.Name="DuckingResult";
        ResumeLayout(true);
    }
    internal ToolStripDropDown MakeMenu(int radius){
        var host=new ToolStripControlHost(this){
            Margin=Padding.Empty,Padding=Padding.Empty,AutoSize=false,Size=this.Size};
        var popup=new ToolStripDropDown{
            AutoSize=false,Padding=new Padding(1),BackColor=White,Renderer=new PopupBorder(),
            AccessibleName=Words.Get("DuckRetain")};
        popup.Items.Add(host);
        popup.Size=new Size(Width+2,Height+2);
        PopupBorder.Round(popup,radius);
        PopupBorder.Round(this,radius-1);
        return popup;
    }
    internal void Display(LinkSettings mix){
        int v=mix.DuckPercent;
        Gain.Display(v,true,null);
        for(int i=0;i<levels.Length;i++){
            var match=levels[i].value==v;
            Presets[i].Style(match?Soft:Canvas,match?Blue:Secondary,match?Blue:Canvas);
        }
        summary.Text=mix.Duck ? Words.Get("DuckExample",mix.Pc,(mix.Pc*v/100m).ToString("0.##")):Words.Get("DuckOff");
    }
}

internal sealed partial class LinkPanel
{
    readonly ActionButton duckLevel;
    readonly PopupAnchor duckToggle=new();
    ToolStripDropDown? duckMenu;
    DuckLevelPanel? duckEditor;
    void ShowDuckMenu(){
        if(owner.BtLive || IsDisposed || duckToggle.Consume())return;
        if(duckMenu?.Visible==true){duckMenu.Close();return;}
        duckMenu?.Dispose();
        var panel=new DuckLevelPanel((v,commit)=>owner.ChangeDuckPercent(v,commit));
        duckEditor=panel;
        panel.Scale(new SizeF(DeviceDpi/96f,DeviceDpi/96f));
        panel.Display(settings);
        var popup=panel.MakeMenu(LogicalToDeviceUnits(11));
        duckMenu=popup;
        duckToggle.Track(popup,duckLevel);
        popup.Closed+=(_,_)=>{
            if(duckMenu!=popup)return;
            duckEditor=null;
            // ToolStrip dispatch may still be using the item when Closed fires.
            if(!IsDisposed && IsHandleCreated)BeginInvoke((Action)(()=>{
                if(duckMenu==popup)duckMenu=null;
                popup.Dispose();
            }));
        };
        popup.Show(duckLevel,new Point(duckLevel.Width-popup.Width,duckLevel.Height+4));
    }
    internal void RefreshDucking(){
        if(IsDisposed || duckLevel==null)return;
        var previous=binding;
        binding=true;
        try{
            duck.Checked=settings.Duck;
            duck.Enabled=duckLevel.Enabled=!owner.BtLive;
            duckLevel.Text=Words.Get("DuckValue",settings.DuckPercent)+" ▾";
            duckLevel.AccessibleName=Words.Get("DuckRetain")+" "+settings.DuckPercent+"%";
            duckLevel.Style(settings.Duck?Soft:Canvas,settings.Duck?Blue:Secondary,settings.Duck?Soft:Canvas);
            if(owner.BtLive)duckMenu?.Close();
            else duckEditor?.Display(settings);
        }finally{binding=previous;}
    }
}
