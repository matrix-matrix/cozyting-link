using System.Net;
using System.Text;
using System.Text.Json;
using System.Security.Cryptography;

namespace CozyTing;

internal static class UpdateCheck
{
    sealed class Responses(params Func<HttpResponseMessage>[] items):HttpMessageHandler
    {
        public int Count;
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken token){
            if(request.Method!=HttpMethod.Get || request.RequestUri?.Scheme!="https")throw new Exception("Request");
            token.ThrowIfCancellationRequested();
            return Task.FromResult(items[Count++]());
        }
    }
    static HttpResponseMessage Bytes(byte[] data)=>new(HttpStatusCode.OK){Content=new ByteArrayContent(data)};
    static HttpResponseMessage Redirect(string target){
        var msg=new HttpResponseMessage(HttpStatusCode.Found);
        msg.Headers.Location=new Uri(target);
        return msg;
    }
    static void Check(bool ok,string label){
        if(!ok)throw new Exception(label);
        Console.WriteLine("PASS "+label);
    }
    static async Task Refused(Func<Task> action,string label){
        try{await action();}catch(Exception e) when(e is InvalidDataException or CryptographicException or FormatException or HttpRequestException or OperationCanceledException){
            Check(true,label);return;
        }
        throw new Exception("Unexpected success: "+label);
    }
    public static async Task<int> Run()
    {
        await UpdatePollerCheck.Run();
        await CompanionCheck.Run();
        byte[] data=Encoding.UTF8.GetBytes("installer fixture");
        using var signer=ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var key=Convert.ToBase64String(signer.ExportSubjectPublicKeyInfo());
        var test=new WindowsRelease("0.7.7",data.Length,Convert.ToHexString(SHA256.HashData(data)).ToLowerInvariant(),"Windows 音量调整","");
        test=test with{Signature=Convert.ToBase64String(signer.SignData(test.SignedPayload(),HashAlgorithmName.SHA256,
                DSASignatureFormat.IeeeP1363FixedFieldConcatenation))};
        byte[] Record(WindowsRelease r,string? url=null,string? tag=null,string? name=null,string arch="x64",string? repo=null)=>
            JsonSerializer.SerializeToUtf8Bytes(new{schema_version=1,repo=repo??WindowsRelease.Repo,
                channels=new{stable=new{version="0.7.8",tag="v0.7.8"}},
                windows=new{version=r.Version,tag=tag??r.Tag,arch,name=name??r.FileName,download_url=url??r.Url,
                    sha256=r.Sha256,size_bytes=r.Size,notes=r.Notes,signature=r.Signature}});
        var firstStable=test with {Version="1.0.0"};
        Check(firstStable.NewerThan(new Version(0,7,15,0)),"0.7.15 upgrades to 1.0.0");
        Check(!firstStable.NewerThan(new Version(1,0,0,0)),"1.0.0 does not prompt a second time");
        var pairedRelease=test with {Version="1.0.2"};
        Check(pairedRelease.NewerThan(new Version(1,0,0,0)),"Windows 1.0.0 upgrades to 1.0.2");
        Check(!pairedRelease.NewerThan(new Version(1,0,2,0)),"Windows 1.0.2 is up to date");
        var audioRelease=test with {Version="1.0.3"};
        Check(audioRelease.NewerThan(new Version(1,0,2,0)),"Windows 1.0.2 including local audio builds can upgrade to 1.0.3");
        Check(!audioRelease.NewerThan(new Version(1,0,3,0)),"Windows 1.0.3 does not repeat its own update");
        var input=Record(test);
        var r=WindowsRelease.ParseSigned(input,key)!;
        Check(!r.NewerThan(new(0,7,7,0)),"Android-only v0.7.8 does not prompt Windows 0.7.7");
        Check(r.NewerThan(new(0,7,6)),"older Windows still gets its own update");
        Check(!r.NewerThan(new(0,7,8)),"downgrades ignored");
        Check((r with{Version="0.7.10"}).NewerThan(new(0,7,9)),"numeric ordering");
        var phone=JsonSerializer.SerializeToUtf8Bytes(new{schema_version=1,repo=WindowsRelease.Repo,channels=new{stable=new{version="1.0.0"}}});
        Check(WindowsRelease.Parse(phone)==null,"no Windows release in Android feed");
        await Refused(()=>Task.FromResult(WindowsRelease.Parse(input)),"wrong signing key");
        async Task Invalid(byte[] raw,string label)=>await Refused(()=>Task.FromResult(WindowsRelease.ParseSigned(raw,key)),label);
        await Invalid(Record(test with{Notes="different"}),"changed notes");
        await Invalid(Record(test with{Sha256=new string('0',64)}),"changed SHA-256");
        await Invalid(Record(test with{Size=0}),"empty installer");
        await Invalid(Record(test with{Size=WindowsRelease.MaxBytes+1}),"oversize installer");
        await Invalid(Record(test with{Version="0.7.9-beta"}),"prerelease");
        await Invalid(Record(test,url:"https://example.com/app.exe"),"unexpected download link");
        await Invalid(Record(test,tag:"v0.7.8"),"package tag mismatch");
        await Invalid(Record(test,name:"older.exe"),"filename mismatch");
        await Invalid(Record(test,arch:"arm64"),"architecture mismatch");
        await Invalid(Record(test,repo:"matrix-matrix/cozyting"),"legacy channel must not override Link");
        await Invalid(Record(test,repo:"other/cozyting"),"wrong repository");
        Check(r.MirrorUrl.EndsWith("/v0.7.7/"+r.FileName),"mirror preserves the signed platform version");
        Check(r.SignedPayload().SequenceEqual((r with{FromMirror=true}).SignedPayload()),"source does not change signature");
        var badSignature=new Responses(()=>Bytes(input),()=>Bytes(phone));
        using var badClient=new HttpClient(badSignature);
        await Refused(()=>new WindowsUpdates(badClient).CheckAsync(default),"invalid signature blocks fallback");
        Check(badSignature.Count==1,"no retry on trust failure");
        var failover=new Responses(()=>new(HttpStatusCode.ServiceUnavailable),()=>Redirect("https://asset.cnb.cool/sample"),()=>Bytes(data));
        using var failoverClient=new HttpClient(failover);
        var saved=await new WindowsUpdates(failoverClient).DownloadAsync(r,null,default);
        try{using var s=File.OpenRead(saved);WindowsUpdates.Verify(s,r);
            Check(failover.Count==3,"retry CNB from byte zero and verify original SHA-256");
        }finally{WindowsUpdates.Remove(saved);}
        var unsafeMirror=new Responses(()=>Redirect("https://example.com/fake"));
        using var untrusted=new HttpClient(unsafeMirror);
        await Refused(()=>new WindowsUpdates(untrusted).DownloadAsync(r with{FromMirror=true},null,default),"CNB host allowlist");
        var attempts=new Responses(()=>new(HttpStatusCode.ServiceUnavailable),()=>Bytes(phone));
        using var http=new HttpClient(attempts);
        var client=new WindowsUpdates(http);
        Check(attempts.Count==0,"no request before explicit check");
        Check(await client.CheckAsync(default)==null && attempts.Count==2,"fallback ignores phone-only data");
        var redirects=new Responses(()=>Redirect("https://example.org/pkg"));
        using var unsafeHttp=new HttpClient(redirects);
        await Refused(()=>new WindowsUpdates(unsafeHttp).CheckAsync(default),"unknown redirect refused");
        var inactive=new Responses(()=>new(HttpStatusCode.NotFound),()=>new(HttpStatusCode.RequestTimeout),()=>new(HttpStatusCode.BadGateway));
        using var down=new HttpClient(inactive);
        await Refused(()=>new WindowsUpdates(down).CheckAsync(default),"network failure is not up-to-date");
        using var tooLarge=new HttpClient(new Responses(()=>Bytes(new byte[524289])));
        await Refused(()=>new WindowsUpdates(tooLarge).CheckAsync(default),"manifest size bounded");
        var body=new Responses(()=>Redirect("https://release-assets.githubusercontent.com/payload"),()=>Bytes(data),
            ()=>Bytes(data[..^1]),()=>Bytes(new byte[data.Length+1]),()=>Bytes(new byte[data.Length+1]));
        using var assets=new HttpClient(body);
        var fetch=new WindowsUpdates(assets);
        var path=await fetch.DownloadAsync(r,null,default);
        try{
            using var s=File.OpenRead(path);WindowsUpdates.Verify(s,r);
            Check(body.Count==2,"download follows release redirect and verifies content");
        }finally{WindowsUpdates.Remove(path);}
        await Refused(()=>fetch.DownloadAsync(r,null,default),"incomplete download");
        await Refused(()=>fetch.DownloadAsync(r,null,default),"large download");
        await Refused(()=>{WindowsUpdates.Verify(new MemoryStream(new byte[data.Length]),r);return Task.CompletedTask;},"wrong file hash");
        await Refused(()=>fetch.DownloadAsync(r,null,new CancellationToken(true)),"cancel download");
        Check(!Directory.EnumerateFiles(WindowsUpdates.Folder).Any(),"test downloads removed");
        return 0;
    }

    // Simulate only the failed hop. Every successful response comes from the public host.
    sealed class ProbeHandler(string mode):DelegatingHandler(new HttpClientHandler{AllowAutoRedirect=false,UseCookies=false})
    {
        public readonly List<string> Requests=[];
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken token){
            var u=request.RequestUri!;
            bool feed=u.AbsolutePath.EndsWith("/update.json",StringComparison.Ordinal);
            bool cn=u.Host=="cnb.cool";
            if(cn || u.Host=="github.com"){
                string stage=(cn?"CN":"GH")+(feed?"Feed":"File");
                if(Requests.LastOrDefault()!=stage)Requests.Add(stage);
                if((!cn && (mode=="CN" || (mode=="file" && !feed) || (mode=="back" && feed))) ||
                   (cn && !feed && mode=="back"))
                    return Task.FromResult(new HttpResponseMessage(HttpStatusCode.ServiceUnavailable));
            }
            return base.SendAsync(request,token);
        }
    }
    public static async Task<int> Probe(string version)
    {
        foreach(var (mode,trace) in new Dictionary<string,string>{
            ["GH"]="GHFeed GHFile",["CN"]="GHFeed CNFeed CNFile",
            ["file"]="GHFeed GHFile CNFile",["back"]="GHFeed CNFeed CNFile GHFile"}){
            var h=new ProbeHandler(mode);
            using var http=new HttpClient(h);
            var updater=new WindowsUpdates(http);
            var r=await updater.CheckAsync(default)??throw new Exception("missing release");
            Check(r.Version==version,"signed "+r.Source+" "+r.Version);
            var path=await updater.DownloadAsync(r,null,default);
            try{
                using var locked=WindowsUpdates.VerifiedFile(path,r);
                Check(string.Join(" ",h.Requests)==trace,trace+" SHA-256, size and product version; observed "+string.Join(" ",h.Requests));
            }finally{WindowsUpdates.Remove(path);}
        }
        return 0;
    }

    // Opt-in integration checks never start an installer.
    public static async Task<int> VerifyBuild(string[] args)
    {
        WindowsRelease r;
        string file;
        bool online=args.Length==1;
        if(online){
            var service=new WindowsUpdates();
            r=await service.CheckAsync(default)??throw new Exception("Missing public Windows feed");
            file=await service.DownloadAsync(r,null,default);
        }else{
            AndroidDownload.Parse(File.ReadAllBytes(args[1]));
            r=WindowsRelease.Parse(File.ReadAllBytes(args[1]))??throw new Exception("Missing signed entry");
            file=args[2];
        }
        try{
            using var verified=WindowsUpdates.VerifiedFile(file,r);
            Check(r.NewerThan(new(0,7,7)),"Windows 0.7.7 offered "+r.Tag);
            Check(!r.NewerThan(Version.Parse(r.Version)),"installed release has no update");
            Console.WriteLine($"Verified {r.FileName} · {r.Size} bytes");
        }finally{if(online)WindowsUpdates.Remove(file);}
        return 0;
    }
}
