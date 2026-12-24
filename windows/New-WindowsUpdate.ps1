#requires -Version 7.5
# Sign each new platform artifact separately. Omit the unchanged platform to
# preserve its previously signed record, version and tag.
[CmdletBinding()]
param(
    [string] $Installer,
    [string] $AndroidApk,
    [Parameter(Mandatory)][string] $Manifest,
    [Parameter(Mandatory)][string] $SigningKey,
    [string] $Notes
)
$ErrorActionPreference = 'Stop'
$utf8=[Text.UTF8Encoding]::new($false)
if (!$Installer -and !$AndroidApk) {throw 'Supply at least one release artifact'}
$path=(Get-Item -LiteralPath $Manifest).FullName
$data=Get-Content -LiteralPath $path -Encoding utf8 -Raw | ConvertFrom-Json -AsHashtable -DateKind String
$repo='matrix-matrix/cozyting-link'
if($data.repo -cne $repo -or $data.schema_version -ne 1){throw 'Wrong update feed'}
if ($Installer) {
    $package=Get-Item -LiteralPath $Installer
    $version=$package.VersionInfo
    $v="$($version.FileMajorPart).$($version.FileMinorPart).$($version.FileBuildPart)"
    if($package.Name -cne "CozyTing-Windows-$v-x64-Setup.exe" -or $package.Length -gt 128MB -or $Notes.Length -gt 1000){
        throw 'Check Windows installer name, size, version or notes'
    }
    $url="https://github.com/$repo/releases/download/v$v/$($package.Name)"
    $digest=(Get-FileHash -LiteralPath $package.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $fields=@('CozyTing.Windows.x64/1',$repo,"v$v",$v,$package.Name,$url,$package.Length.ToString([Globalization.CultureInfo]::InvariantCulture),$digest,$Notes)
    $payload=$utf8.GetBytes(($fields -join [char]10))
    if (!$Notes) {throw 'Specify Windows release notes'}
}
if ($AndroidApk) {
    $apk=Get-Item -LiteralPath $AndroidApk
    $phone=$data.channels.stable
    $assets=@($phone.android.assets | Where-Object { $_.abi -ceq 'arm64-v8a' })
    $item=$assets[0]
    $av=$phone.version
    $au="https://github.com/$repo/releases/download/v$av/$($apk.Name)"
    $ah=(Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($assets.Count -ne 1 -or $phone.prerelease -ne $false -or $item.signed -ne $true -or
        $av -cnotmatch '^\d+\.\d+\.\d+$' -or $phone.tag -cne "v$av" -or
        $apk.Name -cne "CozyTing-Link-Android-$av-arm64-v8a.apk" -or $apk.Length -gt 128MB -or
        $item.name -cne $apk.Name -or $item.download_url -cne $au -or $item.sha256 -cne $ah -or
        $item.size_bytes -ne $apk.Length) {throw 'Check ARM64 APK against stable release metadata'}
    $parts=@('CozyTing.Android.arm64-v8a/1',$repo,"v$av",$av,$apk.Name,$au,$apk.Length.ToString([Globalization.CultureInfo]::InvariantCulture),$ah)
    $androidPayload=$utf8.GetBytes(($parts -join [char]10))
}
$ecdsa=[Security.Cryptography.ECDsa]::Create()
try {
    $protected=[IO.File]::ReadAllBytes((Get-Item -LiteralPath $SigningKey).FullName)
    $secret=[Security.Cryptography.ProtectedData]::Unprotect($protected,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser)
    try{
        $count=0
        $ecdsa.ImportPkcs8PrivateKey($secret,[ref]$count)
        if ($count -ne $secret.Length){throw 'Invalid signing key'}
    } finally { [Array]::Clear($secret,0,$secret.Length) }
    $code=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'App\WindowsUpdates.cs') -Raw -Encoding utf8
    $expected=[regex]::Match($code,'const string PublicKey="([^"]+)"').Groups[1].Value
    if([Convert]::ToBase64String($ecdsa.ExportSubjectPublicKeyInfo()) -cne $expected){throw 'Wrong signing identity'}
    if ($AndroidApk) {
        $androidSignature=$ecdsa.SignData($androidPayload,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.DSASignatureFormat]::IeeeP1363FixedFieldConcatenation)
        $item.link_signature=[Convert]::ToBase64String($androidSignature)
    }
    if ($Installer) {
        $signature=$ecdsa.SignData($payload,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.DSASignatureFormat]::IeeeP1363FixedFieldConcatenation)
    }
} finally {$ecdsa.Dispose()}
$data.generated_at=[datetime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
if ($Installer) {
    $data.windows=[ordered]@{
        version=$v; tag="v$v"; arch='x64'; name=$package.Name; download_url=$url
        size_bytes=$package.Length; sha256=$digest; notes=$Notes; signature=[Convert]::ToBase64String($signature)
    }
}
$text=($data|ConvertTo-Json -Depth 30).Replace([Environment]::NewLine,[string][char]10)
[IO.File]::WriteAllText($path,$text.TrimEnd()+[char]10,$utf8)
if ($Installer) {Write-Output "Signed Windows $v release manifest."}
if ($AndroidApk) {Write-Output "Signed Android $av companion download record."}
