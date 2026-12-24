using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using QRCoder;

namespace CozyTing;

internal sealed record CompanionChoices(CompanionAsset? Cnb, CompanionAsset? GitHub);
internal sealed record CompanionAsset(string Version, string Url);

// The QR code is a public URL. It never includes pairing secrets or a redirect
// token from the CDN. Verify the APK record independently of the Windows version.
internal sealed record AndroidDownload(string Version, long Size, string Sha256)
{
    internal string Name => $"CozyTing-Link-Android-{Version}-arm64-v8a.apk";
    internal string Url(bool mirror)
    {
        string releases = mirror ? WindowsRelease.Mirror : $"https://github.com/{WindowsRelease.Repo}/releases";
        return $"{releases}/download/v{Version}/{Name}";
    }

    internal byte[] Payload() => Encoding.UTF8.GetBytes(string.Join("\n",
        "CozyTing.Android.arm64-v8a/1", WindowsRelease.Repo, "v"+Version, Version,
        Name, Url(false), Size.ToString(CultureInfo.InvariantCulture), Sha256));

    internal static AndroidDownload Parse(byte[] json, string key = WindowsRelease.PublicKey)
    {
        using var doc = JsonDocument.Parse(json, new JsonDocumentOptions { MaxDepth=20 });
        var root = doc.RootElement;
        var stable = root.GetProperty("channels").GetProperty("stable");
        var apk = stable.GetProperty("android").GetProperty("assets").EnumerateArray()
            .Single(a => a.GetProperty("abi").GetString() == "arm64-v8a");
        string Read(JsonElement el, string name) => el.GetProperty(name).GetString() ?? throw new InvalidDataException();
        var file = new AndroidDownload(Read(stable,"version"), apk.GetProperty("size_bytes").GetInt64(), Read(apk,"sha256"));
        var signature = Read(apk,"link_signature");
        if (root.GetProperty("schema_version").GetInt32()!=1 || Read(root,"repo")!=WindowsRelease.Repo ||
            !System.Version.TryParse(file.Version,out var v) || v.Build<0 || v.Revision!=-1 || v.ToString(3)!=file.Version ||
            Read(stable,"tag")!="v"+file.Version || stable.GetProperty("prerelease").GetBoolean() ||
            !apk.GetProperty("signed").GetBoolean() || file.Size is <=0 or >WindowsRelease.MaxBytes ||
            Read(apk,"name")!=file.Name || Read(apk,"download_url")!=file.Url(false) ||
            !Regex.IsMatch(file.Sha256,@"\A[a-f0-9]{64}\z") || signature.Length!=88)
            throw new InvalidDataException(Words.Get("InvalidPackage"));
        using var verifier=ECDsa.Create();
        verifier.ImportSubjectPublicKeyInfo(Convert.FromBase64String(key),out _);
        if (!verifier.VerifyData(file.Payload(),Convert.FromBase64String(signature),HashAlgorithmName.SHA256,
            DSASignatureFormat.IeeeP1363FixedFieldConcatenation))
            throw new CryptographicException(Words.Get("BadSignature"));
        return file;
    }
}

internal static class CompanionDownloads
{
    internal static Task<CompanionChoices> LoadAsync(CancellationToken token) =>
        LoadAsync(new WindowsUpdates(), WindowsRelease.PublicKey, token);

    internal static async Task<CompanionChoices> LoadAsync(WindowsUpdates client, string key, CancellationToken token)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(token);
        timeout.CancelAfter(TimeSpan.FromSeconds(9));
        async Task<(AndroidDownload? File, bool Ready)> Probe(bool mirror)
        {
            AndroidDownload? file=null;
            try
            {
                var data=await client.CompanionFeedAsync(mirror,timeout.Token).ConfigureAwait(false);
                file=AndroidDownload.Parse(data,key);
                bool ready=await client.CompanionAvailableAsync(file.Url(mirror),file.Size,timeout.Token).ConfigureAwait(false);
                return (file,ready);
            }
            catch(Exception e) when (e is HttpRequestException or IOException or InvalidDataException or OperationCanceledException
                or InvalidOperationException or KeyNotFoundException or JsonException or FormatException or CryptographicException)
            {
                // Keep a valid version even if the asset is not yet reachable.
                return (file,false);
            }
        }
        token.ThrowIfCancellationRequested();
        var results=await Task.WhenAll(Probe(true),Probe(false)).ConfigureAwait(false);
        token.ThrowIfCancellationRequested();
        var (cn,cnOk)=results[0];
        var (gh,ghOk)=results[1];
        if (cn!=null && gh!=null && cn!=gh)
        {
            int cmp=Version.Parse(cn.Version).CompareTo(Version.Parse(gh.Version));
            // Equal versions must identify exactly the same artifact.
            cnOk &= cmp>0;
            ghOk &= cmp<0;
        }
        return new(cnOk && cn!=null ? new(cn.Version,cn.Url(true)) : null,
                   ghOk && gh!=null ? new(gh.Version,gh.Url(false)) : null);
    }

    internal static Bitmap Qr(string url, int maxPixels)
    {
        // Use whole pixels per module and keep the four-module white quiet zone.
        using var generator=new QRCodeGenerator();
        using var matrix=generator.CreateQrCode(url,QRCodeGenerator.ECCLevel.M);
        int n=matrix.ModuleMatrix.Count;
        int scale=Math.Max(1,maxPixels/n);
        var image=new Bitmap(n*scale,n*scale);
        using var g=Graphics.FromImage(image);
        g.Clear(Color.White);
        for(int y=0;y<n;y++)
            for(int x=0;x<n;x++)
                if(matrix.ModuleMatrix[y][x])
                    g.FillRectangle(Brushes.Black,x*scale,y*scale,scale,scale);
        return image;
    }
}
