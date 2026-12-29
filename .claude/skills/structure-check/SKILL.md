---
name: structure-check
description: Check new or changed TenBitRec code against the AGENTS.md structure rules (file and function length, naming, placement, package import boundaries, single-file folders, doc sizes). Use after adding or moving code, after a refactor, or when the user asks whether code follows the structure rules.
---

# Structure check

AGENTS.md is the source of the rules; this skill measures what a script can and leaves judgment to you.

## 1. Measure

From the repository root (Bash or PowerShell):

```
node .claude/skills/structure-check/check-structure.js            # files changed since HEAD + untracked
node .claude/skills/structure-check/check-structure.js --all      # whole repository
node .claude/skills/structure-check/check-structure.js <paths...> # specific files or folders
```

It reports import-boundary violations (`camera/camera2` importing CameraX/Compose/ViewModels, `data/storage` importing CameraX, `engine/core` including Android/JNI headers, the engine including the desktop app), files outside 50-250 lines (approved large files marked), functions over 50 lines (Kotlin with a block body, C++ and Slang definitions; lambdas count toward the function around them), generic `Utils`/`Helpers`/`Shared`/`Wrapper` names, single-file folders in `main`, and docs outside 5-20 KB.

The numbers are prompts for review, not violations: AGENTS.md allows long cohesive Compose declarations, ordered camera transactions, small independent contracts, and docs that read better as one file.

## 2. Judge what the script can't

For each changed or flagged file, check against AGENTS.md:

- **Name:** after its primary type, composable, or a scoped responsibility; suffix conventions `Route`, `Screen`, `UiState`/`UiEvent`, `Controller`, `Codec`; `CameraX`/`Camera2` prefixes where backend ownership matters; C++ `snake_case` files, one primary type each; Slang one file per pass.
- **Placement:** the package that owns the responsibility (see Project Structure in AGENTS.md and the Source map in `docs/app-structure.md`). UI renders state, ViewModels coordinate, engines own platform APIs. No parallel state stores, coroutine scopes, or camera writers outside `CameraViewModel`'s controllers.
- **Folders:** a folder is a substantial responsibility; no single-file wrapper folders; companion declarations stay together.
- **Long functions:** is there a named responsibility to extract, or is it a cohesive declaration that should stay?
- **Bookkeeping:** a new, moved, or removed package or root type must update both Project Structure in AGENTS.md and the Source map in `docs/app-structure.md`.

## 3. Report

Give a short numbered list: each item names the file (`path:line`), the rule, and a concrete fix or "acceptable because ...". Do not change code until the user picks items.
