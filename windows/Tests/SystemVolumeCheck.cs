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
        public bool DenyMute,IgnoreMute,MuteDuringVolumeWrite;
        public SystemLevel State = new(initial, muted);
        public SystemLevel Read() => State;
        public void SetMute(bool mute) {
            if(DenyMute) throw new InvalidOperationException("device disconnected");
            if(!IgnoreMute) State = State with { Muted = mute };
            Writes++;
        }
        public void SetVolume(float scalar) {
            State = State with { Scalar = scalar, Muted = MuteDuringVolumeWrite || State.Muted };
            Writes++;
        }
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
        using (var volume = new SystemVolume(cable, stream.Silence, Submit)) {
            volume.Mirror(mix.Master!.Value);
            volume.Poll();
            check(cable.State.Percent==45 && changes==0,"system adopts master without a room command");
            mix.Apply(b.Ip,33,true,60,_=>false,stream.Volume);
            for (int i=0;i<100 && b.Volume!=33;i++) await Task.Delay(40);
            volume.Poll();
            check(a.Volume==45 && b.Volume==33 && cable.State.Percent==45,"single room change leaves Windows alone");
            cable.SetMute(true);volume.Poll();
            check(stream.Silence.Muted && volume.Muted && changes==0,"mute affects output without replacing levels");
            int active=stream.Active, frames=stream.Frames;
            await stream.TestSound();
            check(stream.Active==active && stream.Frames>frames+40,"muted test sound stays silent while packets continue");
            cable.SetMute(false);volume.Poll();
            check(!stream.Silence.Muted && a.Volume==45 && b.Volume==33 && changes==0,"unmute preserves room differences");
            // Use the same session as the encoder. Restoring Windows from the phone
            // must actually resume audio, not just flip the displayed speaker icon.
            int sessionsA=a.Sessions,sessionsB=b.Sessions;
            cable.SetMute(true);volume.Poll();
            check(stream.Silence.Handle(Phone(stream.Silence.Id,false)),"phone can restore a keyboard mute");
            volume.MirrorMute();volume.Poll();
            await stream.TestSound();
            check(stream.Active>active && !volume.Muted && !cable.State.Muted && !stream.Silence.Muted &&
                a.Sessions==sessionsA && b.Sessions==sessionsB && a.Volume==45 && b.Volume==33 && changes==0,
                "cross-source unmute resumes the original two streams with independent gains");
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
        var localMute=new CastSilence();
        using(var volume=new SystemVolume(local,localMute,_=>throw new Exception("unexpected echo"))) {
            volume.Mirror(57);volume.Poll();
            check(localMute.Muted && volume.Muted && local.State.Muted && local.State.Percent==57,"never unmute a previously muted endpoint at attach");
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
        CheckMuteSources(check);
        CheckMuteLifetime(check);
        var high=new RoomMix(78);
        high.Load([("a",74),("b",51)]);
        check(SystemVolume.SafeTarget(82,high,true,60)==82,"no unrelated clamp if the quieter room stays safe");
        check(SystemVolume.SafeTarget(98,high,true,60)==87,"quieter room stops exactly at threshold");
        var louder=new RoomMix(40);
        louder.Load([("a",55),("b",30)]);
        check(SystemVolume.SafeTarget(55,louder,true,60)==45,"cap by loudest room even below master threshold");
        check(SystemVolume.SafeTarget(100,high,false,60)==100,"disabled guard accepts full range");
    }

    static System.Text.Json.Nodes.JsonObject Phone(string session,bool mute)=>new(){
        ["op"]="castMute",["muteSession"]=session,["on"]=mute};

    static void CheckMuteSources(Action<bool,string> check)
    {
        var device=new Device(.41f,false);
        var bus=new CastSilence();
        int master=56,edits=0;
        using var volume=new SystemVolume(device,bus,value=>{edits++;return master=value;});
        volume.Mirror(master);
        void Press(string source,bool expected)
        {
            switch(source) {
                case "keyboard": device.SetMute(!device.State.Muted);break;
                case "desktop":
                    check(bus.Set(bus.Id,!bus.Muted),"current desktop mute session");
                    volume.MirrorMute();
                    break;
                case "phone":
                    check(bus.Handle(Phone(bus.Id,expected)),"current phone mute session");
                    volume.MirrorMute();
                    break;
            }
            int writes=device.Writes;
            // Our fake endpoint reports Changed even for self notifications.
            volume.Poll();volume.Poll();
            check(device.Writes==writes && edits==0 && device.State.Percent==master &&
                device.State.Muted==expected && volume.Muted==expected && bus.Muted==expected,
                source+" sets shared mute="+expected+" without volume edits or feedback");
        }
        string[] sources=["keyboard","desktop","phone"];
        foreach(var mute in sources)foreach(var restore in sources){
            Press(mute,true);
            Press(restore,false);
        }

        // A keyboard event can arrive before the next timer tick. Moving a slider
        // in between must reflect that event, not write the previous mute back.
        device.SetMute(true);
        volume.Mirror(50);volume.Poll();
        check(bus.Muted && volume.Muted && device.State.Muted && device.State.Percent==50 && edits==0,
            "pending keyboard mute survives a master mirror");
        device.SetVolume(.49f);volume.Poll();volume.Poll();
        check(edits==1 && master==49 && bus.Muted && device.State.Muted,
            "a Windows level edit alone is not an unmute");
        device.SetMute(false);
        volume.Mirror(55);volume.Poll();
        check(!bus.Muted && !volume.Muted && !device.State.Muted && device.State.Percent==55 && edits==1,
            "pending keyboard restore survives a master mirror");

        device.MuteDuringVolumeWrite=true;
        volume.Mirror(56);
        check(device.State.Muted && bus.Muted, "a mute during a volume write takes priority");
        device.MuteDuringVolumeWrite=false;
        device.SetMute(false);
        volume.ReadMute();
        check(!bus.Muted, "sample before toggling even when the notification is late");
        device.SetVolume(.57f);
        bus.Set(bus.Id,true);
        volume.MirrorMute();
        volume.Poll();
        check(bus.Muted && edits==2 && master==57, "mute does not swallow a pending system level edit");
    }

    static void CheckMuteLifetime(Action<bool,string> check)
    {
        static int NoEdit(int value)=>throw new Exception("unexpected master edit "+value);
        foreach(bool original in new[]{false,true})foreach(bool inherited in new[]{false,true}){
            var device=new Device(.3137f,original);
            var before=device.State;
            var bus=new CastSilence();
            bus.Set(bus.Id,inherited);
            using(var volume=new SystemVolume(device,bus,NoEdit)){
                volume.Mirror(46);volume.Poll();
                check(bus.Muted==(original || inherited) && device.State.Muted==bus.Muted &&
                    volume.Muted==bus.Muted && volume.Original.Original==before,
                    $"attach with endpoint mute={original}, inherited cast mute={inherited}");
                bus.Set(bus.Id,!original);
                volume.MirrorMute();volume.Poll();
                int writes=device.Writes;
                check(!bus.Handle(Phone(new CastSilence().Id,original)) && bus.Muted!=original &&
                    device.Writes==writes && device.State.Muted!=original,
                    "an expired phone session cannot change the active endpoint");
                device.IsDefault=false;
                bus.Set(bus.Id,original);
                volume.MirrorMute();volume.Poll();
                check(device.Writes==writes && device.State.Muted!=original && bus.Muted==original,
                    "do not write a mute to an endpoint that lost the default role");
                bus.Set(bus.Id,!original);
            }
            check(device.Disposed && device.State==before && bus.Muted!=original,
                "restore exact pre-cast endpoint state without altering the outgoing mute session");
        }

        // Some drivers throw; others accept a write but return the old mute bit.
        foreach(bool deny in new[]{true,false}){
            var device=new Device(.42f,false);
            var before=device.State;
            var bus=new CastSilence();
            bool rejected=false;
            using(var volume=new SystemVolume(device,bus,NoEdit)){
                volume.Mirror(60);
                device.DenyMute=deny;device.IgnoreMute=!deny;
                bus.Set(bus.Id,true);
                try {volume.MirrorMute();}
                catch(Exception){rejected=true;}
                check(rejected && bus.Muted && !device.State.Muted,
                    "a failed endpoint write leaves the speaker bus muted");
            }
            check(device.Disposed && device.State==before && bus.Muted,
                "detaching a failed endpoint cannot silently resume the stream");
        }
    }
}
