---
name: device
description: Drive and inspect the user's phone over adb for TenBitRec - install the debug APK, launch (normal or UI testbed), read app/system/crash logs, screenshot, read the UI tree and tap by label, inspect open camera streams and video encoders, list or pull recordings. Use whenever a task needs adb or the physical device, instead of computer use or hand-written adb commands.
---

# Device (adb)

Phone: Samsung S24 SM-S921U (Snapdragon 8 Gen 3, Adreno 750), Android 17, package `com.pilerks1.tenbitrec`, recordings in `/sdcard/DCIM/TenBitRec`. It has a second user profile, so the script passes `--user 0` everywhere.

Run every action through the helper from the PowerShell tool, one call per action, or `steps` for a fixed sequence:

```
pwsh -NoProfile -File .claude/skills/device/tbr-device.ps1 <action> [args]
```

| Action | Does |
|---|---|
| `status` | device, model, Android version, installed app version, app pid |
| `install` | installs `app/build/outputs/apk/debug/app-debug.apk` (build first) |
| `launch` / `launch testbed` | force-stops, then starts normally or with `--ez ui_testbed true` (fresh process) |
| `stop`, `clear-log` | force-stop; clear logcat |
| `log [regex] [lines]` | this app's process log, filtered (default last 80) |
| `log-all <regex> [lines]` | whole-device log, e.g. camera HAL or `CCodec` lines |
| `crash` | crash buffer, for a dead process |
| `screen` | PNG screenshot; prints the path, open it with Read |
| `ui` | UI tree as text, label, checked state, center x/y. Cheaper than a screenshot for navigation |
| `tap-text <label>`, `tap <x> <y>`, `swipe x1 y1 x2 y2 [ms]`, `key KEYCODE_BACK` | input |
| `camera` | open camera clients and configured streams (size, format, dataspace) |
| `frame` | what the camera reported for its latest frame: stabilization, FPS range, frame duration, exposure, ISO |
| `codecs` | video encoders by media type, hardware or software |
| `recordings [n] [pull]` | newest n recordings; `pull` copies them to the output folder |
| `prefs` | app private files and shared prefs (debug builds only) |
| `pull-app <app path>` | copies one app-private file, such as `shared_prefs/tenbitrec_prefs.xml`, to the output folder |
| `push-app <local file> <app path>` | closes the app, backs the current file up to the output folder, then replaces it |
| `wait <seconds>`, `steps "tap-text Settings" "wait 1" "screen"` | pause; run several actions in one call, stopping at the first failure |

Output files go to `%TEMP%\tbr-device`; set `TBR_OUT` to the session scratchpad to keep them with the session.

## Rules

- Navigate with `ui` + `tap-text`; take a `screen` only when the visual result matters (layout, colors, preview).
- Typical loop for a change: build (see memory `gradle-build-command`), `install`, `clear-log`, `launch`, reproduce, `log <regex>`.
- The user does device validation (AGENTS.md). Use the device when the user asks or the task needs evidence from it, and say what you checked; report anything left to verify by hand.
- Don't delete user files, change device settings, or uninstall the app.
- Before changing app settings or files for a test, `pull-app` them, and put them back with `push-app` afterwards. Close the app before reading prefs you intend to restore, since open edits may not be saved yet.
- Installing closes the running app. If it is in the foreground, press HOME first (`key KEYCODE_HOME`) so it can save.
- Find controls by label (`tap-text`), not by saved coordinates: they move with aspect ratio and scrolling.
- For anything the helper lacks, call adb from PowerShell at `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe` (or `adb` if on PATH). In Git Bash, device paths need `MSYS_NO_PATHCONV=1`. If you need the same thing a second time, add it to the script instead of writing a private helper file.
