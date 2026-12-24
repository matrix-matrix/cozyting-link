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
        string heading=code?"在手机上输入配对码":paired?"更新已配对手机的地址":retry?"没有找到手机":"连接你的手机";
        Text=heading+"  ·  窝爱听·Link";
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
            Step(1,16,"连接同一个家庭网络","手机连 Wi-Fi，电脑可以用网线。请在可信的专用网络中配对。");
            Step(2,88,"手机打开窝爱听·Link → 电脑协同",paired?
                "保持手机亮屏，点下方「开始搜索」。": "首次配对时，停在手机的 Link 首页也能被发现。");
            Step(3,160,paired?"选中这台手机，点「更新地址」":"搜索手机，选中后点「开始配对」",
                paired?"更新时可能需要确认 Windows 管理员请求。无需重新输码。":
                "按提示确认 Windows 管理员请求，然后在手机输入电脑显示的 6 位配对码。");
            note.Text=retry?"请检查访客网络、设备隔离和应用的局域网权限。也可以手动填写手机「电脑协同」页的 Wi-Fi 地址。"
                :"搜不到时，可以手动填写手机「电脑协同」页的 Wi-Fi 地址。";
            CancelButton=Action(this,"取消",23,378,92,DialogResult.Cancel);
            Action(this,"手动填地址",264,378,137,DialogResult.Retry);
            primary=Action(this,retry?"重新搜索":"开始搜索",411,378,151,DialogResult.OK,true);
        }else{
            Caption(body,"配对码",20,14,486,26,10,true,Secondary);
            var pin=Caption(body,"",21,48,495,70,28,true,Blue);
            pin.AccessibleName="六位配对码";pin.TextAlign=ContentAlignment.MiddleCenter;pin.BackColor=Soft;
            var remaining=Caption(body,"",22,121,490,31,9.5f);
            remaining.TextAlign=ContentAlignment.MiddleCenter;
            Caption(body,"手机没有自动打开？",19,161,490,26,10.5f,true);
            Caption(body,"解锁手机，打开窝爱听·Link → 电脑协同，输入上方 6 位数字并点「确认配对」。",19,188,499,47,9.5f).TextAlign=ContentAlignment.TopLeft;
            var check=Action(this,"核对设备（可选）",22,378,162,DialogResult.None);
            check.Click+=(_,_)=>{
                var id=string.Join(" ",server!.Fingerprint[..12].Chunk(4).Select(chunk=>new string(chunk)));
                note.Text="电脑编号    "+id+"\n可在手机上点「核对设备」。两端编号不同，请取消配对。";
            };
            note.Text="配对后自动开启双向遥控和电脑接收手机声音。有无感权限时，电脑可在手机锁屏后发起投送。配对不会自动投送，权限可随时关闭。";
            primary=Action(this,"取消配对",412,378,150,DialogResult.Cancel);
            CancelButton=primary;
            void RefreshCode(){
                if(server!.Paired){DialogResult=DialogResult.OK;return;}
                var seconds=server.Seconds;
                if(seconds<=0){
                    expired=true;clock.Stop();pin.Text="已失效";remaining.Text="请重新生成配对码";
                    CancelButton=null;
                    primary.Text=primary.AccessibleName="重新生成";
                    primary.DialogResult=DialogResult.Retry;
                    note.Text=server.Error!=""?server.Error:"请保持手机亮屏，检查是否在同一专用网络，或在手机上打开「电脑协同」。";
                    return;
                }
                pin.Text=string.Join("  ",server.Code.ToCharArray());
                remaining.Text=server.Error!=""?server.Error:$"剩余 {seconds} 秒";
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
