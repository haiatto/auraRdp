$ErrorActionPreference='Stop'
$root=Resolve-Path "$PSScriptRoot\..\.."
$dir=Join-Path $root '.deps\stream'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
function Get-StreamDependency([string]$Url,[string]$File,[string]$Hash) {
    if (!(Test-Path -LiteralPath $File)) {
        curl.exe -fsSL --retry 2 $Url -o $File
        if ($LASTEXITCODE) {throw "Download failed: $Url"}
    }
    if((Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -ne $Hash) {throw "Unexpected checksum: $File"}
}
$zig="$dir\zig-x86_64-windows-0.14.1\zig.exe"
if (!(Test-Path -LiteralPath $zig)) {
    Get-StreamDependency 'https://ziglang.org/download/0.14.1/zig-x86_64-windows-0.14.1.zip' "$dir\zig.zip" '554f5378228923ffd558eac35e21af020c73789d87afeabf4bfd16f2e6feed2c'
    tar.exe -xf "$dir\zig.zip" -C $dir
    if ($LASTEXITCODE) {throw 'Unable to extract Zig'}
}
Get-StreamDependency 'https://raw.githubusercontent.com/FFmpeg/nv-codec-headers/n13.0.19.0/include/ffnvcodec/nvEncodeAPI.h' "$dir\nvEncodeAPI.h" '4FE4094541EF0F8A13249D97A8692DC5F835A6E9DD42EEADB3E2F7321D54DC7E'
$env:ZIG_GLOBAL_CACHE_DIR="$dir\zig-cache"
& $zig cc -target x86_64-windows-gnu -std=c11 -O2 -s -Wall -shared "$PSScriptRoot\ScaleEncode.c" "-I$dir" -ld3d11 -ld3dcompiler_47 -ldxgi -o "$dir\AuraRegion.dll"
if ($LASTEXITCODE) {throw "Stream build failed"}
Copy-Item -LiteralPath "$root\LICENSE" -Destination "$dir\LICENSE.AuraRDP.txt"
