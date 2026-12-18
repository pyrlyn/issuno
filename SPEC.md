---
title: Issuno specification
tags:
  - issuno
  - spec
---

# Issuno — specification

> A single tool for tasks, planning and agentic development, assembled from the features of five projects: **CCPM**, **Backlog.md**, **Beads**, **Task Master** and **groma.md**. Implemented in **Kotlin/Native**: a single binary with no JVM, a CLI, a TUI, a built‑in web interface, an MCP server and two‑way synchronization with GitHub Issues.

- Repository: `pyrlyn/issuno` (public)
- Document status: draft v0.2, December 13, 2026
- Document language: English; identifiers, commands and file formats in English

---

## 0. Contents

1. Summary: goal, sources, licenses
2. Feature inventory by source (CCPM, Backlog.md, Beads, Task Master, groma.md)
3. UI inventory by source, with screenshots
4. Issuno unified design
   - 4.1 Principles
   - 4.2 Data model
   - 4.3 On‑disk format
   - 4.4 Identifiers, statuses, dependencies
   - 4.5 Storage, index, merging, branches
   - 4.6 CLI
   - 4.7 MCP server
   - 4.8 Synchronization with GitHub Issues and other trackers
   - 4.9 AI layer (optional)
   - 4.10 Agent workflows
   - 4.11 Architecture map (C4) and its link to tasks
   - 4.12 Unified UI: TUI and web
   - 4.13 Reconciling conflicting decisions
   - 4.14 Kotlin/Native architecture
   - 4.15 Non-functional requirements
   - 4.16 Security and threat model
   - 4.17 Configuration reference and precedence
   - 4.18 Format conventions and schema versioning
   - 4.19 Errors and exit codes
   - 4.20 Logging and observability
   - 4.21 Offline behavior and degraded modes
   - 4.22 Testing strategy
   - 4.23 Accessibility
   - 4.24 Language policy
   - 4.25 Packaging, distribution and CI
   - 4.26 Operational contracts and acceptance scenarios
5. Licenses and clean‑room implementation plan
6. Implementation phases
7. Open questions
8. Reference links
9. Rule for agents: keep improving this specification
10. Glossary

---

## 1. Summary

### 1.1 Goal

Issuno combines five approaches into one product where everything works together:

- **CCPM** provides the "PRD → epic → tasks → GitHub Issues → parallel agents in worktrees" process.
- **Backlog.md** provides tasks as Markdown files in git, a kanban board in the terminal and the browser, documents, decisions (ADRs), milestones and statistics.
- **Beads** provides a task graph with rich dependencies, `ready`/task claiming by agents, conflict‑free hash identifiers, workflow molecules and formulas, and memory and compaction for agents.
- **Task Master** provides AI parsing of PRDs, decomposition of tasks into subtasks, complexity analysis, research, tag contexts, a "next task" algorithm, a TDD autopilot and a large MCP server.
- **groma.md** provides a deterministic C4 architecture map in Markdown and an isometric visualization that shows which tasks touch which components.

The result: one `issuno` binary, one `.issuno/` folder in the repository, one data set seen by the CLI, the TUI, the web UI, the MCP server and the GitHub synchronization.

### 1.2 Sources and licenses

| Source | What it is | Stack | License | Link |
|---|---|---|---|---|
| CCPM | PM process for Claude Code: PRDs, epics, GitHub Issues, parallel agents | Bash, Markdown, Agent Skill | MIT, © 2025 Ran Aroussi | https://github.com/automazeio/ccpm |
| Backlog.md | Tasks as Markdown in git, TUI and web kanban | TypeScript, Bun, React 19 | MIT, © 2025 Backlog.md (author Alex Gavrilescu) | https://github.com/MrLesk/Backlog.md |
| Beads (`bd`) | Task graph and memory for agents | Go, embedded Dolt | MIT, © 2025 Beads Contributors | https://github.com/steveyegge/beads |
| Task Master | AI task management from PRDs, MCP | Node.js | **MIT + Commons Clause** (not plain MIT; a source-available license with a no-sell condition), © 2025 Eyal Toledano, Ralph Khreish | https://github.com/eyaltoledano/claude-task-master |
| groma.md | Deterministic C4 architecture map in Markdown | TypeScript, Bun | MIT, © 2026 Alex Gavrilescu | https://github.com/MrLesk/groma.md |

Licensing note: Task Master is the only source that is not plain MIT. Its license adds the Commons Clause condition, which removes the right to "Sell" the software (including hosting or support services whose value comes substantially from it); the Commons Clause is not an OSI-approved open source license. Issuno therefore uses **no Task Master code, prompts, rule files, schemas, texts or assets**, and reimplements only publicly documented behavior from scratch. See section 5.1.

groma.md live demo: https://mrlesk.github.io/groma.md/architecture/auto/?view=iso&hide=

Versions examined during the review: CCPM main `0bcfabb` and branch `v1`; Backlog.md HEAD `96a740f` (1.57.4) and tag `v1.57.4`; Beads HEAD as of December 13, 2026; Task Master 0.43.1; groma.md HEAD `f021263` (0.8.0).

### 1.3 How groma.md relates to the others

groma.md is written by the same author as Backlog.md. It is not a task tracker but an architecture map: scanners read the source code and build a C4 model (actors, external systems, systems, containers, components, relationships, streams), which is stored as Markdown in `groma/`. Through the `WorkSourcePlugin` plugin, groma reads Backlog.md tasks (via its CLI) and matches them to map elements using the `modified_files` and `references` fields. On the map, a task appears as a pin with a progress ring for its acceptance criteria. In Issuno this link becomes built‑in: tasks and architecture live in the same storage, and the "Map" screen shows the work directly on the components.

---

## 2. Feature inventory by source

The paths below are relative to the root of the corresponding repository.

### 2.1 CCPM

CCPM comes in two forms. The `v1` branch is a set of `/pm:*` commands for Claude Code. The current `main` (v2) is an Agent Skill (`skill/ccpm/SKILL.md`) with reference guides and bash scripts. The features are the same in meaning and differ only in form.

