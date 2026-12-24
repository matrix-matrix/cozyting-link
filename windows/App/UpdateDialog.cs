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
        updater=new UpdateDialog(current,()=>session!=null,()=>!busy && !closing && !testing);
        updater.Show(this);
    }
}

internal sealed class UpdateDialog:Form
{
    readonly Version current;
    readonly Func<bool> casting,ready;
    readonly WindowsUpdates service=new();
    readonly CancellationTokenSource cancel=new();
    readonly Label statusLine,notes,source;
    readonly ActionButton action,close;
    readonly ProgressBar progress;
    WindowsRelease? candidate;
    bool running,installing;

    internal UpdateDialog(Version installed,Func<bool> active,Func<bool> mayInstall)
    {
        current=installed;casting=active;ready=mayInstall;
        SuspendLayout();
        Text="检查更新 · 窝爱听·Link Windows";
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
        Line("窝爱听·Link  ·  Windows",14,36,15,Primary,true);
        Line($"当前版本  v{installed.ToString(3)}     /     x64",53,24,9.5f,Secondary);
        statusLine=Line("正在检查 Windows 版本…",85,33,12,Blue,true);
        notes=Line("",119,66,9.5f,Secondary);
        progress=new ProgressBar{Visible=false,Style=ProgressBarStyle.Continuous};
        progress.SetBounds(24,190,420,7);Controls.Add(progress);
        source=Line("手动检查  ·  GitHub / matrix-matrix / cozyting",202,35,9,Muted);
        close=ButtonAt("关闭",24,118);
        action=ButtonAt("检查更新",248,196);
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
        running=true;action.Enabled=false;close.Text="取消";
        var token=cancel.Token;
        string? local=null;
        var release=candidate;
        try{
            if(release==null){
                State("正在检查 Windows 版本…","检查期间可以继续使用当前投送。",Blue);
                var found=await service.CheckAsync(token);
                if(token.IsCancellationRequested)return;
                if(found==null){
                    State("暂无 Windows 更新信息","当前发布没有提供 Windows 更新清单。请稍后重试。",Secondary);
                }else if(found.NewerThan(current)){
                    candidate=found;
                    State($"发现 Windows 新版本  {found.Tag}",found.Notes,Blue);
                    notes.AccessibleDescription=found.Notes;
                    source.Text=$"GitHub  ·  清单签名已验证  ·  {found.Size/1048576.0:F1} MB";
                }else{
                    State("当前已是最新版本",$"Windows 最新正式版为 {found.Tag}。仅 Android 更新时无需升级电脑端。",Green);
                    source.Text=$"GitHub  ·  清单签名已验证  ·  刚刚检查 {DateTime.Now:HH:mm}";
                }
                return;
            }

            if(!ready()){
                MessageBox.Show(this,"请等投送切换或测试音结束后再安装。","正在切换");return;
            }
            bool agreed=casting();
            if(agreed && !ConfirmStop())return;
            progress.Value=0;progress.Visible=true;
            action.Text="下载中…";
            State("正在下载 "+release.Tag,"下载完成后将校验安装包。安装时会关闭并重新打开窝爱听·Link。",Blue);
            var reporter=new Progress<int>(v=>{if(!IsDisposed && !token.IsCancellationRequested)progress.Value=v;});
            local=await service.DownloadAsync(release,reporter,token);
            token.ThrowIfCancellationRequested();
            if(!ready() || (casting() && !agreed && !ConfirmStop())){
                State("安装已取消","未更改已安装的版本。",Secondary);return;
            }
            token.ThrowIfCancellationRequested();
            WindowsUpdates.Launch(local,release,current);
            installing=true;local=null;
            State("已启动安装程序","请等待安装完成。安装后会重新打开窝爱听·Link。",Green);
            Close();
        }catch(OperationCanceledException) when(token.IsCancellationRequested){}
        catch(Exception ex){
            if(token.IsCancellationRequested)return;
            bool invalid=ex is CryptographicException or FormatException or System.Text.Json.JsonException or InvalidDataException or KeyNotFoundException;
            State(release==null?"检查更新失败":"未能开始安装",invalid?"更新信息或文件未通过校验。请重新检查。":
                ex is HttpRequestException or OperationCanceledException?"无法从 GitHub 获取文件。请检查网络后重试。":
                "请确认安装目录和磁盘空间可用，稍后重试。",Danger);
            candidate=null;source.Text="GitHub / matrix-matrix / cozyting";
        }finally{
            if(local!=null)WindowsUpdates.Remove(local);
            running=false;
            if(!IsDisposed && !token.IsCancellationRequested){
                progress.Visible=false;close.Text="关闭";action.Enabled=true;
                action.Text=candidate!=null?"下载并安装":"重新检查";
            }
        }
    }
    bool ConfirmStop()=>MessageBox.Show(this,
        "安装会停止本次电脑投送和双端混音。配对与设置会保留。继续下载并安装吗？",
        "投送正在运行",MessageBoxButtons.OKCancel,MessageBoxIcon.Information,MessageBoxDefaultButton.Button2)==DialogResult.OK;
}
