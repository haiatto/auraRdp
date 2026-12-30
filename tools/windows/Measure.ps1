param([ValidateSet("check","status","microsoft","aura")][string]$Client="check",
      [int]$Width=0,[int]$Height=0)
$ErrorActionPreference='Stop'
Add-Type -Path "$PSScriptRoot\Workload.cs" -ReferencedAssemblies System.Drawing,System.Windows.Forms,System.Management,System.Core
if ($Client -eq 'check') {
    [RdpWorkload]::Check()
    return
}
if ($Client -eq 'status') {
    [RdpWorkload]::Status()
    return
}
$folder = Join-Path $PSScriptRoot '..\..\.deps\measurements'
New-Item -ItemType Directory -Force -Path $folder | Out-Null
$results=[RdpWorkload]::Run($Width,$Height)
if (!$results -or $results.Count -ne 5) { throw "Incomplete workload." }
$file=Join-Path $folder ("{0}-{1}.csv" -f $Client,(Get-Date -Format "yyyyMMdd-HHmmss"))
$results | Export-Csv -LiteralPath $file -Encoding UTF8 -NoTypeInformation
$results | Format-Table
Write-Output $file
