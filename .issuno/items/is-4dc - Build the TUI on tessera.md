---
id: is-4dc
title: Build the TUI on tessera
type: task
status: backlog
priority: P1
tag: tui
parent: is-lv6
created: 2026-12-13T14:38:45Z
updated: 2026-12-13T14:38:45Z
---

<!-- issuno:description -->
The TUI (SPEC 4.12) uses pyrlyn/tessera for layout, widgets, focus, input and redraw; no other terminal UI library. See D14 in docs/decisions-pending.md.
<!-- /issuno:description -->

<!-- issuno:ac -->
- [ ] #1 issuno-tui depends on tessera as a Maven artifact pinned to a release version
- [ ] #2 Overview, Board, List, Detail and Graph screens render through tessera on macOS and Linux
- [ ] #3 Windows behaviour follows the D14 decision
<!-- /issuno:ac -->
