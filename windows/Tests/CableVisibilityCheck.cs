using NAudio.CoreAudioApi;
namespace CozyTing;

internal static class CableVisibilityCheck
{
    public static int Run()
    {
        static void Check(bool pass, string name)
        {
            if (!pass) throw new InvalidOperationException(name);
            Console.WriteLine("PASS " + name);
        }
        var port = new CablePort("16ch", "VB-Audio Virtual Cable", "CABLE In 16ch",
            DataFlow.Render, DeviceState.Active);
        var others = new[] {
            port with {Id="stereo", Description="CABLE Input"},
            port with {Id="primary", Description="小米妙播"},
            port with {Id="output", Description="CABLE Output", Flow=DataFlow.Capture},
            port with {Id="mic", Flow=DataFlow.Capture},
            port with {Id="foreign", Driver="Unrelated device"},
            port with {Id="similar", Description="CABLE In 16ch Extra"},
            port with {Id="offline", State=DeviceState.NotPresent},
        };
        var devices = others.ToList();
        int calls = 0;
        bool fail = false;
        string? recorded = null;
        bool Apply(bool hide) => CableVisibility.Apply(hide,recorded,devices,id=>recorded=id,(id,visible)=>{
            if (id!=port.Id || recorded!=id) throw new InvalidOperationException("unsafe endpoint or missing backup");
            calls++;
            if (fail) return false;
            var i = devices.FindIndex(p=>p.Id==id);
            devices[i] = devices[i] with { State=visible?DeviceState.Active:DeviceState.Disabled };
            return true;
        });
        Check(Apply(true) && calls==0 && recorded==null, "skip output, aliases and unrelated ports");
        devices.Add(port with {State=DeviceState.Disabled});
        Check(Apply(true) && Apply(false) && calls==0 && recorded==null, "pre-disabled remains disabled");
        devices[^1]=port;
        devices.Add(port with {Id="second"});
        Check(!Apply(true) && calls==0 && recorded==null,"ambiguous driver endpoints fail closed");
        devices.RemoveAt(devices.Count-1);
        Check(Apply(true) && calls==1 && recorded==port.Id && devices[^1].State==DeviceState.Disabled,"record before hide");
        Check(Apply(true) && calls==1 && recorded==port.Id,"repair preserves first backup");
        devices[^1]=port with {Id="replacement",State=DeviceState.Disabled};
        Check(!Apply(false) && calls==1 && recorded==port.Id,"never restore a different device");
        devices[^1]=port with {State=DeviceState.Disabled};
        fail=true;
        Check(!Apply(false) && calls==2 && recorded==port.Id,"allow retry after restore failure");
        fail=false;
        Check(Apply(false) && calls==3 && recorded==null && devices[^1]==port,"restore when unchecked or uninstalled");
        Check(Apply(false) && calls==3 && devices[^1]==port,"repeated restore has no effect");
        Apply(true);
        devices[^1]=port;
        Check(Apply(false) && calls==4 && recorded==null, "manual re-enable before uninstall");
        Check(others.SequenceEqual(devices.Take(others.Length)), "unrelated devices never changed");
        return DriverCheck.Run();
    }
}
