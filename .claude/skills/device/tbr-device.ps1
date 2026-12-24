# One-call adb actions for TenBitRec on the connected phone (user 0).
# Usage: pwsh -NoProfile -File .claude/skills/device/tbr-device.ps1 <action> [args...]
# Run `... tbr-device.ps1 help` for the action list.
param(
    [Parameter(Position = 0)] [string] $Action = "help",
    [Parameter(Position = 1, ValueFromRemainingArguments = $true)] [string[]] $Rest = @()
)
$ErrorActionPreference = "Stop"
$Package = "com.pilerks1.tenbitrec"
$Activity = "$Package/.MainActivity"
$RecordingDir = "/sdcard/DCIM/TenBitRec"
$OutDir = if ($env:TBR_OUT) { $env:TBR_OUT } else { Join-Path $env:TEMP "tbr-device" }
$Adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $Adb) { $Adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe" }
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path

function Invoke-Adb { & $Adb @args }
function Get-AppPid { (Invoke-Adb shell pidof $Package | Out-String).Trim() }
function Test-AppFile([string] $path) { Invoke-Adb shell "run-as $Package ls $path" 2>&1 | Out-Null; $LASTEXITCODE -eq 0 }
# Binary-safe copy of an app-private file (path relative to the app's data folder) to the output folder.
function Copy-AppFile([string] $path, [string] $name) {
    if (-not (Test-AppFile $path)) { throw "No app file '$path'. Run 'prefs' to list them." }
    $file = Join-Path (New-OutDir) $name
    cmd /c "`"$Adb`" exec-out run-as $Package cat $path > `"$file`""
    $file
}
function New-OutDir { New-Item -ItemType Directory -Force $OutDir | Out-Null; $OutDir }

# Dumps the current UI and returns one object per node with text, description, checked state and center.
function Get-UiNodes {
    Invoke-Adb shell uiautomator dump /sdcard/tbr-ui.xml | Out-Null
    [xml] $xml = (Invoke-Adb exec-out cat /sdcard/tbr-ui.xml | Out-String)
    Invoke-Adb shell rm -f /sdcard/tbr-ui.xml | Out-Null
    foreach ($n in $xml.SelectNodes("//node")) {
        if (-not ($n.text -or $n.'content-desc' -or $n.checkable -eq "true")) { continue }
        $b = [regex]::Matches($n.bounds, "\d+") | ForEach-Object { [int] $_.Value }
        [pscustomobject] @{
            Text = $n.text; Desc = $n.'content-desc'; Class = ($n.class -split "\.")[-1]
            Checked = if ($n.checkable -eq "true") { $n.checked } else { "" }
            X = [int](($b[0] + $b[2]) / 2); Y = [int](($b[1] + $b[3]) / 2)
        }
    }
}

if ($Action -ne "help") {
    $state = (& $Adb get-state 2>&1 | Out-String).Trim()
    if ($state -ne "device") { throw "No phone ready over adb ($state). Connect it and allow USB debugging." }
}

switch ($Action) {
    "status" {
        Invoke-Adb devices -l
        "model: " + (Invoke-Adb shell getprop ro.product.model) + "  android: " + (Invoke-Adb shell getprop ro.build.version.release)
        Invoke-Adb shell dumpsys package $Package | Select-String "versionName|lastUpdateTime|flags=\[" | Select-Object -First 3 | ForEach-Object { $_.Line.Trim() }
        "pid: " + (Get-AppPid)
    }
    "install" {
        $apk = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"
        "APK built: " + (Get-Item $apk).LastWriteTime
        Invoke-Adb install -r --user 0 $apk
    }
    "launch" {
        Invoke-Adb shell am force-stop --user 0 $Package
        if ($Rest -contains "testbed") { Invoke-Adb shell am start --user 0 -n $Activity --ez ui_testbed true }
        else { Invoke-Adb shell am start --user 0 -n $Activity }
    }
    "stop" { Invoke-Adb shell am force-stop --user 0 $Package }
    "clear-log" { Invoke-Adb logcat -c }
    "log" {
        # log [regex] [lines]: this app's process log, optionally filtered.
        $appPid = Get-AppPid
        if (-not $appPid) { throw "App is not running; use 'launch' first or 'crash' for a dead process." }
        $lines = Invoke-Adb logcat -d -v time --pid=$appPid
        if ($Rest.Count -ge 1 -and $Rest[0]) { $lines = $lines | Select-String -Pattern $Rest[0] | ForEach-Object Line }
        $lines | Select-Object -Last ($(if ($Rest.Count -ge 2) { [int] $Rest[1] } else { 80 }))
    }
    "log-all" {
        # log-all <regex> [lines]: whole-device log (camera HAL, codecs, system), filtered.
        if (-not $Rest) { throw "log-all needs a regex." }
        Invoke-Adb logcat -d -v time | Select-String -Pattern $Rest[0] | Select-Object -Last ($(if ($Rest.Count -ge 2) { [int] $Rest[1] } else { 80 })) | ForEach-Object Line
    }
    "crash" { Invoke-Adb logcat -b crash -d -v time | Select-Object -Last 80 }
    "screen" {
        # Binary-safe capture through cmd redirection; prints the PNG path for the Read tool.
        $file = Join-Path (New-OutDir) ("screen-{0:HHmmss}.png" -f (Get-Date))
        cmd /c "`"$Adb`" exec-out screencap -p > `"$file`""
        $file
    }
    "ui" { Get-UiNodes | Format-Table -AutoSize | Out-String -Width 220 }
    "tap" { Invoke-Adb shell input tap $Rest[0] $Rest[1] }
    "tap-text" {
        # tap-text <text or description, exact match first, then contains>
        $nodes = @(Get-UiNodes)
        $hit = $nodes | Where-Object { $_.Text -eq $Rest[0] -or $_.Desc -eq $Rest[0] } | Select-Object -First 1
        if (-not $hit) { $hit = $nodes | Where-Object { $_.Text -like "*$($Rest[0])*" -or $_.Desc -like "*$($Rest[0])*" } | Select-Object -First 1 }
        if (-not $hit) { throw "No UI node matches '$($Rest[0])'. Run 'ui' to list nodes." }
        Invoke-Adb shell input tap $hit.X $hit.Y
        "tapped '$($hit.Text)$($hit.Desc)' at $($hit.X),$($hit.Y)"
    }
    "swipe" { Invoke-Adb shell input swipe $Rest[0] $Rest[1] $Rest[2] $Rest[3] ($(if ($Rest.Count -ge 5) { $Rest[4] } else { 300 })) }
    "key" { Invoke-Adb shell input keyevent $Rest[0] }
    "camera" {
        # Open camera clients and configured streams (size, format, dataspace).
        Invoke-Adb shell dumpsys media.camera | Select-String -Pattern "Active Camera Clients|Device \d+ is open|Client package|Stream\[\d+\]|Dims:|Dataspace|dataspace" | Select-Object -First 60 | ForEach-Object { $_.Line.Trim() }
    }
    "frame" {
        # Values the camera reported for its latest frame, which can differ from what the UI shows.
        $dump = Invoke-Adb shell dumpsys media.camera
        foreach ($key in "control.videoStabilizationMode", "lens.opticalStabilizationMode", "control.aeTargetFpsRange", "sensor.frameDuration", "sensor.exposureTime", "sensor.sensitivity") {
            $hit = $dump | Select-String -CaseSensitive -SimpleMatch "$key (" -Context 0, 1 | Select-Object -First 1
            "{0,-32} {1}" -f $key, $(if ($hit) { $hit.Context.PostContext[0].Trim() } else { "not in this dump; retry" })
        }
    }
    "pull-app" { Copy-AppFile $Rest[0] (Split-Path $Rest[0] -Leaf) }
    "push-app" {
        # push-app <local file> <app path>: closes the app, backs up the current file, then replaces it.
        $local = (Resolve-Path $Rest[0]).Path
        Invoke-Adb shell input keyevent KEYCODE_HOME
        Start-Sleep 1
        Invoke-Adb shell am force-stop --user 0 $Package
        if (Test-AppFile $Rest[1]) { "backup: " + (Copy-AppFile $Rest[1] ("{0:HHmmss}-backup-{1}" -f (Get-Date), (Split-Path $Rest[1] -Leaf))) }
        Invoke-Adb push $local /data/local/tmp/tbr-push | Out-Null
        Invoke-Adb shell "cat /data/local/tmp/tbr-push | run-as $Package sh -c 'cat > $($Rest[1])'; rm /data/local/tmp/tbr-push"
        $written = Copy-AppFile $Rest[1] "pushed-check"
        if ((Get-FileHash $written).Hash -ne (Get-FileHash $local).Hash) { throw "'$($Rest[1])' does not match $local after writing." }
        Remove-Item $written
        "replaced $($Rest[1]); the app is closed"
    }
    "wait" { Start-Sleep -Seconds ([double] $Rest[0]) }
    "steps" {
        # steps "<action args>" ...: runs actions in order in one call and stops at the first failure.
        foreach ($step in $Rest) {
            $name, $tail = $step -split " ", 2
            $stepArgs = @(if ($tail) { if ($name -eq "tap-text") { $tail } else { $tail -split " " } })
            "> $step"
            & $PSCommandPath $name @stepArgs
        }
    }
    "codecs" {
        # Video encoders: media type, codec name, attributes (hardware/software).
        $lines = (Invoke-Adb shell dumpsys media.player | Out-String) -split "`n"
        $mime = ""
        for ($i = 0; $i -lt $lines.Count; $i++) {
            if ($lines[$i] -match "Media type '([^']+)'") { $mime = $Matches[1] }
            if ($mime -like "video/*" -and $lines[$i] -match '^\s*Encoder "([^"]+)" supports') {
                $attr = ($lines[$i..([Math]::Min($i + 4, $lines.Count - 1))] | Select-String "attributes" | Select-Object -First 1).Line
                "{0,-24} {1,-34} {2}" -f $mime, $Matches[1], "$attr".Trim()
            }
        }
    }
    "recordings" {
        # recordings [count] [pull]: newest recordings; 'pull' copies them to the output folder.
        $count = if ($Rest.Count -ge 1) { [int] $Rest[0] } else { 5 }
        $names = @(Invoke-Adb shell "ls -t $RecordingDir" | Select-Object -First $count | ForEach-Object { $_.Trim() } | Where-Object { $_ })
        if ($Rest -contains "pull") {
            $dir = New-OutDir
            foreach ($n in $names) { Invoke-Adb pull "$RecordingDir/$n" (Join-Path $dir $n) | Select-Object -Last 1 }
        } else { Invoke-Adb shell "cd $RecordingDir && ls -l $($names -join ' ')" }
    }
    "prefs" {
        # App private files; works only for a debuggable (debug) build.
        Invoke-Adb shell run-as $Package sh -c "'ls -R files shared_prefs 2>/dev/null; cat shared_prefs/*.xml 2>/dev/null'"
    }
    default {
        @"
Actions: status | install | launch [testbed] | stop | clear-log | log [regex] [lines] | log-all <regex> [lines]
         crash | screen | ui | tap <x> <y> | tap-text <label> | swipe <x1> <y1> <x2> <y2> [ms] | key <KEYCODE>
         camera | frame | codecs | recordings [count] [pull] | prefs
         pull-app <app path> | push-app <local file> <app path> | wait <seconds> | steps "<action args>" ...
Output folder: $OutDir (set TBR_OUT to change)
"@
    }
}
