using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace CozyTing;

// The Windows record has its own release and version. The latest GitHub tag
// may be Android-only, so neither the enclosing tag nor Android is a fallback.
internal sealed record WindowsRelease(string Version, long Size, string Sha256, string Notes, string Signature)
{
    internal const string Repo="matrix-matrix/cozyting-link";
    internal const string PublicKey="MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEKzreU4oEAKk+FH++7HNgURM3mmsjFTxrl8N+fbA8MO7ZjPK/qExLbGM/NcYcB6WcK+pqv5JjofxBH8VUwXdyig==";
    internal const long MaxBytes=128L*1024*1024;
    public string Tag=>"v"+Version;
    public string FileName=>$"CozyTing-Windows-{Version}-x64-Setup.exe";
    public string Url=>$"https://github.com/{Repo}/releases/download/{Tag}/{FileName}";
    // The transport is not part of the signed metadata. Always verify the canonical URL.
    internal const string Mirror = "https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases";
    internal bool FromMirror { get; init; }
    public string Source => FromMirror ? Words.Get("Cnb") : "GitHub";
    public string MirrorUrl => $"{Mirror}/download/{Tag}/{FileName}";
    public bool NewerThan(Version installed) => System.Version.Parse(Version)>new Version(installed.Major,installed.Minor,Math.Max(installed.Build,0));
    public byte[] SignedPayload()=>Encoding.UTF8.GetBytes(string.Join("\n",
        "CozyTing.Windows.x64/1",Repo,Tag,Version,FileName,Url,Size.ToString(CultureInfo.InvariantCulture),Sha256,Notes));

    internal static WindowsRelease? Parse(byte[] json) => ParseSigned(json,PublicKey);
    internal static WindowsRelease? ParseSigned(byte[] json,string key)
    {
        using var doc=JsonDocument.Parse(json,new JsonDocumentOptions{MaxDepth=20});
        var root=doc.RootElement;
        if(root.GetProperty("schema_version").GetInt32()!=1 || root.GetProperty("repo").GetString()!=Repo)
            throw new InvalidDataException(Words.Get("BadManifest"));
        if(!root.TryGetProperty("windows",out var w)) return null;
        string Read(string k)=>w.GetProperty(k).GetString()??throw new InvalidDataException();
        var r=new WindowsRelease(Read("version"),w.GetProperty("size_bytes").GetInt64(),Read("sha256"),Read("notes"),Read("signature"));
        if(!System.Version.TryParse(r.Version,out var ver) || ver.Revision!=-1 || ver.Build<0 || ver.ToString(3)!=r.Version ||
           r.Size is <=0 or >MaxBytes || Read("arch")!="x64" || Read("tag")!=r.Tag || Read("name")!=r.FileName ||
           Read("download_url")!=r.Url || !Regex.IsMatch(r.Sha256,@"\A[a-f0-9]{64}\z") || r.Notes.Length>1000 ||
           r.Signature.Length!=88)
            throw new InvalidDataException(Words.Get("InvalidPackage"));
        using var verifier=ECDsa.Create();
        verifier.ImportSubjectPublicKeyInfo(Convert.FromBase64String(key),out _);
        if(!verifier.VerifyData(r.SignedPayload(),Convert.FromBase64String(r.Signature),HashAlgorithmName.SHA256,
            DSASignatureFormat.IeeeP1363FixedFieldConcatenation))
            throw new CryptographicException(Words.Get("BadSignature"));
        return r;
    }
}

internal sealed class WindowsUpdates
{
    const int MaxFeed=512*1024;
    static readonly string[] Feeds=[
        $"https://github.com/{WindowsRelease.Repo}/releases/latest/download/update.json",
        $"{WindowsRelease.Mirror}/latest/download/update.json",
        $"https://raw.githubusercontent.com/{WindowsRelease.Repo}/main/update.json"];
    static readonly HttpClient Client=new(new HttpClientHandler{AllowAutoRedirect=false,UseCookies=false,UseDefaultCredentials=false})
        {Timeout=Timeout.InfiniteTimeSpan};
    readonly HttpClient http;
    public WindowsUpdates()=>http=Client;
    internal WindowsUpdates(HttpClient testClient)=>http=testClient;

