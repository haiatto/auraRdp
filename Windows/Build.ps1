#requires -Version 7
param([switch]$Test)
$ErrorActionPreference='Stop'
$root=(Resolve-Path "$PSScriptRoot\..").Path
$tools=Join-Path $root 'tools\windows'
$out=Join-Path $root 'build\windows'
New-Item -ItemType Directory -Force -Path $out | Out-Null
& "$tools\BuildStream.ps1"
$compiler="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
$exe=Join-Path $out 'AuraRDP-Companion.exe'
$ico=Join-Path $out 'AuraRDP.ico'
# Draw the same monitor and pointer as the Android launcher icon.
Add-Type -AssemblyName System.Drawing
$img=[Drawing.Bitmap]::new(128,128)
$g=[Drawing.Graphics]::FromImage($img)
$pen=[Drawing.Pen]::new([Drawing.Color]::FromArgb(114,227,203),3)
try {
    $g.SmoothingMode='AntiAlias'
    $g.Clear([Drawing.Color]::FromArgb(17,34,54))
    $g.ScaleTransform(128/48,128/48)
    $pen.LineJoin='Round'
    $g.DrawLines($pen,[Drawing.Point[]]@([Drawing.Point]::new(20,32),[Drawing.Point]::new(9,32),[Drawing.Point]::new(9,12),[Drawing.Point]::new(39,12),[Drawing.Point]::new(39,24)))
    $g.DrawLine($pen,16,37,26,37)
    $g.FillPolygon([Drawing.Brushes]::White,[Drawing.Point[]]@([Drawing.Point]::new(23,21),[Drawing.Point]::new(28,36),[Drawing.Point]::new(31,32),[Drawing.Point]::new(36,38),[Drawing.Point]::new(39,35),[Drawing.Point]::new(33,29),[Drawing.Point]::new(38,27)))
    # A PNG-backed ICO preserves the 32-bit launcher colors on Windows.
    $png=[IO.MemoryStream]::new()
    $writer=[IO.BinaryWriter]::new([IO.File]::Create($ico))
    try {
        $img.Save($png,[Drawing.Imaging.ImageFormat]::Png)
        $writer.Write([byte[]](0,0,1,0,1,0,128,128,0,0,1,0,32,0))
        $writer.Write([int]$png.Length)
        $writer.Write([int]22)
        $writer.Write($png.ToArray())
    } finally { $writer.Dispose(); $png.Dispose() }
} finally { $pen.Dispose(); $g.Dispose(); $img.Dispose() }
$sources=foreach($name in 'DvcProbe','GpuProbe','NvStream','DesktopStream','TrialPanel') {
    Join-Path $tools "$name.cs"
}
$sources+=Join-Path $PSScriptRoot 'Companion.cs'
$terms=Get-Content "$root\.deps\stream\nvEncodeAPI.h" -Raw
$terms.Substring(0,$terms.IndexOf('*/')+2) | Set-Content "$out\NVENC-header-license.txt" -Encoding utf8
& $compiler /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001 /reference:System.Windows.Forms.dll /reference:System.Drawing.dll /reference:System.Core.dll "/win32icon:$ico" "/out:$exe" "/resource:$root\.deps\stream\AuraRegion.dll,AuraScale.dll" "/resource:$root\LICENSE,LICENSE" "/resource:$out\NVENC-header-license.txt,NVENC-Header" @sources
if($LASTEXITCODE) { throw 'Companion compilation failed' }
Copy-Item -LiteralPath "$root\LICENSE" -Destination "$out\LICENSE.txt"
if($Test) {
    $proc=Start-Process -FilePath $exe -ArgumentList '--self-test' -WindowStyle Hidden -PassThru -Wait -RedirectStandardError "$out\test-errors.txt" -RedirectStandardOutput "$out\test-output.txt"
    if($proc.ExitCode) { Get-Content "$out\test-errors.txt"; throw "Companion test failed ($($proc.ExitCode))" }
    Get-Content "$out\test-output.txt"
}
$app=Join-Path $PSScriptRoot 'AuraRDP-Companion.exe'
Copy-Item -LiteralPath $exe -Destination $app -Force
Get-FileHash -LiteralPath $app | Format-List
