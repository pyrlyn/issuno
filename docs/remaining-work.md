---
title: Remaining work
tags:
  - issuno
  - reference
---

# Remaining work

State as of 2026-12-31: Issuno is an alpha (0.0.1-dev) without a release. The file format, index,
dependencies and CLI (M0-M2) and the first slice of the MCP server (M4) are built. CI on `main` is
red only because the macOS job gets no hosted runner; Linux and Windows are green.

The work items in [.issuno/items/](../.issuno/items) are the source of this list; ids are given in
parentheses. The phases are defined in [[SPEC|the specification]], section 6.

## P1: blocks the next phase

- [ ] **Get `main` green again.** Done when a push to `main` ends green with macOS tested, or
  macOS runs apart so that a missing runner does not fail the other platforms. Source:
  [run 52770123068](https://github.com/pyrlyn/issuno/actions/runs/52770123068).
- [ ] **Settle the open decisions** (is-imo, is-e2g, is-b6c, is-foy). They cover claim scope and
  merge policy (D11, D16), the license (D13), the terminal UI library (D14) and the build targets
  (D1). Done when each has an answer in the decision log.
  Source: [[decisions-pending]], [[m3-decisions]].

## P2: planned scope

- [ ] **M3: operation log, merge driver and leases across worktrees** (is-pgl). Done when the
  acceptance cases of SPEC 4.26.1 pass. Depends on D11.
  Source: [[m3-decisions#Proposed M3 order once these are settled]].
- [ ] **Finish M4** (is-a66): `agents install` for Claude Code and Codex, and an audit of MCP
  writes in the operation log. Done when one command previews and writes the configuration for
  both agents. The audit needs M3. Source: [[mcp]], [[decisions-pending]] D19.
- [ ] **M5: terminal UI on tessera** (is-lv6, is-4dc). Done when board, list, detail and graph
  work in the terminal. Depends on a published tessera artifact (D14).
  Source: [[requirements-matrix]].
- [ ] **Performance budgets** (is-zys). Done when a CI benchmark job exists and Linux and Windows
  results are recorded. Source: [[decisions-pending]] D9.
- [ ] **Later phases, in order.** Each is done when its row in SPEC section 6 is accepted: M6 web
  UI (is-dnx), M7 GitHub Issues sync (is-fff), M8 planning and agents (is-rk1), M9 optional
  built-in AI (is-6xf), M10 formulas, gates and memory (is-ned), M11 architecture map (is-27m),
  M12 import from other trackers (is-81j), M13 release 1.0 (is-0qr, needs the license).

## P3: polish

- [ ] **Close the known CLI gaps.** Remove, restore and archive, drafts, `dep fix`, `doctor` and
  shell completion. Done when each exists or is assigned to a phase.
  Source: [[requirements-matrix]].
- [ ] **Settle the four review remarks.** Timestamp ordering, empty notes, cancelled MCP requests
  and `limit` together with `claim`. Done when each is fixed with a test or declined.
  Source: [[2026-12-27-review-notes]].
- [ ] **Bring the tracker and the notes up to date.** The Windows binary already runs in CI
  (is-7d2), PR #1 is merged (is-x7x), the language question is answered in the specification
  (is-wfe), and [[Overview]] still lists the MCP server as planned. Done when the items are closed
  and the notes corrected.

## In progress

- M4 (is-a66) is the only item in progress; M0-M2 (is-foy) and the budgets (is-zys) wait for
  review. There are no open pull requests.
