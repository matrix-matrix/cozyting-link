# Build on Windows x64 with a native Rust toolchain, the .NET 8 SDK, Python 3.11+ and Inno Setup 6.
[CmdletBinding()]
param(
    [string]$Dotnet='dotnet.exe',
    [string]$Iscc='ISCC.exe'
)
$ErrorActionPreference='Stop'
$repo=Split-Path -Path $PSScriptRoot
$out=Join-Path $repo '.local'
$env:CARGO_TARGET_DIR=Join-Path $out 'rust-target'
$env:DOTNET_CLI_TELEMETRY_OPTOUT='1'
Push-Location -LiteralPath $repo
try {
    $null=New-Item -ItemType Directory -Path $out -Force
    $zh=Join-Path $out 'zh.isl'
    if (-not (Test-Path -LiteralPath $zh)) {
        Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/jrsoftware/issrc/is-6_7_4/Files/Languages/Unofficial/ChineseSimplified.isl' -OutFile $zh
    }
    if ((Get-FileHash -LiteralPath $zh -Algorithm SHA256).Hash -ne '7D544B9BB1D142CFA11F2E5D3CC8ABE2E55F8E066C5124E3772675AA236E1278') {
        throw 'Unexpected Inno Setup language file'
    }
    # The C ABI and logging tests both clear the process-wide diagnostics ring.
    & cargo test --locked --release -p cozyting-core --lib -- --test-threads=1
    if ($LASTEXITCODE) { throw 'Rust unit tests failed' }
    & cargo build --locked --release -p cozyting-core
    if ($LASTEXITCODE) { throw 'Rust build failed' }
    $project=Join-Path $PSScriptRoot 'App\CozyTing.csproj'
    & $Dotnet restore $project --locked-mode
    if ($LASTEXITCODE) { throw 'NuGet restore failed' }
    & $Dotnet publish $project -c Release --no-restore --no-self-contained -o (Join-Path $out 'published')
    if ($LASTEXITCODE) { throw 'Windows client build failed' }
    & python -B windows/tools/components.py --notices (Join-Path $out 'published/THIRD-PARTY-NOTICES.txt')
    if ($LASTEXITCODE) { throw 'Windows dependency review required' }
    & $Iscc (Join-Path $PSScriptRoot 'Setup.iss')
    if ($LASTEXITCODE) { throw 'Installer build failed' }
    Get-ChildItem -Path (Join-Path $out 'setup') -Filter '*-Setup.exe'
} finally {
    Pop-Location
}
