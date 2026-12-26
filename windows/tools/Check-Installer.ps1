# Validate the compiled installer without installing it on a developer machine.
# The optional install/uninstall exercise is restricted to a pristine hosted CI runner.
#requires -Version 7.3
[CmdletBinding()]
param([switch]$HostedSmokeTest)
$ErrorActionPreference = 'Stop'
$repo = Split-Path (Split-Path $PSScriptRoot)
$work = Join-Path $repo '.local'
$payload = Join-Path $work 'published'
$version = ([xml](Get-Content -Raw (Join-Path $repo 'windows/App/CozyTing.csproj'))).Project.PropertyGroup.Version
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid Windows version' }
$name = "CozyTing-Windows-$version-x64-Setup.exe"
$installer = Join-Path $work "setup/$name"
$commit = git -C $repo rev-parse HEAD
if ($LASTEXITCODE -or $commit -notmatch '^[a-f0-9]{40}$') { throw 'Missing source revision' }

function Get-ArtifactDigest([string]$Path) {
    (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Test-LinkProduct([string]$Path) {
    $file = Get-Item -LiteralPath $Path
    $v = $file.VersionInfo
    if ($v.ProductName.Trim() -cne 'CozyTing Link' -or $v.CompanyName.Trim() -cne 'CozyTing Link' -or
        $v.ProductVersion.Trim() -cne $version -or "$($v.FileMajorPart).$($v.FileMinorPart).$($v.FileBuildPart)" -cne $version) {
        throw "Wrong product metadata on $($file.Name)"
    }
    $signature = (Get-AuthenticodeSignature -LiteralPath $Path).Status.ToString()
    if ($signature -ne 'NotSigned') { throw "Expected an unsigned candidate. Found $signature on $($file.Name)" }
    [ordered]@{
        name = $file.Name
        product = $v.ProductName.Trim()
        version = $v.ProductVersion.Trim()
        authenticode = $signature
        bytes = $file.Length
        sha256 = Get-ArtifactDigest $Path
    }
}

$programs = @(
    Test-LinkProduct $installer
    Test-LinkProduct (Join-Path $payload 'CozyTing.exe')
    Test-LinkProduct (Join-Path $payload 'CozyTing.dll')
)
$expected = @('CozyTing.exe','CozyTing.dll','CozyTing.deps.json','CozyTing.runtimeconfig.json',
    'cozyting_core.dll','LICENSE.txt','NAudio.Core.dll','NAudio.Wasapi.dll','QRCoder.dll',
    'Microsoft.Windows.SDK.NET.dll','WinRT.Runtime.dll',
    'System.Drawing.Common.dll','en/CozyTing.resources.dll','THIRD-PARTY-NOTICES.txt')
$files = @{}
foreach ($entry in Get-ChildItem -LiteralPath $payload -File -Recurse -Force) {
    $key = [IO.Path]::GetRelativePath($payload, $entry.FullName).Replace('\','/')
    if ($key -notin $expected -and $key -ne 'Microsoft.Win32.SystemEvents.dll') {
        throw "Unexpected publish output $key. Use a clean workspace."
    }
    $files[$key] = Get-ArtifactDigest $entry.FullName
}
foreach ($key in $expected) {
    if (!$files.ContainsKey($key)) { throw "Missing $key" }
}
foreach ($key in 'COMPONENTS.md','NAudio-LICENSE.txt','QRCoder-LICENSE.txt','Network.ps1','使用说明.txt','UserGuide.txt') {
    $files[$key] = Get-ArtifactDigest (Join-Path $repo "windows/$key")
}
if ($files['cozyting_core.dll'] -ne (Get-ArtifactDigest (Join-Path $work 'rust-target/release/cozyting_core.dll'))) {
    throw 'Native library mismatch'
}
Write-Host "Verified $version, proposed signature targets and $($files.Count) payload files."

function Invoke-InstallerCheck([string]$Program, [string[]]$Options) {
    $process = Start-Process -FilePath $Program -ArgumentList $Options -WindowStyle Hidden -Wait -PassThru
    if ($process.ExitCode -ne 0) { throw "Installer check failed with exit code $($process.ExitCode)" }
}

if ($HostedSmokeTest) {
    if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted' -or
        $env:RUNNER_OS -ne 'Windows' -or $env:GITHUB_SHA -cne $commit -or !$env:RUNNER_TEMP) {
        throw 'Smoke test requires a fresh GitHub-hosted Windows runner at the workflow commit'
    }
    $dest = Join-Path $env:RUNNER_TEMP 'CozyTing-Installer-Smoke'
    $reg = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\CozyTing.Windows_is1'
    foreach ($path in @($dest,$reg,'HKCU:\Software\CozyTing.Windows',"$env:LOCALAPPDATA\Programs\CozyTing","$env:LOCALAPPDATA\CozyTing.Windows")) {
        if (Test-Path -LiteralPath $path) { throw 'Existing Link data detected. Stopping before installation.' }
    }
    $silent = @('/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART','/SP-')
    # No launch, driver, audio configuration or shortcut tasks.
    Invoke-InstallerCheck $installer ($silent + @('/NOICONS','/MERGETASKS="!desktop,!vbcable,!rename,!hide16"',('/DIR="' + $dest + '"')))
    $uninstaller = Join-Path $dest 'unins000.exe'
    if (!(Test-Path -LiteralPath $uninstaller) -or !(Test-Path -LiteralPath $reg)) { throw 'No uninstall registration' }
    foreach ($key in $files.Keys) {
        if ((Get-ArtifactDigest (Join-Path $dest $key)) -ne $files[$key]) { throw "Installed file mismatch for $key" }
    }
    Write-Host "Installed $($files.Count) matching files on the disposable runner."
    Invoke-InstallerCheck $uninstaller $silent
    if ((Test-Path -LiteralPath $reg) -or ($files.Keys | Where-Object {Test-Path -LiteralPath (Join-Path $dest $_)})) {
        throw 'Uninstall left payload files or registration'
    }
    Write-Host 'PASS silent install, payload comparison and uninstall'
}

$destFolder = Join-Path $work 'unsigned'
$null = New-Item -ItemType Directory -Path $destFolder -Force
$report = [ordered]@{
    commit = $commit
    run = $env:GITHUB_RUN_ID
    platform = 'win-x64'
    version = $version
    status = 'unsigned-candidate'
    installTest = if ($HostedSmokeTest) { 'passed' } else { 'not-run' }
    candidates = $programs
    installedFiles = $files
    excludedFromSigning = @($files.Keys | Where-Object { $_ -notin @('CozyTing.exe','CozyTing.dll') } | Sort-Object)
}
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath "$destFolder\build-info.json" -Encoding utf8NoBOM
Copy-Item -LiteralPath $installer -Destination $destFolder
Copy-Item -LiteralPath "$repo\windows\COMPONENTS.md" -Destination $destFolder
@($name,'build-info.json','COMPONENTS.md') | ForEach-Object {
    "$(Get-ArtifactDigest (Join-Path $destFolder $_))  $_"
} | Set-Content -LiteralPath "$destFolder\SHA256SUMS.txt" -Encoding ascii
Write-Host "Unsigned candidate $name $($programs[0].sha256)"
