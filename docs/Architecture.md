---
title: Architecture
tags:
  - issuno
  - architecture
---

# Architecture

This note describes the code on `main` (phases M0–M2). The target architecture for later phases
is in [[SPEC#4.14 Architecture on Kotlin/Native]]; the current two-module layout is decision D4 in
[[decisions-pending]].

## Components

```mermaid
flowchart TD
    user[User or agent] --> cli[issuno-cli: Clikt commands]
    cli --> ws[Workspace: application API]
    ws --> gr[Graph: readiness, cycles, validation]
    ws --> fmt[ItemFormat and Yaml: parse and canonical write]
    ws --> idx[Index: SQLite with FTS5]
    ws --> files[(.issuno/items and drafts: Markdown files)]
    idx --> db[(.issuno/.cache/index.db)]
    idx -. derived from .-> files
    cli --> json[JsonOut: versioned JSON documents]
```

| Component | File | Role |
|---|---|---|
| CLI | [Main.kt](../issuno-cli/src/nativeMain/kotlin/issuno/cli/Main.kt), [Commands.kt](../issuno-cli/src/nativeMain/kotlin/issuno/cli/Commands.kt) | Parses arguments, calls `Workspace`, renders text or JSON, maps failures to exit codes |
| Workspace | [Workspace.kt](../issuno-core/src/nativeMain/kotlin/issuno/core/Workspace.kt) | The application API: loading, queries and every mutation |
| Graph | [Graph.kt](../issuno-core/src/commonMain/kotlin/issuno/core/Graph.kt) | One snapshot of all items: readiness with reasons, cycles, duplicates |
| Format | [ItemFormat.kt](../issuno-core/src/commonMain/kotlin/issuno/core/ItemFormat.kt), [Yaml.kt](../issuno-core/src/commonMain/kotlin/issuno/core/Yaml.kt) | Reads item files and writes them back in canonical form |
| Three-way merge | [ThreeWay.kt](../issuno-core/src/commonMain/kotlin/issuno/core/ThreeWay.kt) | Keeps independent edits of one item and reports the rest with both versions; no command uses it yet, the policy is open in [[m3-decisions#B. Merge driver]] |
| Index | [Index.kt](../issuno-core/src/nativeMain/kotlin/issuno/core/Index.kt), [Sqlite.kt](../issuno-core/src/nativeMain/kotlin/issuno/core/Sqlite.kt) | Disposable SQLite cache of item summaries and full text |

`Workspace` is written as the single API for every interface. Only the CLI uses it today; the MCP
server, TUI and web UI are planned.

## Files are the source of truth

A project is a directory that contains `.issuno/config.yml`. The CLI finds it by walking up from
the current directory, or from `--root`.

```text
.issuno/
  config.yml        project name, id prefix, id mode, statuses
  items/            one Markdown file per item: "<id> - <Title>.md"
  drafts/           same format; drafts are never ready
  .gitignore        ignores .cache/ and config.local.yml
  .gitattributes    "* text eol=lf"
  .cache/           index.db and locks/ (not committed)
```

An item file is YAML frontmatter followed by a body. The body holds named sections between
`<!-- issuno:name -->` and `<!-- /issuno:name -->` markers, each on a line of its own; a marker
inside a line is text, and section text that contains its own closing marker line is refused. The
parser keeps every frontmatter key, known or not, and every byte of the body, including text
outside the sections. The writer emits known keys in a fixed order, then unknown keys sorted, then the timestamps (`created`,
`updated`, `field_updated_at`), and sorts set-like lists such as `labels` and `assignees`. Saving
an unchanged item therefore produces no diff. Files larger than 1 MiB are rejected.

YAML is read with kaml (aliases forbidden, flow nesting limited so that it cannot overflow the
parser's stack) and written by the project's own emitter in
[Yaml.kt](../issuno-core/src/commonMain/kotlin/issuno/core/Yaml.kt), which gives byte-stable
output (D2 in [[decisions-pending]]).

## Read path

Every command that needs items calls `Workspace.graph()`:

1. **scan**: list the regular `.md` files directly in `items/` and `drafts/` with their
   modification time and size. Symlinks and subdirectories are skipped.
2. **index**: `Index.sync` compares each file with its row. A row is trusted when the modification
   time and size match and the file was not modified within two seconds of the last indexing.
   Otherwise the file is read and hashed (SHA-256); an unchanged hash only refreshes the row, a new
   hash re-parses the file. Rows of files that are gone are removed. All of this runs in one
   SQLite transaction.
3. **query**: build a `Graph` from the summaries and parse errors. Readiness is computed per item
   on demand and memoized.

Readers take no lock. If a listed file disappears before it is read (a writer renamed or deleted
it), the listing is taken again, up to three attempts; the last attempt treats the file as
deleted.

The phase names above are the ones `--timings` prints, followed by `render` and `output` from the
CLI.

## Write path

Every mutation (`new`, `edit`, `move`, `close`, `reopen`, `ac`, `comment`, `note`, `dep`,
`sub add`) runs under one exclusive lock file, `.issuno/.cache/locks/id.lock`:

1. Take the lock. A second writer retries every 20 ms and gives up after 5 seconds with
   `LOCK_TIMEOUT` (exit 5). A lock left by a killed process is not reclaimed automatically; the
   error names the file to delete.
2. Build the graph, resolve the item, apply the change to the parsed document.
3. If nothing changed, return the item with the note `no change` and write nothing.
4. Otherwise set `updated` and the changed keys in `field_updated_at`, serialize, and check that
   the text parses back to the same text.
5. If the title changed, rename the old file to its new name first, so a change only in letter
   case keeps the file on case-insensitive file systems. Then write a temporary file in the same
   directory and rename it over the target.

The lock is held from the graph snapshot through the write, so two local processes cannot issue
the same hash, counter or subtask id.

The lock file is created atomically: `fopen(path, "wx")` on POSIX targets and `CreateFileW` with
`CREATE_NEW` on Windows. While the delete of a released lock is still pending, Windows answers
"access denied"; the create retries for about 200 ms before it reports `LOCK_UNAVAILABLE`. The rename is `atomicMove` on POSIX and `MoveFileExW` with
`MOVEFILE_REPLACE_EXISTING` on Windows.

> [!warning]
> The lock and the index belong to one checkout. Linked git worktrees do not share them, so
> counter ids can collide across worktrees. This is described in
> [[m3-decisions#D. Also needed for the M3 pieces]] and is M3 work.

## The index

`.issuno/.cache/index.db` is a SQLite database in WAL mode with three tables: `files` (path,
modification time, size, hash, parse error), `items` (one summary row per item) and `fts` (an FTS5
table over title and body that shares its rowid with `files`). A `meta` table stores a schema
number; when it differs from the one in the code, the tables are dropped and rebuilt. The index is
never migrated.

SQLite is compiled from the official amalgamation and linked statically through cinterop
([sqlite3.def](../issuno-core/src/nativeInterop/cinterop/sqlite3.def)), with FTS5 enabled. See
[[Build#SQLite]].

## Degraded mode

If the index cannot be opened, a corrupt file is deleted and the index is rebuilt once. If that
fails too, or `.issuno/.cache` cannot be created, the workspace stops using the index for the rest
of the command and parses the Markdown files directly. Results are the same, only slower.
`search` then matches the text as one case-insensitive substring instead of FTS words. The
behavior is specified in [[SPEC#4.21 Offline behavior and degraded modes]] and described for users
in [[cli#On-disk format notes]].

## Readiness

`ready` is never stored. `Graph` computes it from the status category, blocking dependencies,
cycles (Tarjan strongly connected components over blocking edges, in a deterministic order),
duplicate ids, ancestors, open children, `defer_until` and `lease.until`. The rules and reason
codes are listed in [[cli#Readiness]].

## Errors and output

Core code throws `IssunoException` with an exit class, a stable code, a message and an optional
hint ([Errors.kt](../issuno-core/src/commonMain/kotlin/issuno/core/Errors.kt)). `runCli` turns it
into an exit code and either `error:` and `hint:` lines on stderr or an `issuno.error/1` document
on stdout when `--json` is set. Any other exception becomes exit 1 with code `INTERNAL`.

JSON documents are built as kotlinx.serialization trees and printed by a small printer in
[JsonOut.kt](../issuno-core/src/commonMain/kotlin/issuno/core/JsonOut.kt); a test checks that its
output equals what kotlinx prints.

## Clock and actor

Timestamps are RFC 3339 with second precision. `ISSUNO_NOW` fixes the clock, which the tests and
scripts use. The actor recorded in comments and notes comes from `ISSUNO_ACTOR`, then
`git config user.name`, then the `USER` or `USERNAME` environment variable.