    static bool Allowed(Uri u,bool mirror) => u.IsAbsoluteUri && u.Scheme==Uri.UriSchemeHttps && u.IsDefaultPort &&
        string.IsNullOrEmpty(u.UserInfo) && (mirror
            ? u.Host is "cnb.cool" or "asset.cnb.cool"
            : u.Host is "github.com" or "raw.githubusercontent.com"
            or "release-assets.githubusercontent.com" or "objects.githubusercontent.com");
    async Task<HttpResponseMessage> Open(string url,CancellationToken token, bool head=false)
    {
        bool mirror=url.StartsWith(WindowsRelease.Mirror+"/",StringComparison.Ordinal);
        var uri=new Uri(url);
        for(int i=0;i<6;i++){
            if(!Allowed(uri,mirror))throw new InvalidDataException(Words.Get("UnsupportedUrl"));
            using var req=new HttpRequestMessage(head ? HttpMethod.Head : HttpMethod.Get,uri);
            req.Headers.UserAgent.ParseAdd("CozyTing-Windows-Updater");
            req.Headers.CacheControl=new(){NoCache=true};
            using var headers=CancellationTokenSource.CreateLinkedTokenSource(token);
            headers.CancelAfter(TimeSpan.FromSeconds(8));
            var res=await http.SendAsync(req,HttpCompletionOption.ResponseHeadersRead,headers.Token).ConfigureAwait(false);
            if(res.StatusCode==HttpStatusCode.OK)return res;
            using(res){
                if((int)res.StatusCode is 301 or 302 or 303 or 307 or 308 && res.Headers.Location is Uri location){
                    uri=new Uri(uri,location);
                    continue;
                }
                throw new HttpRequestException(Words.Get("NoServer"),null,res.StatusCode);
            }
        }
        throw new InvalidDataException(Words.Get("TooManyRedirects"));
    }

    static async Task CopyLimited(HttpContent content,Stream dest,long max,IProgress<int>? progress,CancellationToken token)
    {
        if(content.Headers.ContentLength is long bytes && bytes>max)throw new InvalidDataException(Words.Get("TooLarge"));
        using var stream=await content.ReadAsStreamAsync(token).ConfigureAwait(false);
        var buffer=new byte[65536];
        int percent=-1;
        long total=0;
        while(true){
            using var idle=CancellationTokenSource.CreateLinkedTokenSource(token);
            idle.CancelAfter(TimeSpan.FromSeconds(15));
            int n=await stream.ReadAsync(buffer.AsMemory(),idle.Token).ConfigureAwait(false);
            if(n==0)break;
            total+=n;
            if(total>max)throw new InvalidDataException(Words.Get("TooLong"));
            await dest.WriteAsync(buffer.AsMemory(0,n),token).ConfigureAwait(false);
            int next=(int)(total*100/max);
            if(percent!=next){progress?.Report(next);percent=next;}
        }
    }
    internal Task<byte[]> CompanionFeedAsync(bool mirror, CancellationToken token) =>
        ReadFeedAsync(Feeds[mirror ? 1 : 0],token);

    async Task<byte[]> ReadFeedAsync(string url, CancellationToken token)
    {
        using var res=await Open(url,token).ConfigureAwait(false);
        using var data=new MemoryStream();
        await CopyLimited(res.Content,data,MaxFeed,null,token).ConfigureAwait(false);
        return data.ToArray();
    }

    internal async Task<bool> CompanionAvailableAsync(string url, long bytes, CancellationToken token)
    {
        using var res=await Open(url,token,head:true).ConfigureAwait(false);
        var mime=res.Content.Headers.ContentType?.MediaType?.ToLowerInvariant()??"";
        return res.Content.Headers.ContentLength==bytes &&
            !mime.StartsWith("text/",StringComparison.Ordinal) && mime is not ("application/json" or "application/xhtml+xml");
    }

