param([switch]$Build, [string]$Device)
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '../..')
if (Test-Path .deps/jdk21/bin/javac.exe) { $env:JAVA_HOME = "$PWD\.deps\jdk21" }
& "$env:JAVA_HOME\bin\javac.exe" --release 17 -encoding UTF-8 -d .deps/loopback tools/loopback/Session.java app/src/main/java/dev/aurardp/RemoteInput.java
if ($LASTEXITCODE) { throw 'Loopback Java compilation failed' }
if ($Build) {
    wsl.exe -d Ubuntu -- bash tools/loopback/build.sh
    if ($LASTEXITCODE) { throw 'Loopback server build failed' }
}
if ($Device) {
    $adbPath = if ($env:ANDROID_HOME) {
        Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
    } else { (Get-Command adb.exe).Source }
    if (!(Test-Path $adbPath)) { throw 'Set ANDROID_HOME or add platform-tools to PATH' }
    wsl.exe -d Ubuntu --exec bash tools/loopback/run.sh --device $adbPath $Device
} else {
    wsl.exe -d Ubuntu -- bash tools/loopback/run.sh
}
if ($LASTEXITCODE) { throw 'Loopback test failed' }
