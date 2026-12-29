<#
Starts, screenshots and clicks the desktop app's own window, without touching the user's mouse or other windows.
  app-window.ps1 start [preset]        starts harness.exe (default desktop-debug), prints its process id
  app-window.ps1 shot <pid> <out.png>  saves the window as a PNG, also when it is covered
  app-window.ps1 click <pid> <x> <y>   clicks; a click on the slider sets it to that place
  app-window.ps1 close <pid>           closes it like the X button
Coordinates are pixels inside the window's content. The screenshot includes the title bar and border; `shot` prints how much to subtract.
#>
param([Parameter(Mandatory)][ValidateSet('start', 'shot', 'click', 'close')][string]$Action, [Parameter(ValueFromRemainingArguments)][string[]]$Rest)
$ErrorActionPreference = 'Stop'
if ($Action -eq 'start') {
    $preset = if ($Rest) { $Rest[0] } else { 'desktop-debug' }
    $app = Start-Process (Resolve-Path "$PSScriptRoot\..\..\..\desktop\build\$preset\harness.exe").Path -PassThru
    for ($i = 0; $i -lt 50 -and -not $app.MainWindowHandle; $i++) { Start-Sleep -Milliseconds 200; $app.Refresh() }
    if (-not $app.MainWindowHandle) { throw "harness.exe (pid $($app.Id)) showed no window in 10 s" }
    return "pid $($app.Id)"
}
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class AppWindow {
    public struct Rect { public int L, T, R, B; }
    public struct Point { public int X, Y; }
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out Rect r);
    [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr h, ref Point p);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
    [DllImport("user32.dll")] static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("kernel32.dll")] static extern IntPtr OpenThread(uint access, bool inherit, uint id);
    [DllImport("kernel32.dll")] static extern uint SuspendThread(IntPtr t);
    [DllImport("kernel32.dll")] static extern uint ResumeThread(IntPtr t);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr t);
    static IntPtr At(int x, int y) { return (IntPtr)((y << 16) | x); }
    // The app's thread is held while the messages are queued, so the real mouse can't move in between.
    public static void Click(IntPtr h, int x, int y) {
        uint pid; IntPtr t = OpenThread(2, false, GetWindowThreadProcessId(h, out pid)); SuspendThread(t);
        try {
            PostMessageW(h, 0x200, (IntPtr)0, At(x, y)); PostMessageW(h, 0x201, (IntPtr)1, At(x, y));
            PostMessageW(h, 0x202, (IntPtr)0, At(x, y));
        } finally { ResumeThread(t); CloseHandle(t); }
    }
}
"@
[void][AppWindow]::SetProcessDPIAware()
$app = Get-Process -Id $Rest[0]
if ($app.ProcessName -ne 'harness') { throw "Process $($Rest[0]) is $($app.ProcessName), not harness" }
$window = $app.MainWindowHandle
switch ($Action) {
    'shot' {
        $r = New-Object AppWindow+Rect; [void][AppWindow]::GetWindowRect($window, [ref]$r)
        $p = New-Object AppWindow+Point; [void][AppWindow]::ClientToScreen($window, [ref]$p)
        $image = New-Object System.Drawing.Bitmap ($r.R - $r.L), ($r.B - $r.T)
        $graphics = [System.Drawing.Graphics]::FromImage($image); $dc = $graphics.GetHdc()
        [void][AppWindow]::PrintWindow($window, $dc, 2); $graphics.ReleaseHdc($dc)
        $image.Save($ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Rest[1]))
        "$($image.Width)x$($image.Height); for click, subtract $($p.X - $r.L) from x and $($p.Y - $r.T) from y"
    }
    'click' { [AppWindow]::Click($window, $Rest[1], $Rest[2]) }
    'close' { [void]$app.CloseMainWindow(); if ($app.WaitForExit(10000)) { 'closed' } else { 'still running after 10 s' } }
}