    public async Task<WindowsRelease?> CheckAsync(CancellationToken token)
    {
        bool missing=false;
        foreach(string source in Feeds){
            using var timeout=CancellationTokenSource.CreateLinkedTokenSource(token);
            timeout.CancelAfter(TimeSpan.FromSeconds(15));
            try{
                var r=WindowsRelease.Parse(await ReadFeedAsync(source,timeout.Token).ConfigureAwait(false));
                if(r!=null)return r with {FromMirror=source==Feeds[1]};
                missing=true;
                if(source==Feeds[1])return null;
            }
            catch(Exception e) when(!token.IsCancellationRequested && (e is HttpRequestException or IOException or OperationCanceledException)
                && e is not InvalidDataException && (source!=Feeds[^1] || missing)){ }
        }
        token.ThrowIfCancellationRequested();
        return null;
    }

    internal static string Folder=>Path.Combine(Settings.Folder,"updates");
    internal static void CleanDownloads(){
        try{
            if(!Directory.Exists(Folder))return;
            foreach(var f in Directory.EnumerateFiles(Folder,"Link-*.exe"))
                if(Regex.IsMatch(Path.GetFileName(f),@"\ALink-[0-9a-f]{32}\.exe\z"))Remove(f);
        }catch(Exception e) when(e is IOException or UnauthorizedAccessException){}
    }
    internal static void Remove(string path){
        try{File.Delete(path);}catch(Exception e) when(e is IOException or UnauthorizedAccessException){}
    }
    public async Task<string> DownloadAsync(WindowsRelease release,IProgress<int>? progress,CancellationToken token)
    {
        var urls=release.FromMirror ? new[]{release.MirrorUrl,release.Url} : new[]{release.Url,release.MirrorUrl};
        try{
            return await DownloadFileAsync(urls[0],release,progress,token).ConfigureAwait(false);
        }catch(Exception ex) when(!token.IsCancellationRequested &&
            ex is HttpRequestException or OperationCanceledException or EndOfStreamException or HttpIOException){
            token.ThrowIfCancellationRequested();
            progress?.Report(0);
            return await DownloadFileAsync(urls[1],release,progress,token).ConfigureAwait(false);
        }
    }

    async Task<string> DownloadFileAsync(string url,WindowsRelease release,IProgress<int>? progress,CancellationToken token)
    {
        token.ThrowIfCancellationRequested();
        using var timeout=CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromMinutes(3));
        using var res=await Open(url,timeout.Token).ConfigureAwait(false);
        Directory.CreateDirectory(Folder);
        string path=Path.Combine(Folder,$"Link-{Guid.NewGuid():N}.exe");
        using var output=new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None,65536,FileOptions.Asynchronous);
        try{
            await CopyLimited(res.Content,output,release.Size,progress,timeout.Token).ConfigureAwait(false);
            if(output.Length!=release.Size)throw new EndOfStreamException(Words.Get("Incomplete"));
            return path;
        }catch{output.Dispose();Remove(path);throw;}
    }
    internal static void Verify(Stream stream,WindowsRelease r)
    {
        if(stream.Length!=r.Size || !CryptographicOperations.FixedTimeEquals(SHA256.HashData(stream),Convert.FromHexString(r.Sha256)))
            throw new InvalidDataException(Words.Get("BadChecksum"));
    }
    internal static FileStream VerifiedFile(string path,WindowsRelease r){
        var locked=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read);
        try{
            Verify(locked,r);
            var vi=FileVersionInfo.GetVersionInfo(path);
            if($"{vi.FileMajorPart}.{vi.FileMinorPart}.{vi.FileBuildPart}"!=r.Version)
                throw new InvalidDataException(Words.Get("BadVersion"));
            return locked;
        }catch{locked.Dispose();throw;}
    }
    internal static void Launch(string path,WindowsRelease r,Version current)
    {
        if(!r.NewerThan(current))throw new InvalidOperationException(Words.Get("Current"));
        // Keep the same verified file locked against replacement until CreateProcess returns.
        using var file=VerifiedFile(path,r);
        using var installer=Process.Start(new ProcessStartInfo(path){
            UseShellExecute=false,WorkingDirectory=Path.GetDirectoryName(path)!,
            Arguments="/SP- /SILENT /NORESTART /LINKUPDATE=1"
        })??throw new InvalidOperationException(Words.Get("LaunchError"));
    }
}
