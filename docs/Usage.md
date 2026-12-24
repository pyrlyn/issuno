---
title: Usage
tags:
  - issuno
  - guide
---

# Usage

This is a short guide. The complete contract (every command and flag, JSON schemas, exit codes,
readiness rules) is in [[cli]].

## Install

There are no published releases or installers yet; release packaging is planned for M13
([[requirements-matrix]]). Build the binary from source as described in [[Build#Build]] and put
`issuno.kexe` (or `issuno.exe`) on your `PATH` as `issuno`.

## First steps

```sh
issuno init
issuno new "Design schema" -p P1 --ac "Tables listed"
issuno new "Implement API" --dep is-xxx          # waits for is-xxx
issuno ready                                      # what can start now
issuno blocked                                    # what cannot, why, and how to unblock it
issuno close is-xxx --reason merged
issuno list --json                                # stable machine output
```

`init` creates `.issuno/` in the current directory. Every other command finds the project by
searching upwards for `.issuno/config.yml`, or takes it from `--root <dir>`.

`new` prints the created item with its id, for example `is-a1b2`; with `--json` the id is in
`item.id`. An id can be given with or without the project prefix.

## Working on an item

```sh
issuno show is-a1b2
issuno move is-a1b2 -s in_progress
issuno edit is-a1b2 --section plan --set "1. tables"
issuno ac add is-a1b2 "Error on wrong password"
issuno ac check is-a1b2 1
issuno note is-a1b2 "started, test fails"
issuno comment is-a1b2 "Schema reviewed"
issuno sub add is-a1b2 "Write the migration"
issuno dep add is-a1b2 is-77d0                    # is-a1b2 waits for is-77d0
issuno dep tree is-a1b2
```

A parent can be closed only after its children are closed. `close` and `reopen` are idempotent:
repeating them succeeds and changes nothing.

## For agents and scripts

- Add `--json` to any command. The output is one JSON document with a `schema` field; errors use
  the same channel as `issuno.error/1`. Global flags may come before or after the subcommand.
- `issuno next --json` returns the first ready item. `ready`, `next` and `blocked` exit with 2
  when there is nothing to return.
- Exit codes are fixed: 0 ok, 2 nothing, 3 invalid, 4 not found, 5 conflict, 6 precondition,
  64 usage. See [[cli#Exit codes]].
- `--plain` prints tab-separated rows; `--quiet` prints nothing on success; `--timings` prints the
  time per phase to stderr.

## Other commands

`validate` checks the whole project (parse errors, duplicate ids, missing references, cycles,
unknown statuses). `search TEXT` searches titles and bodies. `graph -f text|dot|mermaid` prints
the dependency and parent edges. `tag list` counts tags. `reindex` rebuilds the SQLite index from
the files.

## Configuration

`.issuno/config.yml` is created by `init` and read on every command:

```yaml
schema_version: 1
project: {name: issuno, prefix: is}
id_mode: hash
default_status: backlog
statuses:
  - {name: backlog, category: backlog}
  - {name: in_progress, category: active}
  - {name: review, category: review}
  - {name: blocked, category: blocked}
  - {name: deferred, category: deferred}
  - {name: done, category: done}
  - {name: cancelled, category: cancelled}
```

| Key | Meaning |
|---|---|
| `schema_version` | Required integer. A value newer than the binary supports stops every command with `SCHEMA_TOO_NEW` |
| `project.name` | Project name |
| `project.prefix` | Id prefix: 1–10 lowercase letters or digits, starting with a letter. Default `is` |
| `id_mode` | `hash` (default) or `counter` |
| `zero_padded_ids` | Counter ids only: `true` pads to 3 digits, or a width from 0 to 12 |
| `default_status` | Status of new and reopened items. Default: the first status of category `backlog` |
| `statuses` | List of `{name, category}`. Categories are fixed: `backlog`, `active`, `review`, `blocked`, `deferred`, `done`, `cancelled`. At least one `backlog` and one `done` status are required |

Status names are yours to choose; behavior follows the category. `close` moves an item to the
first status of category `done`.

> [!note]
> The header comment of `config.yml` and the generated `.issuno/.gitignore` mention
> `config.local.yml` for personal overrides. The code on `main` reads only `config.yml`; the
> override file and the other keys of [[SPEC#4.17 Configuration reference and precedence]] are
> not implemented yet.

## Environment

| Variable | Effect |
|---|---|
| `ISSUNO_ACTOR` | Actor recorded in comments and notes. Without it: `git config user.name`, then the OS user |
| `ISSUNO_NOW` | RFC 3339 timestamp that fixes the clock, for tests and scripts |

## What to commit

Commit `.issuno/config.yml`, `.issuno/items/`, `.issuno/drafts/`, `.issuno/.gitignore` and
`.issuno/.gitattributes`. `.issuno/.cache/` holds the index and lock files; `init` adds it to
`.issuno/.gitignore`.
