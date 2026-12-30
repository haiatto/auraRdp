param([switch]$Native, [switch]$Offline, [switch]$Check, [switch]$JniOnly, [switch]$Clean, [switch]$Probe)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$paths = if (Test-Path -LiteralPath '.deps/android-paths.json') {
    Get-Content -Raw -LiteralPath '.deps/android-paths.json' | ConvertFrom-Json
}
if (!$env:JAVA_HOME -and (Test-Path '.deps/jdk21/bin/javac.exe')) { $env:JAVA_HOME = "$PSScriptRoot\.deps\jdk21" }
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = if ($paths.sdk) { $paths.sdk } else { "$env:LOCALAPPDATA\Android\Sdk" } }
if (!$env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME = if ($paths.ndk) { $paths.ndk } else { "$env:ANDROID_HOME\ndk\27.2.12479018" } }
if (!$JniOnly -and !(Test-Path "$env:JAVA_HOME\bin\javac.exe")) { throw 'Set JAVA_HOME to a JDK 21 installation.' }
if (!$JniOnly -and !(Test-Path "$env:ANDROID_HOME\platforms\android-36\android.jar")) { throw 'Set ANDROID_HOME to the Android SDK with platform 36.' }
$llvm = "$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\bin"
if (!(Test-Path "$llvm\clang.exe")) { throw 'Install Android NDK 27.2.12479018 or set ANDROID_NDK_HOME.' }
$out = 'app/src/main/jniLibs/arm64-v8a'
$gfxHeader='.deps/include/freerdp3/freerdp/client/rdpgfx.h'
if ($Native -or !(Test-Path $gfxHeader) -or !(Select-String -Quiet -Path $gfxHeader -Pattern AURA_GFX_METER) -or !(Test-Path "$out/libfreerdp3.so") -or !(Test-Path '.deps/include/freerdp3')) {
    wsl.exe -d Ubuntu -- bash tools/native.sh
    if ($LASTEXITCODE) { throw 'Native dependencies failed' }
}
& "$llvm\clang.exe" --target=aarch64-linux-android31 -std=gnu11 -O2 -fPIC -shared -Wall -Werror -Wno-deprecated-declarations -I.deps/include/freerdp3 -I.deps/include/winpr3 app/src/main/cpp/aura.c "-L$out" -lfreerdp-client3 -lfreerdp3 -lwinpr3 -landroid -llog '-Wl,--no-undefined,-z,max-page-size=16384,-soname,libaura.so' -o "$out/libaura.so"
if ($LASTEXITCODE) { throw 'JNI compilation failed' }
if ($JniOnly) { return }
$gradle = '.\gradlew.bat'
$tasks = @('assembleDebug','--console=plain')
if ($Probe) {
    wsl.exe -d Ubuntu -- bash tools/loopback/pattern.sh
    if ($LASTEXITCODE) { throw 'AVC fixture verification failed' }
    $testOut = 'app/src/androidTest/jniLibs/arm64-v8a'
    New-Item -ItemType Directory -Force -Path $testOut | Out-Null
    & "$llvm\clang.exe" --target=aarch64-linux-android31 -std=gnu11 -O2 -fPIC -shared -Wall -Werror -Wno-deprecated-declarations -I.deps -I.deps/include/freerdp3 -I.deps/include/winpr3 app/src/androidTest/cpp/probe.c "-L$out" -lfreerdp3 -lwinpr3 '-Wl,--no-undefined,-z,max-page-size=16384,-soname,libauraprobe.so' -o "$testOut/libauraprobe.so"
    if ($LASTEXITCODE) { throw 'Probe JNI compilation failed' }
    $tasks += 'assembleDebugAndroidTest'
}
if ($Clean) { $tasks = @(':app:clean') + $tasks }
if ($Offline) { $tasks += '--offline' }
if ($Check) { $tasks += @('lintDebug','testDebugUnitTest') }
& $gradle @tasks
if ($LASTEXITCODE) { throw 'Android build failed' }
if ($Check) { & "$PSScriptRoot\tools\verify.ps1" }
if ($Probe) {
    $testApk = 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
    & "$env:ANDROID_HOME\build-tools\36.0.0\zipalign.exe" -c -P 16 4 $testApk
    if ($LASTEXITCODE) { throw 'Test APK alignment failed' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path $testApk).Path)
    try {
        if (!$zip.GetEntry('lib/arm64-v8a/libauraprobe.so')) { throw 'Missing decoder probe' }
    } finally { $zip.Dispose() }
    Get-Item $testApk | Select-Object FullName,Length
}
Get-Item app/build/outputs/apk/debug/app-debug.apk | Select-Object FullName,Length
