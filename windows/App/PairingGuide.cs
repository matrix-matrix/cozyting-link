using static CozyTing.Theme;

namespace CozyTing;

// Both dialogs are opened only from a user gesture. Automatic discovery stays silent.
internal sealed class PairingGuide : Form
{
    readonly System.Windows.Forms.Timer clock=new(){Interval=300};
    readonly Panel body;
    readonly LinkServer? pairing;
    readonly Label note;
    readonly ActionButton primary;
    bool expired;
    Label Caption(Control parent,string text,int x,int y,int w,int h,float size=10,bool bold=false,Color? color=null){
        var item=new Label{Text=text,Font=Face(size,bold),ForeColor=color??(bold?Primary:Secondary),
            UseMnemonic=false,TextAlign=ContentAlignment.MiddleLeft,BackColor=parent.BackColor};
        item.SetBounds(x,y,w,h);parent.Controls.Add(item);return item;
    }
    ActionButton Action(Control parent,string text,int x,int y,int width,DialogResult result,bool filled=false){
        var btn=new ActionButton{Text=text,Font=Face(10,true),DialogResult=result,AccessibleName=text};
        btn.SetBounds(x,y,width,38);
        if(filled)btn.Style(Blue,White,Blue);
        parent.Controls.Add(btn);return btn;
    }
    void Step(int index,int y,string title,string detail){
        var count=Caption(body,index.ToString(),18,y+3,31,31,11,true,Blue);
        count.TextAlign=ContentAlignment.MiddleCenter;count.BackColor=Soft;
        Caption(body,title,62,y,461,25,10.5f,true);
        Caption(body,detail,62,y+25,456,43,9.5f).TextAlign=ContentAlignment.TopLeft;
    }
    internal PairingGuide(bool paired,LinkServer? server=null,bool retry=false){
        pairing=server;
        bool code=server!=null;
        string heading=code?Words.Get("CodeTitle"):paired?Words.Get("MoveTitle"):retry?Words.Get("NoneFound"):Words.Get("ConnectTitle");
        Text=heading+Words.Get("BrandSuffix");
        SuspendLayout();
        AutoScaleDimensions=new(96,96);AutoScaleMode=AutoScaleMode.Dpi;
        Font=Face();BackColor=Canvas;ShowIcon=ShowInTaskbar=false;
        StartPosition=FormStartPosition.CenterParent;
        FormBorderStyle=FormBorderStyle.FixedDialog;MaximizeBox=MinimizeBox=false;
        ClientSize=new(584,438);
        AutoScroll=true;
        Caption(this,heading,22,14,520,40,16,true);
        body=new Card();body.SetBounds(22,66,540,244);Controls.Add(body);
        note=Caption(this,"",23,316,536,53,9.5f);
        if(!code){
            Step(1,16,Words.Get("SameLan"),Words.Get("LanHint"));
            Step(2,88,Words.Get("OpenPcLink"),paired?
                Words.Get("KeepOpen"): Words.Get("HomeDiscovery"));
            Step(3,160,paired?Words.Get("SelectIp"):Words.Get("ScanPair"),
                paired?Words.Get("NoNewCode"):
                Words.Get("CodeInstructions"));
            note.Text=retry?Words.Get("NoDiscoveryHelp")
                :Words.Get("ManualDiscovery");
            CancelButton=Action(this,Words.Get("Cancel"),23,378,92,DialogResult.Cancel);
            Action(this,Words.Get("ManualIp"),264,378,137,DialogResult.Retry);
            primary=Action(this,retry?Words.Get("Refresh"):Words.Get("StartSearch"),411,378,151,DialogResult.OK,true);
        }else{
            Caption(body,Words.Get("Code"),20,14,486,26,10,true,Secondary);
            var pin=Caption(body,"",21,48,495,70,28,true,Blue);
            pin.AccessibleName=Words.Get("CodeHint");pin.TextAlign=ContentAlignment.MiddleCenter;pin.BackColor=Soft;
            var remaining=Caption(body,"",22,121,490,31,9.5f);
            remaining.TextAlign=ContentAlignment.MiddleCenter;
            Caption(body,Words.Get("NoPrompt"),19,161,490,26,10.5f,true);
            Caption(body,Words.Get("OpenPair"),19,188,499,47,9.5f).TextAlign=ContentAlignment.TopLeft;
            var check=Action(this,Words.Get("VerifyOptional"),22,378,162,DialogResult.None);
            check.Click+=(_,_)=>{
                var id=string.Join(" ",server!.Fingerprint[..12].Chunk(4).Select(chunk=>new string(chunk)));
                note.Text=Words.Get("PcId")+id+Words.Get("CheckIds");
            };
            note.Text=Words.Get("GrantInfo");
            primary=Action(this,Words.Get("CancelPair"),412,378,150,DialogResult.Cancel);
            CancelButton=primary;
            void RefreshCode(){
                if(server!.Paired){DialogResult=DialogResult.OK;return;}
                var seconds=server.Seconds;
                if(seconds<=0){
                    expired=true;clock.Stop();pin.Text=Words.Get("Expired");remaining.Text=Words.Get("GetCode");
                    CancelButton=null;
                    primary.Text=primary.AccessibleName=Words.Get("Regenerate");
                    primary.DialogResult=DialogResult.Retry;
                    note.Text=server.Error!=""?server.Error:Words.Get("CheckLan");
                    return;
                }
                pin.Text=string.Join("  ",server.Code.ToCharArray());
                remaining.Text=server.Error!=""?server.Error:Words.Get("TimeLeft", seconds);
            }
            clock.Tick+=(_,_)=>RefreshCode();
            RefreshCode();if(!expired)clock.Start();
        }
        if(!code)AcceptButton=primary;
        ResumeLayout(true);
    }
    protected override void OnFormClosed(FormClosedEventArgs e){
        clock.Stop();
        if(pairing is {Paired:false})pairing.CancelPairing();
        base.OnFormClosed(e);
    }
    protected override void Dispose(bool disposing){
        if(disposing)clock.Dispose();
        base.Dispose(disposing);
    }
}
