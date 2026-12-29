<#
Builds the desktop app with the engine. Uses the CMake and Ninja of the Android SDK, so neither has to be on PATH.
  desktop\build.ps1                            builds desktop-release
  desktop\build.ps1 desktop-debug              builds another preset (desktop-asan)
  desktop\build.ps1 desktop-release -Precision fp32
  desktop\build.ps1 android-debug              only checks that the engine compiles for Android
#>
param(
    [ValidateSet('desktop-release', 'desktop-debug', 'desktop-asan', 'android-debug')]
    [string]$Preset = 'desktop-release',
    [ValidateSet('fp32', 'fp16-storage', 'fp16')]
    [string]$Precision = 'fp16-storage'
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

$versions = Get-Content (Join-Path $PSScriptRoot '..\gradle\libs.versions.toml') -Raw
function Get-PinnedVersion([string]$Name) {
    if ($versions -notmatch "(?m)^$Name = `"([^`"]+)`"") { throw "No version for '$Name' in gradle/libs.versions.toml" }
    $Matches[1]
}

$sdk = @($env:ANDROID_HOME, "$env:LOCALAPPDATA\Android\Sdk") | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $sdk) { throw 'The Android SDK was not found. Install it with Android Studio or set ANDROID_HOME.' }
$cmakeVersion = Get-PinnedVersion 'cmake'
$cmakeBin = Join-Path $sdk "cmake\$cmakeVersion\bin"
if (-not (Test-Path "$cmakeBin\cmake.exe")) { throw "Install CMake $cmakeVersion in Android Studio's SDK Manager (SDK Tools)." }

$savedPath = $env:PATH
Push-Location $PSScriptRoot
try {
    $env:PATH = "$cmakeBin;$env:PATH"
    if ($Preset -eq 'android-debug') {
        # Without the desktop project: only the engine's own folder, with the flags Gradle will use.
        $ndkVersion = Get-PinnedVersion 'ndk'
        $ndk = Join-Path $sdk "ndk\$ndkVersion"
        if (-not (Test-Path $ndk)) { throw "Install NDK $ndkVersion in Android Studio's SDK Manager (SDK Tools)." }
        & cmake -S ..\app\src\main\cpp\engine -B "build\$Preset" -G Ninja "-DENGINE_PRECISION=$Precision" `
            "-DCMAKE_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake" '-DCMAKE_BUILD_TYPE=Debug' `
            '-DANDROID_ABI=arm64-v8a' '-DANDROID_PLATFORM=android-30' '-DANDROID_STL=c++_shared'
    } else {
        & cmake --preset $Preset "-DENGINE_PRECISION=$Precision"
    }
    if ($LASTEXITCODE -eq 0) { & cmake --build "build\$Preset" }
    $result = $LASTEXITCODE
} finally {
    Pop-Location
    $env:PATH = $savedPath
}
if ($result -eq 0 -and $Preset -like 'desktop-*') { Write-Host "Built desktop\build\$Preset\harness.exe" }
exit $result
