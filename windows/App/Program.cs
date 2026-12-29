using System.Diagnostics;
using NAudio.MediaFoundation;
using NAudio.CoreAudioApi;
using Microsoft.Win32;

namespace CozyTing;

internal static class Program
{
    const string SessionKey=@"Local\CozyTing.Windows.Session";
    const string StopKey=@"Local\CozyTing.Windows.Stop";
    const string OpenKey=@"Local\CozyTing.Windows.Open";
    const string RunKey=@"Software\Microsoft\Windows\CurrentVersion\Run";
    public static bool LaunchOnLogin
    {
        get => Registry.CurrentUser.OpenSubKey(RunKey)?.GetValue("CozyTing.Windows") is string;
        set {
            using var reg=Registry.CurrentUser.CreateSubKey(RunKey);
            if(value) reg.SetValue("CozyTing.Windows",$"\"{Environment.ProcessPath}\" --tray");
            else reg.DeleteValue("CozyTing.Windows",false);
        }
    }
    [STAThread]
    static int Main(string[] args)
    {
        Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
        Words.Select(Settings.Load().Language);
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        // Installer maintenance must not trigger the single-instance UI or
        // change the user's playback route, pairing or volume preferences.
        if(args.Contains("--cable-setup")){
            try{
                return DriverSetup.Install(null,args.Contains("--install-driver"),args.Contains("--rename"),args.Contains("--hide16"))?0:2;
            }catch(Exception ex){MessageBox.Show(ex.Message,Words.Get("AudioSettings"));return 1;}
        }
        if (args is ["--hide-cable16"] or ["--restore-cable16"]) {
            try { return Devices.ConfigureCable16(args[0] == "--hide-cable16") ? 0 : 2; }
            catch { return 1; }
        }
        using var stop=new EventWaitHandle(false,EventResetMode.AutoReset,StopKey);
        using var open=new EventWaitHandle(false,EventResetMode.AutoReset,OpenKey);
        using var single=new Mutex(true,SessionKey,out bool created);
        bool quit=args.Contains("--quit")||args.Contains("--uninstall");
        if(!created){
            if(!quit) { if(!args.Contains("--tray"))open.Set(); return 0; }
            stop.Set();
            try { if(!single.WaitOne(15000)) return 3; }
            catch(AbandonedMutexException) {}
        }
        if(quit){
            Settings.Load().Restore();
            if(args.Contains("--uninstall")){
                LaunchOnLogin=false;
                bool restored=true;
                try { restored=Devices.RenameCable(true); } catch { restored=false; }
                try { restored=Devices.ConfigureCable16(false) && restored; } catch { restored=false; }
                if(!restored && !args.Contains("--quiet"))
                    MessageBox.Show(Words.Get("RestoreFailed"),Words.Get("Uninstall"));
                if(!args.Contains("--quiet")) Maintenance.Uninstall();
            }
            return 0;
        }
        if(args.Contains("--rename-cable")){
            try { return Devices.RenameCable()?0:2; } catch { return 1; }
        }
        bool diagnostic=args.Contains("--check");
        if(!diagnostic) {
            try { DriverSetup.CompletePending(); } catch { /* Retry after device enumeration. */ }
            Devices.FollowLanguage();
        }
        try {
            MediaFoundationApi.Startup();
            try {
                if(diagnostic) return Task.Run(()=>Check.Run(args)).GetAwaiter().GetResult();
                Application.Run(new MainForm(stop,open,args.Contains("--tray")));
                return 0;
            } finally { MediaFoundationApi.Shutdown(); }
        } catch(Exception ex){
            if(!diagnostic) MessageBox.Show(ex.Message,Words.Get("Brand"),MessageBoxButtons.OK,MessageBoxIcon.Error);
            return 1;
        }
    }
}

