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
$Apk = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"

# Throws when adb or the command on the phone fails. Call & $Adb directly where failure is an expected answer.
function Invoke-Adb {
    & $Adb @args
    if ($LASTEXITCODE -ne 0) { throw "adb $($args -join ' ') failed with exit code $LASTEXITCODE." }
}
function Get-AppPid { (& $Adb shell pidof $Package | Out-String).Trim() }
function Test-AppFile([string] $path) { & $Adb shell "run-as $Package ls $path" 2>&1 | Out-Null; $LASTEXITCODE -eq 0 }
# Sends a running app to the background so it can save before it is closed.
function Send-AppHome {
    if (-not (Get-AppPid)) { return }
    Invoke-Adb shell input keyevent KEYCODE_HOME
    Start-Sleep 1
}
# Compares the installed APK with the last one built on this PC, by content.
function Get-BuildMatch {
    if (-not (Test-Path $Apk)) { return "unknown, no APK built on this PC" }
    $installed = & $Adb shell pm path --user 0 $Package | Select-String "^package:(.*base\.apk)" | Select-Object -First 1
    if (-not $installed) { return "not installed" }
    $hash = ((Invoke-Adb shell sha256sum $installed.Matches[0].Groups[1].Value) -split "\s+")[0]
    if ($hash -eq (Get-FileHash $Apk).Hash) { "matches" } else { "DIFFERENT" }
}
# Binary-safe copy of an app-private file (path relative to the app's data folder) to the output folder.
function Copy-AppFile([string] $path, [string] $name) {
    if (-not (Test-AppFile $path)) { throw "No app file '$path'. Run 'prefs' to list them." }
    $file = Join-Path (New-OutDir) $name
    cmd /c "`"$Adb`" exec-out run-as $Package cat $path > `"$file`""
    if ($LASTEXITCODE -ne 0) { throw "Copying '$path' failed with exit code $LASTEXITCODE." }
    $file
}
function New-OutDir { New-Item -ItemType Directory -Force $OutDir | Out-Null; $OutDir }

function Get-UiXml {
    Invoke-Adb shell "rm -f /sdcard/tbr-ui.xml; uiautomator dump /sdcard/tbr-ui.xml" 2>&1 | Out-Null
    $text = Invoke-Adb exec-out cat /sdcard/tbr-ui.xml | Out-String
    Invoke-Adb shell rm -f /sdcard/tbr-ui.xml | Out-Null
    if (-not $text.TrimStart().StartsWith("<?xml")) { throw "The phone could not read its UI; the screen may be animating. Retry." }
    [xml] $text
}
# Returns one object per node with text, description, checked and enabled state, and center.
function Get-UiNodes([xml] $xml = (Get-UiXml)) {
    foreach ($n in $xml.SelectNodes("//node")) {
        if (-not ($n.text -or $n.'content-desc' -or $n.checkable -eq "true")) { continue }
        $b = [regex]::Matches($n.bounds, "\d+") | ForEach-Object { [int] $_.Value }
        [pscustomobject] @{
            Text = $n.text; Desc = $n.'content-desc'; Class = ($n.class -split "\.")[-1]
            Checked = if ($n.checkable -eq "true") { $n.checked } else { "" }
            # A label inside a disabled control reports itself enabled, so its parents count too.
            Enabled = if ($n.SelectSingleNode("ancestor-or-self::node[@enabled='false']")) { "no" } else { "" }
            X = [int](($b[0] + $b[2]) / 2); Y = [int](($b[1] + $b[3]) / 2)
        }
    }
}

# Exact match on text or description first, then contains.
function Find-UiNode($nodes, [string] $label) {
    $hit = $nodes | Where-Object { $_.Text -eq $label -or $_.Desc -eq $label } | Select-Object -First 1
    if ($hit) { return $hit }
    $nodes | Where-Object { $_.Text.Contains($label, "OrdinalIgnoreCase") -or $_.Desc.Contains($label, "OrdinalIgnoreCase") } | Select-Object -First 1
}
# Finds a label, scrolling the largest vertical list down to its end, then up to its start.
function Find-UiNodeScrolling([string] $label) {
    $xml = Get-UiXml
    $hit = Find-UiNode @(Get-UiNodes $xml) $label
    foreach ($direction in "down", "up") {
        for ($i = 0; -not $hit -and $i -lt 20; $i++) {
            $list = $xml.SelectNodes("//node[@scrollable='true' and not(contains(@class, 'Horizontal'))]") | ForEach-Object {
                $b = [regex]::Matches($_.bounds, "\d+") | ForEach-Object { [int] $_.Value }
                [pscustomobject] @{ X = [int](($b[0] + $b[2]) / 2); Top = $b[1]; Height = $b[3] - $b[1]; Area = ($b[2] - $b[0]) * ($b[3] - $b[1]) }
            } | Sort-Object Area -Descending | Select-Object -First 1
            if (-not $list) { return }
            $low = [int]($list.Top + $list.Height * 0.75); $high = [int]($list.Top + $list.Height * 0.3)
            $from, $to = if ($direction -eq "down") { $low, $high } else { $high, $low }
            Invoke-Adb shell input swipe $list.X $from $list.X $to 800
            $before = $xml.OuterXml
            $xml = Get-UiXml
            if ($xml.OuterXml -eq $before) { break }
            $hit = Find-UiNode @(Get-UiNodes $xml) $label
        }
    }
    $hit
}

if ($Action -ne "help") {
    $state = (& $Adb get-state 2>&1 | Out-String).Trim()
    if ($state -ne "device") { throw "No phone ready over adb ($state). Connect it and allow USB debugging." }
}

