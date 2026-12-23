namespace CozyTing;

internal static class SystemVolumeCheck
{
    sealed class Device(float initial, bool muted) : IRenderLevel
    {
        public string Id { get; set; } = "example";
        public bool IsDefault { get; set; } = true;
        public bool Changed => true; // Include self notifications and duplicates.
        public int Writes;
        public bool Disposed;
        public SystemLevel State = new(initial, muted);
        public SystemLevel Read() => State;
        public void SetMute(bool mute) { State = State with { Muted = mute }; Writes++; }
        public void SetVolume(float scalar) { State = State with { Scalar = scalar }; Writes++; }
        public void Dispose() => Disposed = true;
    }

    public static async Task Run(Receiver a,Receiver b,Streamer stream,RoomMix mix,Action<bool,string> check)
    {
        var cable = new Device(.9902f, false);
        int changes = 0;
        var before = cable.State;
        int Submit(int next) {
            changes++;
            next = SystemVolume.SafeTarget(next,mix,true,60);
            if (!mix.Apply(null,next,true,60,_=>false,stream.Volume)) throw new Exception("unexpected prompt");
            return mix.Master!.Value;
        }
        async Task WaitFor(int value,int? second=null) {
            int roomB=second??value;
            for (int i=0; i<150 && (a.Volume!=value||b.Volume!=roomB); i++) await Task.Delay(40);
            check(a.Volume==value && b.Volume==roomB && mix.Master==value,"Windows reached both receivers at "+value);
        }
        using (var volume = new SystemVolume(cable, muted=>stream.OutputMuted=muted, Submit)) {
            volume.Mirror(mix.Master!.Value);
            volume.Poll();
            check(cable.State.Percent==45 && changes==0,"system adopts master without a room command");
            mix.Apply(b.Ip,33,true,60,_=>false,stream.Volume);
            for (int i=0;i<100 && b.Volume!=33;i++) await Task.Delay(40);
            volume.Poll();
            check(a.Volume==45 && b.Volume==33 && cable.State.Percent==45,"single room change leaves Windows alone");
            cable.SetMute(true);volume.Poll();
            check(stream.OutputMuted && volume.Muted && changes==0,"mute affects output without replacing levels");
            int active=stream.Active, frames=stream.Frames;
            await stream.TestSound();
            check(stream.Active==active && stream.Frames>frames+40,"muted test sound stays silent while packets continue");
            cable.SetMute(false);volume.Poll();
            check(!stream.OutputMuted && a.Volume==45 && b.Volume==33 && changes==0,"unmute preserves room differences");
            cable.SetVolume(.46f);cable.SetVolume(.47f);volume.Poll();volume.Poll();
            await WaitFor(47,35);
            check(changes==1,"coalesce repeated notifications");
            mix.Apply(null,49,true,60,_=>false,stream.Volume);
            volume.Mirror(49);volume.Poll();
            await WaitFor(49,37);
            check(cable.State.Percent==49 && changes==1,"remote or app master mirrored without feedback");
            cable.SetVolume(.92f);volume.Poll();volume.Poll();
            await WaitFor(60,48);
            check(cable.State.Percent==60 && changes==2,"guard also corrects the system slider");
            cable.SetVolume(0);volume.Poll();
            await WaitFor(0);
            cable.SetVolume(.45f);volume.Poll();
            await WaitFor(45);
            cable.IsDefault=false;
            int writes=cable.Writes;
            cable.State=new(.35f,true);
            volume.Poll();volume.Mirror(51);
            check(cable.Writes==writes && changes==4 && !volume.Muted,"ignore old device after route switch");
        }
        check(cable.State==before && cable.Disposed,"exact scalar and mute restored after leaving");
        var local=new Device(.42012f,true);
        using(var volume=new SystemVolume(local,_=>{},_=>throw new Exception("unexpected echo"))) {
            volume.Mirror(57);volume.Poll();
            check(local.State.Muted && local.State.Percent==57,"never unmute a previously muted endpoint at attach");
            local.SetMute(false);
            var settings = new Settings { BeforeCast=volume.Original };
            settings.Save();
            var saved=Settings.Load().BeforeCast!;
            var different = new Device(.22f,false){Id="unrelated"};
            saved.Restore(different);
            check(different.Writes==0,"recovery ignores unrelated endpoint");
            saved.Restore(local);
            check(local.State==new SystemLevel(.42012f,true),"suspended output settings survive restart");
        }
        var high=new RoomMix(78);
        high.Load([("a",74),("b",51)]);
        check(SystemVolume.SafeTarget(82,high,true,60)==82,"no unrelated clamp if the quieter room stays safe");
        check(SystemVolume.SafeTarget(98,high,true,60)==87,"quieter room stops exactly at threshold");
        var louder=new RoomMix(40);
        louder.Load([("a",55),("b",30)]);
        check(SystemVolume.SafeTarget(55,louder,true,60)==45,"cap by loudest room even below master threshold");
        check(SystemVolume.SafeTarget(100,high,false,60)==100,"disabled guard accepts full range");
    }
}
