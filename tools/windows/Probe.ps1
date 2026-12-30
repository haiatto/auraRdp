param([switch]$Run,[switch]$Gpu,[switch]$Monitor,[switch]$Cadence)
$ErrorActionPreference='Stop'
Add-Type -Path "$PSScriptRoot\DvcProbe.cs","$PSScriptRoot\GpuProbe.cs" -ReferencedAssemblies System.Drawing,System.Windows.Forms,System.Core
[AuraDvcProbe]::UseCadence=$Cadence.IsPresent
[AuraDvcProbe]::UseGpu=$Gpu.IsPresent -or $Monitor.IsPresent -or $Cadence.IsPresent
[AuraDvcProbe]::UseMonitor=$Monitor.IsPresent -or $Cadence.IsPresent
try {
    if ($Run) { [AuraDvcProbe]::Run() } else { [AuraDvcProbe]::Check() }
} catch {
    $_.Exception.GetBaseException().ToString()
    exit 1
}