switch ($Action) {
    "status" {
        Invoke-Adb devices -l
        "model: " + (Invoke-Adb shell getprop ro.product.model) + "  android: " + (Invoke-Adb shell getprop ro.build.version.release)
        Invoke-Adb shell dumpsys package $Package | Select-String "versionName|lastUpdateTime|^\s*flags=\[" | Select-Object -First 3 | ForEach-Object { $_.Line.Trim() }
        "installed build vs last build on this PC: " + (Get-BuildMatch)
        "pid: " + (Get-AppPid)
    }
    "install" {
        "APK built: " + (Get-Item $Apk).LastWriteTime
        Send-AppHome
        Invoke-Adb install -r --user 0 $Apk
        $match = Get-BuildMatch
        if ($match -ne "matches") { throw "Installed build vs last build on this PC: $match." }
        "installed build matches the APK"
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
        if ($LASTEXITCODE -ne 0 -or (Get-Item $file).Length -eq 0) { throw "The screenshot failed." }
        $file
    }
    "ui" { Get-UiNodes | Format-Table -AutoSize | Out-String -Width 220 }
    "tap" { Invoke-Adb shell input tap $Rest[0] $Rest[1] }
    "tap-text" {
        # tap-text <text or description>: scrolls to it when it is off screen.
        $hit = Find-UiNodeScrolling $Rest[0]
        if (-not $hit) { throw "No UI node matches '$($Rest[0])', also after scrolling. Run 'ui' to list nodes." }
        Invoke-Adb shell input tap $hit.X $hit.Y
        "tapped '$($hit.Text)$($hit.Desc)' at $($hit.X),$($hit.Y)" + $(if ($hit.Enabled -eq "no") { " (disabled)" })
    }
    "wait-text" {
        # wait-text <seconds> <text or description>: returns once it is on screen, fails after the time is up.
        if ($Rest.Count -lt 2) { throw "wait-text needs seconds, then the text." }
        $seconds = [double] $Rest[0]; $label = $Rest[1]; $hit = $null; $problem = ""
        $timer = [Diagnostics.Stopwatch]::StartNew()
        do {
            try { $hit = Find-UiNode @(Get-UiNodes) $label; $problem = "" } catch { $problem = " Last read failed: $_" }
            if (-not $hit) { Start-Sleep -Milliseconds 300 }
        } until ($hit -or $timer.Elapsed.TotalSeconds -ge $seconds)
        if (-not $hit) { throw "'$label' did not appear within $seconds s.$problem" }
        "found '$($hit.Text)$($hit.Desc)' after $($timer.Elapsed.TotalSeconds.ToString("N1")) s"
    }
    "swipe" { Invoke-Adb shell input swipe $Rest[0] $Rest[1] $Rest[2] $Rest[3] ($(if ($Rest.Count -ge 5) { $Rest[4] } else { 300 })) }
    "key" { Invoke-Adb shell input keyevent $Rest[0] }
    "camera" {
        # Open camera clients and configured streams (size, format, dataspace).
        # The service keeps the last session's dump after it closes, so that part is cut off.
        $dump = @(Invoke-Adb shell dumpsys media.camera)
        $old = [Array]::FindIndex([string[]]$dump, [Predicate[string]]{ param($l) $l -match "Dumpsys from previous open session" })
        if ($old -ge 0) { $dump = $dump[0..([Math]::Max($old - 1, 0))] }
        $dump | Select-String -Pattern "Active Camera Clients|Device \d+ is open|Client package|Stream\[\d+\]|Dims:|Dataspace|dataspace" | Select-Object -First 60 | ForEach-Object { $_.Line.Trim() }
    }
    "frame" {
        # Values of the latest request, which can differ from the capture result: the camera limits ISO, for example.
        $dump = Invoke-Adb shell dumpsys media.camera
        foreach ($key in "control.videoStabilizationMode", "lens.opticalStabilizationMode", "control.aeTargetFpsRange", "sensor.frameDuration", "sensor.exposureTime", "sensor.sensitivity", "control.aeMode", "control.aeLock", "control.aeExposureCompensation", "control.afMode", "lens.focusDistance", "control.zoomRatio", "control.aeRegions", "control.afRegions") {
            $hit = $dump | Select-String -CaseSensitive -SimpleMatch "$key (" -Context 0, 1 | Select-Object -First 1
            "{0,-32} {1}" -f $key, $(if ($hit) { $hit.Context.PostContext[0].Trim() } else { "not in this dump; retry" })
        }
    }
    "pull-app" { Copy-AppFile $Rest[0] (Split-Path $Rest[0] -Leaf) }
    "push-app" {
        # push-app <local file> <app path>: closes the app, backs up the current file, then replaces it.
        $local = (Resolve-Path $Rest[0]).Path
        Send-AppHome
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
            $stepArgs = @(if ($tail) { if ($name -eq "tap-text") { $tail } elseif ($name -eq "wait-text") { $tail -split " ", 2 } else { $tail -split " " } })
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
        Invoke-Adb shell run-as $Package sh -c "'ls -R files shared_prefs no_backup 2>/dev/null; cat shared_prefs/*.xml 2>/dev/null; true'"
    }
    default {
        @"
Actions: status | install | launch [testbed] | stop | clear-log | log [regex] [lines] | log-all <regex> [lines]
         crash | screen | ui | tap <x> <y> | tap-text <label> | swipe <x1> <y1> <x2> <y2> [ms] | key <KEYCODE>
         camera | frame | codecs | recordings [count] [pull] | prefs
         pull-app <app path> | push-app <local file> <app path> | wait <seconds>
         wait-text <seconds> <label> | steps "<action args>" ...
Output folder: $OutDir (set TBR_OUT to change)
"@
    }
}
