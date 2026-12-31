param([string]$ApkPath)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$apk = if ($ApkPath) { (Resolve-Path -LiteralPath $ApkPath).Path } else { Join-Path $root 'app/build/outputs/apk/debug/app-debug.apk' }
$buildTools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$llvm = Join-Path $env:ANDROID_NDK_HOME 'toolchains/llvm/prebuilt/windows-x86_64/bin'
& "$buildTools/apksigner.bat" verify --verbose $apk
if ($LASTEXITCODE) { throw 'APK signature check failed' }
& "$buildTools/zipalign.exe" -c -P 16 4 $apk
if ($LASTEXITCODE) { throw 'APK page alignment check failed' }
$badging = & "$buildTools/aapt.exe" dump badging $apk
if ($LASTEXITCODE -or !($badging -match "launchable-activity: name='dev.aurardp.MainActivity'")) { throw 'Missing launcher' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($apk)
try {
    if ($zip.GetEntry('lib/arm64-v8a/libauraprobe.so')) { throw 'Unexpected test library in client APK' }
    foreach ($name in 'winpr3','freerdp3','freerdp-client3','aura') {
        $entry = $zip.GetEntry("lib/arm64-v8a/lib$name.so")
        if (!$entry) { throw "Missing lib$name.so" }
        $file = Join-Path $root ".deps/verify-$name.so"
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$file,$true)
        $loads = & "$llvm/llvm-readelf.exe" -l $file | Select-String ' LOAD '
        if (!$loads -or ($loads | Where-Object { $_.Line -notmatch '0x4000\s*$' })) { throw "ELF alignment: $name" }
        $dynamic = & "$llvm/llvm-readelf.exe" -d $file
        if ($name -eq 'freerdp3' -and !($dynamic -match 'libmediandk.so')) { throw 'Missing MediaCodec' }
        if ($name -eq 'freerdp3') {
            $tags = & "$llvm/llvm-strings.exe" $file | Select-String '^MediaCodec/(HW|SW)$'
            if (!($tags -match '/HW') -or !($tags -match '/SW')) { throw 'Missing AVC backend labels. Rebuild with -Native.' }
        }
        if ($name -eq 'aura') {
            $exports = & "$llvm/llvm-nm.exe" -D --defined-only $file
            foreach ($method in 'create','runSession','input','surface','stats','stop','destroy') {
                if (!($exports -match ("Java_dev_aurardp_Session_" + $method + '$'))) { throw "Missing JNI method: $method" }
            }
        }
    }
    foreach ($license in 'AuraRDP','FreeRDP','OpenSSL','cJSON','uriparser') {
        if (!$zip.GetEntry("assets/licenses/$license.txt")) { throw "License missing: $license" }
    }
    $mit = $zip.GetEntry('assets/licenses/AuraRDP.txt').Open()
    try {
        if ((Get-FileHash -InputStream $mit -Algorithm SHA256).Hash -ne (Get-FileHash "$root/LICENSE" -Algorithm SHA256).Hash) {
            throw 'APK license differs from LICENSE'
        }
    } finally { $mit.Dispose() }
} finally { $zip.Dispose() }
Get-FileHash -Path $apk -Algorithm SHA256 | Format-List
Write-Output 'APK, arm64-v8a, 16 KB alignment, MediaCodec, JNI and licenses verified.'
