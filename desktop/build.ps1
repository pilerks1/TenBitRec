<#
Builds the desktop app with the engine. Uses the CMake and Ninja of the Android SDK, so neither has to be on PATH.
  desktop\build.ps1                            builds desktop-release
  desktop\build.ps1 desktop-debug              builds another preset (desktop-asan)
  desktop\build.ps1 desktop-release -Precision fp32
#>
param(
    [ValidateSet('desktop-release', 'desktop-debug', 'desktop-asan')]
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
    & cmake --preset $Preset "-DENGINE_PRECISION=$Precision"
    if ($LASTEXITCODE -eq 0) { & cmake --build "build\$Preset" }
    $result = $LASTEXITCODE
} finally {
    Pop-Location
    $env:PATH = $savedPath
}
if ($result -eq 0) { Write-Host "Built desktop\build\$Preset\harness.exe" }
exit $result
