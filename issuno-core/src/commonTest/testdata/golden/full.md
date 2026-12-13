---
id: is-a1b2
title: Add login form
type: task
status: in_progress
priority: P1
tag: main
parent: is-9f3c
milestone: m-alpha
assignees: [agent:claude, alice]
labels: [auth, frontend]
deps:
  - {type: blocks, id: is-77d0}
  - {type: conflicts-with, id: is-c41e}
references: [src/ui/LoginForm.kt]
modified_files: [src/ui/LoginForm.kt, src/ui/Theme.kt]
arch: [component:web-ui.login]
complexity: {score: 6, subtasks: 4}
parallel: true
github: {number: 142, url: https://github.com/pyrlyn/issuno/issues/142, synced: sha256:00ff}
lease: {by: agent:claude-7, until: 2026-12-13T12:00:00Z, heartbeat: 2026-12-13T11:40:00Z}
x-custom: "true"
x-nested:
  inner: {a: 1}
created: 2026-12-13T10:00:00Z
updated: 2026-12-13T11:40:00Z
field_updated_at: {assignees: 2026-12-13T10:30:00Z, status: 2026-12-13T11:00:00Z}
---

Free text the user wrote above the sections is kept.

<!-- issuno:description -->
Login form with email and password.
<!-- /issuno:description -->

<!-- issuno:ac -->
- [x] #1 Email and password fields
- [ ] #2 Error on wrong password
<!-- /issuno:ac -->

<!-- issuno:custom-section -->
An unknown section survives.
<!-- /issuno:custom-section -->

<!-- issuno:notes -->
- 2026-12-13T11:00:00Z agent:claude-7 — started, test fails (RED)
<!-- /issuno:notes -->
