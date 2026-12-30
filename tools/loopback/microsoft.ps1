# One disposable loopback session through the Microsoft RDP control bundled with Windows.
param([Parameter(Mandatory)][int]$Port)
$ErrorActionPreference = 'Stop'
Write-Output 'Preparing Microsoft ActiveX'
if ($Port -lt 1024 -or $Port -gt 65535) { throw 'Invalid fixture port' }
$fixture=[Console]::ReadLine()
if ($fixture -notmatch '^[0-9a-f]{36}$') { throw 'Expected temporary fixture' }
Add-Type -AssemblyName System.Windows.Forms
Add-Type -ReferencedAssemblies System.Windows.Forms -TypeDefinition @'
using System.Windows.Forms;
public class LocalRdpHost : AxHost {
    public LocalRdpHost(string id) : base(id) {}
    public object Client {get {return GetOcx();}}
}
'@
Write-Output 'Creating host'
[Windows.Forms.Application]::SetUnhandledExceptionMode([Windows.Forms.UnhandledExceptionMode]::ThrowException)
$form = New-Object Windows.Forms.Form
$form.ShowInTaskbar=$false
$form.StartPosition='Manual'
$form.Location=New-Object Drawing.Point(-8000,-8000)
$form.ClientSize=New-Object Drawing.Size(1920,1080)
$guid="A0C63C30-F08D-4AB4-907C-34905D770C7D"
$ax=New-Object LocalRdpHost($guid)
$ax.Dock='Fill'
$form.Controls.Add($ax)
try {
    try { $form.Show() } catch { Write-Output $_.Exception.ToString(); throw }
    Write-Output 'Control created'
    $c=$ax.Client
    $c.Server='127.0.0.1'
    $c.UserName='auratest'
    $c.Domain=''
    $c.DesktopWidth=1920
    $c.DesktopHeight=1080
    $c.ColorDepth=32
    $a=$c.AdvancedSettings9
    $a.RDPPort=$Port
    $a.RedirectClipboard=$false
    $a.RedirectDrives=$false
    $a.RedirectPrinters=$false
    $a.RedirectSmartCards=$false
    $a.AudioRedirectionMode=2
    $a.EnableCredSspSupport=$true
    $a.EnableAutoReconnect=$false
    $a.PerformanceFlags=384
    $a.NetworkConnectionType=6
    Write-Output 'Configured loopback display'
    # Limited to this in-memory control, ephemeral local fixture with no trusted identity.
    $a.AuthenticationLevel=0
    $a.ClearTextPassword=$fixture
    $fixture=$null
    if ($env:AURA_COM_DRYRUN -eq '1') { return }
    Write-Output "Microsoft control $($c.Version) starting"
    $c.Connect()
    $timer=[Diagnostics.Stopwatch]::StartNew()
    $connected=$null
    while ($timer.ElapsedMilliseconds -lt 18000) {
        [Windows.Forms.Application]::DoEvents()
        if ($c.Connected -eq 1 -and $null -eq $connected) {
            Write-Output "Microsoft connected"
            $connected=$timer.ElapsedMilliseconds
        }
        if ($null -ne $connected -and $timer.ElapsedMilliseconds-$connected -ge 10500) {break}
        if ($c.Connected -eq 0 -and $timer.ElapsedMilliseconds -gt 1000) {break}
        Start-Sleep -Milliseconds 10
    }
    if ($null -eq $connected -or $c.Connected -eq 0) {
        throw "Microsoft control disconnected ($($c.ExtendedDisconnectReason))"
    }
    $c.Disconnect()
    [Windows.Forms.Application]::DoEvents()
} finally {
    $form.Close()
    $form.Dispose()
}
