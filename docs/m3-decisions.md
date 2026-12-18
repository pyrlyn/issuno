---
title: M3 decisions for the owner
tags:
  - issuno
  - adr
---

# M3 decisions for the owner

M3 (op-log, merge driver, cross-branch reads, worktree claims) cannot start until the owner settles the
questions below. This page compares PR #1 (`3ee31c4`, open) with SPEC.md on `main` (`bdf418c`) and lists
the options. **Nothing here is decided.** It expands row D11 of [[decisions-pending]].

Line references: `main:N` is `SPEC.md` at `bdf418c`; `PR1:N` is `SPEC.md` at `3ee31c4`.

## State of PR #1

- PR #1 already merged `main` up to PR #2 (`3ee31c4` resolves the SPEC.md conflicts). `git merge-tree` of
  `origin/main` and `3ee31c4` is clean; the only newer `main` commit (`bdf418c`) touches 4.12 and open
  question 21.
- It changes SPEC.md only. If it merges as is, these older lines contradict it and need a follow-up edit:
  the Locks bullet still writes the lease to the file and the index (PR1:520), the lease example has no
  owner generation (PR1:452), the glossary still defines heartbeat reclaim (PR1:1298), and the Clocks bullet
  and open question 11 still assume timestamp merging (main:976, main:1160).

## A. Claim scope

`main:513` shares one index "per repository (in `git-common-dir`), so that agents in different worktrees
see the same leases"; `main:514` writes the lease to the file and the index. PR #1 narrows this:
"linked worktrees of one local Git checkout share the index and claim registry … Independent clones … do
not share either" (PR1:519); cross-host exclusivity is out of alpha (PR1:1074); a lease has "an owner,
opaque generation and expiry" and an old generation is rejected after takeover (PR1:1076).

| # | Question | Options | Effect on M3 |
|---|---|---|---|
| A1 | How far is a claim exclusive? | (a) linked worktrees of one Git common directory (PR #1); (b) "every worktree sees the same leases" with clones unspecified (main); (c) across hosts via a shared authority | (a) testable now: race in two linked worktrees, plus a clone test that shows the claim is not exclusive. (c) needs a server and is beyond M3 |
| A2 | Where does the lease live? | (a) registry under the Git common directory only, never committed; (b) registry plus the `lease` field in the file (main:514, PR1:520); (c) file only | Under (b) decide whether a `lease` that arrives through git blocks `ready` in a clone that cannot verify it. Today `Graph` treats `lease.until` from the file as `LEASED`. (c) conflicts with generations and hidden lease secrets (PR1:1076) |
| A3 | Heartbeat and reclaim | (a) heartbeat = renew at the same generation; (b) drop the separate heartbeat command | 4.6 lists `heartbeat` and `reclaim --stale` (main:530); PR #1 names only renew, release and takeover. Either way: does `reclaim` bump the generation? |
| A4 | What must survive an index rebuild? | (a) a separate registry file; (b) a never-rebuilt table | PR1:1075: a rebuild must not "recreate a released lease or erase unresolved conflicts", so claims and conflicts cannot live in the disposable index |

## B. Merge driver

`main:511`: "the field with the later `field_updated_at` wins"; lists are unioned with op-log deletions;
a section changed on both sides keeps both versions with a marker and a `conflict` label. PR1:517 keeps
independent field changes from each side and allows newest-wins only "for a field with an explicit
newest-value policy"; PR1:1077 makes concurrent edits of human text, dependencies or criteria "a reviewable
conflict" that blocks claim and publication of that task only.

| # | Question | Options | Effect on M3 |
|---|---|---|---|
| B1 | Concurrent edits of one scalar (status, priority…) | (a) conflict by default, allowlist for newest-wins; (b) newest-wins for all (main); (c) a per-field policy table in SPEC | Tests cannot be written until the fields with a newest-value policy are named. (b) keeps the clock-skew question open (main:976, open question 11) |
| B2 | Dependencies | (a) three-way set merge, conflict only on add-vs-remove of one entry; (b) any concurrent change is a conflict | PR1:517 (set-like) and PR1:1077 (conflict) overlap. Under (a) labels and deps share one code path |
| B3 | Where deletions come from | (a) the op-log; (b) the base-vs-side diff of the three-way merge | PR #1 says "recorded deletions" without naming the op-log |
| B4 | Output on a real frontmatter conflict | (a) conflict markers in YAML, driver exits non-zero; (b) valid YAML, a `conflict` label and both values in a conflict section; (c) a separate conflict record | Decides whether the parser, `validate` and `doctor` must accept files with conflicts. Neither text specifies it |

## C. Headless (non-interactive) sync

`main:589`: default "`ask` in a TTY and `newest` in CI/for agents". PR1:595/893: default `ask`; "in
non-interactive runs this records an unresolved conflict and continues with independent items";
`newest` is opt-in. PR1:605: a gate opens only on "the item's exact candidate commit". Sync is M7 and gates
M10, so only C3 touches M3 (shared conflict storage).

| # | Question | Options |
|---|---|---|
| C1 | Exit code after record-and-continue | (a) 5 when any conflict remains; (b) 0 plus the conflicts in JSON; (c) a new code |
| C2 | What counts as non-interactive | no TTY, a `CI` variable, `--yes`, MCP calls; also open question 13 |
| C3 | Where an unresolved conflict is recorded | item file (label and section), sync cache, or index; if the index, it must survive a rebuild (A4) |
| C4 | What the "candidate commit" is | the PR head SHA, the branch tip when evaluated, or a commit recorded on the item |
| C5 | main:969 "changes nothing" offline vs PR1:1086 per-item resume | scope 969 to "network unavailable before any write", or reword it |

## D. Also needed for the M3 pieces

- **Operation journal (PR1:1075):** operation id, expected predecessor revision, atomic replace, commit
  record, then index update; roll forward or mark a conflict on restart. Open: where it lives (inside
  `oplog/<client>.jsonl`, which main:510 defines without an operation id or hash, or local under `.cache/`),
  and whether it covers multi-file operations (4.15 requires an intent record for those).
- **Counter ids across worktrees:** SPEC keeps "max+1 across all branches/worktrees with a file lock"
  (main:486). The current code takes the lock in `.issuno/.cache/locks` of the current checkout and sees only
  that checkout's files, so two linked worktrees issue the same counter id today (reproduced: after
  `git worktree add`, `issuno new` in each worktree returned `is-2` in both). That is a per-checkout
  lock, not a reservation. Open: the reservation scope (Git common directory only, per A1(a), or also
  remote branches) and what a clone does (PR #1 implies clones can collide; it does not say so).
- **Index location:** the index sits in each worktree (`.issuno/.cache/index.db`); both texts put a shared
  index in the Git common directory, keyed by checkout/ref (PR1:1074). M3 moves it or records a decision.

## Proposed M3 order once these are settled

Small PRs, each accepted on disposable Git repositories (two linked worktrees, several processes, crash
injection):

1. Operation journal and recovery after interruption (needs D, A4).
2. Reads across branches and linked worktrees; counter id reservation in the agreed scope (needs D, A1).
3. Merge driver with tests for independent edits and an explicit conflict (needs B1–B4).
4. Claim, lease and heartbeat with an exclusivity race and lease expiry (needs A1–A4).
