#requires -Version 7.5
# Run only for a new Windows binary. Android-only publications carry the
# previously signed windows object forward without changing its tag or URL.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string] $Installer,
    [Parameter(Mandatory)][string] $Manifest,
    [Parameter(Mandatory)][string] $SigningKey,
    [Parameter(Mandatory)][string] $Notes
)
$ErrorActionPreference = 'Stop'
$utf8=[Text.UTF8Encoding]::new($false)
$package=Get-Item -LiteralPath $Installer
$version=$package.VersionInfo
$v="$($version.FileMajorPart).$($version.FileMinorPart).$($version.FileBuildPart)"
if($package.Name -cne "CozyTing-Windows-$v-x64-Setup.exe" -or $package.Length -gt 128MB -or $Notes.Length -gt 1000){
    throw 'Check Windows installer name, size, version or notes'
}
$path=(Get-Item -LiteralPath $Manifest).FullName
$data=Get-Content -LiteralPath $path -Encoding utf8 -Raw | ConvertFrom-Json -AsHashtable -DateKind String
$repo='matrix-matrix/cozyting-link'
if($data.repo -cne $repo -or $data.schema_version -ne 1){throw 'Wrong update feed'}
$url="https://github.com/$repo/releases/download/v$v/$($package.Name)"
$digest=(Get-FileHash -LiteralPath $package.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$fields=@('CozyTing.Windows.x64/1',$repo,"v$v",$v,$package.Name,$url,$package.Length.ToString([Globalization.CultureInfo]::InvariantCulture),$digest,$Notes)
$payload=$utf8.GetBytes(($fields -join [char]10))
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
    $signature=$ecdsa.SignData($payload,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.DSASignatureFormat]::IeeeP1363FixedFieldConcatenation)
} finally {$ecdsa.Dispose()}
$data.generated_at=[datetime]::UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
$data.windows=[ordered]@{
    version=$v; tag="v$v"; arch='x64'; name=$package.Name; download_url=$url
    size_bytes=$package.Length; sha256=$digest; notes=$Notes; signature=[Convert]::ToBase64String($signature)
}
$text=($data|ConvertTo-Json -Depth 30).Replace([Environment]::NewLine,[string][char]10)
[IO.File]::WriteAllText($path,$text.TrimEnd()+[char]10,$utf8)
Write-Output "Signed Windows $v release manifest."
