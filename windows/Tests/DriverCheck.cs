using NAudio.CoreAudioApi;

namespace CozyTing;

internal static class DriverCheck
{
    static void Check(bool ok,string name)
    {
        if(!ok)throw new InvalidOperationException(name);
        Console.WriteLine("PASS "+name);
    }

    public static int Run()
    {
        var input=new CablePort("stereo","VB-Audio Virtual Cable",Devices.OriginalName,DataFlow.Render,DeviceState.Active);
        var stereo16=input with{Id="wide",Description="CABLE In 16ch"};
        var absent=new DriverState(false,null,null,null);
        var shared=new DriverState(true,input,stereo16,null);
        Check(absent.OfferInstall(true) && !absent.OfferInstall(false),"missing driver requires an explicit install choice");
        Check(!shared.OfferInstall(true) && !(absent with{Registered=true}).OfferInstall(true)
            && !(absent with{Primary=input with{State=DeviceState.Disabled}}).OfferInstall(true),
            "existing, delayed or disabled devices suppress install");
        var managed=shared with{Owner=DriverState.OwnerAfter(absent,shared,true)};
        Check(managed.Managed && !shared.Managed && DriverState.OwnerAfter(shared,shared,true)==null
            && DriverState.OwnerAfter(managed,managed,false)==managed.Owner,"preserve installation provenance across upgrades");
        Check(!(managed with{Primary=input with{Id="replacement"}}).Managed && DriverState.OwnerAfter(absent,shared,false)==null,
            "cancel and replacements never claim ownership");
        string changes="";
        bool Apply(DriverState state,bool name=true,bool hide=true){
            changes="";
            return DriverSetup.Apply(state,name,hide,undo=>{changes+=undo?"restore-name":"rename";return true;},
                h=>{changes+=h?" hide":" restore-port";return true;});
        }
        Check(Apply(absent) && changes=="","skip driver-free installs");
        Check(Apply(shared) && changes=="rename hide" && Apply(managed) && changes=="rename hide","default rename and hide");
        Check(Apply(shared with{Primary=input with{Description="Studio"}}) && changes==" hide","custom playback name preserved");
        Check(Apply(shared with{Primary=input with{Description=Devices.CableAlias}}) && changes==" hide","existing alias never claimed");
        Check(Apply(managed,false,false) && changes=="restore-name restore-port","unchecked options request restoration");
        var settings=new Settings();
        settings.SelectCapture(true);Check(settings.Virtual,"automatic capture prefers cable");
        settings.SelectCapture(false);Check(!settings.Virtual,"automatic capture falls back to loopback");
        settings.Capture=CapturePreference.Loopback;settings.SelectCapture(true);
        Check(!settings.Virtual,"manual loopback kept");
        settings.Capture=CapturePreference.Cable;settings.SelectCapture(false);
        Check(settings.Virtual,"explicit cable never silently switches to audible loopback");
        bool rejected=false;
        try{DriverSetup.Unpack([0,1,2],Settings.Folder);}catch(InvalidDataException){rejected=true;}
        Check(rejected,"reject unverified vendor payload before extraction");
        int attempts=0;
        var response=DriverSetup.FetchWithRetry(()=>++attempts==1?Task.FromException<byte[]>(new TaskCanceledException()):
            Task.FromResult(new byte[]{42}),null,default).GetAwaiter().GetResult();
        Check(attempts==2 && response[0]==42,"retry once on transport timeout");
        return 0;
    }
    // Explicit online test only. The vendor executable is never launched here.
    public static async Task<int> VerifyVendor()
    {
        var path=Directory.CreateTempSubdirectory("CozyTing-Vendor-Test-");
        try{
            var bytes=await DriverSetup.Fetch();
            Check(File.Exists(DriverSetup.Unpack(bytes,path.FullName)),"official archive and installer verified");
            return 0;
        }finally{path.Delete(true);}
    }
}