| Feature | How it works | Where in the code |
|---|---|---|
| Initialization | Checks `gh`, installs the `gh-sub-issue` extension, creates `.claude/prds`, `.claude/epics` and rules, checks the git remote | `v1: commands/pm/init.md`, `scripts/pm/init.sh`; `main: skill/ccpm/references/scripts/init.sh` |
| PRD: creation and editing | The agent runs a "brainstorming" session and writes `.claude/prds/<name>.md` with frontmatter `name, description, status (backlog/in-progress/complete), created` | `v1: commands/pm/prd-new.md`, `prd-edit.md`; `main: references/plan.md` |
| PRD: list and status | A script reads the frontmatter of all PRDs and groups them by status | `scripts/prd-list.sh`, `prd-status.sh` |
| PRD → epic | The agent turns a PRD into a technical epic `.claude/epics/<name>/epic.md` (architectural decisions, approach, task categories, `progress: 0%`, `prd:` link) | `v1: prd-parse.md`; `main: references/plan.md` |
| Epic decomposition | Creates task files `001.md, 002.md…` with frontmatter `name, status, created, updated, github, depends_on, parallel, conflicts_with`, acceptance criteria and an estimate | `v1: epic-decompose.md`; `main: references/plan.md` |
| Syncing an epic to GitHub | Creates the epic issue (labels `epic`, `epic:<name>`), tasks as sub‑issues via `gh sub-issue` (or regular issues with a link), then **renames** `001.md` to `<issue number>.md`, rewrites `depends_on`, writes `github-mapping.md` | `v1: epic-sync.md`; `main: references/sync.md` |
| Oneshot | Decomposition and sync in a single command | `v1: epic-oneshot.md` |
| Stream analysis (streams) | For a task, writes `<N>-analysis.md`: independent work streams, the files of each stream, dependencies between streams, a parallelism estimate | `v1: issue-analyze.md`; `main: references/execute.md` |
| Starting a task | Reads the analysis and launches parallel agents per stream; each writes `updates/<N>/stream-X.md` and commits with the prefix `Issue #N:` | `v1: issue-start.md`; `agents/parallel-worker.md` |
| Starting an epic | Creates a worktree `../epic-<name>` on the branch `epic/<name>`, launches agents on all ready tasks, tracks dependencies | `v1: epic-start.md`, `epic-start-worktree.md`; `main: references/execute.md` |
| Merging an epic | Checks that everything is closed, merges `epic/<name>` into main, removes the worktree, closes issues, archives the epic | `v1: epic-merge.md` |
| Progress in GitHub | Progress comment templates: done, in progress, technical notes, criteria; syncs `updates/<N>/progress.md` into an issue comment | `v1: issue-sync.md`; `main: references/track.md` |
| Two‑way sync | Compares local files and issues; on divergence, asks whether to keep the local version, the GitHub version, or merge them | `v1: sync.md`; `main: references/sync.md` |
| Import | Pulls existing issues into the local structure of epics and tasks | `v1: import.md` |
| Closing and reopening | Closes a task locally and in GitHub, recalculates epic progress; reopening restores the status | `v1: issue-close.md`, `issue-reopen.md`, `epic-close.md` |
| Epic refresh | Recalculates the completion percentage and task checkboxes in the epic issue | `v1: epic-refresh.md` |
| Reports | `status`, `standup` (yesterday/today/blockers), `next` (ready tasks with no open dependencies), `blocked`, `in-progress`, `search`, `epic-list/show/status`, `issue-show/status` | `scripts/*.sh` in both branches |
| Validation and cleanup | `validate` looks for broken links, orphans, dependency cycles; `clean` archives completed work | `validate.sh`, `v1: clean.md` |
| Project context | `context:create/update/prime`: `.claude/context/*.md` files (overview, stack, structure, style, progress) for quickly "priming" new agents | `v1: commands/context/*` |
| Testing | `testing:prime/run` via the `test-runner` agent, which writes logs and analyzes failures | `v1: commands/testing/*`, `agents/test-runner.md` |
| Helper agents | `code-analyzer` (bug hunting along the call chain), `file-analyzer` (log compression), `test-runner`, `parallel-worker` — to save the main agent's context | `v1: agents/*.md` |
| Neon DB branches | Optional: creates a Neon Postgres branch per epic or task | `main: references/scripts/neon-branch.sh` |
| Bug follow‑ups | After a task is closed, a bug found is created as a linked issue with a link to the original task | `main: references/track.md` |
| Rules | A set of rules: date format, frontmatter, GitHub operations, worktrees, agent coordination, standards | `v1: rules/*.md` |
| State isolation for parallel streams | A worktree isolates source edits, not shared application data; concurrent streams can still require separate runtime state | [Execution guide and README](https://github.com/automazeio/ccpm/tree/0bcfabb516913b6d484f20a8c9e449fae8e0c0ee) |

Known CCPM inconsistencies that Issuno does not carry over: different status vocabularies in v1 and v2; the archive is sometimes `archived/` and sometimes `.archived/`; `epic-stop` and `epic-resolve` are mentioned but missing; frontmatter removal via `sed` in v1 breaks on GNU sed; renaming files during sync breaks links and history.

### 2.2 Backlog.md

| Feature | How it works | Where in the code |
|---|---|---|
| Initialization | The `backlog init` wizard: project name, statuses, labels, git hooks, auto‑commit, where to store data (in the repo or separately), instruction files for agents | `src/commands`, `src/web/components/InitializationScreen.tsx` |
| Item as a file | `backlog/tasks/task-<id> - <Title>.md`, YAML frontmatter + body sections with markers | `src/markdown`, `src/file-system` |
| Item fields | `id, title, status, assignee[], reporter, created_date, updated_date, field_updated_at, due_date, labels[], milestone, dependencies[], references[], documentation[], decisions[], modified_files[], parent_task_id, subtasks[], priority (high/medium/low), type, ordinal, onStatusChange` | `src/types` |
| Body sections | Description, Acceptance Criteria (`- [ ] #1 text`, numbered), Definition of Done, Implementation Plan, Implementation Notes, Comments, Final Summary, Questions & Answers; each section sits between HTML markers so that edits are targeted | `src/markdown` |
| Drafts | `backlog/drafts/`, commands `draft create/promote`, item ↔ draft | `src/commands` |
| Subtasks | `parent_task_id` + ids like `task-12.1`; subtask tree | `SubtaskTree.tsx` |
| Documents | `backlog/docs/doc-<id> - <Title>.md`, with a type and nested folders | `DocumentationIndex.tsx` |
| Decisions (ADR) | `backlog/decisions/decision-<id> - <Title>.md`: context, decision, consequences, status (proposed/accepted/rejected/superseded) | `DecisionEditor.tsx`, `DecisionLog.tsx` |
| Milestones | `backlog/milestones/`, progress across the milestone's tasks | `MilestonesPage.tsx` |
| Completed and archive | `backlog/completed/`, `backlog/archive/{tasks,drafts,…}`, a command to clean up old "Done" items | `CleanupModal.tsx` |
| Configuration | `backlog/config.yml`: project_name, statuses, labels, default_status, date_format, auto_commit, bypass_git_hooks, check_active_branches, active_branch_days, remote_operations, zero_padded_ids, default_editor, default_port, auto_open_browser, definition_of_done | `src/core` |
| Conflict‑free IDs | Next id = maximum + 1 across all branches and worktrees (including remote branches), with a file lock; duplicate repair | `DuplicateIdRepairModal.tsx`, `src/git` |
| Cross‑branch reading | Sees tasks from other active branches (within N days), shows where a task was last changed | `TaskBranch.tsx`, `BranchIndexingIndicator.tsx` |
| Per‑field merge | On conflict, takes the newer value for each field based on `field_updated_at` | `src/core` |
| Task claim | `--take-over` reassigns a task already taken by someone else | `src/commands` |
| Auto‑commit and hooks | `auto_commit` commits every change; `onStatusChange` runs a command when the status changes | `src/core` |
| Search | Fuzzy search (Fuse.js) across tasks, documents, decisions; filters by status, priority, labels, assignee | `SearchDialog.tsx`, `src/core` |
| Flow | `task flow`: steps by dependencies, recommended next task, dependency graph | `TaskFlowView.tsx`, `DependencyGraphSection.tsx` |
| Statistics | Project summary, "portfolio archetypes", distributions by status/priority/label, velocity, aging | `Statistics.tsx`, `charts/`, `src/ui/statistics-tui.ts` |
| Workspaces (superproject) | The root project sees child projects and their tasks | `WorkspaceOverview.tsx`, `src/ui/superproject-tui.ts` |
| Agent instructions | A managed block in `AGENTS.md` / `CLAUDE.md` / `GEMINI.md` / Copilot instructions, updated by a command | `src/agent-instructions.ts`, `src/guidelines` |
| Board export | The board to a Markdown file or into the README (between markers) | `src/board.ts`, `src/readme.ts` |
| MCP (up to 1.57.4) | Tools `task_*`, `document_*`, `milestone_*`, `definition_of_done_*`, `get_backlog_instructions`, resources `backlog://…`. **Removed in HEAD** (BACK‑895, 08.12.2026) | tag `v1.57.4: src/mcp` |
| Open in editor | A button opens the task file in `$EDITOR` | `OpenInEditor.tsx` |
| Questions in a task | Open questions with answers and decisions inside the task | `TaskQuestions.tsx`, `QuestionDecision.tsx` |
| i18n | Web UI locales, language switcher | `src/web/i18n`, `LanguageSwitcher.tsx` |
| Autocompletion | Shell autocompletion scripts | `src/completions` |
| Link to groma | An "Architecture" page in the built‑in web UI | `ArchitecturePage.tsx` |
| Workspace flow and selective publication | Task flow is project-scoped and can keep outside-filter prerequisites; static publication can select which content sections to include | [Workspace and static export docs](https://github.com/MrLesk/Backlog.md/blob/de7d4339cd01d35face7174f5ba06bab9ab73e5f/README.md) |

### 2.3 Beads (`bd`)

| Feature | How it works | Where in the code |
|---|---|---|
| Storage | Embedded Dolt database (SQL with git-style versioning) in `.beads/`; export to `issues.jsonl` for reading and backup | `internal/storage`, `internal/doltserver`, `cmd/bd/backup*.go` |
| Identifiers | Project prefix + adaptive base36 hash 3–8 characters long (`bd-a1b2`); the length grows with the number of items, there are no collisions between branches; hierarchy `bd-a1b2.1` | `internal/idgen` |
| Item fields | title, description, design, acceptance_criteria, notes, status, priority 0–4, issue_type, assignee, labels, estimate, external_ref, due, defer_until, close_reason, pinned, metadata | `internal/types` |
| Statuses | A set of statuses with categories (open, in_progress, blocked, deferred, closed, etc.); `close`/`reopen` with a reason | `cmd/bd/close.go` |
| Item types | bug, feature, task, epic, chore, decision, message, molecule, gate and others | `internal/types` |
| Dependency types | `blocks`, `parent-child`, `conditional-blocks`, `waits-for`, `related`, `discovered-from`, `replies-to`, `duplicates`, `supersedes` and others; only blocking ones affect `ready` | `internal/types`, `cmd/bd/dep*.go` |
| `ready` | List of items with no open blocking dependencies, sorted by priority; `ready --claim` atomically takes an item | `cmd/bd/ready*.go`, `claim.go` |
| Claim, lease, heartbeat | Lease with expiry, heartbeat, `reclaim` for stalled ones; claim pools | `claim.go`, `cmd/bd/claim_*` |
| Comments and audit | Comments on an item; event log with field changes | `cmd/bd/comment*.go`, `audit*.go` |
| Molecules and protos | A workflow template (proto) spawns a "molecule", a set of linked items; bonding connects molecules | `internal/molecules` |
| Formulas | TOML/JSON process descriptions with steps and variables, from which molecules are assembled | `internal/formula` |
| Wisps | Ephemeral items that do not enter the permanent history | `internal/molecules` |
| Gates | Gate items: wait for a human, a timer, a GitHub Actions run (`gh:run`) or a PR (`gh:pr`) | `cmd/bd/gate*.go` |
| Swarms, merge slots, convoys | Coordination of multiple agents: a swarm over an epic, a merge queue, linked groups of items | `cmd/bd/swarm*.go` and neighbors |
| Memory and compaction | Old closed items are compressed into a short summary (memory decay) to save agent context | `internal/compact`, `cmd/bd/compact*.go` |
| `remember` / `kv` | Long-term memory and key-value store for agents with provenance | `memoryops`, `internal/memoryapi` |
| Synchronization | `bd dolt push/pull` via `refs/dolt/data` in the same git remote; git hooks | `internal/doltremote`, `internal/hooks` |
| Routing | "Maintainer/contributor" split: where items are written in a fork | `internal/routing` |
| Federation | Linking multiple Beads databases | `FEDERATION-SETUP.md` |
| Agent priming | `bd prime` gives the agent a compressed context; `bd onboard` and setup recipes for many agents (Claude Code, Codex, Junie, etc.) | `cmd/bd/agent_hook.go`, `internal/recipes`, `integrations/` |
| JSON everywhere | About 118 commands, all with `--json` | `cmd/bd/` |
| MCP | Python server (FastMCP) with lazy tool discovery | `integrations/beads-mcp` |
| Tracker adapters | GitHub, GitLab, Jira, Linear, Azure DevOps, Notion: import, export, synchronization | `internal/github`, `gitlab`, `jira`, `linear`, `ado`, `notion`, `internal/tracker` |
| HTTP API | `bd serve` | `internal/httpapi` |
| Graph | `bd graph` in ASCII, DOT and HTML (D3) | `internal/ui` |
| Backups | Auto-backup, export, restore | `cmd/bd/backup*.go` |
| Project-pinned remote capabilities | The HTTP client pins a project, checks server capabilities and revalidates external-dependency policy for claims and closes | [HTTP transport contract](https://github.com/steveyegge/beads/blob/3a6b78c257c07bc19d38c363625e4e68083810e5/README.md) |

Embedded Dolt is not available for Kotlin/Native. Issuno replaces it with files as the source of truth, an operation log (op-log) for merging, and an SQLite index (section 4.5).

### 2.4 Task Master

| Feature | How it works | Where in the code |
|---|---|---|
| Structure | `.taskmaster/tasks/tasks.json` (task lists by tag), `docs/prd.txt`, `reports/task-complexity-report.json`, `config.json`, `state.json` (current tag) | `scripts/modules/task-manager`, `packages/tm-core` |
| Item fields | id, title, description, status (pending/in-progress/done/review/deferred/cancelled), dependencies, priority, details, testStrategy, subtasks (`N.M`), extended metadata | `packages/tm-core` |
| parse-prd | AI reads the PRD and produces N tasks with dependencies, priorities, details and a test strategy; `--research` for web search; `--append` | `mcp-server/src/tools/parse-prd.js`, `scripts/modules/task-manager` |
| add-task / update / update-task / update-subtask | AI creates or rewrites a task from a prompt; `update --from=N` updates all tasks after N when the course changes; update-subtask appends a timestamped log | `tools/add-task.js`, `update*.js` |
| expand / expand-all | AI breaks a task into subtasks, taking the complexity report into account | `tools/expand-task.js`, `expand-all.js` |
| scope-up / scope-down | AI makes a task broader or narrower | `tools/scope-up.js`, `scope-down.js` |
| analyze-complexity | A 1–10 score for each task, a recommended number of subtasks and a ready-made prompt for decomposition; `complexity-report` shows the report | `tools/analyze.js`, `complexity-report.js` |
| research | A query to a research model with the context of tasks and files; the result can be saved into a task | `tools/research.js` |
| list / show / next | Lists with filters; `next` picks a task: all dependencies done, higher priority, lower id | `tools/next-task.js` |
| Statuses and edits | set-status, add/remove/clear subtasks, remove-task, move (including between tags) | `tools/set-task-status.js`, `move-task.js` |
| Dependencies | add/remove, validate (cycles, references to nonexistent tasks), fix (auto-repair) | `scripts/modules/dependency-manager.js` |
| Tags | Separate task lists per context (branch, feature, experiment): add/use/list/rename/copy/delete, auto-tag by git branch | `tools/*-tag.js` |
| generate / sync-readme | Task files in Markdown, export to README | `scripts/modules/sync-readme.js` |
| Models and providers | Roles main / research / fallback; many providers (Anthropic, OpenAI, Google, Perplexity, xAI, OpenRouter, Ollama, Bedrock, Azure, Claude Code CLI, Gemini CLI, Grok CLI, etc.); token and cost tracking | `scripts/modules/ai-services-unified.js`, `supported-models.json`, `config-manager.js` |
| Prompt templates | Versioned templates for each AI command | `scripts/modules/prompt-manager.js`, `src/prompts` |
| Response language | Setting for the generation language | `tools/response-language.js` |
| Editor rules | Rule profiles for about 15 editors (Cursor, Windsurf, VS Code, Roo, Cline, Claude Code, Codex, Zed, Kiro, etc.) | `packages/tm-profiles`, `tools/rules.js` |
| MCP | 44 tools in tiers `core` / `standard` / `all` (environment variable), project root detection, asynchronous operations with status | `mcp-server/src/tools`, `tool-registry.js` |
| start / loop | Launching an agent on a task; the loop "next task → execute → mark done" | `apps/cli` |
| autopilot | TDD state machine: RED (write a failing test) → GREEN (implement) → COMMIT, with checks at each step | `packages/tm-core` |
| Hamster (cloud) | Optional synchronization with a cloud briefs service | `packages/tm-core` |
| VS Code extension | Kanban, task details, editing, AI actions in the sidebar | `apps/extension` |
| Cross-context moves and model roles | Moving work between tag contexts can involve prerequisites; main, research and fallback models have separate roles and configuration | [Task workflow and models](https://github.com/eyaltoledano/claude-task-master/blob/c0c98d367c55296bfe69e65680625b6db437af02/README.md) |

The license is MIT + Commons Clause: the Commons Clause forbids selling Task Master, and its `docs/licensing.md` also lists building competing products based on its code as not allowed. Therefore Issuno takes only the **ideas** of the features, as publicly documented, and writes everything from scratch, without copying code, prompts, rule files, config schemas or assets (sections 1.2 and 5.1).

### 2.5 groma.md

| Feature | How it works | Where in the code |
|---|---|---|
| C4 model | Actors, external systems, systems, containers, components; relationships "source → action → destination"; flows; groups; drafts and "ghosts"; virtual components | `src/architecture-model.ts`, `flow-model.ts`, `group-model.ts` |
| Storage | Markdown records of the OKF 0.2 profile in the `groma/` folder; relationships as Markdown tables | `src/okf-profile.ts`, `markdown-emitter.ts`, `relationship-markdown.ts` |
| Deterministic scanners | Scanners per language and framework (TypeScript, JavaScript, React, Vue, Angular, Python, Go, Rust, Java, Kotlin, Scala, C, C++, C#, Swift, Dart, PHP, Ruby, Elixir, R, COBOL, Ada, Mojo, MQL5, NASM); entry points, HTTP relationships, operation bodies | `src/scanner*`, `packages/scanner`, `scan-*.ts`, `http-relationships.ts` |
| Workers | External workers for JVM, C#, Go, Rust | `src/scanner` |
| Scan reconcile | The scan is compared with the model: new things go into drafts, renames are recognized, manual edits are not lost | `scan-reconciler.ts`, `scan-renames.ts` |
| CLI | `init, web, view, scan [--watch], export, draft, add, edit, remove, accept, lint, plugin, scanner, project` | `src/cli.ts`, `write-commands.ts` |
| Lint | Drift check: model versus code | `lint-command.ts`, `lint-drift.ts` |
| Web map | Isometric SVG map at `127.0.0.1:4747`, Iso / 2D / Layers views, tag filter, hierarchy, details | `src/viewers`, `view-host.ts` |
| TUI | Map in the terminal built on opentui | `src/viewers` |
| Time machine | Selecting a git revision, comparing two revisions | `src/history` |
| Themes | Light and dark themes, color sets | `src/themes`, `colors.ts` |
| Static export | The map as a static site (this is how the live demo is made) | `export` |
| Plugins | Plugin packages, plugin settings, `WorkSourcePlugin` | `src/plugins`, `packages/work-source` |
| Link to tasks | The Backlog adapter reads tasks via the Backlog.md CLI and watches for changes without reading the storage files; tasks are attached to elements by `modified_files` and `references`; on the map, a task pin with a progress ring for acceptance criteria | `plugins/`, `src/work` |
| Agent instructions | A block of instructions for agents in the repository | `src/agent-instructions.ts` |
| MCP | None | — |
| Historical and scoped map snapshots | A read-only export can represent the working tree, a revision, a comparison or a filtered slice; a historical view can open source at its revision | [Map history and publication](https://github.com/MrLesk/groma.md/blob/565683884bb6ff536783c802c80a4fc7554c0bd1/README.md) |

---

## 3. UI inventory by source

The screenshots are in `agent-tasks-research/` (in the Issuno repository they can be placed in `docs/research/screenshots/`). The paths below are relative to that folder. The live groma.md screenshots were taken in a cloud browser on 13.12.2026 from the public demo; the projects were not installed or run locally.

### 3.1 CCPM — no UI; the interface is GitHub and the agent chat

| Screen | What is on it | How it is built | Screenshot |
|---|---|---|---|
| Epic GitHub Issues | Epic issue with task checkboxes, labels `epic`, `epic:<name>`, sub‑issues, agent progress comments | Native GitHub via `gh` | `ccpm/ccpm-screenshot.webp` |
| Terminal reports | `status`, `standup`, `next`, `blocked`: text lists with emoji markers | bash scripts, `echo` | — |

Takeaway for Issuno: GitHub remains the "storefront" for people outside the repository, so synchronization must format issues nicely (checklists, progress, labels).

### 3.2 Backlog.md — TUI and web

**TUI** (`src/ui`, the neo‑neo‑bblessed library). A top navigation bar of 9 tabs: Overview, Kanban, Tasks, Milestones, Drafts, Docs, Decisions (ADRs), Statistics, Settings; the tabs have counter badges; Tab/Shift‑Tab switch between them.

| TUI screen | What is on it | Screenshot |
|---|---|---|
| Kanban | Columns by status, cards with id, title, assignee, labels, priority; a filter bar at the top (search, status, priority, labels); moving cards with the keyboard | `backlog/tui-v1.40-kanban-with-filter-bar.png`, `backlog/tui-kanban-board-legacy-3col.jpg`, `backlog/tui-board-demo-v1.40.gif` |
| Item popup on the board | The full item over the board: fields, description, criteria with checkboxes, plan, notes | `backlog/tui-v1.40-kanban-task-popup.png`, `backlog/tui-legacy-kanban-task-popup.png` |
| Tasks (list + detail) | Item list on the left with status and priority icons, Markdown view of the selected item on the right; search | `backlog/tui-v1.40-task-list-detail-split.png`, `backlog/tui-legacy-task-list-detail.png` |
| Filter popup | Status selection with checkboxes | `backlog/tui-v1.40-status-filter-picker-popup.png` |
| Overview | Summary: item counts by status, upcoming milestones, recent changes, superproject | `src/ui/views/overview-view.ts` |
| Milestones, Drafts, Docs, Decisions | Lists with a viewer, creation, draft promotion | `src/ui/views/*.ts` |
| Statistics | Charts in the terminal: distributions, progress, aging | `src/ui/statistics-tui.ts` |
| Settings | Editing `config.yml` | `src/ui/views/settings-view.ts` |
| Components | Action bar with key hints, help popup, splash, confirm, text input, item composer, item stream, questions, link to architecture | `src/ui/components/*.ts` |

**Web** (`backlog browser`, React 19, `127.0.0.1:6420`, REST + WebSocket for live updates). Side navigation, routes: `/` (overview), `board`, `tasks`, `flow`, `drafts`, `milestones`, `documentation`, `decisions`, `statistics`, `architecture`, `settings`.

| Web screen | What is on it | Screenshot |
|---|---|---|
| Tasks (list) | Item table, "Ready" filter, filter panel (status, priority, labels, assignee, milestone), toolbar, quick actions | `backlog/web-tasks-list-ready-filter-v1.57.jpeg` |
| Board | Kanban with drag‑and‑drop, quick add to a column, search in the sidebar (old design) | `backlog/web-kanban-board-legacy-search-sidebar.jpeg` |
| Item detail | Properties (PropertySelect, ChipInput for labels and assignees), criteria editor with progress, Markdown editor with Mermaid, subtask tree, dependency graph, branch of the latest change, list of changed files with a viewer, questions and decisions, "open in editor" | components `TaskDetails.tsx`, `AcceptanceCriteriaEditor.tsx`, `MarkdownEditor.tsx`, `MermaidMarkdown.tsx`, `DependencyGraphSection.tsx`, `TaskFileViewer.tsx` |
| Flow | Steps by dependency, recommended next task | `TaskFlowView.tsx` |
| Drafts | Draft list, promotion | `DraftsList.tsx` |
| Milestones | Milestones with progress and item rows | `MilestonesPage.tsx`, `MilestoneProgress.tsx` |
| Documentation | Document index and reader | `DocumentationIndex.tsx`, `DocumentationDetail.tsx` |
| Decisions | Decision log, editor, "review drawer" | `DecisionLog.tsx`, `DecisionEditor.tsx`, `DecisionReviewDrawer.tsx` |
| Statistics | Charts and domain cards | `Statistics.tsx`, `charts/`, `DomainRollupCard.tsx` |
| Architecture | groma map inside Backlog | `ArchitecturePage.tsx`; `backlog/groma-architecture-map-light.webp`, `-dark.webp` |
| Workspace | Overview of the superproject and child projects | `WorkspaceOverview.tsx`, `SuperprojectTasksView.tsx` |
| Init | Initialization wizard with advanced settings | `InitializationScreen.tsx` |
| Settings | Project settings | `Settings.tsx` |
| Shared elements | Search dialog (Ctrl K), theme toggle, language switcher, health indicator, branch indexing indicator, duplicate id warning and repair, toasts, empty project | `SearchDialog.tsx`, `ThemeToggle.tsx`, `LanguageSwitcher.tsx`, `HealthIndicator.tsx` |

Demo video: `backlog/backlog-demo-video.mp4`. Logo: `backlog/logo.png`.

### 3.3 Beads — no UI of its own

| Screen | What is on it | Screenshot |
|---|---|---|
| Agent terminal | The agent works with `bd ready`, `bd create`, `bd close`; output with colored statuses and priorities | `beads/agent-using-beads-terminal.jpg` |
| `bd graph` | Dependency graph in ASCII, DOT, or HTML with a D3 scene | `internal/ui` |
| Third-party UIs | Many community interfaces (web kanbans, TUIs) built on `--json` and `bd serve` | links in the Beads README |

Takeaway for Issuno: the dependency graph and "ready to work" items should be a separate first-class screen, and everything visible in the UI must also be available via `--json`.

### 3.4 Task Master — VS Code extension

| Screen | What is on it | Screenshot |
|---|---|---|
| Kanban in VS Code | Columns by status, cards with id, priority (badge), dependencies, subtask count; tag dropdown; polling status | `taskmaster/vscode-kanban-board.png` |
| Item detail | Breadcrumbs, details, test strategy, subtasks with statuses, metadata sidebar (status, priority, dependencies, complexity), AI actions section (expand, update, add subtask with a prompt) | `taskmaster/vscode-task-details.png` |
| Sidebar and config | Sidebar view, model configuration screen | `apps/extension/src/webview/components/SidebarView.tsx`, `ConfigView.tsx` |
| Banner | Marketing banner | `taskmaster/vscode-extension-banner.png` |
| CLI | `list` tables with progress bars, `next` with a "next task" frame, colored statuses, boxes | `scripts/modules/ui.js` |

### 3.5 groma.md — isometric map and TUI

Live demo (captured 13.12.2026):

- `groma/live-iso-map.png` — the Iso view.
- `groma/live-layers-view.png` — the Layers view.

| Element | What is on it (per the live demo) |
|---|---|
| Header | Logo; model name and counters "1 system · 5 containers · 119 components"; revision selector "Current working tree" (time machine); search Ctrl K; "Project review"; zoom Fit / − / 100% / +; Settings, Help, Info |
| Left Hierarchy panel | Sections Actors (Coding agent, Developer with relationship counts), Structure (Groma → containers Browser map (27), Groma application (82), C# worker (4), Go worker (3), Rust worker (3) → components), External systems (Backlog.md, Git, Scanner package registry); legend |
| View switcher | Iso, 2D and Layers tabs (each has its own hotkey, Layers uses F2); "Tags" dropdown filter (Tag focus) |
| Vertical C4 filters | Buttons to show/hide actors, systems, containers, components, relationships |
| Iso scene | Isometric "buildings": systems as platforms, containers as blocks, components as towers; relationship lines; labels |
| Layers scene | Exploded SYSTEM / CONTAINER / COMPONENT planes connected by vertical posts; selecting an element highlights its path |
| Right Details panel | Subtitle "Component · observed" (type and provenance: observed means found by the scanner); title with an icon; "What it does" / "How it's built" tabs; description; group (for example "Project work"); tags (`work`, `core`); Relationships list in the format "Source → action → Destination" with a THIS marker; expandable "Flows through this component" list with actors |
| URL state | `?component=backlog-adapter&view=layers&hide=` — the selected element, view, and hidden layers are stored in the address, so the link can be shared |

Other materials: `groma/web-viewer-iso-map-demo-dark.webp`, `-light.webp` (map from the documentation), `groma/tui-terminal-map*.svg` (map in the terminal), `groma/launcher-terminal.svg` (CLI start screen), `groma/workflow-diagram-*.png` (process diagram), `groma/concept-map-dark.webp`.

Example card from the demo: the **Backlog adapter** component — "Reads and watches Backlog.md tasks through its CLI"; relationships: Backlog adapter → "Reads and watches tasks" → Backlog.md (external system); Terminal session → Backlog adapter; Web host → Backlog adapter.

---

## 4. Unified design of Issuno

### 4.1 Principles

1. **Files are the source of truth.** Everything is stored in readable Markdown/YAML files inside the repository (the approach of Backlog.md, CCPM, groma). They are easy for people to read and review in a PR, and easy for agents to edit.
2. **The index is derived.** The SQLite index (`.issuno/.cache/index.db`, in `.gitignore`) can be rebuilt from the files at any moment. It exists for speed, search, the graph and `ready`, but stores nothing unique.
3. **Painless merging.** Hash identifiers (Beads) or a counter with reservation (Backlog.md), as configured; field-level merges and an operation log for conflict resolution (replacing Dolt from Beads). Timestamp precedence and the exact worktree protocol remain open in [[m3-decisions|D11]].
4. **One binary.** Kotlin/Native: `issuno` contains the CLI, the TUI, a web server with embedded static assets, an MCP server and synchronization. No JVM, Node, Python, Bun or Go required.
5. **Agents and people are equal.** Every UI action is available in the CLI with `--json`/`--plain` and in MCP. Every CLI action is visible in the UI in real time.
6. **AI is optional.** Everything works without keys: the agent (Claude Code, Codex, etc.) does the thinking itself, while Issuno stores and validates. With keys, built-in AI commands in the style of Task Master are enabled.
7. **GitHub is a showcase and a channel.** Two-way synchronization with GitHub Issues, but local files are never renamed and never lose their history.
8. **Architecture next to tasks.** The C4 map (groma) is part of the same store; tasks are linked to components.
9. **Clean-room implementation.** No code, prompts, rules or assets copied from the sources (section 5).

### 4.2 Data model

All entities are "records" with a common core: `id`, `kind`, `title`, `created`, `updated`, `field_updated_at` (a map of field → time), `author`, `labels[]`, `links[]`, and a Markdown body with sections.

| Entity | Source | Key fields |
|---|---|---|
| **Item** (task) | all | `type` (epic, feature, task, subtask, bug, chore, spike, decision‑task, gate, message), `status`, `priority` (P0–P4, also displayed as high/medium/low), `assignees[]`, `reporter`, `parent`, `milestone`, `tag` (context), `due`, `defer_until`, `estimate`, `complexity` (1–10 + recommendation), `deps[]` (typed), `references[]`, `docs[]`, `decisions[]`, `modified_files[]`, `arch[]` (map elements), `github` (number, url, node_id, sync hash), `external[]` (Jira, Linear, etc.), `lease` (who took it, until when, heartbeat), `parallel`, `conflicts_with[]`, `streams[]`, `worktree`, `branch`, `close_reason`, `pinned`, `ordinal`, `on_status_change` |
| Item body sections | Backlog.md, Task Master, CCPM | Description, Acceptance Criteria (numbered checkboxes), Definition of Done, Plan, Details, Test Strategy, Notes (timestamped log), Questions & Answers, Final Summary |
| **PRD** | CCPM, Task Master | `status` (draft, approved, in‑progress, done), `epics[]`, body holds the requirements; the source for parse‑prd |
| **Doc** | Backlog.md | `type`, folder, body |
| **Decision** (ADR) | Backlog.md, Beads | `status` (proposed, accepted, rejected, superseded), `supersedes`, context/decision/consequences |
| **Milestone** | Backlog.md | `due`, `description`, progress is computed |
| **Draft** | Backlog.md | The same Item in the `drafts/` folder; does not take part in `ready` |
| **Tag** (context) | Task Master | A named slice of tasks (branch, feature, experiment); a task belongs to one tag, `main` by default; auto-tag by branch |
| **Comment** | Beads, CCPM, Backlog.md | `item`, `author`, `time`, body; synchronized with GitHub comments |
| **Event** | Beads | Log: who changed what and when (field, old value, new value); the basis of history and the op-log |
| **Formula** | Beads | A process template in YAML/TOML: steps, variables, dependencies, gates |
| **Molecule** | Beads | An instance of a formula: a set of Items linked by a shared `molecule` id; `wisp: true` for ephemeral ones |
| **Gate** | Beads | An Item of type gate with a condition: `human`, `timer:<time>`, `gh:run:<workflow>`, `gh:pr:<number>`, `item:<id>` |
| **Stream** | CCPM | A stream of work within a task: files, agent, status, log |
| **Memory / KV** | Beads | Agent memory entries with provenance; summaries of compacted tasks |
| **Arch element** | groma | actor, external, system, container, component, flow, group; `origin` (observed, authored, draft, ghost, virtual), `source_refs[]`, `tags[]`, relationships |
| **Relationship** | groma | `source`, `action`, `destination`, `protocol`, `origin` |
| **Report** | Task Master | Complexity report, statistics, standup — derived, stored in `.issuno/reports/` |

#### Dependency types

A union of Beads and the others; the `deps` field in the frontmatter is a list of `{type, id}` or the short form `blocks: [..]`.

| Type | Blocks `ready` | Meaning |
|---|---|---|
| `blocks` | yes | Classic dependency (CCPM `depends_on`, Backlog `dependencies`, Task Master `dependencies`) |
| `parent-child` | for the parent: closes after its children | Hierarchy epic → task → subtask |
| `conditional-blocks` | yes, while the condition is true | Conditional block (for example, "if option A is chosen") |
| `waits-for` | yes | Waiting for an external event or a gate |
| `conflicts-with` | no, but forbids a parallel claim | CCPM `conflicts_with`: the tasks touch the same files |
| `related` | no | Link |
| `discovered-from` | no | The task was found while working on another one (Beads) |
| `replies-to` | no | Reply/discussion |
| `duplicates` | no | Duplicate; references the original when closed |
| `supersedes` | no | Replaces another task or decision |
| `follow-up` | no | Follow-up bug after closing (CCPM) |

### 4.3 On-disk format

```
.issuno/
  config.yml              # project, statuses, labels, id_mode, sync, ai, ui, hooks (committed; section 4.17)
  config.local.yml        # personal overrides, never committed (in .gitignore)
  prompts/                # optional overrides of the built-in AI prompt texts (section 4.9)
  items/                  # tasks (all tags), one file per task
    is-a1b2 - Add login form.md
    is-a1b2.1 - Validate email.md
  drafts/
  prds/
    auth-v2.md
  docs/
  decisions/
  milestones/
  formulas/               # process templates
  memory/                 # agent memory, compaction summaries
  arch/                   # C4 map (OKF profile, semantically compatible with groma)
    systems/ containers/ components/ actors/ externals/ flows/ groups/
    relationships.md
  context/                # priming: overview, stack, structure, style, progress (CCPM)
  streams/<item-id>/      # stream analysis and logs (CCPM updates/)
  reports/                # complexity.json, stats, standup (derived)
  archive/                # completed and deleted
  oplog/                  # operation log, one file per client: <client-id>.jsonl
  .cache/                 # index.db, locks, sync cache (in .gitignore)
AGENTS.md / CLAUDE.md     # managed instruction block (between markers)
```

Example task file:

```markdown
---
id: is-a1b2
title: Add login form
type: task
status: in_progress
priority: P1
tag: main
parent: is-9f3c
milestone: m-alpha
assignees: [alice, agent:claude]
labels: [frontend, auth]
deps:
  - {type: blocks, id: is-77d0}
  - {type: conflicts-with, id: is-c41e}
references: [src/ui/LoginForm.kt]
modified_files: [src/ui/LoginForm.kt, src/ui/Theme.kt]
arch: [component:web-ui.login]
complexity: {score: 6, subtasks: 4}
parallel: true
github: {number: 142, url: "https://github.com/pyrlyn/issuno/issues/142", synced: "sha256:…"}
lease: {by: agent:claude-7, until: 2026-12-13T12:00:00Z, heartbeat: 2026-12-13T11:40:00Z}
created: 2026-12-13T10:00:00Z
updated: 2026-12-13T11:40:00Z
field_updated_at: {status: 2026-12-13T11:00:00Z, assignees: 2026-12-13T10:30:00Z}
---

<!-- issuno:description -->
Login form with email and password.
<!-- /issuno:description -->

<!-- issuno:ac -->
- [x] #1 Email and password fields
- [ ] #2 Error on wrong password
<!-- /issuno:ac -->

<!-- issuno:plan -->
1. Form component  2. Validation  3. Test
<!-- /issuno:plan -->

<!-- issuno:test-strategy -->
UI test for a wrong password.
<!-- /issuno:test-strategy -->

<!-- issuno:notes -->
- 2026-12-13T11:00Z agent:claude-7 — started, test fails (RED)
<!-- /issuno:notes -->
```

Format rules:

- File name: `<id> - <Title>.md`. The title in the file name is cosmetic; when the title changes, the file is renamed **only locally and only if no synchronization happened in the same commit**; the id never changes. The GitHub number is stored in a field, and the file is **not renamed** by number (a fix over CCPM).
- Body sections sit between `<!-- issuno:<section> -->` markers, so that the CLI and agents can change one section without touching the rest.
- Unknown frontmatter fields are preserved as is (forward compatibility).
- `issuno migrate` imports `.claude/epics` (CCPM), `backlog/` (Backlog.md), `.beads/issues.jsonl` (Beads), `.taskmaster/tasks/tasks.json` (Task Master) and `groma/` (groma), preserving the original ids in the `external` field.

### 4.4 Identifiers, statuses, priorities

**Identifiers** (`config.yml: id_mode`):

- `hash` (default): a prefix + an adaptive base36 hash of 3–8 characters computed from (title, time, client-id, random salt); the length grows as the collision probability approaches a threshold (the Beads idea). Does not conflict across branches and agents.
- `counter`: `PREFIX-<n>`, issued as max+1 across all branches/worktrees with a file lock (the Backlog.md idea); `zero_padded_ids` optionally.
- Subtasks: `<parent>.<n>` (Beads, Task Master, Backlog.md).
- References accept any form: `is-a1b2`, `#142` (GitHub number), `a1b2` (short hash), an external id (`BACK-12`, `bd-x9`, `7.2`).

**Statuses** are a configurable list; each status belongs to a category:

| Category | Default | Equivalents |
|---|---|---|
| `backlog` | `backlog` | CCPM backlog, Backlog.md "To Do", TM pending |
| `ready` | computed | Beads ready, CCPM next, TM next |
| `active` | `in_progress` | every "In Progress" |
| `review` | `review` | TM review |
| `blocked` | `blocked` (explicit) + computed | Beads blocked, CCPM blocked |
| `deferred` | `deferred` | Beads/TM deferred, `defer_until` |
| `done` | `done` | Backlog "Done", CCPM closed/completed, TM done |
| `cancelled` | `cancelled` | TM cancelled, Beads closed with a reason |

`ready` is not a status but a computation: category `backlog`, no open blocking dependencies, no active lease, `defer_until` has passed, all gates are open.

**Priorities**: P0–P4 (Beads), mapped to high/medium/low (Backlog.md, Task Master): P0–P1 = high, P2 = medium, P3–P4 = low.

### 4.5 Storage, index, merging, branches

- **Reading**: on startup the files are scanned and the SQLite index is updated incrementally by mtime and content hash. `--watch` and the web server watch the file system.
- **Writing**: every change (1) rewrites the file atomically (write to a temporary file and rename), (2) updates `field_updated_at`, (3) appends a line to `oplog/<client-id>.jsonl`: `{ts, client, op, id, field, from, to}`, (4) with `auto_commit`, makes a git commit with the message `issuno: <op> <id> <title>`.
- **Merging (M3)**: register `issuno merge-driver` for `.issuno/**/*.md`. Preserve non-overlapping changes and report unresolved conflicts without dropping either side. Same-field precedence, dependency and criteria conflicts, list deletions and the conflict representation are open: see [[m3-decisions#B. Merge driver|D11, B1–B4]]. The proposal and its acceptance cases are in section 4.26.1.
- **Across branches** (Backlog.md): `issuno` reads tasks from active branches (`git ls-tree`, without checkout), shows where a task was last changed, and takes those ids into account when issuing new ones.
- **Worktree (M3)**: indexed task content for one checkout/ref must not overwrite another checkout/ref's content. Shared index placement, claim scope and independent-clone behavior remain open in [[m3-decisions#A. Claim scope|D11, A1–A4]]. A shared remote URL alone does not establish an exclusive claim.
- **Locks**: local task mutations must protect counter ID allocation against concurrent writers in one checkout. The scope of cross-worktree reservations and the lease store are separate M3 decisions (D11 A2, A4 and D); do not promise exclusivity across checkouts before the claim protocol is verified.
- **Backup and export**: `issuno export --format jsonl|json|md|csv`, `issuno backup` to an archive.
- **Compaction** (Beads): `issuno compact --older-than 90d` moves closed tasks to `archive/` and writes a short summary to `memory/`; the summary is visible to agents in `prime`.

### 4.6 CLI

A single binary `issuno` (short alias `is`). Common flags: `--json` (machine output, stable schema), `--plain` (plain text for agents, no color or borders), `--watch` (redraw on changes), `--tag <t>`, `--root <path>`, `--quiet`, `--yes`. Exit codes: 0/1/2 (ok/error/nothing to do), extended in section 4.19. Shell completion for bash, zsh, fish, PowerShell.

| Group | Commands | Source of the idea |
|---|---|---|
| Project | `init` (wizard or flags), `migrate --from ccpm\|backlog\|beads\|taskmaster\|groma`, `config get/set/list`, `doctor` (checks gh, git, the index, duplicate ids), `upgrade-format` | all |
| Items | `new` (`create`), `edit <id> [--field v] [--section s --append\|--set]`, `show`, `list` (filters `--status --type --label --assignee --milestone --tag --parent --ready --blocked --mine --sort`), `move <id> --status`, `close [--reason]`, `reopen`, `rm` (to the archive), `restore`, `archive --done-older-than`, `take` / `take-over` | Backlog, Beads, TM |
| Subtasks | `sub add/rm/clear/promote` | TM, Backlog |
| Criteria | `ac add/check/uncheck/rm` | Backlog |
| Comments and notes | `comment <id> "..."`, `note <id> "..."` (timestamped log) | Beads, TM |
| Dependencies | `dep add <id> --blocks <id>` (any type), `dep rm`, `dep tree`, `dep validate`, `dep fix`, `graph [--format ascii\|dot\|html\|mermaid]` | Beads, TM |
| Readiness and claim | `ready [--claim] [--agent a]`, `next` (the single best task, with an explanation), `blocked`, `lease renew/release`, `heartbeat`, `reclaim --stale 30m` | Beads, CCPM, TM |
| Drafts | `draft new/list/promote/demote` | Backlog |
| PRDs and epics | `prd new/edit/list/status`, `prd parse <prd> [--ai] [--num N]` (without AI, creates an epic skeleton for the agent), `epic new/show/status/refresh/close/merge` | CCPM, TM |
| Decomposition | `decompose <epic\|item> [--ai] [--num N]`, `expand <id> [--ai] [--research]`, `expand --all`, `scope up\|down <id>` | CCPM, TM |
| Complexity | `complexity analyze [--ai] [--threshold 5]`, `complexity report` | TM |
| Research | `research "<question>" [--items ids] [--files paths] [--save-to id]` | TM |
| Tags | `tag list/add/use/rename/copy/rm`, `tag auto --from-branch` | TM |
| Documents, decisions, milestones | `doc …`, `decision new/accept/reject/supersede/list`, `milestone new/list/show/close` | Backlog |
| Formulas and molecules | `formula list/show/new`, `pour <formula> [--var k=v]` (create a molecule), `wisp <formula>`, `bond <mol> <mol>`, `gate new --human\|--timer\|--gh-run\|--gh-pr`, `gate open/check` | Beads |
| Agent work | `analyze <id>` (streams), `start <id> [--worktree] [--streams]`, `epic start <epic>` (worktree `../epic-<name>`, branch `epic/<name>`), `loop [--max N]`, `autopilot <id>` (TDD), `swarm <epic> --agents N`, `merge-slot acquire/release` | CCPM, TM, Beads |
| Context and memory | `prime [--for agent]`, `onboard`, `context create/update/show`, `remember "<fact>"`, `kv get/set`, `compact` | CCPM, Beads |
| Tests | `test prime`, `test run [--item id]` (runs the test command from the config, parses the output, adds a note to the item) | CCPM |
| Synchronization | `sync [github\|gitlab\|jira\|linear\|ado\|notion] [--push\|--pull\|--dry-run]`, `sync status`, `sync resolve <id> --take local\|remote\|merge`, `import github --repo o/r [--label]` | CCPM, Beads |
| Reports | `status`, `standup [--since 24h]`, `stats`, `board [--export md\|readme]`, `search "<text>"`, `history <id>`, `validate`, `clean` | CCPM, Backlog |
| Architecture | `arch scan [--watch]`, `arch lint`, `arch add/edit/rm/accept`, `arch draft list`, `arch link <item> <element>`, `arch export --static <dir>`, `arch compare <rev1> <rev2>` | groma |
| Interfaces | `tui` (the default when run without arguments in a TTY), `web [--port 6420] [--open]`, `mcp [--tier core\|standard\|all] [--transport stdio\|http]`, `serve` (REST API without a UI) | Backlog, groma, TM, Beads |
| For agents | `agents install [claude\|codex\|cursor\|windsurf\|zed\|gemini\|copilot\|junie\|…]` (managed instruction block, MCP config, hooks), `agents rules list/add/rm` | Backlog, TM, Beads |
| AI | `ai models [--set main\|research\|fallback]`, `ai usage` (tokens and cost) | TM |

### 4.7 MCP server

Backlog.md removed its MCP in its latest version, groma does not have one, and Beads has one written in Python. Issuno brings MCP back as a first-class interface built into the binary.

- **Transports**: stdio (the default) and Streamable HTTP (under `issuno web`, at `/mcp`).
- **Project root**: an explicit `projectRoot` parameter on every tool, then `roots` from the client, then an environment variable, then a search for `.issuno/` upward from the cwd (an idea from Task Master).
- **Tiers** (an idea from Task Master) and **lazy discovery** (an idea from Beads): `core` (~10 tools), `standard` (~25), `all` (~60); plus the meta-tool `issuno_discover`, which describes the rest on request so as not to clutter the context.
- **Resources**: `issuno://guide` (how to work with Issuno — a generated guide, analogous to `get_backlog_instructions` and `bd prime`), `issuno://items/{id}`, `issuno://board`, `issuno://ready`, `issuno://prd/{name}`, `issuno://docs/{id}`, `issuno://decisions/{id}`, `issuno://arch/{element}`, `issuno://context`.
- **MCP prompts**: `plan-from-prd`, `decompose-epic`, `analyze-streams`, `standup`, `review-item` — Issuno's own texts.

| Tier | Tools |
|---|---|
| core | `item_list`, `item_show`, `item_create`, `item_update` (fields and sections), `item_move`, `ready` (with `claim`), `next`, `comment_add`, `ac_check`, `search` |
| standard | + `sub_add/rm`, `dep_add/rm/validate`, `prd_get/create`, `epic_status`, `decompose_save` (the agent submits the breakdown, Issuno saves it), `complexity_save`, `lease_renew/release`, `note_add`, `doc_get/create`, `decision_create`, `milestone_list`, `tag_use/list`, `sync_status`, `prime` |
| all | + `formula_pour`, `gate_*`, `swarm_*`, `merge_slot_*`, `stream_*`, `memory_*`, `kv_*`, `compact`, `arch_find/show/link/scan/lint`, `stats`, `history`, `sync_run`, AI tools (`ai_parse_prd`, `ai_expand`, `ai_complexity`, `ai_research`, `ai_scope`) — available only if a provider is set in the config |

Long-running operations (architecture scan, AI, synchronization) return an `operation_id` and a status, like Task Master's asynchronous operations; progress is reported through MCP notifications.

### 4.8 Synchronization with GitHub Issues and other trackers

Implemented with a Ktor client against the GitHub REST API (no dependency on `gh`; if `gh` is installed, the token is taken from `gh auth token`, otherwise from `GITHUB_TOKEN` or the OS credential store).

**Mapping:**

| Issuno | GitHub |
|---|---|
| Item | Issue (number, `node_id` in the `github` field) |
| `parent-child` | Sub-issues (REST `/issues/{n}/sub_issues`); if unavailable — a checklist in the parent and a link in the child |
| `blocks` | Native issue dependencies, if available in the repository's API; otherwise a "Blocked by #N" line in the body between markers |
| `type`, `priority`, `labels`, `epic` | Labels `type:task`, `priority:P1`, `epic:<name>` (CCPM), user labels; when available — Issue Types and Projects v2 fields |
| `status` | open/closed + a `status:<s>` label; `done`/`cancelled` → closed with `state_reason` completed/not_planned |
| `assignees` | Assignees (for people) and an `agent:<name>` label for agents |
| `milestone` | Milestone |
| Comment | Issue comment (with a `<!-- issuno:comment:<id> -->` marker for idempotency) |
| Progress | A progress comment from a template (done / in progress / notes / criteria), updated in place rather than duplicated (an idea from CCPM) |
| Epic | An epic issue with an automatic checklist of its children and a completion percentage |

**Algorithm:**

1. `pull`: reads changes since `since` (ETag and `updated_at`); for each issue it computes a hash of the synchronized state and compares it with `github.synced`.
2. Only the remote side changed → applies it to the file. Only the local side → pushes. Both changed → compare each intended field with the last synchronized snapshot and preserve unowned remote content. The `ask|local|remote|newest` policy and default for unattended runs are pending [[m3-decisions#C. Headless (non-interactive) sync|D11, C1–C5]]; never apply an unresolved field as if it were agreed. See section 4.26.2 for the proposed default and the implementation-independent acceptance checks.
3. `push`: creates missing issues (parents first), links sub-issues, updates fields, writes the progress comment.
4. Records the new `synced` hash and time.

**Safety** (inspired by CCPM): a check that the remote is not the template source repository; `--dry-run` shows the plan; rate limiting and retry with backoff; never deletes issues (only closes them); `import github` does not touch existing links.

**Follow-up bugs**: `issuno close <id> --followup "text"` creates a bug with `follow-up` pointing to the original item and, on synchronization, a link in GitHub.

**Tracker adapters** (an idea from Beads): a common interface `TrackerAdapter { pull(since), push(changes), map(item), capabilities }`; GitHub comes first, then GitLab, Jira, Linear, Azure DevOps, Notion. External ids are stored in `external[]`.

**Gates in GitHub**: `gh:run:<workflow>` opens only when the configured workflow and required jobs succeed for the exact candidate commit; which commit is the candidate is pending D11 C4. `gh:pr:<n>` opens when the PR is merged.

### 4.9 AI layer (optional)

Two modes, switched in `config.yml: ai.mode`:

- `agent` (the default): Issuno does not call models. The commands `prd parse`, `decompose`, `expand`, `complexity analyze`, `research` hand the agent a structured assignment (context + a JSON schema for the response), and the agent returns the result through `decompose_save` / `complexity_save` or `--from-file`. Issuno validates it (cycles, references, required fields) and saves it. This is how CCPM works, and it is compatible with any agent.
- `builtin`: Issuno calls the model itself. Roles `main`, `research`, `fallback` (an idea from Task Master). Providers via Ktor HTTP: Anthropic, OpenAI-compatible ones (OpenAI, OpenRouter, Ollama, LM Studio, Azure), Google, Perplexity (research), as well as running local agent CLIs (`claude -p`, `codex exec`, `gemini`) as providers. Token and cost accounting in `reports/ai-usage.jsonl`, `issuno ai usage`.

AI operations: parse-prd (N tasks with deps, priority, details, test strategy), expand (subtasks, taking the complexity report into account), complexity (1–10, recommended number of subtasks, rationale), research (a question + the context of items and files, saved to a note), scope up/down, update-from (rewrite the tasks after N when the course changes), response language (not configurable in 1.0: generated text is English, see section 4.24). All prompts are Issuno's own, versioned in the binary, and can be overridden by files in `.issuno/prompts/`.

### 4.10 Agent scenarios

The main flow, combining all five sources:

```
PRD ──prd parse──▶ Epic ──decompose──▶ Items (+deps, AC, test strategy)
                                        │
                complexity analyze ─────┤──expand──▶ Subtasks
                                        │
                     sync push ─────────┤──▶ GitHub Issues (epic + sub-issues)
                                        │
            epic start (worktree) ──────┤──analyze──▶ Streams (files, deps)
                                        │
   agents: ready --claim ── lease/heartbeat ── autopilot (RED→GREEN→COMMIT)
                                        │
        notes, comments, progress ──────┤──sync──▶ progress comments
                                        │
       close (+follow-up bugs, discovered-from) ── epic refresh ── epic merge
                                        │
                     compact ───────────┘──▶ memory summaries for prime
```

1. **Planning**: `prd new` (the agent conducts an interview), `prd parse` (the agent or AI), `decompose`, `complexity analyze`, `expand` for complex tasks. The validator checks for cycles and orphans.
2. **Publishing**: `sync push` creates the epic and sub-issues.
3. **Preparing for parallel work**: `epic start` creates a worktree; `analyze <id>` splits a task into streams by file; `conflicts-with` and overlapping stream files prevent simultaneous claims.
4. **Execution**: each agent runs `ready --claim` (atomically, with a lease and heartbeat), works, writes notes (`note`), and checks off criteria (`ac check`). `autopilot` drives TDD: the RED step requires a failing test (the test command from the config must fail), GREEN a passing one, COMMIT a commit with `Issue #N:` / `<id>:` in the message. `loop` repeats "next → execute → close". `swarm` distributes an epic's ready tasks among N agents; `merge-slot` queues up merges.
5. **Findings along the way**: `new --discovered-from <id>` (Beads) and `close --followup` (CCPM).
6. **Gates**: a process from a formula can include a "human approval" or "CI green" gate.
7. **Completion**: `close` → epic recalculation → `epic merge` (checks that everything is closed, merges, removes the worktree, closes the issues, archives).
8. **Memory**: `compact` collapses old material; `prime` gives the agent: the project rules, context, the current tag, its leases, the ready list, a summary of recently closed items, open questions.

**Agent integration**: `agents install <agent>` writes a managed block into `AGENTS.md`/`CLAUDE.md`/etc., registers the MCP server in the agent's config, installs hooks (for example, `SessionStart` → `issuno prime --plain`, `PreCompact` → `issuno note`), and rule profiles for editors. The optional `on_status_change` hook (Backlog.md) runs a locally approved command. Repo-provided hooks, agent installers and config changes are previewed before activation; importing a project never enables execution by itself.

**Helper agents** (CCPM): Issuno ships subagent descriptions (code analysis, log compression, test running, parallel executor) as its own templates, which `agents install` places in the agent's folder.

### 4.11 Architecture map (C4) and its link to items

- `arch scan` — deterministic scanners (no AI) build a model in `.issuno/arch/`. First version: Kotlin, Java, TypeScript/JavaScript, Go, Python, Rust, Swift; then the remaining groma languages. A scanner is a plugin with the contract "files → source units → components, entry points, relationships".
- Reconcile: what the scan finds gets `origin: observed`; new elements without confirmation get `draft`; elements that disappeared from the code get `ghost`; manually added ones get `authored`. `arch accept` confirms drafts. Renames are detected by similarity of paths and symbols.
- `arch lint` shows drift between the model and the code.
- **Linking items and the map** (the idea of WorkSourcePlugin, but built in): an item is attached to elements explicitly (`arch: [...]`) or automatically via `modified_files`/`references` → the components' `source_refs`. On the map, a component shows task pins with a progress ring for acceptance criteria, a color by status, and an agent lease badge.
- Time machine: the model can be built for any git revision (`--rev`); `arch compare` shows what was added/removed/changed.
- `arch export --static` builds a static site of the map (like the groma live demo).

### 4.12 Unified UI: TUI and web

UI is a project priority, so Issuno provides two full-fledged interfaces over a single core, with the same set of screens and the same keyboard shortcuts wherever possible.

#### Approach on Kotlin/Native

| Option | Pros | Cons | Decision |
|---|---|---|---|
| **TUI on Mosaic** (Jake Wharton, a Compose runtime for the terminal, supports Kotlin/Native) | Declarative components, Compose-style state, the same binary | Fewer ready-made widgets than bblessed/opentui | **Yes**, the main TUI |
| A custom thin wrapper over ANSI/termios | Full control | A lot of manual work | Only for `--watch` output and small widgets |
| **Web UI served by an embedded Ktor CIO server** | Rich interface (drag-and-drop, SVG map, charts), works in any browser, the same binary | Requires a separate frontend build | **Yes**, the main rich UI |
| Frontend on Compose Multiplatform for Web (Wasm) | One language and models shared with the core, Compose components | Bundle size, early maturity, harder SEO/accessibility | Candidate #1 for the frontend |
| Frontend on Kotlin/JS + a lightweight DOM library (kotlinx.html, Kobweb/Compose HTML) | Small bundle, a real DOM, simpler SVG | Two UI models (Compose for the TUI and DOM for the web) | Candidate #2; final choice after the map prototype (open question) |
| Compose Desktop | Native window | Requires a JVM, breaks "one binary without a JVM" | No; possibly later as a separate package |

Layout: modules `core` (shared models and logic, `commonMain`) → `server` (Ktor CIO, REST + WebSocket/SSE, MCP over HTTP) → `web` (frontend, built separately and embedded into the binary as resources: generating a Kotlin file with the bytes or linking via a `cinterop` section) and `tui` (Mosaic). Shared models are serialized with kotlinx.serialization, so the frontend and the server use the same DTO classes.

Live updates: the server watches the `.issuno/` files and the op-log; any changes (from the CLI, an agent, MCP, git pull) are broadcast to clients over WebSocket; the TUI subscribes to the same event stream in-process.

#### Screens (identical in the TUI and the web)

| # | Screen | What it shows | Where the idea comes from |
|---|---|---|---|
| 1 | **Overview (Overview / Inbox)** | What needs attention: my tasks, ready, blocked, open questions, sync conflicts, expired leases, "waiting for a human" gates; counters by status; upcoming milestones; a feed of recent events | Backlog Overview, CCPM status/standup |
| 2 | **Board (Board)** | Kanban by status; swimlanes by epic / assignee / priority / tag; drag-and-drop (web) and keyboard moves (TUI); quick add to a column; a filter bar; card: id, title, type, priority, assignees (humans and agents), labels, acceptance criteria progress, subtask count, a blocked icon, a GitHub number badge, an agent lease badge with a timer | Backlog Kanban, TM VS Code Kanban |
| 3 | **List (List)** | A table with sorting and grouping, a "Ready" filter, bulk actions, saved views; split view with the list on the left and details on the right | Backlog Tasks, TM list |
| 4 | **Item detail** | The full record: properties (dropdowns, chips), body sections with a Markdown and Mermaid editor, an acceptance criteria editor with progress, a subtask tree, typed dependencies and a mini-graph, comments, log notes, questions and answers, linked documents and decisions, changed files with preview, branch and worktree, streams with agent statuses, links to map elements, change history (op-log), sync (number, link, state), AI actions (if enabled): decompose, refine, narrow/expand, research | Backlog TaskDetails, TM details, CCPM streams, Beads audit |
| 5 | **Graph / Flow (Flow)** | Dependency DAG colored by status; critical path; recommended next task with an explanation; filter by epic/tag; export to DOT/Mermaid/SVG | Beads graph, Backlog flow, TM next |
| 6 | **Map (Map)** | An isometric C4 map with Iso / 2D / Layers views, a hierarchy panel, C4 filters, tags, element details with relations and flows, **task pins** with progress rings, a "work heat map" mode (how many active tasks are on a component), time machine, revision comparison, a link with state in the URL | groma |
| 7 | **PRDs and epics** | A list of PRDs with statuses; epic: progress, children, streams, worktree, sync state, "decompose", "publish", "run", "merge" buttons | CCPM |
| 8 | **Milestones (Milestones)** | Progress, milestone tasks, deadlines | Backlog |
| 9 | **Drafts (Drafts)** | List, promote to a task | Backlog |
| 10 | **Documents** | Folder tree, reading and editing Markdown | Backlog |
| 11 | **Decisions (ADR)** | A decision log with statuses, an editor, supersedes chains | Backlog, Beads |
| 12 | **Agents** | A live view: which agent holds what (leases, heartbeat, overdue), streams per worktree, the epic swarm, the merge-slot queue, gates, recent agent notes; "release" and "reassign" buttons | Beads leases/swarm, CCPM parallel agents |
| 13 | **Sync** | Status per tracker, change queue, conflicts with a per-field "local / remote / merge" choice, run log, dry-run plan | CCPM sync, Beads trackers |
| 14 | **Complexity** | Complexity report: a table with the score, a recommended number of subtasks, the reason; a "decompose" button | TM complexity |
| 15 | **Research** | Question, context (tasks, files), answer, saving to a task | TM research |
| 16 | **Statistics** | Distributions by status/priority/type/label, burndown/burnup per milestone, velocity, time in status, aging, portfolio archetypes, agent versus human work, AI cost | Backlog Statistics, TM usage |
| 17 | **Formulas and molecules** | Formula catalog, running with variables, active molecules and their progress | Beads |
| 18 | **Memory** | Memory entries and compaction summaries, KV | Beads |
| 19 | **History** | Event feed per project and per task, filter by author (human/agent) | Beads audit, groma time machine |
| 20 | **Workspace** | Multiple projects (monorepo or superproject): summary and navigation | Backlog workspaces |
| 21 | **Settings** | Statuses, labels, id mode, sync, AI providers and roles, tests, hooks, agents, theme | all |
| 22 | **Init wizard** | Step-by-step setup, import from CCPM/Backlog/Beads/Task Master/groma | Backlog init, TM init |

Common elements: command palette and search (Ctrl K / `/`), keyboard shortcut help (`?`), toasts, a health indicator (index, sync, duplicate ids), a branch indexing indicator, light/dark/high-contrast themes, English-only UI text kept in one string layer (section 4.24), accessibility requirements from section 4.23, "open in editor", links with state in the URL (web), and all actions are available by both mouse and keyboard.

#### Design source of truth (Figma)

The visual design lives in the Figma file **Issuno — UI**: https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI (file key `coymZROnrdqlV0JJtpwRT5`). It is the source of truth for **layout, components, tokens and visual states**; this specification remains the source of truth for **behavior, data, commands and the list of screens**. When they disagree, the change that resolves it updates both in the same pull request or Figma edit, and records the decision here (or in section 7 while it is open). Agents and people who add screens follow the rules on the file's "For agents" page (check this specification first; do not delete others' work; build from the shared components and variables; label every frame with its spec section; mark a block "Proposal" if this specification has no section for it yet; keep the contribution log).

**Frame traceability (checked 2026-12-13).** The links below target individual Figma nodes rather than a page or the file root. The page column tells you where to find related frames. These are design references, not evidence of implementation or acceptance. Some frames are wireframes or state examples; the Architecture Map and Terminal include more developed variants. Opening the links still requires the file's existing Figma access.

| Figma page | Spec screen / section | Direct frame links | What the design shows | Difference or gap |
|---|---|---|---|---|
| Foundations | Theme tokens, common elements | [Foundations](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-750) | Color variables in Light and Dark modes (canvas, surface, sunken, border, text, accent, status colors, priority, dependency wire), a type ramp from Display to Mono, spacing and radius scales | The spec requires light, dark and **high-contrast** themes (4.12, 4.23); high-contrast is not in the file. Status colors cover todo, in-progress, review, done, blocked; the status categories in 4.4 also include ready (computed), deferred and cancelled. Only one priority color token exists, while the spec has P0–P4 |
| Components | Shared widgets (cards, badges, buttons, menu) | [App/Sidebar](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=2-37), [Annotation/Spec link](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=2-53) | Status badge, button, task card, wireframe block, menu | Not yet listed here; the spec has no component inventory beyond screen contents. Add one when the first screens are implemented |
| 01 Task board | 2 Board | [Board · light](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-2), [Board · dark](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=35-1647), [Command palette](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=35-1527) | Filter bar (status, assignee human or agent, label, epic, priority, "ready only", search), columns by status with counts, task cards (id, title, assignee, dependency count, priority), quick add per column, bottom bar (counts by status, what each agent is working on, recent changes) | Swimlanes, drag-and-drop states, lease badge with timer, GitHub number badge, subtask and criteria progress on the card (screen 2) are not drawn. The bottom bar overlaps with screen 1 (Overview) |
| 02 List / table | 3 List | [Task List](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-196) | Dense table: ID, title, status, priority, assignee, epic, depends on | Grouping, bulk actions, saved views and the split view are not drawn on this page (saved views appear on page 09) |
| 03 Task detail | 4 Item detail | [Task Detail](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-393) | Main column: title and status, description, acceptance criteria, plan and assignee notes, discussion and activity. Side column: fields, dependencies, subtasks, GitHub issue, history. Actions: Link, Edit, Start work | Not drawn: streams, map links, linked documents and decisions, questions and answers, changed files, AI actions, worktree and branch. "Start work" corresponds to claiming (`take` / `ready --claim`, 4.6); the meaning of "Link" is not specified |
| 04 Dependency graph | 5 Graph / Flow | [Dependency Graph](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-457) | Filters (epic, status, depth, ready only, find cycles), the DAG with critical path highlighted, selected-node panel (what blocks it, what it unblocks, path to the nearest ready task), graph issues (cycles, dangling dependencies, tasks without an epic), Layout and Critical path buttons | Not drawn: the "next task" explanation and export to DOT/Mermaid/SVG. The graph-issues panel and the Layout control have no counterpart in screen 5 |
| 05 Epics & PRD | 7 PRDs and epics | [Epics & PRD](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-593) | Epic list with progress, open tasks, blockers and linked PRD; PRD editor with sections and versions; task breakdown proposed by the agent (with complexity and dependencies) that a person accepts, edits or rejects; breakdown tree; epic progress. Actions: Import PRD, Break PRD into tasks | Not drawn: streams, worktree, sync state, publish and merge buttons. Not in the spec: PRD versions, an explicit accept/edit/reject review of an agent-proposed breakdown, "Import PRD" (the CLI has `prd new` and `prd parse`) |
| 06 GitHub Issues sync | 13 Sync ([4.8](#48-synchronization-with-github-issues-and-other-trackers), [4.12](#412-unified-ui-tui-and-web)) | [GitHub Issues Sync](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=3-641) | Connection (repository, access, direction push only / pull only / both, what to sync), last sync summary, task-to-issue mapping table, conflicts with both versions shown, sync log. Actions: Settings, Sync now | The spec has no sync direction setting (4.8, 4.17 describe two-way sync and a conflict policy); the design has no dry-run plan, queue of pending changes or other trackers |
| 07 Architecture map | 6 Map ([4.11](#411-architecture-map-c4-and-its-link-to-items), [4.12](#412-unified-ui-tui-and-web)) | [Map · 2D](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=14-719), [Map · Layers](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=14-1040), [Map · dark](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=16-2385), [Component focus](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=15-2543), [Revision comparison · read-only](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=42-1822) | Iso (default), 2D and Layers views; hidden levels; tags filter; focus on each element type (actors, system, container, component, external system); search; revision picker (time machine); collapsed panels; dark theme. The first wireframe is marked superseded. A separate revision comparison shows a read-only snapshot and an example change list. | The frames shown do not include task pins, progress rings, the work heat map or agent lease badges, which are the spec's main addition over groma.md (4.11, screen 6) |
| 08 Terminal view (TUI) | The TUI side of screens 2, 3, 4 and the command palette | [TUI Board](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=17-468), [TUI Command palette](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=17-640) | Board and command palette built from TUI kit components (tabs, trees, tables, badges, status bar, key hints); an earlier hand-drawn board is marked superseded | Only two of the TUI screens are drawn. The spec names Mosaic as the TUI library (4.12) while the design uses the "Pyrlyn TUI Kit" component vocabulary, and the web mockup's sidebar has a "Terminal" entry that the spec does not describe |
| 09 Task workflow examples | Screen 3 (saved views, blockers) and screen 4 (blocked item) | [Blockers saved view](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=18-1834), [Blocked task detail](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=18-2089) | List with saved views and a blockers panel; item detail showing it is blocked by a dependency | Examples illustrate the saved-view and blocked-task behavior. Interactive transitions still need verification. |
| 10 Overview | 1 Overview / Inbox ([4.12](#412-unified-ui-tui-and-web)) | [Inbox · light](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=28-11), [Inbox · dark](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=35-117), [Empty, loading, error and feedback states](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=35-384) | Normal inbox in both themes plus empty, loading, error and toast examples. | Confirm the full waiting-for-human, expired lease and sync conflict transitions, and narrow/high-contrast layouts. |
| 11 Agents | 12 Agents ([4.10](#410-agent-scenarios), [4.12](#412-unified-ui-tui-and-web)) | [Active leases and streams](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=29-3) | Live lease and stream overview. | Verify takeover, expiry, reassignment and local-vs-remote claim scope before implementation. |
| 12 Settings | 21 Settings ([4.12](#412-unified-ui-tui-and-web)) | [Project settings](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=31-3) | Project configuration screen. | No separate verified frames here for first-run setup, failed validation or provider connection errors. |
| 13 Milestones & statistics | 8 Milestones and 16 Statistics ([4.12](#412-unified-ui-tui-and-web)) | [Milestones & Statistics](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=32-3) | Combined milestones and statistics example. | Does not establish all filters, graph states or the planned statistics coverage. |
| 14 Decisions & docs | 10 Documents and 11 Decisions ([4.12](#412-unified-ui-tui-and-web)) | [Decisions and documents](https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI?node-id=38-3) | Combined Documents and ADR example. | Confirm a complete edit, supersede and history flow separately. |
| For agents | Section 9 (rule for agents) | Contribution notes on the For agents page | Contribution rules and log for the Figma file | Section 9 only covers this document; it does not say that UI changes must update the Figma file. This subsection adds that (see above) |

**Screens without a verified dedicated frame in this audit:** 9 Drafts, 14 Complexity, 15 Research, 17 Formulas and molecules, 18 Memory, 19 standalone History, 20 Workspace, and 22 Init wizard. Architecture revision comparison is not a substitute for project/task audit History.

**State coverage:** The Overview has an explicit state sheet and the Board has a web command-palette frame. Do not assume equivalent empty, loading, error, responsive, high-contrast or keyboard-focus states across all other screens. The missing Map task pins, progress rings and heat map; Sync dry-run/queue states; and Agent lease transitions should get separate frames when their phased work starts.

**Design elements with no counterpart in the spec**: sync direction (push only, pull only, both); PRD versions; accept/edit/reject of agent-proposed breakdowns; "Import PRD"; the detail screen's "Link" action; the graph's "Layout" control and graph-issues panel; the "Terminal" entry in the web sidebar; the bottom bar of the board. Each is either added to the spec when accepted or removed from the design; see open questions 21–25.

**Naming differences to settle**: the mockups show ids as `ISS-21` (a counter style with prefix `ISS`) and assignees as `@agent-1`, while the spec's default id mode is `hash` with prefix `is` (4.4, open question 9) and writes actors as `agent:<name>` (4.18). The file's cover page also links to an external draft of the UI section instead of this repository; it should point to this section.

Keyboard shortcuts (shared between the TUI and the web): `1…9` — screens, `n` — new task, `e` — edit, `m` — move status, `c` — comment, `a` — check off a criterion, `d` — dependency, `t` — take (claim), `g` — graph, `/` — search, `?` — help, `q` — back/exit.

### 4.13 How conflicting decisions are reconciled

| Question | CCPM | Backlog.md | Beads | Task Master | groma | **Issuno** |
|---|---|---|---|---|---|---|
| Storage | Markdown in `.claude/` | Markdown in `backlog/` | Dolt + JSONL export | a single `tasks.json` | Markdown OKF | Markdown in `.issuno/` + SQLite index + op-log |
| Identifier | `001` → issue number (file rename) | `task-<n>` (max+1 across branches) | base36 hash | integers `N`, `N.M` | element slug | `hash` or `counter` by choice, subtasks `.n`, GitHub number in a field, no renaming |
| Statuses | differ between v1/v2 | configurable | statuses with categories | fixed set | — | configurable statuses + a mandatory category |
| Priority | none | high/medium/low | P0–P4 | high/medium/low | — | P0–P4 displayed as high/medium/low |
| Dependencies | `depends_on`, `conflicts_with` | `dependencies` | ~10 types | `dependencies` | C4 relations | typed deps (section 4.2) |
| Hierarchy | PRD → epic → task | parent/subtasks | parent-child, molecules | task → subtask | system → container → component | PRD → epic → task → subtask; molecules as groups; the map separately, with links |
| Merge conflicts | ask | per field with timestamps | Dolt merge | none | scan reconcile | per-field merge driver + op-log; conflict representation pending D11 |
| Contexts | epic/worktree | branches | routing | tags | revisions | tags + cross-branch reads + worktree |
| AI | the agent thinks for itself | none | none | built-in providers | none (deterministic) | `agent` by default, `builtin` optionally |
| MCP | none | existed, removed | Python server | 44 tools | none | built-in, tiers + lazy discovery |
| GitHub | via `gh`, sub-issues | none | adapter | none (except cloud) | — | REST, bidirectional, per field, sub-issues, progress comments |
| Parallel agents | worktree + streams | `--take-over` | claim/lease/swarm | loop/autopilot | — | all together: worktree, streams, leases, swarm, merge-slot, autopilot |
| UI | GitHub | TUI + web | none | VS Code | web map + TUI | TUI (Mosaic) + embedded web, identical screens, plus the map |
| Archive | `archived/` or `.archived/` | `completed/`, `archive/` | compaction | none | — | `archive/` + `compact` into `memory/` |

### 4.14 Architecture on Kotlin/Native

**Build targets**: `macosArm64`, `macosX64`, `linuxX64`, `linuxArm64`, `mingwX64`. For each, a single statically linked executable (on Linux, with musl or minimal glibc dependencies; to be clarified).

**Gradle modules (KMP):**

| Module | Responsibility |
|---|---|
| `issuno-model` | Entities, enums, frontmatter schemas, serialization (commonMain) |
| `issuno-format` | Markdown parser/writer with frontmatter and section markers; OKF profile for `arch/` |
| `issuno-store` | File layer (okio), atomic writes, locks, op-log, merge driver, cross-branch reads (invoking `git` as a process) |
| `issuno-index` | SQLite index, full-text search (FTS5), graph, `ready`/`next` |
| `issuno-core` | Use cases (create, move, close, decompose, compact, gates, formulas, leases), validation, events |
| `issuno-sync` | `TrackerAdapter`, GitHub adapter (Ktor client), then others |
| `issuno-ai` | Providers, roles, prompts, cost tracking |
| `issuno-arch` | Scanners, reconcile, lint, C4 model |
| `issuno-mcp` | MCP server (stdio and HTTP) |
| `issuno-server` | Ktor CIO: REST, WebSocket/SSE, web static files, `/mcp` |
| `issuno-tui` | Mosaic screens |
| `issuno-web` | Frontend (Compose for Web/Wasm or Kotlin/JS) — a separate build, embedded |
| `issuno-cli` | Clikt commands, `--json`/`--plain` output, entry point |

**Libraries** (verify Kotlin/Native support at the start):

| Task | Library | Note |
|---|---|---|
| CLI | Clikt | supports native |
| TUI | Mosaic | supports native |
| Serialization | kotlinx.serialization (JSON), kaml or a custom YAML writer | verify kaml's native support; fallback is a custom minimal YAML for frontmatter |
| Files | okio | native |
| Time | kotlinx-datetime | native |
| Concurrency | kotlinx.coroutines | native |
| HTTP client and server | Ktor (CIO engine) | native, WebSocket supported |
| SQLite | SQLDelight with a native driver or cinterop to libsqlite3 | embed the amalgamation for a static build |
| Markdown | JetBrains markdown (intellij-markdown) | multiplatform |
| MCP | official Kotlin MCP SDK (`io.modelcontextprotocol:kotlin-sdk`) | Maven Central has native artifacts (for example, `kotlin-sdk-server-macosarm64`, `-linuxx64`); verify `mingwX64`; fallback is a custom JSON-RPC over stdio |
| Processes (git, tests, agents) | `platform.posix` (fork/exec, CreateProcess on Windows) or a library like kommand | — |
| File watching | FSEvents (macOS), inotify (Linux), ReadDirectoryChangesW (Windows) via cinterop | with a polling fallback |

**Testing** (full strategy in section 4.22): shared tests in `commonTest`; golden files for the format; property tests for the merge driver and the op-log; contract tests for `TrackerAdapter` with recorded API responses; e2e CLI tests on temporary git repositories; TUI screenshot tests (terminal buffer snapshots) and Playwright tests for the web.

**Distribution** (details in section 4.25): GitHub Releases with binaries, a Homebrew tap, an install script, Scoop/winget, an optional npm wrapper (as in Beads).

### 4.15 Non-functional requirements

The numbers below are **initial targets**, not measurements. They exist so that every phase has something concrete to be tested against; M0 and M2 must calibrate them on real hardware and record the measured values in this section. A phase that misses a budget fixes the code or amends the budget here with a reason, never by silently skipping the check.

| Area | Initial target | Notes |
|---|---|---|
| Startup | `issuno --version` and `issuno list --json` on a warm index: under 100 ms on a laptop-class machine | Native binary, no runtime warm-up; no index rebuild on the hot path |
| Index scale | Comfortable up to 10,000 items; usable (degraded but correct) up to 50,000 | Full reindex of 10,000 items in single-digit seconds; incremental update proportional to the number of changed files |
| Query latency | `ready`, `next`, `list` with filters: under 200 ms at 10,000 items | Served from the SQLite index (4.5) |
| Graph size | Dependency graph rendering and critical path for 5,000 nodes without freezing the UI | Layout is computed off the UI thread; the web view may virtualize |
| Memory | Under 250 MB resident for the CLI and under 500 MB for `web` + watch at 10,000 items | Streaming parse of files; no whole-repository string in memory |
| Binary size | A budget per target is set at M0 (the web assets are the largest part); growth above the budget needs a note in the PR | Report size in CI on every build |
| Web UI | First load of the embedded bundle under 2 MB compressed; Board interaction (move a card) feels instant on 1,000 items | Final numbers depend on open question 1 |
| Live updates | A change made by the CLI, an agent or `git pull` shows up in the TUI and the web UI within 1 second | Via the file watcher (4.14), with the polling fallback |
| Footprint on idle | `web` and `mcp` over HTTP use no measurable CPU when nothing changes | Event-driven watching, no busy loops |

**Reliability and durability**

- Every write is atomic (temporary file + rename, 4.5). A crash or power loss leaves either the old or the new file, never a partial one. The op-log is append-only; a torn last line is detected and ignored on read, and `doctor` reports it.
- All commands that change several files (for example `epic merge`, `sync pull`, `migrate`) either complete or leave the repository in a state that `doctor` can repair; multi-file operations write a small intent record in `.cache/` first so an interrupted run can be resumed or rolled back.
- The index is disposable: if it is missing, corrupt or from another schema version, it is rebuilt automatically from the files (4.18).
- Concurrent processes (several agents, the web server, a TUI) are safe by construction: locks as in 4.5, short critical sections, and lock timeouts that fail with a clear error instead of hanging (4.19).

**Determinism and diff quality**

- Serialization is byte-stable: fixed frontmatter key order, fixed list order where order carries no meaning (sorted), LF line endings, trailing newline. Re-saving an unchanged item produces no diff.
- Machine output (`--json`) is stable in key order and has a documented schema (4.18).

**Portability**

- File names derived from titles are sanitized for all three operating systems: forbidden characters replaced, reserved Windows names avoided, trailing dots and spaces stripped, length capped (the cap keeps the full path well under the Windows limit); the id always stays at the start of the name.
- Case-insensitive file systems (macOS default, Windows) must not cause two items to collide; the id, not the title, is the identity.
- Paths in stored fields (`references`, `modified_files`, `source_refs`) always use `/` and are relative to the repository root.
- Windows (`mingwX64`) support level (first-class or best-effort) is an open question (item 15 in section 7).

### 4.16 Security and threat model

Issuno stores text that other people and agents write, runs commands on behalf of the user, talks to the network and exposes local servers. This section lists what must be protected and the minimum rules the implementation follows. Details of each rule are refined in the phase that implements it.

**Assets**: the repository contents and history; the user's tokens and API keys; the user's machine (commands Issuno can start); the integrity of the task data agents rely on.

**Trust boundaries**: (1) content of items, comments, PRDs and imported issues is **untrusted input**, even in a private repository, because it can come from contributors, from GitHub, or from an agent that read a web page; (2) a repository's `.issuno/config.yml`, formulas and prompt overrides can change what Issuno executes, so they are **untrusted until the user trusts them**; (3) MCP clients are semi-trusted: they act for the user but may be steered by injected text.

| Threat | Required mitigation |
|---|---|
| **Prompt injection** through item bodies, comments, synced GitHub issues, or research results that an agent then reads | MCP and `--plain` output mark user-authored and externally sourced text as data (clearly delimited, with its origin and author); the `prime` and `issuno://guide` texts tell agents to treat it as untrusted; Issuno never executes, evaluates or follows instructions found in item text; text that came from outside the repo (GitHub, research) carries an `origin: external` flag that survives edits until a human clears it |
| **Repository-supplied commands** (`on_status_change` hooks, the `test` command, formulas with shell steps, `agents install` hooks) | Disabled by default in a freshly cloned repository. Commands run only after the user explicitly trusts the current command set (a per-user trust record keyed by repository path and a hash of the commands, stored outside the repository); any change to the commands requires trust again. Commands run without a shell by default, with an argument list, in the repository root, with a timeout and a scrubbed environment (no tokens unless the command is declared to need them) |
| **MCP tool misuse** (an agent deleting or rewriting too much) | Tiers (4.7) are for context economy, not security, so permissions are separate: `--read-only` mode, an allow/deny list of tools in config, destructive tools (`rm`, bulk edit, `sync push`, `epic merge`) marked as destructive in their MCP annotations, a per-call item limit on bulk operations, and every MCP write recorded in the op-log with the client name so it can be audited and reverted (`history`, `restore`) |
| **Local server attacks** (web UI and MCP over HTTP reachable from a browser or the network) | Bind to `127.0.0.1` by default; check the `Host` and `Origin` headers (DNS-rebinding and cross-site request protection) on REST, WebSocket and `/mcp`; state-changing requests need a per-session token; binding to a non-loopback address requires an explicit flag and an authentication token; no permissive CORS |
| **GitHub token handling** | Token sources in order: `GITHUB_TOKEN`, credential store, `gh auth token` (as in 4.8). Minimum scope: issues read/write and metadata for the target repository only (a fine-grained token is recommended). The token is never written into `.issuno/`, the op-log, logs, error messages, `--json` output or MCP responses; it is not passed on a command line (visible in process lists); HTTP debug logs strip the `Authorization` header |
| **AI provider keys** | Read from environment variables or the OS credential store, never from a committed file; `doctor` fails if a key-looking value is found in `config.yml`. `builtin` AI sends item text to a third-party provider, so it needs explicit opt-in per provider, and the config can restrict which item fields or tags may be sent |
| **Secret leakage into items and GitHub** | A redaction pass (known token formats, private key headers, high-entropy strings next to words like `password` or `token`) runs on logs, support reports, notes written by tools, and on text before `sync push`. When the target repository is public, `sync push` warns and requires confirmation if redaction matched. Redaction is best-effort and documented as such |
| **Path traversal and symlinks** | Item ids and titles cannot produce paths outside `.issuno/`; stored file references are resolved against the repository root and rejected if they escape it; symlinks inside `.issuno/` are not followed for writes; importers (`migrate`) and archive extraction validate every path |
| **XSS and injection in the web UI** | Markdown is rendered through a sanitizer (no raw HTML or script, no `javascript:` links); Mermaid runs in its strict mode; a Content-Security-Policy forbids inline scripts and external origins; all assets are embedded, none loaded from a CDN |
| **Supply chain** | Dependencies pinned with checksum verification; a dependency-license policy (5.2); releases published with checksums and signatures and an SBOM (4.25); the install script verifies the checksum before installing and never needs `sudo` by default |
| **Malicious input files** | The parser has size limits for files and fields, depth limits for YAML, and is fuzz-tested (4.22); a malformed file is reported with its path and skipped, it does not crash the index |

**Telemetry**: none. Issuno does not send usage data anywhere. Network traffic happens only to hosts the user configured (GitHub, other trackers, AI providers). Whether even opt-in telemetry will ever be added is an open question (section 7).

### 4.17 Configuration reference and precedence

**Layers**, from lowest to highest priority; a higher layer overrides a lower one key by key:

1. Built-in defaults.
2. User-level file: `$XDG_CONFIG_HOME/issuno/config.yml` (default `~/.config/issuno/config.yml`); on Windows `%APPDATA%\issuno\config.yml`.
3. Project file `.issuno/config.yml`, committed and shared by the team.
4. Personal project file `.issuno/config.local.yml`, ignored by git.
5. Environment variables `ISSUNO_<SECTION>_<KEY>` (for example `ISSUNO_SYNC_CONFLICT=local`).
6. Command-line flags.

Rules:

- Lists replace, they do not merge, except where a key is documented as additive (for example `labels`).
- Keys that make Issuno **execute something** (`hooks`, `test.command`, formula shell steps) are honored from layers 3 and 4 only after the trust step in 4.16; from layers 2, 5 and 6 they are honored directly because they come from the user.
- Secrets (tokens, API keys) are not valid in layers 3 and 4; `doctor` and `config set` refuse them (4.16).
- Unknown keys produce a warning and are kept (forward compatibility, 4.3); invalid values are an error with the key path and the accepted values (exit code 3, 4.19).
- `issuno config list --show-origin` prints each effective value with the layer it came from; `issuno config explain <key>` prints the type, default, allowed values and description; the schema of the config is generated from the same definitions as the validation, so docs, validation and the settings screen cannot drift.

**Key reference** (initial; the generated reference in the documentation is authoritative once it exists):

| Key | Type / values | Default | Meaning |
|---|---|---|---|
| `schema_version` | integer | set by `init` | Format version of `.issuno/` (4.18) |
| `project.name`, `project.prefix` | string | repository name, `is` | Display name and id prefix (open question 9) |
| `id_mode` | `hash` \| `counter` | `hash` | Identifier scheme (4.4) |
| `zero_padded_ids` | boolean or width | off | Only for `counter` |
| `statuses` | list of {name, category} | defaults in 4.4 | Every status needs a category |
| `labels` | list | empty | Known labels (additive across layers) |
| `default_status` | status name | `backlog` | Status of new items |
| `auto_commit` | boolean | off | Commit after each change (4.5) |
| `bypass_git_hooks` | boolean | off | Use `--no-verify` for auto-commits |
| `sync.<tracker>.*` | map | disabled | Repository, label mapping, `conflict` policy (4.8) |
| `sync.conflict` | `ask` \| `local` \| `remote` \| `newest` | Pending D11 | Conflict policy for fields changed on both sides; the unattended default and when timestamps are comparable are open (4.8, 4.26.2) |
| `ai.mode` | `agent` \| `builtin` | `agent` | 4.9 |
| `ai.roles.<role>` | provider + model | unset | `main`, `research`, `fallback` |
| `ai.redact` | boolean | on | Apply redaction before sending text to a provider (4.16) |
| `ui.theme` | `auto` \| `light` \| `dark` \| `high-contrast` | `auto` | 4.12, 4.23 |
| `ui.ascii` | boolean | off | ASCII-only glyphs in the TUI (4.23) |
| `web.port`, `web.open` | integer, boolean | 6420, off | Web server (4.6) |
| `mcp.tier` | `core` \| `standard` \| `all` | `standard` | 4.7 |
| `mcp.read_only`, `mcp.allow`, `mcp.deny` | boolean, tool lists | off | Permissions (4.16) |
| `hooks.on_status_change` | command list | none | Needs trust (4.16) |
| `test.command` | argument list | none | Used by `test run` and `autopilot` |
| `log.level`, `log.format` | level, `text` \| `json` | `warn`, `text` | 4.20 |

Paths and `$EDITOR`: `open in editor` uses `$VISUAL`, then `$EDITOR`, then a platform default. Color follows `NO_COLOR` and `--color auto|always|never`.

### 4.18 Format conventions and schema versioning

**Conventions** (apply to every file under `.issuno/`):

- Encoding UTF-8 without BOM, LF line endings (the repository sets `.gitattributes` entries for `.issuno/**` so Windows checkouts do not rewrite them), text normalized to NFC.
- Timestamps are UTC, RFC 3339, written with a `Z` suffix and second precision; durations use a compact form (`30m`, `90d`). Display converts to local time.
- Ids are lowercase ASCII; titles may contain any Unicode but are sanitized for file names (4.15).
- Actors are strings of the form `name` for people and `agent:<name>` for agents; the actor of a change comes from `git config user.name` or the MCP client info, and can be overridden with `ISSUNO_ACTOR`.
- `issuno init` and `doctor` register the git merge driver (4.5), which needs both a `.gitattributes` line (committed) and a git config entry (local, per clone); `doctor` reports a clone where only the first half exists, because merges would silently fall back to git's text merge.

**Schema versioning**

- `config.yml` carries an integer `schema_version`. Within one version the format changes only additively: new optional fields and new sections. Unknown fields are preserved (4.3), so an older binary does not destroy newer data.
- A breaking change increments the version and ships with a migration. `issuno upgrade-format` (4.6) shows a dry run by default, requires a clean git tree, rewrites files in one pass, writes one commit, and keeps the previous versions recoverable through git. It is idempotent.
- A binary refuses to **write** a repository with a higher `schema_version` than it knows (read-only commands still work with a warning) and refuses to **merge** files of different versions in the merge driver, to avoid mixed-format files. A binary that finds a lower version offers the upgrade and does not upgrade implicitly.
- The op-log lines and the sync cache carry their own version. The SQLite index stores its own schema version and is **rebuilt, never migrated**.
- The machine interfaces are versioned separately: every `--json` document has a `schema` field (for example `issuno.item/1`); fields are only added within a version; removing or renaming one needs a new version, and the old one is supported for at least two minor releases with a deprecation warning on stderr. MCP tool input and output schemas follow the same policy; the tool list is part of the guide resource (4.7).
- A compatibility table (binary version → supported `schema_version` range) is kept in the documentation and checked in CI against the golden files (4.22).
- This is separate from `issuno migrate`, which imports other tools' data into Issuno's format (4.3).

### 4.19 Errors and exit codes

The existing contract is 0 (ok), 1 (error) and 2 (nothing to do). Section 4.6 keeps those and adds specific codes, so scripts and agents can react without parsing text:

| Code | Name | Meaning |
|---|---|---|
| 0 | ok | Success |
| 1 | error | Unexpected failure (a bug or an unclassified error) |
| 2 | nothing | Valid request, nothing to do (empty `ready`, no changes to sync) |
| 3 | invalid | Data fails validation: dependency cycle, missing field, bad value, invalid config |
| 4 | not_found | An item, document or element does not exist |
| 5 | conflict | The operation conflicts with current state: item already claimed, merge or sync conflict, id collision, lock timeout |
| 6 | precondition | A precondition is not met: not initialized, dirty git tree where a clean one is required, unsupported `schema_version`, missing `git` |
| 7 | remote | Network or tracker failure: offline, rate limit, authentication rejected, remote error |
| 8 | denied | Refused by policy: untrusted repository commands, read-only mode, tool on the deny list, confirmation declined |
| 64 | usage | Invalid command line (unknown flag, missing argument) |

**Error shape.** With `--json`, errors go to stdout as a document with `schema`, `error.code` (a stable string such as `ITEM_NOT_FOUND`), `error.message`, optional `error.hint` (the next thing to try) and `error.details`. Without `--json`, the message goes to stderr as one line plus an optional hint line; stdout carries only data. MCP tools return the same document as a tool error, so one code table serves the CLI, REST (mapped to HTTP statuses) and MCP.

Rules:

- Messages say what failed, on which id or path, and what to do; they never contain tokens or full environment dumps.
- Stack traces and internals appear only with `--debug` (4.20).
- Batch commands (`ac check 1 2 3`, `sync`, `archive`) report per-item results and use the most severe code; whether partial work is kept is documented per command, and anything that cannot be made atomic says so in `--help`.
- Commands that change data are idempotent where possible (repeating `close` on a closed item is code 0 with a note, never a corrupted state), so an agent can safely retry after a timeout.
- Locks and network calls have timeouts; a timeout is reported as code 5 or 7, never as a hang.

### 4.20 Logging and observability

- **Streams**: data goes to stdout, diagnostics to stderr. In `mcp` over stdio, stdout belongs to the protocol, so nothing else may ever be written to it; logs go to stderr or a file.
- **Levels**: `error`, `warn` (default), `info`, `debug`, `trace`. Flags `-v`/`-vv`, `--quiet`, `--debug`, variable `ISSUNO_LOG` (for example `ISSUNO_LOG=sync=debug` for one component) and the `log.*` config keys.
- **Format**: human-readable text by default; `log.format: json` writes one JSON object per line with timestamp, level, component, message and fields, for log collectors and for agents.
- **Log file**: long-running processes (`web`, `mcp`, `serve`, `--watch`) may write rotating files into `.issuno/.cache/logs/` (size-capped, not committed).
- **Redaction**: everything that reaches a log passes the redaction pass from 4.16; request and response bodies of trackers and AI providers are never logged above `debug` and are redacted at `debug`.
- **Timings**: `--timings` prints where time went (scan, index, query, render, network), which also feeds the budgets in 4.15.
- **`issuno doctor --report`** writes a redacted diagnostic bundle (versions, platform, effective config with origins, index and op-log health, recent errors) that a user can attach to a bug report; it contains no item text unless asked.
- **Audit trail**: *what changed and who changed it* lives in the op-log and `history`, not in the logs, and is part of the data model (4.2).
- **Health surface**: the health indicator in the UIs (4.12) is backed by the same checks as `doctor`, and `web` exposes `/healthz` on the loopback interface.

### 4.21 Offline behavior and degraded modes

- **Local first**: every command except `sync`, `import github`, `research`, builtin AI and update checks works with no network. Nothing blocks on the network at startup, and no command silently retries forever.
- **Sync offline**: if connectivity is unavailable before any synchronization write, `sync` fails fast with code 7 and changes nothing. If a started run loses connectivity, keep confirmed checkpoints and reconcile ambiguous mutations before retrying (4.26.2). Local edits continue independently. `sync status` reports pending work; rate limits honor backoff and show the reset time.
- **GitHub features that may be absent** (sub-issues, dependencies, Issue Types, Projects v2) are detected per repository and cached; the fallbacks are in 4.8.
- **No `gh`, no credential store**: the token comes from the environment; without any token only local commands are available, and the error says how to provide one.
- **No git**: when `.issuno/` is not inside a git repository, Issuno runs in a reduced mode (no branches, no cross-branch reads, no auto-commit, no merge driver, no worktree commands) and says so in `doctor`. Whether this mode is a supported product feature is open question 10.
- **No SQLite index** (corrupt or deleted): rebuilt on the next command; if the rebuild cannot finish, read-only commands fall back to scanning files, slower but correct.
- **Web UI**: all assets are embedded (no CDN, no web fonts from the internet), so the UI works on an air-gapped machine.
- **AI**: with no provider reachable, `ai.mode: builtin` commands fail with code 7 and a hint to use `agent` mode; nothing else is affected.
- **Clocks**: only a policy that explicitly permits timestamp-based conflict resolution uses timestamps written by different machines (4.5, 4.8). Clock skew can make a wall-clock comparison wrong. Flag implausible future timestamps in `doctor`; the set of permitted comparisons and the choice of clock are open (D11 B1 and question 11).

### 4.22 Testing strategy

**Principles**: tests are written with the feature, not after; every bug fix adds a regression test that fails before the fix; quality gates and baselines only ever tighten; tests never touch the real network, the user's home directory or the real clock.

| Layer | What it covers | Tools and approach |
|---|---|---|
| Unit | Model, parsing, id generation, status and priority mapping, dependency graph algorithms, redaction | `commonTest`; property tests for ids (no collisions, length growth) and the graph (cycles, `ready` correctness) |
| Format | Markdown and frontmatter round trips | Golden files for every entity; round-trip test (parse → write → identical bytes); unknown fields and sections survive; fuzzing of the parser with size and depth limits |
| Merge | Merge driver, op-log | Property tests of the merge rules (commutative where promised, never loses a field); scenarios on real temporary git repositories with branches and rebases |
| CLI e2e | Commands, exit codes, `--json` schemas | Run the built binary against temporary repositories with a fake clock and fixed actor; assert exit codes from 4.19 and JSON schemas from 4.18 |
| MCP | Tools, resources, permissions | A scripted client over stdio and HTTP; tests for read-only mode, allow/deny lists, the destructive-tool annotations, host/origin checks and absence of non-protocol output on stdout |
| Sync | GitHub adapter | Contract tests against a local fake GitHub server (recorded, scrubbed responses, no tokens); capability-absent variants (no sub-issues, no dependencies); idempotency (running twice changes nothing); conflict policies |
| Security | Threats in 4.16 | Prompt-injection fixtures (item text that tries to issue commands must stay inert in every output), untrusted-config tests (hooks do not run before trust), redaction corpus, path traversal and symlink cases |
| TUI | Screens, keys | Terminal-buffer snapshots at several sizes (including 80×24) with and without color and with ASCII glyphs |
| Web | Screens, live updates | Playwright; automated accessibility checks (4.23); WebSocket update tests |
| Performance | Budgets of 4.15 | Generated repositories of 1,000 / 10,000 / 50,000 items; benchmarks run in CI on a schedule and on demand, regressions beyond a tolerance fail the build |
| Compatibility | Format and import | Old-version fixtures per `schema_version` (4.18); importer fixtures for each source tool, **written by us** (section 5.1) |
| Clean-room | Section 5 rules | Automated checks that fail on files carrying third-party license headers or known marker strings in prompts, rules and templates |
| Dogfooding | Real use | From M1 the Issuno repository tracks its own work in `.issuno/` |

**Per phase**: a phase is done only when its row below is green on every target that has a free CI runner, and targets that can only be cross-compiled are smoke-tested another way (or listed as best-effort).

| Phase | Test focus added |
|---|---|
| M0 | Build on all targets, version output, binary-size and startup measurements recorded, CI generated from sources and checked for drift (4.25) |
| M1 | Format goldens, round trips, parser fuzzing, CLI e2e harness, exit-code table, `--json` schemas |
| M2 | Graph and id property tests, index rebuild and corruption tests, first benchmark repositories |
| M3 | Merge-driver properties, multi-clone git scenarios, lease and lock races with several processes, clock-skew cases |
| M4 | MCP scripted client, permissions and injection fixtures, stdout cleanliness |
| M5 | TUI snapshots, accessibility checks of the TUI (4.23) |
| M6 | Playwright suite, accessibility audit, local-server security tests (host/origin/token), live-update latency |
| M7 | Sync contract tests, idempotency, public-repository redaction warning, rate-limit and offline behavior |
| M8 | Full-cycle scenario with a scripted agent; worktree and merge-slot races |
| M9 | Recorded model responses, key-handling and egress opt-in tests |
| M10 | Formula, gate and compaction scenarios; `prime` output snapshot tests |
| M11 | Scanner golden outputs per language, reconcile cases (rename, ghost), map self-check |
| M12 | Import checks and license-clean fixtures per source; verify preservation and round-trip only for documented supported fields, and report unmapped data |
| M13 | Release checklist, install-script tests on clean machines, upgrade path from the previous release, documentation link check |

### 4.23 Accessibility

Accessibility is a requirement from the first TUI and web screens, not a polish step.

**TUI**

- Nothing is conveyed by color alone: statuses, priorities and conflicts have a text label or distinct glyph as well as a color. `NO_COLOR` and `--color never` produce a fully usable interface.
- A high-contrast theme (already listed in 4.12) and an ASCII-only mode (`ui.ascii`, also chosen automatically when the locale or terminal cannot show the glyphs) are provided. Wide characters (CJK, emoji) are measured correctly so layouts do not break.
- Everything is reachable by keyboard; there is no mouse-only action. A screen works at 80×24 and degrades gracefully below it (a clear "terminal too small" message instead of garbled output).
- Screen-reader friendly path: the non-interactive `--plain` output is linear, has no box drawing and no animation, and every TUI screen has an equivalent command (this follows from principle 5 in 4.1). The TUI avoids constant redraws and spinners that flood a screen reader; animation is off when `NO_COLOR`-style or reduced-motion preferences are set.

**Web**

- Target WCAG 2.2 level AA: semantic HTML landmarks and headings, visible focus, logical tab order, sufficient contrast in every theme, text resizable to 200 % without loss, labels and names for every control.
- **Drag-and-drop on the Board has a keyboard and single-pointer alternative** (the same move command as in the TUI, and a "move to…" menu on each card).
- Live updates (4.12) are announced politely through live regions and throttled, so a busy agent does not make the page unusable; focus is never moved by an update.
- Respect `prefers-color-scheme`, `prefers-contrast` and `prefers-reduced-motion`; the Map screen's animations are optional.
- The Map and the dependency graph (screens 5 and 6) always have a **text alternative**: a navigable tree or table of the same elements and relationships.
- The frontend technology choice (open question 1) must include an accessibility audit of the prototype; a technology that cannot expose a real DOM and accessible names for the main screens does not qualify for them.
- Automated checks (an engine such as axe) run in the Playwright suite and fail the build on new violations; manual keyboard-only and screen-reader passes are part of the M6 and M13 checklists.

### 4.24 Language policy

- Issuno is **English only**: all UI text, CLI output, help, error messages, built-in prompts, templates, documentation and repository content are in English, and no translations are shipped or accepted into the repository.
- User content (item titles and bodies, comments) is the user's own text and is stored and displayed as written, including any Unicode (4.15 and 4.18 cover normalization and file names). That is data, not localization.
- All user-visible strings live in one string layer and are not assembled by concatenation, so that localization could be added later without touching the code that uses them. This is a design constraint only; no locale switching, language setting or translated resources exist in 1.0.
- Built-in AI prompts are English; the response language is not configurable in 1.0 (4.9).

### 4.25 Packaging, distribution and CI

**Artifacts**

- Archive per target (`issuno-<version>-<os>-<arch>.tar.gz`, `.zip` for Windows) holding the binary, the license and the `NOTICE`; shell completions and, optionally, man pages are generated from the CLI definition (4.6) so they cannot drift.
- Every release publishes a checksums file, signatures and an SBOM listing the dependencies and their licenses. Signing and notarization details are open question 3.
- The aim is reproducible builds (same source and toolchain, same bytes); where that is not yet possible, the release notes say so.
- Versioning follows semantic versioning for the CLI, with the format and machine interfaces versioned separately (4.18). Channels: `stable` and `nightly`.

**Channels** (extends 4.14): GitHub Releases; a Homebrew tap; an install script that verifies the checksum, installs per user, and needs no elevated rights by default; Scoop and winget; an optional npm wrapper that only downloads the verified binary. Self-update (`issuno upgrade`) never runs automatically and checks the same signature; whether it ships in 1.0 is open question 17. The Linux static-linking question (musl or minimal glibc) stays open question 3.

**CI**

- Workflows are **generated from CUE** definitions kept in the repository; the generated YAML under `.github/workflows/` is committed, and CI fails when it differs from a fresh generation. Nobody edits the YAML by hand.
- **mise** pins and installs every tool used locally and in CI (JDK for Gradle, CUE, formatters, test helpers), so a contributor and CI run the same versions. The JDK is a **build-time** tool only; the product still has no JVM dependency (4.1, principle 4).
- Runs on free GitHub-hosted runners; each target is built on a runner that matches it where one exists, with a matrix for macOS, Linux and Windows and Linux arm64 where a free runner is available. No paid CI services are required to build, test or release.
- Jobs: build and unit tests per target; e2e, MCP, sync-contract and security suites; TUI snapshots; web build and Playwright; benchmark job (4.15); clean-room and license checks (5.2); spec checks (links and anchors resolve, the changelog row exists, no non-English content per 4.24); release job on a version tag that builds, checksums, signs and publishes.
- Changes land through pull requests with the checks above required; branch protection and a squash-merge policy are configured on the repository, not in this document.
- Caching of Gradle and Kotlin/Native toolchains is allowed but a cold-cache build must always be possible and is verified on a schedule.

---

### 4.26 Operational contracts and acceptance scenarios

Use the inventory as inspiration, not as a promise to clone every upstream feature. This section defines Issuno-specific behavior where the upstream models differ. The alpha still follows the phases in section 6. Features scheduled later must not appear as active controls in alpha.

#### 4.26.1 Recoverable local state (M1–M3)

Markdown remains authoritative. The M3 design below is the **draft proposal**, not an implementation contract, until the owner resolves [[m3-decisions|D11]]. In particular the bullets do not settle the claim scope, lease location or format, clock/conflict policy, or journal placement. The backup and restore requirements are independent of those choices.

- Markdown is authoritative for task content. A worktree's index view is keyed by repository identity plus checkout/ref; the shared claim registry is scoped to the repository and task ID. Within the same local Git common directory, two linked worktrees with different versions of one task must not overwrite each other's indexed content or acquire two exclusive leases. Cross-host exclusivity is outside alpha and requires one shared authority that grants claims and fences updates. Sync and a shared remote URL are not that authority.
- Journal mutations with an operation ID and expected predecessor revision. Use same-directory atomic replacement for a task file, then record commit of the operation and update the index. On restart, roll forward or mark conflict using recorded hashes; never acknowledge an incomplete write twice. Index rebuild is safe and must not rewrite task content, recreate a released lease or erase unresolved conflicts.
- A lease has an owner, opaque generation and expiry. Claim checks readiness and acquires the lease in one operation. Renewal, release and agent-driven updates that require ownership reject an old generation after takeover. Show losing agents who holds the task and when they can retry; never print lease secrets. Generation checks fence only operations mediated by Issuno, not direct edits or external tools. Distinguish offline or unavailable remote authority from local task readiness; never offer a global claim based on local state.
- Concurrent edits to the same human-authored text, dependencies or acceptance criteria expose a reviewable conflict rather than being silently overwritten by a wall clock. A task conflict blocks claim and publication for that task, not reads and unrelated work.
**Independent backup and restore requirements.**

- A backup manifest records format version, repository identity and checksums. Restore previews changes, validates before writing, and never overwrites a newer workspace implicitly. Archive and compaction keep stable IDs, references and enough audit data to explain why an item was closed.

**Acceptance after D11:** Race two processes in linked worktrees for the agreed claim scope and test the chosen independent-clone behavior. Kill the writer between file replacement and index update; reopening recovers exactly one visible edit. After takeover, the old agent cannot close the task through Issuno. Confirm rebuild preserves outstanding conflicts and distinct branch content. **Independent acceptance:** corrupt-archive restore preview changes no tracked Markdown.

#### 4.26.2 GitHub Sync: plan, verify and resume (M7)

**D11 proposal, not a chosen default:** use `ask` in all environments; unattended runs record unresolved conflicts and continue with independent items, without prompting. `newest` would be explicit opt-in and usable only with comparable field timestamps. A GitHub issue's `updated_at` is issue-wide, not a field timestamp. Conflict storage, exit status, non-interactive detection and candidate identity remain open; the safety rules below apply regardless of the chosen defaults.

- Identify a remote by host and stable repository/issue identity, not by issue number alone. Keep a durable last-synced field snapshot and apply only intended fields. Preserve manually written remote text outside managed sections. A moved or renamed repository needs identity revalidation; remap only on explicit acceptance.
- Show the target, direction, actual field changes, required permissions and unavailable capabilities in the dry run. Dry run must not write local tasks, acknowledge remote diffs or modify the remote. Closing an existing issue and publishing a note are distinct, visible operations; internal notes and credentials never leave the repo by default.
- Each remote mutation has an operation ID and durable result/checkpoint. If a request times out after possible success, reconcile before retrying: use identity or an Issuno marker, not title matching. A failed item can resume independently; distinguish conflict, rate limit, missing permission, unsupported capability, and ambiguous outcome. Retain the last good snapshot when synchronization fails.
- Re-fetch or compare the relevant remote state immediately before applying a reviewed plan. If it changed, regenerate the plan or expose that field as a conflict. Do not approve a gate from an older green commit, skipped job or different workflow.

**Acceptance:** Simulate a successful create followed by a lost response, a rate limit mid-batch, an edited remote body between preview and apply, and unavailable sub-issues. Expect one issue, resumable progress, no lost external text, and an explicit fallback. A second dry run after successful apply is empty.

#### 4.26.3 Agent review and workspace scope (M3, M4, M8, M13)

- Use an explicit project selector for every cross-project mutation. Workspace views retain repository badges and display prerequisites outside the selected project/milestone rather than treating them as resolved. Claim/close rechecks required external state; unknown state is distinct from satisfied. Tags remain contexts within a project unless an explicit migration maps project, task IDs and prerequisites.
- Before starting parallel streams, show write sets, shared services/fixtures, environment requirements and the proposed merge order. A path collision or explicitly shared write resource keeps streams serial unless a separate isolated resource is configured. A handoff carries the task/lease, revision, remaining acceptance criteria and evidence; it never claims verification that did not run.
- Split discovery from execution. AI planning and agent-generated changes are previews with context, scope and acceptance criteria before apply. Built-in model calls show provider/model, which task excerpts or files are sent, and expected or observed usage. No unconfigured outbound model or hidden fallback; show disabled/offline states and make any provider fallback explicit. Keep CLI, TUI and web fully usable for local task work with AI off.

**Acceptance:** With duplicate short IDs in two projects, a bulk mutation without project scope refuses to choose. A filtered graph displays an unresolved dependency outside the filter. Two streams sharing one fixture start serially. Declining an AI proposal writes nothing and leaves the task unchanged.

#### 4.26.4 Architecture provenance, exports and migrations (M11–M12)

- Persist evidence with each observed element: scanner/version, source path and revision, and the reason for inferred task links. Manual links are distinct from inferred links. Keep stable element IDs on confident renames and present uncertain matches for review; missing source creates a ghost, not a silent deletion of manual metadata.
- Historical views are read-only and open matching source at the selected revision. Mark working-tree changes explicitly. Public exports are opt-in snapshots with a manifest and a preview of included projects, tags, sections and revisions. Default to excluding private notes, agent memory, auth data, local absolute paths, hidden records and unpublished source; a dependency outside the export gets an opaque reference, not a content leak.
- The importer previews counts, ID mappings, dropped/unmapped fields and unresolved links for all five sources. Preserve foreign IDs with provenance, stage writes before activation and keep the origin untouched. Re-importing the same version does not create duplicates. Report unsupported data explicitly rather than claiming full fidelity.

**Acceptance:** Re-scan a renamed component and keep its manual task link; inspect a historical revision after the current file moves. Generate a filtered export and verify excluded content is absent from both rendered pages and serialized search data. Run each import fixture twice and match IDs and counts.

#### 4.26.5 Cross-interface behavior and design coverage (M4–M8, then per feature phase)

- Keep ordering, readiness reasons, conflict states and action availability consistent between CLI, TUI, web and MCP. Use the same revision token for conditional edits; an outdated tab or disconnected client refreshes/resyncs without dropping the current selection or committing a stale form. On the web, bind to loopback by default and protect state-changing endpoints from cross-origin requests. MCP stdio keeps logs off stdout and restricts file access to the approved root.
- Every control needs a visible focus state and keyboard equivalent; drag-and-drop has a Move command. Status uses a label or icon plus text, never color alone. Shortcut handlers yield to text editors. TUI supports narrow/no-color fallback; web screens preserve usable keyboard order, readable zoom and accessible names. Document an alternative for any spatial view, such as a dependency list or C4 tree.
- Design examples for first delivery: **Overview / Inbox** (ready, blocked, waiting for human, expired lease); **List and task detail** (a blocker reason, dependency follow-through, ready-to-claim, claimed by someone else); **Setup wizard** (new vs import, preview, conflict); **Sync** (dry run → per-field conflict → retry); **Agents** (stream isolation, local claim scope, unknown remote authority, claim expired and handoff); **Map** (draft vs observed, then revision comparison with a read-only label). Show loading, empty, error/offline, keyboard focus and destructive confirmation only where relevant. Keep design examples, implemented features and future scope visibly distinct.

**Acceptance:** Complete one task from create through dependency, claim, checklist and close in web and TUI without a mouse; CLI and MCP return the same final state. Test high contrast and no color, a stale edit in a second client and reconnection after an event gap. The full list of section 4.12 is a roadmap: acceptance for each screen begins at its phase, not at alpha.

## 5. Licenses and clean-room implementation plan

| Source | License | What is allowed | What Issuno does |
|---|---|---|---|
| CCPM | MIT | Use and copy, keeping the notice | Takes process ideas; does not copy code |
| Backlog.md | MIT | Same | Takes format and UI ideas; does not copy code; file format compatibility only through import |
| Beads | MIT | Same | Takes model ideas (hash ids, dependency types, ready, leases, formulas, compaction); does not copy code |
| groma.md | MIT | Same | Takes ideas from the C4 model and the visualization; writes code, scanners and assets from scratch |
| Task Master | **MIT + Commons Clause** (not plain MIT; not OSI open source) | The MIT permissions apply except the right to "Sell" the software; per its `docs/licensing.md`, selling it, offering it as a hosted service and building competing products based on it are not allowed | Uses **nothing** from it: no code, prompts, rule files, config schemas, texts or assets, not even paraphrased line by line. Only publicly documented behavior is reimplemented from scratch (section 5.1) |

Clean-room implementation rules:

1. The implementation is written from this specification, not from the source code. A developer (human or agent) writing a module does not open the corresponding code of the sources; if needed, another participant looks it up and passes on a description of the behavior in their own words.
2. AI prompts, instruction texts for agents, comment templates and editor rules are our own.
3. Source formats are read only by importers (`migrate`), based on public documentation and sample files.
4. Icons, logos, fonts and map colors are our own.
5. The `NOTICE` file lists the sources of ideas with links; this is an acknowledgement, not an inclusion of code.
6. Issuno license: MIT or Apache-2.0 is proposed (open question).
7. Task Master rules are in 5.1 and are stricter than rules 1–6 for the other sources; the review checklist is in 5.2.

### 5.1 Task Master and the Commons Clause

**What the license is.** Task Master is published under the MIT License plus the "Commons Clause" condition (see its `LICENSE` and `docs/licensing.md`). The condition removes the right to "Sell" the software: providing it to third parties for a fee or other consideration, including hosting or consulting and support services, as part of a product or service whose value derives entirely or substantially from the software. Because of that restriction it is source-available but not open source in the OSI sense, and it is not compatible with treating its files as freely reusable MIT code.

**What Issuno does about it.**

- Issuno contains **no Task Master code, prompts, rule files, configuration schemas, templates, texts or assets**, and does not port, transliterate or machine-translate any of them to Kotlin.
- Issuno does not depend on Task Master at runtime or build time: it does not bundle, download, embed or call the `task-master-ai` package or its tools.
- Only **publicly documented behavior** (for example what a command is for and what its inputs and outputs are, as described in public documentation) is reimplemented, from scratch, in Issuno's own design and words. Issuno's tool names, command names, prompt texts, data schemas and rule profiles are its own and are not copies of Task Master's.
- The Task Master importer (`migrate --from taskmaster`) reads the user's own `tasks.json` data at runtime; it embeds no Task Master files. Its test fixtures are written by Issuno's contributors and are not copied from the Task Master repository or its examples.
- The reason for the strictness is to keep Issuno clearly outside the Commons Clause's scope and free to be distributed under its own license, including in services or support offerings. This section is a project rule, not legal advice.

**Rules for contributors.**

1. Do not copy, paste, translate, or closely paraphrase anything from the Task Master repository or package: source, prompts, rule profiles, schemas, README text, screenshots or icons.
2. If you must understand Task Master behavior, use its public documentation or observe the tool as a user, and write down the behavior in your own words in this specification (section 2.4) or in an issue; implement from that description. A contributor who has studied Task Master source code in detail does not implement the corresponding Issuno module; another contributor does (the rule 1 of the clean-room process).
3. Do not add a dependency that vendors or wraps Task Master, and do not add files under a Commons Clause license.
4. State in the pull request description which sources of ideas you used, including any use of Task Master documentation.
5. Agents working on this repository follow the same rules: they must not be given Task Master files as context for writing code or prompts.

### 5.2 Review checklist and dependency license policy

Every pull request that touches code, prompts, templates, rule profiles, fixtures or assets is reviewed against this checklist (it is also the intended content of the pull request template):

- [ ] No code, prompt, rule file, schema, text or asset copied or closely paraphrased from any source project (section 5, rules 1–5).
- [ ] **Task Master:** nothing from Task Master is used; behavior was described from public documentation or observation only; no Task Master file or package is vendored, wrapped or called (5.1).
- [ ] Test fixtures and sample data are written for Issuno; none are copied from a source project.
- [ ] Any new dependency has a license on the allowlist below and is pinned with a checksum.
- [ ] No third-party license header appears in a new file; attribution of ideas goes into `NOTICE` only.
- [ ] If the change affects behavior described in this specification, the specification and its changelog row (section 9) are updated in the same pull request.
- [ ] New user-visible text is English and goes through the string layer (4.24).

**Dependency license policy.** Allowed by default: MIT, Apache-2.0, BSD-2/3-Clause, ISC, and Zlib-style permissive licenses. Needs a recorded decision in the pull request before use: MPL-2.0 and other weak copyleft, EPL, and anything not listed. Not allowed: licenses with a non-commercial or "no-sell" condition (the Commons Clause, Elastic License, BSL and similar), network-copyleft or strong-copyleft licenses (AGPL, GPL) for linked code, and code with no license. A license check in CI (4.25) lists every dependency's license and fails on a disallowed one; the SBOM published with releases comes from the same data.

---

## 6. Implementation phases

| Phase | Result | Definition of done |
|---|---|---|
| **M0. Skeleton** | Gradle KMP, build targets, CI on GitHub Actions with binaries for all OSes, `issuno --version` | The binary builds and runs on macOS, Linux, Windows |
| **M1. Core and format** | Model, Markdown format with markers, `init`, `new/edit/show/list/move/close`, subtasks, criteria, comments, notes, `--json`/`--plain` | Golden tests for the format, e2e CLI tests |
| **M2. Index, dependencies, ready** | SQLite index, typed deps, `ready/next/blocked`, `graph`, `validate/fix`, search, tags, id modes | Property tests for the graph and ids |
| **M3. Merging and branches** | op-log, merge driver, reading across branches, index shared across worktrees, leases and heartbeat, `claim` | Merge tests on real git repositories |
| **M4. MCP** | stdio server, levels, lazy discovery, resources, prompts, `agents install` for Claude Code and Codex | An agent completes the "ready → claim → note → close" scenario via MCP |
| **M5. TUI** | Mosaic: Overview, Board, List, Detail, Graph, Milestones, Drafts, Documents, Decisions, Settings, command palette | TUI screenshot tests |
| **M6. Web** | Ktor server, REST + WebSocket, frontend with the same screens, drag-and-drop, live updates | Playwright tests |
| **M7. GitHub sync** | Two-way sync, sub-issues, labels, progress comments, per-field conflicts, import, Sync screen | Contract tests + a manual run on a test repository |
| **M8. Planning and agents** | PRD, epics, `prd parse`/`decompose` in `agent` mode, streams, `epic start/merge`, worktree, `loop`, `autopilot`, swarm, merge-slot, Agents screen | Full-cycle scenario on a demo project |
| **M9. AI builtin** | Providers, roles, complexity, expand, research, scope, cost tracking, Complexity and Research screens | Tests on recorded model responses |
| **M10. Formulas, gates, memory** | Formulas, molecules, wisps, gates (human/timer/gh), `remember/kv`, `compact`, `prime` | e2e scenarios |
| **M11. Architecture map** | Scanners (Kotlin, Java, TS/JS, Go, Python, Rust, Swift), reconcile, lint, Map screen (Iso/2D/Layers), task pins, time machine, static export | The map of Issuno itself is built and matches a manual check |
| **M12. Import and other trackers** | `migrate` from CCPM, Backlog.md, Beads, Task Master, groma; adapters for GitLab, Jira, Linear | Repeatable import of demo repositories with preserved supported fields and explicit omissions |
| **M13. Release 1.0** | Documentation, installers, Workspace, Statistics; English-only UI with all user-visible strings in one string layer (4.24) | Release checklist |

The first "alpha" slice that is useful every day: M0–M6 + GitHub sync from M7. Use the behavioral acceptance scenarios in section 4.26 alongside the phase checks; later workflows stay marked as planned.

**Cross-cutting definition of done.** Besides its own row, every phase must (1) keep the budgets in 4.15 or amend them with a reason, (2) add the tests listed for it in 4.22 and keep the CI generated from CUE and green on free runners (4.25), (3) respect the security rules in 4.16 for the features it adds (for example, M4 ships with MCP permissions and M6 with host/origin checks), (4) satisfy the accessibility requirements in 4.23 for the screens it adds, (5) use the exit codes and error shape from 4.19, (6) leave the specification and its changelog up to date (section 9).

---

## 7. Open questions

1. Web frontend: Compose for Web (Wasm) or Kotlin/JS with the DOM? Decide based on a prototype of the Map screen (SVG, thousands of elements) and the bundle size.
2. YAML on Kotlin/Native: kaml (if native is supported) or our own minimal writer/parser for frontmatter.
3. Static build on Linux (musl) and binary signing on macOS/Windows.
4. Issuno license: MIT or Apache-2.0.
5. Should the op-log be kept in git forever, or periodically collapsed (snapshot + truncate)?
6. Native GitHub dependencies (blocked by) and Issue Types: availability in the REST API for all repositories; behavior when they are absent is described in 4.8.
7. Whether to use GitHub Projects v2 (GraphQL) for status and priority fields, or whether labels are enough.
8. How many architecture scanners are needed in the first version, and whether to make them plugins in separate processes (like groma's workers).
9. Default id prefix (`is-` or derived from the repository name).
10. Support for collaboration without git (local only) and through a remote `issuno serve` server — is such a mode needed?
11. For fields explicitly eligible for timestamp-based conflict resolution, what makes timestamps comparable, and should Issuno use wall-clock time with a skew tolerance or a hybrid logical clock? Do not use timestamps for fields whose merge policy is still open (4.5, 4.8, 4.21; D11 B1).
12. Private work in a public repository: should there be items that are never committed and never synced (for example a git-ignored `.issuno/local/` area, or a `visibility: private` field), given that `.issuno/` is meant to be committed?
13. User experience of the trust step for repository-supplied commands (4.16): trust per repository and command hash, an explicit `issuno trust` command, an interactive prompt only in a TTY, and what agents without a TTY see.
14. Calibration of the performance and size budgets in 4.15 after the M0 and M2 prototypes: which numbers become hard CI gates.
15. Support level for Windows (`mingwX64`): first-class on every feature, or best-effort for some (file watching, locks, worktrees, MCP SDK availability)?
16. Authentication and authorization model for MCP over HTTP and REST when bound to a non-loopback address or used with a remote `serve` (ties to question 10): static token, per-client tokens, or something else.
17. Should `issuno upgrade` (self-update) exist in 1.0, or is updating left to the package managers and the install script (4.25)?
18. Telemetry: none by default (4.16); is even an opt-in, anonymous usage counter acceptable for this project?
19. Redaction scope (4.16): how aggressive the secret detector should be, how to handle false positives, and whether redaction rewrites stored item text or only outgoing and logged copies.
20. Whether the generated config and `--json` schemas are published as files in the repository (for editors and agents) and under which path.

21. Which screens need a Figma design before implementation? The frame mapping in section 4.12 records what exists. Proposal: finish missing states for Overview, Agents and Settings, and design the Init wizard before M5/M6; the rest follow their phases. Also decide whether every one of the 22 screens is in scope for 1.0 in both the TUI and the web.
22. Ids and actors in the UI: adopt `ISS-<n>` and `@agent-<n>` as the displayed style (which implies `counter` mode and a different actor format), or update the mockups to the hash style `is-a1b2` and `agent:<name>` (ties to question 9).
23. Design tokens: should the Foundations variables be exported into the repository (for example a tokens file that the web theme and the TUI palette are generated from) so that code and design cannot drift? The file also needs a high-contrast mode and tokens for the ready, deferred and cancelled statuses and the P0–P4 priorities.
24. Behaviors present only in the design: sync direction (push only / pull only / both), PRD versions, review (accept, edit, reject) of an agent-proposed breakdown, "Import PRD", the "Link" action on an item, the graph "Layout" control and "graph issues" panel, and the board's bottom bar. Which become spec requirements?
25. TUI design: the file uses the Pyrlyn TUI Kit vocabulary while this spec chooses Mosaic. Confirm that the kit is only a design vocabulary implemented with Mosaic components, whether the remaining TUI screens need designs, and what the "Terminal" entry in the web sidebar is meant to be (an embedded terminal view, a link to docs, or a leftover).

---

## 8. References

- CCPM — https://github.com/automazeio/ccpm (v1 branch: https://github.com/automazeio/ccpm/tree/v1)
- Backlog.md — https://github.com/MrLesk/Backlog.md
- Beads — https://github.com/steveyegge/beads
- Task Master — https://github.com/eyaltoledano/claude-task-master
- groma.md — https://github.com/MrLesk/groma.md
- groma.md live demo — https://mrlesk.github.io/groma.md/architecture/auto/?view=iso&hide=
- UI design (Figma, source of truth for layout, components and tokens; section 4.12) — https://www.figma.com/design/coymZROnrdqlV0JJtpwRT5/Issuno-%E2%80%94-UI
- Kotlin MCP SDK — https://github.com/modelcontextprotocol/kotlin-sdk
- Mosaic — https://github.com/JakeWharton/mosaic
- Clikt — https://github.com/ajalt/clikt
- Ktor — https://ktor.io
- SQLDelight — https://github.com/sqldelight/sqldelight
- okio — https://github.com/square/okio
- GitHub REST API, sub-issues — https://docs.github.com/en/rest/issues/sub-issues

- Task Master license — https://github.com/eyaltoledano/claude-task-master/blob/main/LICENSE and https://github.com/eyaltoledano/claude-task-master/blob/main/docs/licensing.md
- Commons Clause — https://commonsclause.com/
- Model Context Protocol specification — https://modelcontextprotocol.io/specification
- WCAG 2.2 — https://www.w3.org/TR/WCAG22/
- NO_COLOR — https://no-color.org/
- XDG Base Directory specification — https://specifications.freedesktop.org/basedir-spec/latest/
- RFC 3339 (timestamps) — https://www.rfc-editor.org/rfc/rfc3339
- Semantic Versioning — https://semver.org/

Research screenshots: the `agent-tasks-research/` folder (in the repository — `docs/research/screenshots/`), listed in section 3.

---

## 9. Rule for agents: extend this specification

**Every agent (and human) who reads this file must extend the specification.** If you notice that something is missing, outdated, or contradicts the code or the sources, add it here, not only to your own report.

How to do it:

1. Before starting work, read the sections relevant to your task and check them against the current code and the sources (section 8).
2. If a feature from CCPM, Backlog.md, Beads, Task Master or groma.md is missing, add a row to the inventory (section 2 or 3) stating how it works and where it is in the source code, and describe how it fits into the unified design (section 4).
3. If your implementation decision differs from the specification, update the specification in the same PR and briefly explain why. For UI changes, also check the Figma file (section 4.12) and update it, or leave a comment there, so the design and the text stay in sync.
4. Move resolved open questions (section 7) into the relevant design section as an accepted decision; add new questions to section 7.
5. Write in your own words: do not copy code, prompts or texts from the sources (section 5).
6. Add a row to the changelog below.

### Specification changelog

| Date | Who | What changed |
|---|---|---|
| 2026-12-13 | Claude (research) | First version: inventory of the five sources, UI inventory with screenshots of the groma.md live demo, unified design on Kotlin/Native |
| 2026-12-13 | Claude | Translated the whole specification into English |
| 2026-12-13 | Pickme (research) | Audited current upstream documentation; added operational contracts, UI coverage and acceptance scenarios; corrected conflict and CI gate defaults |
| 2026-12-13 | Pickme | Scoped alpha claims to linked local worktrees; clarified remote authority and stale generation limits |
| 2026-12-13 | Grok Bot | Added sections 4.15–4.25 (non-functional requirements, security and threat model, configuration reference and precedence, format conventions and schema versioning, errors and exit codes, logging and observability, offline behavior, testing strategy per phase, accessibility, language policy, packaging/distribution/CI); added 5.1 (Task Master and the Commons Clause) and 5.2 (review checklist, dependency license policy); corrected the Task Master license in 1.2, 2.4 and 5; made Issuno English-only (removed "i18n ru/en" from M13 and the Russian locale from 4.12, removed the language setting); added a cross-cutting definition of done under section 6; added open questions 11–20; added the glossary (section 10) and references; recorded the Figma file as the UI design source of truth in 4.12 and section 8, with a page-to-screen mapping, gaps in both directions and open questions 21–25 |
| 2026-12-13 | Grok Bot | Merged main (PR #2) into PR #1 and resolved SPEC.md conflicts: kept both sides' changes, renumbered PR #1 section 4.15 "Operational contracts and acceptance scenarios" to 4.26 (subsections 4.26.1-4.26.5) and updated its cross-references; aligned the sync.conflict default in 4.17 with 4.8; kept the changelog rows of both pull requests |

| 2026-12-13 | Pickme | Linked the UI specification to 27 exact Figma nodes; refreshed coverage for Overview, Agents, Settings, Milestones, Decisions and read-only revision comparison |

---

## 10. Glossary

| Term | Meaning in this specification |
|---|---|
| **Item** | The unit of work: a task, epic, bug, spike and so on, stored as one Markdown file with frontmatter (4.2) |
| **Record** | Any entity stored as a file under `.issuno/` (item, PRD, doc, decision, milestone, formula and others) |
| **Epic** | An item of type `epic` that groups child items, usually produced from a PRD |
| **PRD** | Product requirements document that is the input to planning (4.2) |
| **Subtask** | An item with a parent, identified as `<parent>.<n>` (4.4) |
| **Draft** | An item in `drafts/` that does not take part in `ready` (4.2) |
| **Tag (context)** | A named slice of items, for example per branch or feature; unrelated to labels (4.2) |
| **Label** | A free-form marker on an item, mirrored to GitHub labels (4.8) |
| **Status / category** | A configurable state of an item and the fixed class it belongs to (backlog, active, done and so on) (4.4) |
| **Ready** | Computed set of items that can be started now: no open blocking dependencies, no active lease, not deferred (4.4) |
| **Lease** | A time-limited claim by a human or agent on an item, kept alive by heartbeats (4.5) |
| **Heartbeat** | A periodic lease-renewal signal; expiry and reclaim behavior are pending D11 A3 |
| **Claim** | Atomically taking an item for work by acquiring a lease |
| **Gate** | An item that waits for a condition: a human, a timer, a CI run or a pull request (4.2, 4.8) |
| **Formula / molecule / wisp** | A reusable process template; an instance of it as linked items; an ephemeral molecule kept out of permanent history (4.2) |
| **Stream** | An independent line of work inside an item, with its own files and agent (4.2) |
| **Swarm** | Several agents working on the ready items of one epic (4.10) |
| **Merge slot** | A queue position that serializes merges of parallel agents' branches (4.10) |
| **Worktree** | A git working directory for a branch; used to isolate parallel agents (4.5) |
| **Op-log** | Append-only per-client log of changes, used for merging, history and audit (4.5) |
| **Index** | The disposable SQLite database derived from the files (4.5) |
| **Merge driver** | Git merge strategy registered by Issuno for `.issuno/` files (4.5, 4.18) |
| **Tier** | A named subset of MCP tools (core, standard, all) (4.7) |
| **Agent mode / builtin mode** | Whether the connected agent does the AI work or Issuno calls a model itself (4.9) |
| **Prime** | The compact context Issuno gives an agent at session start (4.10) |
| **Compaction** | Archiving old closed items and keeping a short summary in `memory/` (4.5) |
| **Arch element / map** | A node of the C4 model and the whole model stored in `arch/` (4.11) |
| **Observed / authored / draft / ghost / virtual** | Origin of an architecture element: found by a scan, added by hand, found but unconfirmed, no longer in the code, or synthetic (4.2, 4.11) |
| **Task pin** | A marker on the map showing an item attached to a component (4.11) |
| **Tracker adapter** | The component that maps Issuno items to an external tracker such as GitHub (4.8) |
| **Synced hash** | Hash of an item's synchronized state at the last sync, used to detect which side changed (4.8) |
| **Schema version** | Integer version of the `.issuno/` format (4.18) |
| **Trust (of a repository)** | The user's explicit approval for Issuno to run commands defined in the repository's configuration (4.16) |
| **Clean-room** | Implementing from descriptions of behavior, without reading or copying the sources' code (5) |
| **Commons Clause** | A license condition added to MIT that removes the right to sell the software; used by Task Master (5.1) |
| **OKF profile** | The Markdown-based record format used for the architecture map, semantically compatible with groma.md (4.3) |
| **MCP** | Model Context Protocol, the interface through which agents call tools and read resources (4.7) |
