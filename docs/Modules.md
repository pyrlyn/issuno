---
title: Modules
tags:
  - issuno
  - module
---

# Modules

The Gradle build ([settings.gradle.kts](../settings.gradle.kts)) has three Kotlin Multiplatform
modules, all for the targets `macosArm64`, `linuxX64`, `linuxArm64` and `mingwX64`. The
specification plans more modules ([[SPEC#4.14 Architecture on Kotlin/Native]]); the split is
in decisions D4 and D15 in [[decisions-pending]]. How the parts work together is in [[Architecture]].

## issuno-core

Path: [issuno-core/](../issuno-core). The model, file format, store, index, graph and use cases.

Depends on okio and kotlinx-serialization-json (both exported as `api`), kaml, and SQLite through
a cinterop binding. Versions are in [gradle/libs.versions.toml](../gradle/libs.versions.toml).

The source sets form a hierarchy: `common` → `native` → `posix` → `apple` and `linux`, with
`mingw` beside `posix`.

### commonMain

Pure Kotlin with no platform calls, under
[issuno-core/src/commonMain/kotlin/issuno/core/](../issuno-core/src/commonMain/kotlin/issuno/core).

| File | Contents |
|---|---|
| `Model.kt` | `Category`, `StatusDef`, `IdMode`, `Config`, `DepType`, `Dep`, `Summary`, `AcItem`, the item types, the priorities `P0`–`P4` and the default ordering (priority, created, id) |
| `Errors.kt` | `Exit` (exit codes) and `IssunoException` with the helpers `invalid`, `notFound`, `conflict`, `precondition` |
| `Ids.kt` | Hash ids (3–8 base36 characters, growing with the project), counter ids, subtask ids `<parent>.<n>`, portable file names `<id> - <Title>.md` |
| `Yaml.kt` | `YValue` tree, `YamlReader` (kaml, with a limit on flow nesting) and `YamlWriter` (own deterministic emitter) |
| `ItemFormat.kt` | `ItemDoc` (frontmatter fields plus body parts) and `ItemFormat.parse` / `write` |
| `ThreeWay.kt` | `mergeThreeWay`: brings two versions of one item together from their common base and reports every value changed in two ways as a `Conflict` |
| `ConfigFormat.kt` | Reads, validates and writes `.issuno/config.yml` |
| `Graph.kt` | `Graph`, `Readiness`, `Reason`, `Issue`: readiness, cycles, duplicates, validation |
| `JsonOut.kt` | Builders for the `issuno.<kind>/<version>` JSON documents and the compact printer |
| `Timings.kt` | Per-phase wall time for `--timings` |

### nativeMain

Shared by all four targets, under
[issuno-core/src/nativeMain/kotlin/issuno/core/](../issuno-core/src/nativeMain/kotlin/issuno/core).

| File | Contents |
|---|---|
| `Workspace.kt` | `Workspace`, the application API: `graph`, `resolve`, `search`, `create`, `edit`, `move`, `close`, `reopen`, `acAdd`, `acSet`, `note`, `comment`, `depAdd`, `depRm`, `init`, plus atomic writes and the lock |
| `Index.kt` | `Index`: opening and rebuilding the SQLite index, incremental `sync`, FTS5 `search` |
| `Sqlite.kt` | `Sqlite`, a minimal wrapper over the bundled SQLite C API |
| `ItemFiles.kt` | `ItemFile` and the `expect` declaration of the directory listing, with the okio fallback |
| `Platform.kt` | Environment, clock (`ISSUNO_NOW`), actor (`ISSUNO_ACTOR`), and the `expect` declarations for command output, lock creation and atomic replace |

### Platform source sets

| Source set | Files | Contents |
|---|---|---|
| `posixMain` | `Exclusive.posix.kt`, `ItemFiles.posix.kt`, `Process.posix.kt` | Lock creation with `fopen(…, "wx")`, directory listing with `readdir` and `lstat`, running a shell command |
| `appleMain`, `linuxMain` | `ItemFiles.apple.kt`, `ItemFiles.linux.kt` | The modification time field of `stat`, which differs per platform |
| `mingwMain` | `Exclusive.mingw.kt`, `ItemFiles.mingw.kt`, `Process.mingw.kt` | Lock creation with `CreateFileW(CREATE_NEW)`, replace with `MoveFileExW` and retries on sharing violations, listing through okio |

### SQLite binding

[issuno-core/src/nativeInterop/cinterop/](../issuno-core/src/nativeInterop/cinterop) holds
`sqlite3.def` and the narrow header `issuno_sqlite.h`. The amalgamation itself is not in the
repository; the `fetchSqlite` Gradle task downloads and verifies it ([[Build#SQLite]]).

### Tests

[issuno-core/src/nativeTest/](../issuno-core/src/nativeTest/kotlin/issuno/core): `FormatTest`,
`GraphTest`, `IdsTest`, `JsonOutTest`, `WorkspaceTest`. Golden item files are in
[issuno-core/src/commonTest/testdata/golden/](../issuno-core/src/commonTest/testdata/golden); the
test task passes their location in `ISSUNO_TESTDATA`.

## issuno-mcp

Path: [issuno-mcp/](../issuno-mcp). The MCP server behind `issuno mcp`; its behavior is in [[mcp]]. Depends
on `issuno-core`, the official Kotlin MCP SDK (`kotlin-sdk-server`), coroutines and kotlin-logging.
The files are under
[issuno-mcp/src/nativeMain/kotlin/issuno/mcp/](../issuno-mcp/src/nativeMain/kotlin/issuno/mcp).

| File | Contents |
|---|---|
| `IssunoMcp.kt` | The server: options, tool listing and calls, resources and prompts |
| `Tools.kt`, `Args.kt` | The tool definitions with their schemas, and reading of tool arguments |
| `Policy.kt` | Permissions from `mcp.*` and `--read-only` |
| `Roots.kt` | Which project a call may use |
| `LineTransport.kt`, `Stdio.kt` | JSON-RPC lines in arrival order, and the stdin and stdout behind them |
| `Guide.kt` | The generated text of `issuno://guide` |

[McpTest.kt](../issuno-mcp/src/nativeTest/kotlin/issuno/mcp/McpTest.kt) runs the server in process.

## issuno-cli

Path: [issuno-cli/](../issuno-cli). The `issuno` executable. Depends on `issuno-core`, `issuno-mcp`
and Clikt.

| File | Contents |
|---|---|
| [Main.kt](../issuno-cli/src/nativeMain/kotlin/issuno/cli/Main.kt) | `main`, `runCli` (parsing, error mapping, exit codes), `State` (output mode and the lazily opened workspace), the root command with global flags, `hoistGlobalFlags` |
| [Commands.kt](../issuno-cli/src/nativeMain/kotlin/issuno/cli/Commands.kt) | One Clikt command class per subcommand and the human-readable rendering |
| [CliTest.kt](../issuno-cli/src/nativeTest/kotlin/issuno/cli/CliTest.kt) | End-to-end tests that run the CLI in process and assert exit codes, JSON schemas and output |

The entry point is `issuno.cli.main`. The build generates `BuildInfo.kt` with the version from
`issuno.version` in [gradle.properties](../gradle.properties); `--version` prints it with the
platform and the bundled SQLite version.

## Scripts and CI definition

| Path | Purpose |
|---|---|
| [scripts/e2e-smoke.sh](../scripts/e2e-smoke.sh) | Runs the init → new → edit → dep → ready → close slice against a built binary and checks exit codes |
| [scripts/e2e-concurrency.sh](../scripts/e2e-concurrency.sh) | Runs parallel writers and readers against a built binary and checks ids, files, edits and exit codes |
| [scripts/e2e-mcp.sh](../scripts/e2e-mcp.sh) | Runs an MCP session over stdio against a built binary and checks the answers |
| [scripts/bench-gen.sh](../scripts/bench-gen.sh) | Writes a deterministic synthetic project with N items |
| [scripts/bench.sh](../scripts/bench.sh) | Measures warm queries, cold reindex and peak memory on such projects; needs hyperfine and jq |
| [ci/cue/gen.sh](../ci/cue/gen.sh) | Generates `ci.yml` and `ci-command.yml` in `.github/workflows/` from [ci/cue](../ci/cue); `check` fails on drift |
