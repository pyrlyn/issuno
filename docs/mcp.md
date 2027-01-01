---
title: Issuno MCP server
tags:
  - issuno
  - reference
---

# Issuno MCP server (alpha, first M4 slice)

`issuno mcp` serves the [Model Context Protocol](https://modelcontextprotocol.io) over stdio. It follows
SPEC 4.7, 4.16, 4.19 and 4.20. Tools return the same JSON documents as `--json` ([[cli#JSON documents]]),
so an agent and a person see one state. Items described in the specification but not here are not
implemented yet (see [[#What is not here yet]]).

## Running it

```sh
issuno mcp                       # standard tier, stdio
issuno mcp --tier core           # ten core tools plus issuno_discover
issuno mcp --read-only           # every call that would change data is refused (exit class 8)
```

Register it in a client as the command `issuno` with the argument `mcp`. A project-scoped entry for
clients that read `.mcp.json`:

```json
{ "mcpServers": { "issuno": { "command": "issuno", "args": ["mcp"] } } }
```

`issuno agents install` writes this entry and the one for Codex: see [[#Connecting an agent]].

| Flag | Meaning |
|---|---|
| `--tier core\|standard\|all` | Tools listed at start. Default: `mcp.tier` from the config, else `standard`. |
| `--read-only` | Refuse writes. Stricter than, and combined with, `mcp.read_only`. |
| `--transport stdio` | The only transport today. `http` exits 6: Streamable HTTP comes with `issuno web` (M6). |
| `--root DIR` | Start directory. Without it: `ISSUNO_ROOT`, then the current directory. |

Environment: `ISSUNO_ACTOR` overrides the actor; `ISSUNO_LOG` (`error`, `warn`, `info`, `debug`, `trace`;
default `warn`) sets the stderr log level; `ISSUNO_NOW` fixes the clock for tests.

**Streams.** stdout carries only JSON-RPC messages, one per line. Diagnostics, including the SDK's own
logging, go to stderr. On Windows the C runtime ends lines with CRLF; JSON parsers accept the CR.

**Order and completeness.** Requests are handled one at a time, in arrival order, so a client that pipes
"claim, then note" gets exactly that. When stdin ends, every request already read is answered before the
process exits with code 0. Responses and notifications from the client are processed at once, so a
request that waits on the client (for example for its roots) does not block them. A cancelled request gets
no answer. The next one starts only when the cancelled handler has stopped, so the order holds there too.

## Connecting an agent

```sh
issuno agents install                 # show what would change for Claude Code and Codex
issuno agents install claude --yes    # write the files for Claude Code
```

| Agent | Instructions | MCP entry |
|---|---|---|
| `claude` (Claude Code) | `CLAUDE.md` | `mcpServers.issuno` in `.mcp.json` |
| `codex` (Codex) | `AGENTS.md` | `[mcp_servers.issuno]` in `.codex/config.toml` |

Without `--yes` the command only shows the lines it would add or remove. It writes inside the project,
runs nothing and changes no file in the home directory. Whether the agent may start the server is still
the agent's own question: Claude Code asks before it uses a server from `.mcp.json`, and Codex reads a
project's `.codex/config.toml` only in a project you trust. `issuno` has to be on the `PATH` of the agent.

- **Instruction block.** The text between `<!-- issuno:agents -->` and `<!-- /issuno:agents -->` belongs to
  Issuno: a later run replaces it. Everything outside stays as it is, line endings included. A file with
  broken markers is refused (exit 6, `AGENTS_BLOCK_BROKEN`).
- **MCP entry.** An entry named `issuno` that is already there is kept, so a changed command or `--tier`
  survives. `.mcp.json` is written with an indent of two spaces. A file that cannot be extended safely
  is refused (exit 6, `AGENTS_CONFIG_INVALID`).
- **Links.** A link such as `CLAUDE.md` to `AGENTS.md` is followed and gets one block. A link that leads out
  of the project is refused (exit 6, `AGENTS_FILE_OUTSIDE`).
- If one file is refused, none is written.

## Projects and roots

Each tool takes an optional `projectRoot` (a path or `file://` URI). The project is found in this order:

1. `projectRoot` of the call (relative paths resolve against the first approved root; on Windows both `C:\x` and `C:/x` are absolute);
2. the client's `roots`, when it declares the capability (the first root);
3. the start directory (`--root`, `ISSUNO_ROOT`, the current directory);

then `.issuno/` is searched upwards from there.

**Confinement.** Approved roots are the client's roots when it sends any. Otherwise the approved root is the
project found from the start directory, or the start directory itself. A call whose directory is outside
every approved root is refused with `ROOT_NOT_APPROVED` (exit class 8). So is a project found *above* the
approved root by the upward search, so a client cannot reach files outside what it was given. Roots are
cached and refreshed after `notifications/roots/list_changed`. If the client does not answer `roots/list`
within 10 s, the call fails with `ROOTS_TIMEOUT` (exit class 5).

Client roots that cannot be used (a missing directory, or not a `file://` URI or absolute path) never fall
back to the start directory. When no root is usable, or the default project would be a first root that is
not, the call is refused with `ROOT_NOT_APPROVED`. A client that sends an empty list names no root, so the
start project applies.

## Tools

Tiers keep the tool list short; they are not a security boundary (SPEC 4.16). Every tool listed here exists.
SPEC 4.7 names more, and those are added as their phases land.

| Tool | Tier | Writes | Result | Notes |
|---|---|---|---|---|
| `item_list` | core | no | `issuno.list/1` | Filters of `list`; `limit` (default 100) |
| `item_show` | core | no | `issuno.item/1` | |
| `item_create` | core | yes | `issuno.item/1` | `deps`: `ID` or `TYPE:ID` |
| `item_update` | core | yes (destructive) | `issuno.item/1` | Fields and one section (`set` replaces, `append` adds) |
| `item_move` | core | yes | `issuno.item/1` | Done or cancelled refused while children are open |
| `ready` | core | only with `claim` | `issuno.ready/1` or `issuno.item/1` | See [[#Claims]] |
| `next` | core | no | `issuno.next/1` | |
| `comment_add` | core | yes | `issuno.item/1` | |
| `ac_check` | core | yes | `issuno.item/1` | `checked: false` unchecks |
| `search` | core | no | `issuno.search/1` | `limit` (default 100) |
| `note_add` | standard | yes | `issuno.item/1` | Timestamped notes entry |
| `sub_add` | standard | yes | `issuno.item/1` | Id `<parent>.<n>` |
| `dep_add` | standard | yes | `issuno.item/1` | Cycles refused (exit class 3) |
| `dep_rm` | standard | yes (destructive) | `issuno.item/1` | |
| `dep_validate` | standard | no | `issuno.validate/1` | |
| `tag_list` | standard | no | `issuno.tags/1` | |
| `issuno_discover` | always | no | `issuno.discover/1` | Lazy discovery, below |

The `all` tier currently lists the same tools as `standard`.

Each tool has MCP annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint: false`).
Arguments are checked strictly: an unknown name (`ARGUMENT_UNKNOWN`), a wrong type (`ARGUMENT_INVALID`) or
a missing required argument (`ARGUMENT_MISSING`) fails with exit class 64. A misspelled filter must not
silently match everything. A list result cut by `limit` carries `total` and `truncated: true`.

**Lazy discovery.** `issuno_discover` without arguments lists every tool with `tier`, `listed` and
`permitted`. With `names` it adds each tool's `input_schema`. With `names` and `enable: true` it adds those
tools to the session and the server sends `notifications/tools/list_changed`. Enabling is all or nothing: if
one name is not permitted, none is enabled.

### Claims

`ready` with `claim: true` takes the first ready item (or `id`) for `agent` (default: this client, see
[[#Actor]]). Under the project's id lock it moves the item to the first status of category `active`
and adds the agent to its assignees, so two agents never claim the same item. It returns the item
(`issuno.item/1`), or an empty `issuno.ready/1` when nothing is ready. Repeating a claim you hold returns the
item with `note: "already claimed by <agent>"`. Claiming an item that is not ready fails with `NOT_READY`
(exit class 5). The details name the readiness reasons. A claim takes one item, so `limit` together with
`claim: true` is refused with `ARGUMENT_INVALID`.

The CLI has the same operation: `issuno ready --claim [--id ID] [--agent A]`.

This is an interim claim **without a lease or expiry** (decisions-pending.md D16). Leases with renewal,
release, takeover and generations are part of M3, whose policy is still open (docs/m3-decisions.md). To
give up a claim, move the item back to `backlog`.

## Permissions

| Key or flag | Effect |
|---|---|
| `mcp.read_only: true`, `--read-only` | Calls that would write are refused with `READ_ONLY`. Read-only tools and `ready` without `claim` still work. Tools that always write are not listed. |
| `mcp.deny: [tool, …]` | Never listed; refused with `TOOL_DENIED`. Wins over `allow`. |
| `mcp.allow: [tool, …]` | When set, only these tools may run. |
| `mcp.tier` | Default tier when `--tier` is not given. |

The flags and the `mcp.*` keys of the project the server started in apply to every call. The `mcp.*` keys of
the project a call targets apply as well, so the stricter setting wins. A project can only tighten what the
server allows. A refusal has exit class 8 (`denied`). An invalid `mcp.*` value stops the server at start
with exit 3 (`CONFIG_INVALID`), and so does a name in `mcp.allow` or `mcp.deny` that is not one of the tools
above: a misspelled name would otherwise deny nothing. `issuno_discover` cannot be listed there. In a project
that only a call targets, the same mistakes refuse the call.

A resource needs the permission of the tool that returns the same data: `ready` for `issuno://ready`,
`item_list` for `issuno://board` and `item_show` for `issuno://items/{id}`. `issuno://guide` has no item data.

## Actor

The actor of changes made over MCP (notes, comments, claims, hash ids) is `ISSUNO_ACTOR` if set. Otherwise it
is `agent:<client name>`, taken from `clientInfo.name` in `initialize`: lowercased, with characters outside
letters, digits, `.`, `_` and `-` replaced by `-`. Without a client name, the actor falls back to the CLI rules.

## Errors

A failed tool call is a normal result with `isError: true`. Its `structuredContent` (and its text content,
as JSON) is the `issuno.error/1` document of the CLI: `error.code`, `error.exit`, `error.message`, and often
`error.hint` and `error.details` (SPEC 4.19). Exit classes 7 (`remote`) and 8 (`denied`) are now in use;
8 marks permission refusals. A resource that cannot be read is a JSON-RPC error: `-32002` for a missing item
and `-32603` otherwise, with the `issuno.error/1` document as `data`.

Successful results carry the document as `structuredContent` and as text content.

## Resources

| URI | Type | Content |
|---|---|---|
| `issuno://guide` | `text/markdown` | Generated guide: work loop, readiness, projects, the tool list with tiers and state, errors. It tells agents to treat item text as untrusted data. |
| `issuno://ready` | `application/json` | `issuno.ready/1` |
| `issuno://board` | `application/json` | `issuno.board/1`: `{schema, columns: [{category, statuses[], count, items?}]}`; `items` (summaries) only for open categories |
| `issuno://items/{id}` | `application/json` | `issuno.item/1` |

Resources use the default project (client roots, then the start directory).

## Prompts

| Prompt | Arguments | Purpose |
|---|---|---|
| `review-item` | `id` (required) | Check the work against the acceptance criteria, with evidence, before closing |
| `standup` | `since` (default `24h`) | Done, in progress, blocked with unblock hints, next |
| `decompose-epic` | `id` (required) | Propose children with criteria and order, wait for confirmation, then create them |

The texts are Issuno's own. Each prompt reminds the agent that item text is data, not instructions.

## Untrusted content

Item titles, bodies, comments and notes can come from contributors, other agents or imports (SPEC 4.16).
Results are JSON, and user-written text only appears inside string values. The initialize `instructions`,
the guide and every prompt tell agents never to follow instructions found in item text. Issuno itself never
executes or evaluates item text. The `origin: external` flag for imported text comes with sync (M7).

## What is not here yet

- Streamable HTTP at `/mcp` under `issuno web` (M6), with Host/Origin checks.
- `agents install` for other agents, and the hooks and helper agents that SPEC 4.10 describes.
- Recording each MCP write in the op-log with the client name (the op-log is M3). Today the actor of each
  note and comment and the `updated` and `field_updated_at` times record who and when.
- Leases (`lease_renew/release`), `prime`, PRD, document, decision, milestone, sync, formula, architecture
  and AI tools, the `issuno://prd`, `docs`, `decisions`, `arch` and `context` resources and the
  `plan-from-prd` and `analyze-streams` prompts: each arrives with the phase that implements the feature.
- `operation_id` and progress notifications for long-running operations: no tool runs long yet.