internal static class Check
{
    static void Log(string s) => File.AppendAllText(Path.Combine(Settings.Folder,"check.log"),DateTime.Now.ToString("HH:mm:ss.fff")+" "+s+Environment.NewLine);
    public static async Task<int> Run(string[] args)
    {
        Directory.CreateDirectory(Settings.Folder);
        File.WriteAllText(Path.Combine(Settings.Folder,"check.log"),"");
        var opt=Settings.Load();
        try {
            var devices=Devices.Active();
            if(args.Contains("--trace")) MiPlay.Diagnostics();
            var cable=Devices.Cable();
            Log($"Playback endpoints={devices.Count}, virtual={cable!=null}");
            if(args.Contains("--list")){
                var all=MiPlay.Discover();
                Log($"Discovered={all.Count}");
                return all.Count>0?0:1;
            }
            var endpoint=args.Contains("--cable") ? cable??throw new InvalidOperationException(Words.Get("NotInstalled")) : null;
            if(args.Contains("--loop")){
                endpoint??=Devices.Default()??throw new InvalidOperationException(Words.Get("NoOutput"));
                using var loop=new Loop(endpoint.Id);
                var pcm=new float[Aac.Samples];
                int active=0;
                using var enc=new Aac();
                short[] samples=new short[Aac.Samples];
                int encoded=0;
                var sound=Chime.Play(endpoint.Id);
                Thread.Sleep(65);
                var timer=Stopwatch.StartNew();
                for(int j=0;j<140;j++){
                    loop.Read(pcm);
                    if(pcm.Any(v=>Math.Abs(v)>.0003)) active++;
                    for(int k=0;k<pcm.Length;k++) samples[k]=(short)(32767*Math.Clamp(pcm[k],-1f,1f));
                    enc.Encode(samples,(_,n)=>encoded+=n);
                    Thread.Sleep(Math.Max(1,(int)((j+1)*1024.0/48-timer.ElapsedMilliseconds)));
                }
                sound.GetAwaiter().GetResult();
                Log($"WASAPI signal frames={active} encoded={encoded}");
                return active>25 && encoded>0 ? 0:1;
            }
            int index=Array.IndexOf(args,"--to");
            if(index<0 || !MiPlay.Local(args[index+1])) return 2;
            var target=MiPlay.Discover().Find(s=>s.Id==args[index+1])??throw new InvalidOperationException(Words.Get("NoSpeaker"));
            if(endpoint!=null && args.Contains("--route")){
                opt.Route(endpoint);
                if(Devices.Default()?.Id!=endpoint.Id) throw new InvalidOperationException(Words.Get("CannotSwitch"));
                Log("Default playback switched to VB-CABLE");
            }
            using var stream=new Streamer(endpoint?.Id,opt.Delay,args.Contains("--silence"));
            Log($"Connecting. Source={(endpoint==null?"synthetic":"WASAPI")} delay={opt.Delay}");
            var first=await stream.Connect([target.Id],opt.Delay);
            Log($"Connected {first.First?.Phase}, volume={first.First?.Volume}");
            if(args.Contains("--timing")){
                await Task.Delay(900);
                var initial=stream.Stats().First!;
                if(initial.Offset==null) throw new InvalidOperationException(Words.Get("MissingTime"));
                foreach(int adjustment in new[]{60,0}) {
                    int before=stream.Stats().First!.TimingAcks;
                    stream.Adjust(target.Id,adjustment);
                    var watch=Stopwatch.StartNew();
                    Remote remote;
                    do {
                        await Task.Delay(90);
                        remote=stream.Stats().First!;
                    } while(remote.TimingAcks<=before && watch.ElapsedMilliseconds<3500);
                    Log($"Room compensation={adjustment}ms delta={remote.Offset-initial.Offset}us RTSP acknowledgements={remote.TimingAcks}");
                    if(remote.TimingAcks<=before || remote.Offset!=initial.Offset+adjustment*1000L)
                        throw new InvalidOperationException(Words.Get("DelayUnconfirmed"));
                    await Task.Delay(600);
                }
            }
            for(int t=0;t<12;t++){
                if((t==2 || t==6) && !args.Contains("--silence")) {
                    Log("Ascending chime");
                    await stream.TestSound();
                    t+=2;
                }
                await Task.Delay(1000);
                var r=stream.Stats().First!;
                Log($"{r.Phase} written={r.Written} acks={r.Acks} timer={r.Timers} retries={r.Reconnects} pcm={stream.Frames} signal={stream.Active} dropped={stream.Dropped} {r.Error}");
            }
            var result=stream.Stats().First!;
            bool success=result.Phase=="streaming" && (stream.Active>65 || args.Contains("--silence")) && result.Written>300 && result.Reconnects==0 && (result.Timers>0 || result.Acks>0);
            Log(success?"PASS":"FAIL");
            return success?0:1;
        } catch(Exception ex){ Log(ex.ToString()); return 1; }
        finally {
            if(args.Contains("--route")) opt.Restore();
            Log("Session ended");
        }
    }
}
