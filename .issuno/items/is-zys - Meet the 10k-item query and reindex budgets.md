---
id: is-zys
title: Meet the 10k-item query and reindex budgets
type: task
status: review
priority: P2
parent: is-foy
labels: [performance]
created: 2026-12-13T13:57:19Z
updated: 2026-12-13T20:12:10Z
field_updated_at: {section:notes: 2026-12-13T20:12:10Z, status: 2026-12-13T20:12:10Z}
---

<!-- issuno:description -->
Measured in docs/decisions-pending.md D9: ready 278 ms and list 636 ms at 10k items; cold reindex 10.5 s.
<!-- /issuno:description -->

<!-- issuno:notes -->
- 2026-12-13T20:12:10Z agent:claude — 10k on macOS arm64: list --json p50 157 ms, ready 119 ms, cold reindex 2.3 s (was 646 ms, 448 ms, 14.5 s); see docs/decisions-pending.md D9. Linux, Windows and a CI benchmark job remain.
<!-- /issuno:notes -->
