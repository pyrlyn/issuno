---
title: Requirements matrix
tags:
  - issuno
  - reference
---

# Requirements matrix

One row per requirement group of [[SPEC|SPEC.md]]: phase, interface, accepting test, status.
Every PR keeps this table current. A row counts as **done** only when its accepting test runs green
on the commit named in the PR. **Partial** means part of the row works; the gap is named. **Planned**
means not started. **Blocked** names the blocker. Skipped checks are never counted as green.

Interfaces: CLI · MCP · TUI · Web · Sync. Tests: `core:` = `issuno-core/src/nativeTest`,
`cli:` = `issuno-cli/src/nativeTest`, `smoke` = `scripts/e2e-smoke.sh` against the built binary.

| Spec item | Phase | Interface | Accepting test | Status |
|---|---|---|---|---|
| 4.14 Kotlin/Native single binary, no JVM at runtime | M0 | CLI | CI `build-linux` and `build-desktop` jobs on 4 targets; `otool -L`/`ldd` show only system libraries | partial: macOS arm64 and Linux arm64/x64 run locally (x64 emulated); Windows binary is built, but only CI runs it |
| 4.14 Targets macosArm64, linuxX64, linuxArm64, mingwX64 | M0 | — | CI matrix | partial: **macosX64 dropped** (Kotlin 2.5 no longer compiles it; see decisions-pending.md D1) |
| 4.14 SQLite statically embedded with FTS5 | M0 | — | `core:WorkspaceTest.searchUsesTheFullTextIndex`; `--version` prints the bundled version | done |
| 4.15 Startup and query budgets | M0/M2 | CLI | `scripts/bench.sh` (p50/p95, peak RSS) on `scripts/bench-gen.sh` projects; numbers in decisions-pending.md D9 | partial: met at 1k and 10k on macOS arm64 (10k p50/p95: `list --json` 157/190 ms, `ready --json` 119/136 ms, cold `reindex` 2.3/3.7 s, ≤ 95 MiB RSS) and on Linux arm64 in a 4-vCPU Lima VM (`list --json` 157/168 ms, `ready --json` 111/134 ms, cold `reindex` 1.1/1.1 s, ≤ 103 MiB). Not measured on Windows; no scheduled CI benchmark yet (4.22); on a busy machine one macOS run had `ready` p95 at 228 ms |
| 4.20 `--timings` per phase | M2 | CLI | `cli:CliTest.timingsGoToStderrAndLeaveStdoutUnchanged` | done (phases: scan, index, query, render, output; `network` arrives with sync) |
| 4.15 Byte-stable serialization, no diff on re-save | M1 | — | `core:FormatTest.canonicalGoldensRoundTripByteForByte`, `nonCanonicalInputIsCanonicalizedThenStable`, `core:WorkspaceTest.unchangedEditsDoNotRewriteTheFile` | done |
| 4.15 Portable file names | M1 | — | `core:IdsTest.fileNamesArePortable` | done |
| 4.15 Atomic writes; interrupted write keeps the old file | M1 | — | `core:WorkspaceTest.interruptedWritesLeaveTheOldFileIntact` | done (multi-file intent journal is M3) |
| 4.2 Item fields, typed deps, parent, statuses, priorities, AC, comments, notes | M1 | CLI | `cli:CliTest.fullSliceWithExitCodesAndJson`, smoke | done for the fields listed. Others (milestone, streams, lease and so on) are kept but not edited |
| 4.3 On-disk format with section markers; unknown fields and sections kept | M1 | — | `core:FormatTest.unknownFieldsSectionsAndFreeTextSurvive` | done |
| 4.4 Hash and counter ids, subtasks `<parent>.<n>` | M1/M2 | CLI | `core:IdsTest.*`, `core:WorkspaceTest.counterModeIssuesSequentialIds`, `parentClosesOnlyAfterItsChildren` | done (references by GitHub number or external id: M7/M12) |
| 4.4 `ready` computed, separate from status | M2 | CLI | `core:GraphTest.readinessIsComputedAndSeparateFromStatus`, docs/cli.md#readiness | done |
| Blocking reasons with an unblock step | M2 | CLI | `core:GraphTest.openAndMissingDependenciesBlockWithAnUnblockStep` | done |
| Duplicate ids, missing references, cycles detected | M2 | CLI | `core:GraphTest.duplicateIdsAreReportedAndBlock`, `cyclesAreFoundDeterministicallyAndBlock`, `validateReportsMissingReferencesAndParentCycles`, `cli:CliTest.validateExitsInvalidOnBrokenData` | done |
| Deterministic ordering on repeat | M2 | CLI | `core:GraphTest.orderingIsStableUnderShuffledInput`, `timestampsAreOrderedByTimeNotByText`, `core:WorkspaceTest.orderingIsIdenticalAcrossRuns`, `cli:CliTest.repeatedListingIsIdentical` | done |
| 4.5 SQLite index: incremental, rebuildable, corruption recovery | M2 | CLI | `core:WorkspaceTest.indexPicksUpExternalEditsAndSurvivesCorruption` | done |
| 4.6 CLI: init/new/edit/show/list/move/close/reopen/ac/comment/note/sub/dep/ready/next/blocked/validate/search/graph/tag | M1/M2 | CLI | `cli:CliTest.*`, smoke | done for these. The other commands of 4.6 have a proposed phase (D20 in [[decisions-pending]]): `rm/restore/archive`, `dep fix` and `doctor` M3, `draft` M5, shell completion M13 |
| 4.18 `--json` schemas with `schema` field, documented | M1 | CLI | docs/cli.md, `cli:CliTest` asserts schema names | done |
| 4.19 Exit codes 0–6, 8, 64 and error shape | M1/M4 | CLI, MCP | `cli:CliTest.fullSliceWithExitCodesAndJson`, `errorsAreJsonOnStdoutWithJsonFlag`, `mcp:McpTest.failuresAreIssunoErrorDocuments`, `readOnlyAndDenyListRefuseCallsWithExitEight`, smoke | done (7 is reserved for M7) |
| 4.21 Degraded mode without index | M2 | CLI | `cli:CliTest.readsWithoutAUsableIndexMatchTheIndexedResults`, `writesWithoutAUsableIndexAreCorrectOrRefused` | done: 15 read commands give byte-identical output and exit codes with an unusable index; no item file changes. `search` without the index matches a substring instead of FTS words (documented in docs/cli.md) |
| 4.15 Concurrent processes safe; lock timeouts fail clearly (4.19) | M2 | CLI | `scripts/e2e-concurrency.sh` (CI step after the smoke test), `core:WorkspaceTest.aFileRenamedWhileReadingIsFoundUnderItsNewName`, `createKeepsIdLockThroughPublicationAndReleasesItOnFailure` | partial: green locally on macOS arm64 and Linux arm64 (12 and 24 processes) and in CI on macOS, Linux x64/arm64 and Windows (12 processes). Windows needed an atomic lock create (okio's `mustCreate` is not atomic there) and a rescan when a file being renamed is access-denied. A lock left by a killed process is never reclaimed automatically (exit 5 with a hint); stale-lock handling is not specified yet |
| 4.25 CI generated from CUE, drift check, free runners, mise pins | M0 | — | CI `generated` job; `ci/cue/gen.sh check` | done locally. The first CI run is on this PR |
| 4.25 Release artifacts, checksums, signing, SBOM | M13 | — | — | planned (license open question 4 must be decided first) |
| 4.5 Op-log, merge driver, cross-branch reads, per-branch versions of one id | M3 | CLI | — | planned |
| Claim/renew/release/takeover in linked worktrees; stale lease generation rejected | M3 | CLI, MCP | — | planned (PR #1 wording on claim scope is pending review; see D11) |
| Recovery after a crash between file write and index update | M3 | — | partial cover: `core:WorkspaceTest.interruptedWritesLeaveTheOldFileIntact` | partial |
| 4.7 MCP over stdio: tiers, resources, root confinement, clean stdout | M4 | MCP | `mcp:McpTest.*` (14), `scripts/e2e-mcp.sh` (CI step on every OS), docs/mcp.md | partial: server, tiers with `issuno_discover`, 16 tools, resources `guide`/`ready`/`board`/`items/{id}`, 3 prompts, root confinement, strict ordering, clean stdout. M4 exit scenario (ready → claim → note → close) passes over MCP. Not yet: Streamable HTTP (M6), resources and prompts of later phases (D19) |
| 4.16 MCP permissions: read-only, allow/deny, destructive annotations | M4 | MCP | `mcp:McpTest.readOnlyAndDenyListRefuseCallsWithExitEight`, `targetProjectConfigCanOnlyTightenPermissions`, `callsStayInsideTheApprovedRoots`, `aProjectAboveTheApprovedRootIsRefused` | partial: done except the op-log record of each MCP write with the client name, which waits for the M3 op-log |
| `ready --claim` (interim, no lease) | M4 | CLI, MCP | `cli:CliTest.readyClaimTakesTheBestItemOnce`, `mcp:McpTest.agentCompletesReadyClaimNoteClose` | done as interim (D16); leases are M3 |
| `agents install` preview, no auto-execution on import | M4 | CLI | `cli:AgentsInstallTest.*` | done for Claude Code and Codex: preview by default, `--yes` writes, nothing is run. Hooks and other agents are not built |
| 4.12 TUI screens (Overview/Inbox, Board, List, Detail, Graph) | M5 | TUI (tessera) | — | planned; blocked on D14 (tessera artifact, Windows); Figma check at M5 |
| 4.12 Web on loopback, CSRF/origin, reconnect, SVG graph prototype | M6 | Web | — | planned (open question 1) |
| 4.8 GitHub two-way sync, dry run, per-field conflicts, rate limits | M7 | Sync | — | planned |
| PRD → epic → tasks, streams, handoff, merge queue | M8 | CLI, MCP | — | planned |
| AI builtin (optional): preview, cost, no unapproved paid calls | M9 | CLI | — | planned |
| Formulas, gates, memory, compaction | M10 | CLI | — | planned |
| C4 map: observed/draft/ghost/authored, provenance, history, table view | M11 | TUI, Web | — | planned |
| Import from CCPM, Backlog.md, Beads, Task Master, groma.md | M12 | CLI | — | planned |
| Workspace, statistics, docs, binaries checked on target OSes | M13 | all | — | planned; **language conflict** (D10) |
| 4.22 Dogfooding: the repository tracks its own work in `.issuno/` | M1 | CLI | `.issuno/` in this repository, `issuno validate` | done |
