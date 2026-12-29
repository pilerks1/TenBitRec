---
name: doc-audit
description: Audit TenBitRec's markdown (AGENTS.md, README.md, docs/, docs/plan/) against the code for false claims, drift, duplication, bloat and misplaced plan content, produce one verified numbered list, then fix only the items the user picks. Use when the user asks to audit, check, or clean up the docs, or after a large refactor.
---

# Doc audit

The code is the truth for current behavior (AGENTS.md, Change Discipline). Code is frozen during the audit: findings are fixed in the docs, never by changing code to match a doc. If a doc describes behavior the user may actually want, list it as a question instead.

## 1. Scope and sizes

- Read `docs/app-structure.md` first: its index says which doc owns which subject.
- Sizes: `node .claude/skills/structure-check/check-structure.js docs` (target 5-20 KB; AGENTS.md and README.md exempt).
- Default scope is every `.md` file in the repo outside `build/` and `docs/manual/` (the user manual, exempt from the doc rules). If the user names docs or an area, audit only those.

## 2. Check each doc

For large scopes, split by doc across read-only Explore subagents with this section as their brief; they return candidate findings with `doc:line`, the claim, and the evidence (`file:line`). Small scopes: do it directly.

For every concrete claim, look it up in the source with Grep/Read (for `docs/engine.md`: `app/src/main/cpp/engine/` and `desktop/`, their CMake files included):
- **False or stale:** names of files, types, functions, packages, settings, defaults, curves, ranges, flows, ownership, threading. Check the claim, not just that the name exists.
- **Current vs planned:** docs in `docs/` must describe existing code only. Docs in `docs/plan/` must not present planned files or types as existing; planned work that has landed moves into the current doc and leaves the plan.
- **Owner and duplication:** each fact lives in the doc the index names as its owner; other docs point to it instead of restating it. Deliberate short summaries (AGENTS.md pointers) are fine.
- **Index and maps:** every doc is in the `docs/app-structure.md` index; Project Structure in AGENTS.md and the Source map match the real packages and root types.
- **AGENTS.md:** holds only rules that apply to every change, with pointers for detail.
- **Bloat:** sections that restate code line by line, history, or speculation that no longer guides work.

## 3. Verify, then list

Re-check every candidate yourself before listing it; drop anything you can't confirm in the source. Write one numbered list to the session scratchpad as `doc-audit.md` and show it in chat, grouped by doc:

`N. [false|stale|plan-landed|duplicate|unindexed|size|bloat|question] doc:line: claim -> evidence (file:line) -> proposed fix`

Give the full scratchpad path of the file.

## 4. Fix

Fix only the numbers the user picks, smallest edit that makes the doc true, in the owning doc. Keep each doc inside 5-20 KB; split by subject or fold into a neighbor when needed and update the index. Report what changed per item. Do not commit.
