param([switch]$FixedScale,[switch]$Classic,[switch]$Hybrid,[switch]$Panel,[switch]$Run,[switch]$Timing,[switch]$CompareWindow,[ValidateRange(50,100)][int]$Scale=75,
    [ValidateRange(10,60)][int]$Fps=30,[ValidateRange(1000,30000)][int]$Kbps=5000,
    [ValidateRange(3,300)][int]$Seconds=7,[ValidateRange(0,10000)][int]$AckMs=0,[switch]$Live,[switch]$Scroll)
$ErrorActionPreference='Stop'
if (![Environment]::Is64BitProcess) {throw 'Use 64-bit Windows PowerShell'}
$lib=Resolve-Path "$PSScriptRoot\..\..\.deps\stream\AuraRegion.dll"
$lines=foreach($name in 'DvcProbe','GpuProbe','NvStream','DesktopStream','TrialPanel') {
    [IO.File]::ReadAllLines("$PSScriptRoot\$name.cs")
}
$imports=@($lines | Where-Object { $_ -match '^using ' } | Select-Object -Unique)
$src=($imports + @($lines | Where-Object { $_ -notmatch '^using ' })) -join [Environment]::NewLine
$src=$src.Replace('AuraScale.dll',$lib.Path.Replace('\','\\'))
Add-Type -TypeDefinition $src -ReferencedAssemblies System.Drawing,System.Windows.Forms,System.Core
try {
    if ($Panel) { [AuraDvcProbe]::Panel(); return }
    if (!$Run) { [NvSmoke]::Run(); return }
    if ($CompareWindow -and !$Timing) { throw 'Use -CompareWindow with -Timing' }
    if ($Live -and $Timing) {throw 'Use Live without Timing'}
    if ($Live) {$Hybrid=$true}
    if ($Hybrid -and $Timing) {throw 'Use Hybrid without Timing'}
    if ($Hybrid -and !$AckMs) {$AckMs=5000}
    if ($AckMs -gt 0 -and $AckMs -lt 100) {throw 'AckMs must be 0 or 100-10000'}
    if (!$AckMs -and $Seconds -gt 9) {throw 'Use AckMs for trials longer than 9s'}
    if ($Live -and $Scroll) {throw 'Use Scroll without Live'}
    [AuraDvcProbe]::RunDesktop($Timing.IsPresent,$Scale,$Fps,$Kbps,$Seconds,$CompareWindow.IsPresent,$AckMs,$Live.IsPresent,$Scroll.IsPresent,$Hybrid.IsPresent,$Classic.IsPresent,$FixedScale.IsPresent)
} catch { $_.Exception.GetBaseException().ToString(); exit 1 }
