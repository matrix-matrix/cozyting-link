# The Windows desktop app runs unelevated. Only this narrowly scoped, user-initiated
# step needs an administrator. Never change a firewall profile or service setting.
[CmdletBinding(DefaultParameterSetName='Set')]
param(
    [Parameter(Mandatory,ParameterSetName='Set')][string]$Speaker,
    [Parameter(Mandatory,ParameterSetName='Peer')][string]$Phone,
    [Parameter(Mandatory,ParameterSetName='Unpair')][switch]$RemovePhone,
    [Parameter(Mandatory,ParameterSetName='Remove')][switch]$Cleanup
)
$ErrorActionPreference = 'Stop'
$exe = Join-Path $PSScriptRoot 'CozyTing.exe'
if (-not (Test-Path -LiteralPath $exe -PathType Leaf)) { throw 'Missing installed CozyTing.exe' }
if (-not $Cleanup -and -not $RemovePhone) {
    if ($Phone) { $targets = @($Phone) } else { $targets = @($Speaker.Split(',') | Select-Object -Unique) }
    if ($targets.Count -lt 1 -or $targets.Count -gt 63) { throw 'Unexpected device count' }
    $adapters = Get-NetIPAddress -AddressFamily IPv4
    foreach ($address in $targets) {
        $ip = [Net.IPAddress]::Parse($address)
        if ($ip.AddressFamily -ne 'InterNetwork' -or $ip.ToString() -ne $address -or
            $address -notmatch '^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)') { throw 'Private IPv4 address required' }
        $local = $adapters | Where-Object {
            $mask = $_.PrefixLength
            $a = [Net.IPAddress]::Parse($_.IPAddress).GetAddressBytes()
            $b = $ip.GetAddressBytes()
            $ok = $mask -gt 0
            for ($i=0; $i -lt $mask; $i++) {
                $j = $i -shr 3
                if (($a[$j] -bxor $b[$j]) -band (128 -shr ($i % 8))) { $ok = $false; break }
            }
            $ok
        }
        if (-not $local) { throw 'Speaker must be on a directly connected network' }
    }
}
$own = @(Get-NetFirewallApplicationFilter -PolicyStore PersistentStore -Program $exe -ErrorAction SilentlyContinue |
    Get-NetFirewallRule | Where-Object { $_.Direction -eq 'Inbound' })
# Only touch Windows' automatically generated per-program queries for this exact path.
$queries = @($own | Where-Object {
    $_.Name -match '^(TCP|UDP) Query User\{[a-f0-9-]+\}' -and $_.Name.EndsWith($exe,[StringComparison]::OrdinalIgnoreCase)
})
$prefix = 'CozyTing.Windows.' + [Security.Principal.WindowsIdentity]::GetCurrent().User.Value + '.'
$managed = @($own | Where-Object { $_.Name -in @(($prefix+'TCP'), ($prefix+'UDP'), ($prefix+'Phone')) })
if ($Cleanup) {
    foreach ($rule in ($managed + $queries)) { Remove-NetFirewallRule -InputObject $rule }
    exit 0
}
if ($RemovePhone -or $Phone) {
    $name = $prefix + 'Phone'
    $old = $managed | Where-Object { $_.Name -eq $name }
    if ($RemovePhone) {
        if ($old) { Remove-NetFirewallRule -InputObject $old }
    } elseif ($old) {
        Set-NetFirewallRule -InputObject $old -Profile Private -Action Allow -Enabled True -RemoteAddress $targets | Out-Null
    } else {
        New-NetFirewallRule -Name $name -DisplayName 'CozyTing - Phone Link' -Program $exe -Protocol TCP -LocalPort 49761 -Profile Private -Action Allow -Direction Inbound -RemoteAddress $targets -EdgeTraversalPolicy Block | Out-Null
    }
    exit 0
}
foreach ($proto in @('TCP','UDP')) {
    $name = $prefix + $proto
    $old = $own | Where-Object { $_.Name -eq $name }
    if ($old) {
        Set-NetFirewallRule -InputObject $old -Profile Private -Action Allow -Enabled True -RemoteAddress $targets | Out-Null
    } else {
        New-NetFirewallRule -Name $name -DisplayName "CozyTing - MiPlay ($proto)" -Program $exe -Protocol $proto -Profile Private -Action Allow -Direction Inbound -RemoteAddress $targets -EdgeTraversalPolicy Block | Out-Null
    }
}
foreach ($query in $queries) {
    if ($query.Action -eq 'Allow' -or [int]$query.Profile -eq 6) {
        Set-NetFirewallRule -InputObject $query -Profile Public -Action Block | Out-Null
    }
}
