---
title: Overview
tags:
  - issuno
  - overview
---

# Overview

Issuno is a task tracker for people and coding agents. It is written in Kotlin/Native and ships as
one binary that needs no JVM and no system SQLite. The design brings together features of five
existing tools (CCPM, Backlog.md, Beads, Task Master and groma.md); the full design is in
[[SPEC]].

## What it does today

The repository is at the alpha stage. Phases M0–M2 of [[SPEC#6. Implementation phases]] are
implemented, and the version in [gradle.properties](../gradle.properties) is `0.0.1-dev`:

- A command-line tool, `issuno`, for macOS arm64, Linux x64, Linux arm64 and Windows x64.
- Items stored as Markdown files with YAML frontmatter under `.issuno/items/`. The files are the
  source of truth and are meant to be committed.
- A SQLite index with FTS5 under `.issuno/.cache/`. It is derived from the files, rebuilt when it
  is missing, outdated or corrupt, and never committed.
- Typed dependencies between items, parent and child items, subtasks, acceptance criteria,
  comments and notes.
- `ready` and `blocked` computed from the dependency graph, with a reason and a hint for each
  item that cannot start.
- Stable machine output (`--json`) with versioned schemas and fixed exit codes.

`issuno mcp` serves the project to coding agents, and `issuno agents install` connects Claude Code and
Codex to it. See [[mcp]].

The commands and their contract are in [[cli]]. A short walk-through is in [[Usage]].

## What is planned

Everything else in the specification is planned and not in the code yet: the op-log and merge
driver, claims across worktrees (M3), the rest of the MCP server (M4), the TUI (M5), the web UI (M6),
GitHub sync (M7), planning and agent workflows (M8), the optional AI layer (M9), formulas and gates
(M10), the architecture map (M11), import from other trackers (M12) and the 1.0 release (M13).
[[requirements-matrix]] tracks each requirement group with its accepting test and status.

Several choices are open and wait for the owner; they are listed in [[decisions-pending]] and, for
M3, in [[m3-decisions]]. Two of them shape what exists now:

- `macosX64` is not built, because Kotlin 2.5.0 no longer compiles that target (D1).
- There is no `LICENSE` file yet; the license is undecided (D13).

## Who it is for

- Developers who want tasks next to the code, in plain files that diff and merge with git.
- Coding agents that need a deterministic answer to "what can I start now" and a machine contract
  to read it: `issuno ready --json`, `issuno next --json`.

## Relation to other pyrlyn projects

The code on `main` depends on no other pyrlyn project. The planned TUI is to be built on
[pyrlyn/tessera](https://github.com/pyrlyn/tessera); that work is blocked until tessera publishes
an artifact and the Windows question is settled (D14 in [[decisions-pending]]).

## Dogfooding

The repository tracks its own work with Issuno: see [.issuno/items/](../.issuno/items) and the
configuration in [.issuno/config.yml](../.issuno/config.yml).
