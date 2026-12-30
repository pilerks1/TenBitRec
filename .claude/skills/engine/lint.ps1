<#
Runs clang-format and clang-tidy on the C++ code of the engine and the desktop app, and clang-format on the
Android bridge, which the desktop build doesn't compile. Changes nothing.
  lint.ps1                 every file
  lint.ps1 color vulkan    only files whose path contains one of the words
Needs a desktop-debug build first: clang-tidy reads its compile_commands.json.
#>
param([Parameter(ValueFromRemainingArguments)][string[]]$Filter)
$PSNativeCommandUseErrorActionPreference = $false
$root = (Resolve-Path "$PSScriptRoot\..\..\..").Path
$build = "$root\desktop\build\desktop-debug"
if (-not (Test-Path "$build\compile_commands.json")) { throw 'Run .\desktop\build.ps1 desktop-debug first.' }
$bin = Get-Item "$env:LOCALAPPDATA\Microsoft\WinGet\Packages\MartinStorsjo.LLVM-MinGW.UCRT_*\llvm-mingw-*\bin" | Select-Object -Last 1
if (-not $bin) { throw 'llvm-mingw was not found.' }

$files = Get-ChildItem "$root\app\src\main\cpp\engine\core", "$root\app\src\main\cpp\android", "$root\desktop\src" -Recurse -Include *.cpp, *.h |
    Where-Object { $path = $_.FullName; $path -notmatch 'third_party' -and (-not $Filter -or ($Filter | Where-Object { $path -like "*$_*" })) }
if (-not $files) { throw "No files match: $Filter" }

$unformatted = $files | Where-Object { & "$bin\clang-format.exe" --dry-run -Werror $_.FullName 2>$null; $LASTEXITCODE -ne 0 }
$unformatted | ForEach-Object { "not formatted: $([IO.Path]::GetRelativePath($root, $_.FullName))" }

# The VMA implementation file is all third-party code and slow to check.
$sources = $files | Where-Object { $_.Extension -eq '.cpp' -and $_.Name -ne 'vma_implementation.cpp' -and $_.FullName -notlike '*\cpp\android\*' }
$results = $sources | ForEach-Object -ThrottleLimit 10 -Parallel {
    $output = & "$using:bin\clang-tidy.exe" -p $using:build --quiet --extra-arg=--target=x86_64-w64-mingw32 $_.FullName 2>&1 | Out-String -Stream
    [pscustomobject]@{ File = $_.Name; Exit = $LASTEXITCODE; Lines = @($output -match '(warning|error):') }
}
$findings = $results.Lines | Sort-Object -Unique | ForEach-Object { $_.Replace("$root\", '').Replace("$root\".Replace('\', '/'), '') }
$findings
$results | Where-Object { $_.Exit -ne 0 -and -not $_.Lines } | ForEach-Object { "clang-tidy failed without a message: $($_.File) (exit $($_.Exit))" }
"$(@($files).Count) files, $(@($unformatted).Count) not formatted, $(@($sources).Count) checked by clang-tidy, $(@($findings).Count) findings"
