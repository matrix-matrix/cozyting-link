# Package the Android launcher previews without resizing or recompressing them.
[CmdletBinding()]
param(
    [string]$Previews = (Join-Path (Split-Path $PSScriptRoot -Parent) 'android\app\build\ui-previews\windows-icon'),
    [string]$OutputFile = (Join-Path $PSScriptRoot 'Cozy.ico')
)
$ErrorActionPreference = 'Stop'
$sizes = @(16,20,24,32,40,48,64,96,128,256)
$offset = 6 + 16 * $sizes.Count
$png = @{}
$buffer = [IO.MemoryStream]::new()
$writer = [IO.BinaryWriter]::new($buffer)
try {
    $writer.Write([uint16]0)
    $writer.Write([uint16]1)
    $writer.Write([uint16]$sizes.Count)
    foreach ($n in $sizes) {
        $bytes = [IO.File]::ReadAllBytes((Join-Path $Previews "$n.png"))
        if ([BitConverter]::ToString($bytes,0,16) -ne '89-50-4E-47-0D-0A-1A-0A-00-00-00-0D-49-48-44-52' -or
            [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes,16)) -ne $n -or
            [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes,20)) -ne $n) {
            throw "Expected a $n x $n Android launcher PNG"
        }
        $png[$n] = $bytes
        $writer.Write([byte]($n % 256))
        $writer.Write([byte]($n % 256))
        $writer.Write([uint16]0)
        $writer.Write([uint16]1)
        $writer.Write([uint16]32)
        $writer.Write([uint32]$bytes.Length)
        $writer.Write([uint32]$offset)
        $offset += $bytes.Length
    }
    foreach ($n in $sizes) { $writer.Write([byte[]]$png[$n]) }
    $writer.Flush()
    [IO.File]::WriteAllBytes($OutputFile, $buffer.ToArray())
} finally {
    $writer.Dispose()
    $buffer.Dispose()
}
