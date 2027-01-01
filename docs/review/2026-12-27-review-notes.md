---
title: Review notes (Dec 27)
tags:
  - issuno
  - research
---

# Review notes (Dec 27)

Remarks from a review of `main` on 2026-12-27, centred on the new MCP server (`issuno-mcp`) and the core it reuses (`Workspace`, `Graph`, `ItemFormat`). The two bugs found are fixed in a separate pull request (untagged items under `--tag main`, signed percent escapes in file URIs); what follows are remarks, not bugs. All four were addressed later: see the line that ends each section.

## Timestamps are ordered as strings

`Graph.query` sorts `created` and `updated` as strings ([Graph.kt](../../issuno-core/src/commonMain/kotlin/issuno/core/Graph.kt) lines 169-170), and so does `SUMMARY_ORDER` ([Model.kt](../../issuno-core/src/commonMain/kotlin/issuno/core/Model.kt) line 121), which every list, `ready` and `next` use. That is right for what Issuno writes (UTC, whole seconds, `Z`), but item files are meant to be edited by hand and merged from branches: `2026-12-14T09:00:00+02:00` sorts after `2026-12-14T08:00:00Z` although it is an hour earlier, and `…T10:00:00.5Z` sorts before `…T10:00:00Z`. `validate` already parses the timestamps, so the values are known to be RFC 3339.

Suggestion: compare parsed instants (keeping the string as a tie-breaker), or normalise timestamps to UTC seconds when the index is built.

Done: the orderings compare parsed moments, then the id.

## `note` accepts empty text

`Workspace.comment` refuses blank text, `Workspace.note` ([Workspace.kt](../../issuno-core/src/nativeMain/kotlin/issuno/core/Workspace.kt) line 394) does not: `issuno note ID ""` and the MCP `note_add` with `text: ""` append `- <time> <actor> — ` to the notes log.

Suggestion: refuse blank note text the way comments are refused (`NOTE_EMPTY`).

Done as suggested.

## A cancelled request releases the queue while its handler may still run

[LineTransport.kt](../../issuno-mcp/src/nativeMain/kotlin/issuno/mcp/LineTransport.kt) line 84 completes the pending request as soon as a `notifications/cancelled` names it, so the next request is dispatched although the cancelled handler may not have stopped yet. Tool handlers are synchronous between suspension points, so today the overlap is limited to the roots lookup, but the class comment promises requests "one at a time, in arrival order" without that exception.

Suggestion: either wait for the cancelled handler to finish (the SDK's request job) before releasing the queue, or document the exception in [[mcp]].

Done: the next request waits for the cancelled handler.

## Claim with `limit` and other ignored combinations

The MCP `ready` tool ignores `limit` when `claim` is true, while it refuses `id` and `agent` without `claim`. A client that passes `limit: 1, claim: true` expecting "claim at most one" gets the same result, but other combinations (for example `limit: 0, claim: true`) pass silently.

Suggestion: refuse `limit` together with `claim`, as the other mixed arguments are refused.

Done as suggested.
