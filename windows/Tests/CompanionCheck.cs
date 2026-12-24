using System.Net;
using System.Security.Cryptography;
using System.Text.Json;

namespace CozyTing;

internal static class CompanionCheck
{
    sealed class Handler(Func<HttpRequestMessage,HttpResponseMessage> serve) : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken token)
        {
            token.ThrowIfCancellationRequested();
            return Task.FromResult(serve(request));
        }
    }

    internal static async Task Run()
    {
        // Also verify the committed feed under CI, when launched from the repository.
        if(File.Exists("update.json")){
            var liveFile=File.ReadAllBytes("update.json");
            WindowsRelease.Parse(liveFile);
            AndroidDownload.Parse(liveFile);
        }
        using var signer=ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var key=Convert.ToBase64String(signer.ExportSubjectPublicKeyInfo());
        var current=new AndroidDownload("1.10.0",1123,new string('3',64));
        byte[] Feed(AndroidDownload download, string? badUrl=null, string? badSignature=null)
        {
            var signature=signer.SignData(download.Payload(),HashAlgorithmName.SHA256,DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
            var item=new {abi="arm64-v8a",name=download.Name,download_url=badUrl??download.Url(false),
                signed=true,sha256=download.Sha256,size_bytes=download.Size,link_signature=badSignature??Convert.ToBase64String(signature)};
            return JsonSerializer.SerializeToUtf8Bytes(new {schema_version=1,repo=WindowsRelease.Repo,
                windows=new{version="9.0.0"},channels=new{stable=new{version=download.Version,tag="v"+download.Version,
                prerelease=false,android=new{assets=new[]{item}}}}});
        }
        var good=Feed(current);
        async Task<CompanionChoices> Probe(byte[] cn,byte[] gh,string mode="")
        {
            using var http=new HttpClient(new Handler(request=>{
                var uri=request.RequestUri!;
                var mirror=uri.Host=="cnb.cool";
                if (!mirror && uri.Host!="github.com") throw new Exception("Off-site URL reached");
                var msg=new HttpResponseMessage(HttpStatusCode.OK);
                if (request.Method==HttpMethod.Get && uri.AbsolutePath.EndsWith("/latest/download/update.json"))
                    msg.Content=new ByteArrayContent(mirror?cn:gh);
                else if (request.Method==HttpMethod.Head && uri.AbsolutePath.EndsWith(".apk"))
                {
                    msg.Content=new ByteArrayContent([]);
                    msg.Content.Headers.ContentLength=current.Size;
                    if(mirror && mode=="html")msg.Content.Headers.ContentType=new("text/html");
                    if(mirror && mode=="size")msg.Content.Headers.ContentLength=7;
                    if(mirror && mode=="redirect"){
                        msg.StatusCode=HttpStatusCode.Redirect;
                        msg.Headers.Location=new Uri("https://example.org/not-a-release");
                    }
                    if(!mirror && mode=="missing")msg.StatusCode=HttpStatusCode.NotFound;
                }
                else throw new Exception("Unexpected download");
                return msg;
            }));
            return await CompanionDownloads.LoadAsync(new WindowsUpdates(http),key,default);
        }
        var both=await Probe(good,good);
        if(both.Cnb?.Url!=current.Url(true) || both.GitHub?.Url!=current.Url(false))
            throw new Exception("Expected both Android download links");
        byte[] old=Feed(current with{Version="1.9.8"});
        var none=new CompanionChoices(null,null);
        if(await Probe(old,good)!=new CompanionChoices(null,both.GitHub) ||
            await Probe(good,old)!=new CompanionChoices(both.Cnb,null) ||
            await Probe(old,good,"missing")!=none ||
            await Probe(Feed(current with{Sha256=new string('2',64)}),good)!=none)
            throw new Exception("Stale or inconsistent mirror");
        foreach(string mode in new[]{"size","redirect","html"})
            if(await Probe(good,good,mode)!=new CompanionChoices(null,both.GitHub))throw new Exception(mode);
        foreach(byte[] bad in new[]{Array.Empty<byte>(), "{}"u8.ToArray(),Feed(current,badSignature:new string('0',88)),
            Feed(current,badUrl:"https://example.org/other.apk"),Feed(current with{Version="1.02.0"})})
            if(await Probe(bad,bad)!=none)throw new Exception("Unverified APK accepted");
        using var canceled=new CancellationTokenSource();
        canceled.Cancel();
        try { await CompanionDownloads.LoadAsync(canceled.Token); throw new Exception("Unexpected success"); }
        catch (OperationCanceledException) { }
        Console.WriteLine("PASS signed companion links, version skew, redirect, missing APK, byte count, signature and cancellation");
    }

    internal static async Task<int> Live(string version)
    {
        var links=await CompanionDownloads.LoadAsync(default);
        if(links.Cnb?.Version!=version || links.GitHub?.Version!=version)
            throw new Exception($"Expected {version} from both. CNB {links.Cnb?.Version}, GitHub {links.GitHub?.Version}");
        foreach(var item in new[]{links.Cnb,links.GitHub})
            Console.WriteLine("PASS "+item.Url);
        return 0;
    }
}
