using System.Security.Cryptography;
using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    UpdateDialog? updater;
    void CheckWindowsUpdate()
    {
        ShowApp();
        if(updater is {IsDisposed:false}){updater.Activate();return;}
        var current=typeof(MainForm).Assembly.GetName().Version!;
        updatePoller.Cancel();
        updater=new UpdateDialog(current,()=>session!=null,()=>!busy && !closing && !testing,updatePoller.Record);
        updater.Show(this);
    }
}

internal sealed class UpdateDialog:Form
{
    readonly Version current;
    readonly Func<bool> casting,ready;
    readonly Action<WindowsRelease?> checkedRelease;
    readonly WindowsUpdates service=new();
    readonly CancellationTokenSource cancel=new();
    readonly Label statusLine,notes,source;
    readonly ActionButton action,close;
    readonly ProgressBar progress;
    WindowsRelease? candidate;
    bool running,installing;

    internal UpdateDialog(Version installed,Func<bool> active,Func<bool> mayInstall,Action<WindowsRelease?> checkedRelease)
    {
        current=installed;casting=active;ready=mayInstall;this.checkedRelease=checkedRelease;
        SuspendLayout();
        Text=Words.Get("UpdateTitle");
        BackColor=Canvas;Font=Face();
        FormBorderStyle=FormBorderStyle.FixedDialog;
        MinimizeBox=MaximizeBox=ShowInTaskbar=false;
        StartPosition=FormStartPosition.CenterParent;
        AutoScaleDimensions=new SizeF(96,96);AutoScaleMode=AutoScaleMode.Dpi;
        ClientSize=new(468,320);
        Label Line(string text,int y,int h,float size,Color color,bool bold=false){
            var c=new Label{Text=text,ForeColor=color,Font=Face(size,bold),UseMnemonic=false,
                AutoEllipsis=true,TextAlign=ContentAlignment.MiddleLeft};
            c.SetBounds(24,y,420,h);Controls.Add(c);return c;
        }
        ActionButton ButtonAt(string text,int x,int w){
            var b=new ActionButton{Text=text,Font=Face(10,true)};
            b.SetBounds(x,256,w,41);Controls.Add(b);return b;
        }
        Line(Words.Get("WindowsApp"),14,36,15,Primary,true);
        Line(Words.Get("Version", installed.ToString(3)),53,24,9.5f,Secondary);
        statusLine=Line(Words.Get("Checking"),85,33,12,Blue,true);
        notes=Line("",119,66,9.5f,Secondary);
        progress=new ProgressBar{Visible=false,Style=ProgressBarStyle.Continuous};
        progress.SetBounds(24,190,420,7);Controls.Add(progress);
        source=Line(Words.Get("ManualCheck"),202,35,9,Muted);
        close=ButtonAt(Words.Get("Close"),24,118);
        action=ButtonAt(Words.Get("CheckUpdates"),248,196);
        action.Style(Blue,White,Blue);
        close.Click+=(_,_)=>Close();
        action.Click+=async(_,_)=>await RunAsync();
        CancelButton=close;
        FormClosed+=(_,_)=>{cancel.Cancel();cancel.Dispose();};
        Shown+=async(_,_)=>await RunAsync();
        ResumeLayout(false);
    }

    void State(string title,string body,Color color){
        statusLine.Text=title;statusLine.ForeColor=color;notes.Text=body;
    }

    async Task RunAsync()
    {
        if(running || installing)return;
        running=true;action.Enabled=false;close.Text=Words.Get("Cancel");
        var token=cancel.Token;
        string? local=null;
        var release=candidate;
        try{
            if(release==null){
                State(Words.Get("Checking"),Words.Get("KeepCasting"),Blue);
                var found=await service.CheckAsync(token);
                if(token.IsCancellationRequested)return;
                checkedRelease(found);
                if(found==null){
                    State(Words.Get("NoRelease"),Words.Get("NoManifest"),Secondary);
                }else if(found.NewerThan(current)){
                    candidate=found;
                    State(Words.Get("UpdateFound", found.Tag),found.Notes,Blue);
                    notes.AccessibleDescription=found.Notes;
                    source.Text=Words.Get("Verified", found.Source, found.Size/1048576.0);
                }else{
                    State(Words.Get("UpToDate"),Words.Get("Latest", found.Tag),Green);
                    source.Text=Words.Get("VerifiedTime", found.Source, DateTime.Now);
                }
                return;
            }

            if(!ready()){
                MessageBox.Show(this,Words.Get("WaitInstall"),Words.Get("Switching"));return;
            }
            bool agreed=casting();
            if(agreed && !ConfirmStop())return;
            progress.Value=0;progress.Visible=true;
            action.Text=Words.Get("Downloading");
            State(Words.Get("Progress")+release.Tag,Words.Get("VerifyLater"),Blue);
            var reporter=new Progress<int>(v=>{if(!IsDisposed && !token.IsCancellationRequested)progress.Value=v;});
            local=await service.DownloadAsync(release,reporter,token);
            token.ThrowIfCancellationRequested();
            if(!ready() || (casting() && !agreed && !ConfirmStop())){
                State(Words.Get("InstallCancelled"),Words.Get("NoChange"),Secondary);return;
            }
            token.ThrowIfCancellationRequested();
            WindowsUpdates.Launch(local,release,current);
            installing=true;local=null;
            State(Words.Get("InstallerStarted"),Words.Get("InstallWait"),Green);
            Close();
        }catch(OperationCanceledException) when(token.IsCancellationRequested){}
        catch(Exception ex){
            if(token.IsCancellationRequested)return;
            bool invalid=ex is CryptographicException or FormatException or System.Text.Json.JsonException or InvalidDataException or KeyNotFoundException;
            State(release==null?Words.Get("UpdateError"):Words.Get("InstallError"),invalid?Words.Get("InvalidRelease"):
                ex is HttpRequestException or OperationCanceledException?Words.Get("NetworkError"):
                Words.Get("DiskError"),Danger);
            candidate=null;source.Text=Words.Get("Channels");
        }finally{
            if(local!=null)WindowsUpdates.Remove(local);
            running=false;
            if(!IsDisposed && !token.IsCancellationRequested){
                progress.Visible=false;close.Text=Words.Get("Close");action.Enabled=true;
                action.Text=candidate!=null?Words.Get("Install"):Words.Get("RetryCheck");
            }
        }
    }
    bool ConfirmStop()=>MessageBox.Show(this,
        Words.Get("StopConfirm"),
        Words.Get("CastingNow"),MessageBoxButtons.OKCancel,MessageBoxIcon.Information,MessageBoxDefaultButton.Button2)==DialogResult.OK;
}
