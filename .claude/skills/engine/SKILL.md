---
name: engine
description: Build, run, check and debug TenBitRec's C++/Vulkan/Slang engine and the Windows desktop app - build presets, developing test DNGs, clang-format and clang-tidy, comparing output PNGs, reading DNG tags, clicking and screenshotting the app window, RenderDoc captures, SPIR-V. Use for any change to app/src/main/cpp/engine/ or desktop/, instead of hand-written cmake, clang or window-automation commands.
---

# Engine and desktop app

`docs/engine.md` owns how the code works and its build rules; read it before changing code. This skill is how to work on it from this PC. Run from the repository root with the PowerShell tool.

## Build

```
.\desktop\build.ps1 desktop-debug 2>&1 | Select-Object -Last 30
```

- The script finds every tool itself. Don't call `cmake` or `ninja` directly; they aren't on PATH.
- `desktop-debug` while working: warnings are errors and Vulkan validation is on. Before calling a change done, also build `desktop-release`, and the app (`:app:assembleDebug`) when anything under `engine/` or `cpp/android/` changed. `desktop-asan` for memory or lifetime changes.
- A preset's first build downloads the dependencies and takes minutes: use a long timeout or the background. Different presets have separate folders and can build at the same time; never run two builds of one preset.
- The linker can't replace a running `harness.exe`. If one is running that you didn't start, it is the user's: build another preset or ask, never stop it.

## Run

```
.\desktop\build\desktop-debug\harness.exe <photo.dng or folder> --out <scratchpad folder> [--grey 12]
```

- Always pass `--out`; without it the PNG is written next to the DNG.
- The user's test photos are in `pictures/` (ignored by git): phone DNGs with the camera app's JPG beside each. The set changes; list it first. Never write there.
- Validation messages and engine logs go to standard error. No output there from `desktop-debug` means no validation errors.
- To judge the look, view the PNG beside the JPG. Never judge brightness from a DNG viewer: it applies its own exposure.

## Helpers in `.claude/skills/engine/`

| Command | Does |
|---|---|
| `pwsh -NoProfile -File .claude/skills/engine/lint.ps1 [words]` | clang-format check and clang-tidy, for all files or those whose path contains a word. `cpp/android/` gets the format check only. Changes nothing; needs a `desktop-debug` build |
| `node .claude/skills/engine/png-diff.js a.png b.png` | largest and mean difference of two outputs, and how many samples differ by how much. For refactors, precision builds and shader edits |
| `node .claude/skills/engine/dng-tags.js photo.dng` | every tag of a DNG: levels, neutral, matrices, noise profile, ISO, opcodes |
| `pwsh -NoProfile -File .claude/skills/engine/app-window.ps1 start\|shot\|click\|close` | starts the app window, saves it as PNG, clicks in it, closes it. Works on a covered window and leaves the user's mouse alone |

- Before a change that shouldn't alter the image, save the current PNG to the scratchpad, then compare with `png-diff.js` afterwards.
- `app-window.ps1 click` counts from inside the window; `shot` prints what to subtract from the screenshot's coordinates. A click on the slider sets it to that place; dragging doesn't work. It can't use Windows' file dialogs; test file handling through the command line.
- If a helper lacks something needed twice, add it there rather than writing a private copy in the scratchpad.

## Shaders and GPU

- Shader errors come from the normal build. The result of each kernel is in `desktop\build\<preset>\engine\shaders\`: `<kernel>.spvasm` (readable) and `<kernel>.final.spv` (embedded). Read those rather than running `slangc` by hand with other flags. For "what did the compiler make of this", use the `code-inspector` subagent.
- RenderDoc capture without its window (debug build):
  ```
  & "C:\Program Files\RenderDoc\renderdoccmd.exe" capture -w -c <folder>\cap <full path of harness.exe> <full path of dng> --out <folder>
  & "C:\Program Files\RenderDoc\renderdoccmd.exe" convert -f <folder>\cap_capture.rdc -c xml -o <folder>\cap.xml
  ```
  The XML lists every Vulkan call. To step through a shader, the user opens the `.rdc` in RenderDoc.
- Compare precisions with `-Precision fp32` and `png-diff.js`. The option rebuilds the same preset folder, so copy the first result away and build the default again at the end.

## Pitfalls seen while the engine was written

- Windows headers: `<windows.h>` first, and `<propkey.h>` after `<shobjidl.h>`/`<wrl/client.h>`. In llvm-mingw, `<initguid.h>` with `<knownfolders.h>` redefines symbols; leave it out.
- Dependencies are in `desktop\build\<preset>\_deps\<name>-src`. They disappear when the build folder is deleted, so nothing else may rely on them, a subagent in particular.
- Don't move or delete build folders while a subagent is reading them.
- Test programs and generated DNGs stay in the scratchpad: the repository has no automated tests.
