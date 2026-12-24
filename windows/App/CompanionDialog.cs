using System.Drawing.Imaging;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed class CompanionDialog : Form
{
    readonly CancellationTokenSource lifetime=new();
    readonly Label version,domain,notice;
    readonly TextBox url;
    readonly PictureBox qr;
    readonly ActionButton cnb,github,copy,save,enlarge,retry;
    CompanionChoices? choices;
    CompanionAsset? selected;
    readonly bool previewing;

    internal static void Open(Form owner)
    {
        using var dialog=new CompanionDialog();
        dialog.ShowDialog(owner);
    }

    internal CompanionDialog(CompanionChoices? preview=null)
    {
        previewing=preview!=null;
        SuspendLayout();
        Text=Words.Get("GetAndroid")+Words.Get("BrandSuffix");
        Font=Face();BackColor=Canvas;
        AutoScaleDimensions=new(96,96);AutoScaleMode=AutoScaleMode.Dpi;
        FormBorderStyle=FormBorderStyle.FixedDialog;
        MaximizeBox=MinimizeBox=ShowInTaskbar=ShowIcon=false;
        StartPosition=FormStartPosition.CenterParent;
        ClientSize=new(684,436);
        AutoScroll=true;

        Label Caption(Control parent,string text,int x,int y,int w,int h,float pt,bool bold=false)
        {
            var label=new Label{Text=text,Font=Face(pt,bold),ForeColor=bold?Primary:Secondary,
                AutoEllipsis=true,TextAlign=ContentAlignment.MiddleLeft,UseMnemonic=false};
            label.SetBounds(x,y,w,h);
            parent.Controls.Add(label);
            return label;
        }
        ActionButton Action(Control parent,string name,string key,int x,int y,int w,EventHandler click)
        {
            var button=new ActionButton{Name=name,Text=Words.Get(key),Font=Face(9.6f,true)};
            button.SetBounds(x,y,w,39);
            button.Click+=click;
            parent.Controls.Add(button);
            return button;
        }

        Caption(this,Words.Get("AndroidQrTitle"),20,13,644,40,16,true);
        Caption(this,Words.Get("AndroidQrGuide"),21,52,642,30,9.5f);
        var card=new Card();
        card.SetBounds(20,94,644,270);
        Controls.Add(card);
        qr=new PictureBox{Name="AndroidQr",AccessibleName=Words.Get("AndroidQr"),BackColor=White,
            SizeMode=PictureBoxSizeMode.CenterImage,Cursor=Cursors.Hand};
        qr.SetBounds(10,10,250,250);
        card.Controls.Add(qr);
        qr.Click+=(_,_)=>Enlarge();
        var line=new Panel{BackColor=Edge};
        line.SetBounds(270,20,1,230);
        card.Controls.Add(line);
        version=Caption(card,"",292,13,332,37,12,true);
        version.Name="AndroidVersion";
        cnb=Action(card,"CnbSource","Cnb",292,60,160,(_,_)=>SelectSource(true));
        github=Action(card,"GitHubSource","AndroidGithub",464,60,160,(_,_)=>SelectSource(false));
        domain=Caption(card,"",292,106,332,28,9.5f,true);
        url=new TextBox{Name="AndroidUrl",AccessibleName=Words.Get("AndroidUrl"),Font=Face(9.2f),
            BackColor=White,ForeColor=Secondary,ReadOnly=true,Multiline=true,TabStop=true,
            WordWrap=true,BorderStyle=BorderStyle.None,ShortcutsEnabled=true};
        url.SetBounds(295,137,329,69);
        card.Controls.Add(url);
        copy=Action(card,"CopyLink","AndroidCopy",292,211,160,(_,_)=>CopyLink());
        save=Action(card,"SaveQr","AndroidSaveQr",464,211,160,(_,_)=>SaveQr());
        notice=Caption(this,"",21,370,352,57,9.3f);
        notice.Name="AndroidStatus";
        enlarge=Action(this,"EnlargeQr","AndroidEnlarge",385,380,164,(_,_)=>Enlarge());
        retry=Action(this,"RetryDownload","RetryCheck",385,380,164,async(_,_)=>await CheckSources());
        var close=Action(this,"CloseDialog","Close",561,380,103,(_,_)=>Close());
        close.DialogResult=DialogResult.Cancel;
        CancelButton=close;
        ResumeLayout(true);
        qr.SizeChanged+=(_,_)=>DrawQr();
        Render(preview);
    }

    protected override async void OnShown(EventArgs e)
    {
        base.OnShown(e);
        var area=Screen.FromControl(Owner??this).WorkingArea;
        if(Width>area.Width || Height>area.Height){
            Size=new(Math.Min(Width,area.Width),Math.Min(Height,area.Height));
            CenterToScreen();
        }
        if(!previewing)await CheckSources();
    }

    async Task CheckSources()
    {
        Render(null);
        var token=lifetime.Token;
        CompanionChoices result;
        try { result=await CompanionDownloads.LoadAsync(token); }
        catch(Exception) { result=new(null,null); }
        if(!token.IsCancellationRequested && !IsDisposed)Render(result);
    }

    void Render(CompanionChoices? available)
    {
        choices=available;
        cnb.Enabled=available?.Cnb!=null;
        github.Enabled=available?.GitHub!=null;
        bool ready=cnb.Enabled || github.Enabled;
        copy.Enabled=ready;
        retry.Visible=!ready && available!=null;
        enlarge.Visible=ready;
        if(ready){
            SelectSource(cnb.Enabled);
            return;
        }
        selected=null;
        DrawQr();
        version.Text=Words.Get(available==null?"AndroidLoading":"AndroidUnavailable");
        domain.Text=url.Text="";
        notice.Text=available==null?"":Words.Get("AndroidTryAgain");
        notice.ForeColor=Danger;
    }

    void SelectSource(bool preferCnb)
    {
        var asset=preferCnb?choices?.Cnb:choices?.GitHub;
        if(asset==null)return;
        selected=asset;
        var active=preferCnb?cnb:github;
        var other=preferCnb?github:cnb;
        active.Style(Blue,White,Blue);
        other.Style(White,Blue,Edge);
        version.Text="Android   ·   v"+asset.Version.TrimStart('v','V');
        domain.Text=new Uri(asset.Url).Host;
        url.Text=asset.Url;
        notice.ForeColor=Secondary;
        notice.Text=other.Enabled?"":Words.Get("AndroidOnlySource",active.Text);
        DrawQr();
    }

    void DrawQr()
    {
        var old=qr.Image;
        qr.Image=null;old?.Dispose();
        int size=Math.Min(qr.ClientSize.Width,qr.ClientSize.Height);
        if(selected!=null && size>0){
            try { qr.Image=CompanionDownloads.Qr(selected.Url,size); }
            catch(Exception){ Error("AndroidQrFailed"); }
        }
        qr.Enabled=save.Enabled=enlarge.Enabled=qr.Image!=null;
    }

    void Error(string key)
    {
        notice.Text=Words.Get(key);notice.ForeColor=Danger;
    }

    void CopyLink()
    {
        if(selected==null)return;
        try {
            Clipboard.SetText(selected.Url);
            notice.Text=Words.Get("AndroidCopied");notice.ForeColor=Green;
        } catch(Exception) {
            url.Focus();url.SelectAll();
            Error("AndroidCopyFailed");
        }
    }

    void SaveQr()
    {
        if(selected==null)return;
        using var picker=new SaveFileDialog{
            FileName="CozyTing-Link-Android-"+selected.Version+".png",
            Title=Words.Get("AndroidSaveQr"),Filter="PNG (*.png)|*.png",DefaultExt="png"};
        try {
            if(picker.ShowDialog(this)!=DialogResult.OK)return;
            using var image=CompanionDownloads.Qr(selected.Url,1200);
            image.Save(picker.FileName,ImageFormat.Png);
            notice.Text=Words.Get("AndroidSaved");notice.ForeColor=Green;
        } catch(Exception){ Error("AndroidSaveFailed"); }
    }

    void Enlarge()
    {
        if(selected==null || qr.Image==null)return;
        var area=Screen.FromControl(this).WorkingArea;
        int side=Math.Min(640*DeviceDpi/96,Math.Min(area.Width,area.Height)-96*DeviceDpi/96);
        if(side<=0)return;
        using var zoom=new Form{Text=version.Text+"  ·  "+domain.Text,AutoScaleMode=AutoScaleMode.None,
            ClientSize=new(side,side),BackColor=White,FormBorderStyle=FormBorderStyle.FixedDialog,
            ShowInTaskbar=false,ShowIcon=false,MinimizeBox=false,MaximizeBox=false,
            KeyPreview=true,StartPosition=FormStartPosition.CenterParent};
        try {
            using var image=CompanionDownloads.Qr(selected.Url,side);
            var picture=new PictureBox{Dock=DockStyle.Fill,Image=image,SizeMode=PictureBoxSizeMode.CenterImage,
                AccessibleName=qr.AccessibleName,Cursor=Cursors.Hand};
            zoom.Controls.Add(picture);
            picture.Click+=(_,_)=>zoom.Close();
            zoom.KeyDown+=(_,e)=>{if(e.KeyCode==Keys.Escape)zoom.Close();};
            zoom.ShowDialog(this);
        } catch(Exception){ Error("AndroidQrFailed"); }
    }

    protected override void Dispose(bool disposing)
    {
        if(disposing && !IsDisposed){
            lifetime.Cancel();lifetime.Dispose();
            qr.Image?.Dispose();
        }
        base.Dispose(disposing);
    }
}
