---
title: Issuno CLI contract
tags:
  - issuno
  - reference
---

# Issuno CLI contract (alpha, M0–M2, first M4 slice)

This page is the machine contract for the commands that exist today. It follows SPEC 4.6, 4.18 and 4.19.
Commands listed in the specification but not here are not implemented yet.

## Global flags

| Flag | Meaning |
|---|---|
| `--json` | One JSON document on stdout. Errors use the same channel (see [[#Errors]]). |
| `--plain` | Linear tab-separated rows, no padding, color or box drawing. |
| `--quiet`, `-q` | Print nothing on success. The exit code still reports the result. |
| `--timings` | After the command, print one line to stderr with the wall time of each phase: `scan` (listing item files), `index` (SQLite refresh and reads, or parsing files without an index), `query` (graph and readiness), `render`, `output`, then `other` and `total`. Stdout is unchanged (SPEC 4.20). |
| `--root <dir>` | Project directory. Without it, `.issuno/` is searched upwards from the current directory. |
| `--version`, `-V` | Version, platform and bundled SQLite version. |

Global flags may come before or after the subcommand (`issuno ready --json` == `issuno --json ready`).
Everything after `--` is passed through untouched.

Environment: `ISSUNO_ACTOR` overrides the actor (otherwise `git config user.name`, then the OS user).
`ISSUNO_NOW` (RFC 3339) fixes the clock for tests.

## Commands

| Command | Effect |
|---|---|
| `init [--name N] [--prefix is] [--id-mode hash\|counter]` | Creates `.issuno/` with `config.yml`, `items/`, `drafts/`, `.gitignore` and `.gitattributes`. Exit 2 if it already exists. |
| `new TITLE [-t type] [-p P0..P4] [-s status] [--parent ID] [--tag T] [-l label]… [-a assignee]… [--dep ID\|TYPE:ID]… [-d text] [--ac text]…` | Creates an item. The default dependency type is `blocks`. |
| `sub add PARENT TITLE [-p] [-d]` | Creates a subtask with id `PARENT.n`. |
| `edit ID [--title] [--type] [-p] [-s] [--tag] [--parent] [--add-label]… [--rm-label]… [--add-assignee]… [--rm-assignee]… [--section NAME (--set TEXT \| --append TEXT)]` | Changes fields or one body section. An empty `--tag ""` or `--parent ""` clears the field. |
| `show ID` | Item with readiness, reasons, dependencies, dependents, children, criteria and sections. |
| `list [-s status]… [--category c]… [-t type]… [-l label]… [-a assignee]… [--tag] [--parent] [--ready] [--blocked] [--all] [--sort priority\|created\|updated\|id]` | Open items by default; `--all`, `--status` or `--category` include closed ones. `--tag main` also matches items without a tag, as `tag list` counts them. |
| `move ID -s STATUS` | Sets the status. Moving to a closed status follows the `close` rule for children. |
| `close ID [--reason R]` | First status of category `done`. Refused (exit 6) while children are open. Idempotent. |
| `reopen ID` | Back to `default_status`. Clears `close_reason`. Idempotent. |
| `ac add ID TEXT` / `ac check\|uncheck\|rm ID N…` | Numbered criteria. Numbers never change, and removing one does not renumber the rest. |
| `comment ID TEXT` / `note ID TEXT` | Adds a comment (a `### <time> · <actor>` block) or a timestamped note line. Blank text is refused (exit 3, `COMMENT_EMPTY` or `NOTE_EMPTY`). |
| `dep add ID TARGET [--type T]` | Records that ID waits for TARGET (for blocking types). Refused (exit 3) if it would close a cycle. |
| `dep rm ID TARGET [--type T]` / `dep tree ID` | Removes a dependency / prints the upstream tree, a text alternative to the graph. |
| `ready [-n N]` / `next` / `blocked` | See [[#Readiness]]. Exit 2 when the list is empty. |
| `ready --claim [--id ID] [--agent A]` | Takes the first ready item (or ID) for A (default: the actor): first `active` status, A added to the assignees, under the id lock. Prints the item; exit 2 if nothing is ready; exit 5 (`NOT_READY`) if ID is not ready; repeating your own claim is a no-op with a note. No lease yet (D16 in [[decisions-pending]]). `--id`/`--agent` without `--claim` exit 64. |
| `validate` | Parse errors, duplicate ids, missing references, cycles, unknown statuses, bad timestamps. Exit 3 on errors. |
| `search TEXT` | FTS5 search over titles and bodies. Words are matched literally; FTS operators in the input have no effect. |
| `graph [-f text\|dot\|mermaid]` | Dependency and parent edges. |
| `tag list` / `reindex` | Tag counts / rebuild the SQLite index from the files. |
| `agents install [claude\|codex]… [--yes]` | Connects coding agents: shows the instruction block and the MCP entry it would add, and writes them only with `--yes`. Exit 2 when there is nothing to change. See [[mcp#Connecting an agent]]. |
| `mcp [--tier core\|standard\|all] [--read-only] [--transport stdio]` | MCP server over stdio until stdin ends. See [[mcp]]. `--transport http` exits 6 (comes with `issuno web`, M6). |

## Readiness

`ready` is a computation, never a stored status (SPEC 4.4). An item is **ready** when all of these hold:

1. Its status belongs to category `backlog`, and it is not a draft (`drafts/`).
2. Every `blocks`, `conditional-blocks` and `waits-for` target exists, is unique and is closed (category `done` or `cancelled`).
3. It is not in a cycle of blocking dependencies, and its id is not duplicated.
4. No ancestor (via `parent`) has its own blocking reason.
5. It has no open children (a parent closes after its children).
6. `defer_until` is in the past, and `lease.until` is absent or in the past.

Each failed rule becomes a **reason** with a stable `code`, a `message` and usually a `hint` that names
the step that removes it. A reason is **blocking** when the item cannot proceed until something else
changes: `DEP_OPEN`, `DEP_MISSING`, `DEP_AMBIGUOUS`, `DEP_CYCLE`, `DUPLICATE_ID`, `PARENT_BLOCKED`,
`STATUS_BLOCKED` (explicit `blocked` status) and `STATUS_UNKNOWN`. Non-blocking reasons keep the item out
of `ready` without calling it blocked: `CLOSED`, `IN_PROGRESS` (active or review), `DEFERRED`,
`DEFERRED_UNTIL`, `LEASED`, `DRAFT` and `OPEN_CHILDREN`.

So an active item that waits for an open dependency is not ready and is blocked. An active item with no
blockers is neither. `blocked` lists items with at least one blocking reason. `next` returns the first item of `ready`.

**Ordering** everywhere: priority (P0 first), then `created`, then id. The same files always give the same order.
Timestamps are compared as moments, so an offset or a fraction of a second in a file edited by hand sorts
correctly. An item whose `created` is missing or not RFC 3339 comes after the others of its priority.

`conflicts-with`, `related`, `discovered-from`, `replies-to`, `duplicates`, `supersedes` and `follow-up` never block.

## JSON documents

Every document has `schema: "issuno.<kind>/<version>"`. Keys come in a fixed order. Within one version,
fields are only added.

| Schema | Produced by | Shape |
|---|---|---|
| `issuno.item/1` | `new`, `edit`, `show`, `move`, `close`, `reopen`, `ac …`, `comment`, `note`, `sub add`, `dep add/rm`, `ready --claim` | `{schema, note?, item}` |
| `issuno.list/1`, `issuno.ready/1`, `issuno.blocked/1`, `issuno.search/1` | `list`, `ready`, `blocked`, `search` | `{schema, count, items: [summary]}` |
| `issuno.next/1` | `next` | `{schema, item: summary \| null, reason}` |
| `issuno.validate/1` | `validate` | `{schema, ok, errors, warnings, issues: [{severity, code, message, id?, path?, refs?}]}` |
| `issuno.tree/1` | `dep tree` | `{schema, root, nodes: [{depth, label}]}` |
| `issuno.graph/1` | `graph` | `{schema, format, text}` |
| `issuno.init/1` | `init` | `{schema, root, already_initialized, created: [path]}` |
| `issuno.tags/1`, `issuno.reindex/1` | `tag list`, `reindex` | `{schema, tags: [{tag, count}]}` / `{schema, items, errors}` |
| `issuno.agents-install/1` | `agents install` | `{schema, applied, files: [{path, action: create \| update \| unchanged \| kept, removed: [line], added: [line]}]}` |
| `issuno.board/1` | MCP resource `issuno://board` | `{schema, columns: [{category, statuses, count, items?}]}` |
| `issuno.discover/1` | MCP tool `issuno_discover` | `{schema, tier, tools: [{name, tier, title, description, read_only, listed, permitted, input_schema?}]}` |
| `issuno.error/1` | any failure with `--json`; failed MCP tool calls | `{schema, error: {code, exit, message, hint?, details?}}` |

**summary**: `id, title, type, status, category, priority, tag, parent, labels[], assignees[], deps[{type,id}],
ready, blocked, reasons[{code, blocking, ref?, message, hint?}], created, updated, draft, path`.

**item**: all summary keys plus `acceptance[{number, checked, text}]`, `sections{name: text}`,
`fields{…}` (the raw frontmatter, unknown keys included), `children[id]` and `dependents[{id, type}]`.
`note` is set when the command changed nothing, for example `"no change"` on a repeated `close`.

## Exit codes

| Code | Name | Examples |
|---|---|---|
| 0 | ok | success, including idempotent repeats (`close` on a closed item) |
| 1 | error | internal failure (please report) |
| 2 | nothing | empty `ready`/`blocked`/`next`, `init` on an initialized project |
| 3 | invalid | dependency cycle, unknown status/type/priority, invalid config, `validate` found errors |
| 4 | not_found | unknown id, unknown criterion number, missing dependency to remove |
| 5 | conflict | ambiguous (duplicated) id, lock timeout |
| 6 | precondition | not initialized, newer `schema_version`, closing a parent with open children, a lock file or lock directory cannot be created (`LOCK_UNAVAILABLE`) |
| 8 | denied | MCP permission refusals: `READ_ONLY`, `TOOL_DENIED`, `ROOT_NOT_APPROVED` |
| 64 | usage | unknown command or flag, missing argument |

Code 7 (remote) is reserved for sync (M7).

## Errors

With `--json`, errors are written to stdout as `issuno.error/1`, and nothing goes to stderr. Without `--json`,
stderr gets `error: <message>` and an optional `hint: <next step>`, and stdout stays empty. Error codes
(`error.code`) are stable strings such as `ITEM_NOT_FOUND`, `DEP_CYCLE`, `ID_AMBIGUOUS`, `OPEN_CHILDREN`,
`NOT_INITIALIZED` and `SCHEMA_TOO_NEW`.

## On-disk format notes

- `.issuno/items/<id> - <Title>.md`. The id in the frontmatter is the identity; the file name is cosmetic and
  is renamed when the title changes. The old file is renamed to the new name before its content is
  replaced, so a change only in letter case keeps the file on case-insensitive file systems (macOS, Windows).
- Frontmatter keys use a fixed order. Set-like lists are sorted. Unknown keys and sections are kept.
  Re-saving an unchanged item produces no diff.
- Every write is a temporary file plus rename. `.issuno/.cache/index.db` (SQLite with FTS5) is derived and
  disposable: a corrupt or outdated index is rebuilt, and files changed outside Issuno are picked up by
  modification time, size and content hash. If the index can be neither opened nor rebuilt (for example
  `.issuno/.cache` is not a writable directory), commands parse the Markdown files instead and print the
  same results, only slower. `search` then matches the text as one case-insensitive substring and sorts by
  the default order, instead of full-text word matching ranked by relevance.
- Hash ids (default): `<prefix>-` plus 3–8 base36 characters, growing with the project. Counter ids:
  `<prefix>-<n>` under a lock file. Subtasks: `<parent>.<n>`.
