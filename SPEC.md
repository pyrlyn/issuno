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
   - 4.15 Operational contracts and acceptance scenarios
5. Licenses and clean‑room implementation plan
6. Implementation phases
7. Open questions
8. Reference links
9. Rule for agents: keep improving this specification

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
| Task Master | AI task management from PRDs, MCP | Node.js | MIT + Commons Clause, © 2025 Eyal Toledano, Ralph Khreish | https://github.com/eyaltoledano/claude-task-master |
| groma.md | Deterministic C4 architecture map in Markdown | TypeScript, Bun | MIT, © 2026 Alex Gavrilescu | https://github.com/MrLesk/groma.md |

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

The Commons Clause license forbids selling Task Master and, according to `docs/licensing.md`, building competing products on its code. Therefore Issuno takes only the **ideas** of the features and writes everything from scratch, without copying code, prompts, rule files or assets (section 5).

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
3. **Painless merging.** Hash identifiers (Beads) or a counter with reservation (Backlog.md), as configured; field-level merging with timestamps (Backlog.md); an operation log for conflict resolution (replacing Dolt from Beads).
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
  config.yml              # project, statuses, labels, id_mode, sync, ai, ui, hooks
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
- **Merging**: `issuno merge-driver` is registered as a git merge driver for `.issuno/**/*.md`. For independent frontmatter fields, preserve the changed fields from each side. A comparable `field_updated_at` can resolve a concurrent scalar update only for a field with an explicit newest-value policy; dependency and acceptance-criteria conflicts follow section 4.15.1. Set-like lists merge against the common base, including recorded deletions; the body is merged by section, and when the same section was changed concurrently, both versions are kept with a conflict marker and the task gets the `conflict` label. Op-log files are append-only and each client has its own, so they never conflict themselves.
- **Across branches** (Backlog.md): `issuno` reads tasks from active branches (`git ls-tree`, without checkout), shows where a task was last changed, and takes those ids into account when issuing new ones.
- **Worktree**: linked worktrees of one local Git checkout share the index and claim registry in its Git common directory. Independent clones of the same remote do not share either.
- **Locks**: a file lock for id issuance and for leases; a lease is written both to the file (for visibility in git) and to the index.
- **Backup and export**: `issuno export --format jsonl|json|md|csv`, `issuno backup` to an archive.
- **Compaction** (Beads): `issuno compact --older-than 90d` moves closed tasks to `archive/` and writes a short summary to `memory/`; the summary is visible to agents in `prime`.

### 4.6 CLI

A single binary `issuno` (short alias `is`). Common flags: `--json` (machine output, stable schema), `--plain` (plain text for agents, no color or borders), `--watch` (redraw on changes), `--tag <t>`, `--root <path>`, `--quiet`, `--yes`. Exit code 0/1/2 (ok/error/nothing to do). Shell completion for bash, zsh, fish, PowerShell.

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
2. Only the remote side changed → applies it to the file. Only the local side → pushes. Both → a per-field merge: GitHub has `updated_at` on the issue, Issuno has `field_updated_at` on each field; for fields with no timestamp on the GitHub side, the `sync.conflict: ask|local|remote|newest` policy applies (default `ask`; in non-interactive runs this records an unresolved conflict and continues with independent items, without a prompt). `newest` is explicit opt-in and only usable when both field versions have comparable timestamps. The body is merged by sections.
3. `push`: creates missing issues (parents first), links sub-issues, updates fields, writes the progress comment.
4. Records the new `synced` hash and time.

**Safety** (inspired by CCPM): a check that the remote is not the template source repository; `--dry-run` shows the plan; rate limiting and retry with backoff; never deletes issues (only closes them); `import github` does not touch existing links.

**Follow-up bugs**: `issuno close <id> --followup "text"` creates a bug with `follow-up` pointing to the original item and, on synchronization, a link in GitHub.

**Tracker adapters** (an idea from Beads): a common interface `TrackerAdapter { pull(since), push(changes), map(item), capabilities }`; GitHub comes first, then GitLab, Jira, Linear, Azure DevOps, Notion. External ids are stored in `external[]`.

**Gates in GitHub**: `gh:run:<workflow>` opens when the configured workflow and required jobs succeed on the item's exact candidate commit; `gh:pr:<n>` — when the PR is merged.

### 4.9 AI layer (optional)

Two modes, switched in `config.yml: ai.mode`:

- `agent` (the default): Issuno does not call models. The commands `prd parse`, `decompose`, `expand`, `complexity analyze`, `research` hand the agent a structured assignment (context + a JSON schema for the response), and the agent returns the result through `decompose_save` / `complexity_save` or `--from-file`. Issuno validates it (cycles, references, required fields) and saves it. This is how CCPM works, and it is compatible with any agent.
- `builtin`: Issuno calls the model itself. Roles `main`, `research`, `fallback` (an idea from Task Master). Providers via Ktor HTTP: Anthropic, OpenAI-compatible ones (OpenAI, OpenRouter, Ollama, LM Studio, Azure), Google, Perplexity (research), as well as running local agent CLIs (`claude -p`, `codex exec`, `gemini`) as providers. Token and cost accounting in `reports/ai-usage.jsonl`, `issuno ai usage`.

AI operations: parse-prd (N tasks with deps, priority, details, test strategy), expand (subtasks, taking the complexity report into account), complexity (1–10, recommended number of subtasks, rationale), research (a question + the context of items and files, saved to a note), scope up/down, update-from (rewrite the tasks after N when the course changes), response language (`ai.language`). All prompts are Issuno's own, versioned in the binary, and can be overridden by files in `.issuno/prompts/`.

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
| 21 | **Settings** | Statuses, labels, id mode, sync, AI providers and roles, tests, hooks, agents, theme, language | all |
| 22 | **Init wizard** | Step-by-step setup, import from CCPM/Backlog/Beads/Task Master/groma | Backlog init, TM init |

Common elements: command palette and search (Ctrl K / `/`), keyboard shortcut help (`?`), toasts, a health indicator (index, sync, duplicate ids), a branch indexing indicator, light/dark/high-contrast themes, i18n (Russian and English from the first release), "open in editor", links with state in the URL (web), and all actions are available by both mouse and keyboard.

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
| Merge conflicts | ask | per field with timestamps | Dolt merge | none | scan reconcile | per-field merge driver + op-log + per-section conflict marker |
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

**Testing**: shared tests in `commonTest`; golden files for the format; property tests for the merge driver and the op-log; contract tests for `TrackerAdapter` with recorded API responses; e2e CLI tests on temporary git repositories; TUI screenshot tests (terminal buffer snapshots) and Playwright tests for the web.

**Distribution**: GitHub Releases with binaries, a Homebrew tap, an install script, Scoop/winget, an optional npm wrapper (as in Beads).

---

### 4.15 Operational contracts and acceptance scenarios

Use the inventory as inspiration, not as a promise to clone every upstream feature. This section defines Issuno-specific behavior where the upstream models differ. The alpha still follows the phases in section 6. Features scheduled later must not appear as active controls in alpha.

#### 4.15.1 Recoverable local state (M1–M3)

- Markdown is authoritative for task content. A worktree's index view is keyed by repository identity plus checkout/ref; the shared claim registry is scoped to the repository and task ID. Within the same local Git common directory, two linked worktrees with different versions of one task must not overwrite each other's indexed content or acquire two exclusive leases. Cross-host exclusivity is outside alpha and requires one shared authority that grants claims and fences updates. Sync and a shared remote URL are not that authority.
- Journal mutations with an operation ID and expected predecessor revision. Use same-directory atomic replacement for a task file, then record commit of the operation and update the index. On restart, roll forward or mark conflict using recorded hashes; never acknowledge an incomplete write twice. Index rebuild is safe and must not rewrite task content, recreate a released lease or erase unresolved conflicts.
- A lease has an owner, opaque generation and expiry. Claim checks readiness and acquires the lease in one operation. Renewal, release and agent-driven updates that require ownership reject an old generation after takeover. Show losing agents who holds the task and when they can retry; never print lease secrets. Generation checks fence only operations mediated by Issuno, not direct edits or external tools. Distinguish offline or unavailable remote authority from local task readiness; never offer a global claim based on local state.
- Concurrent edits to the same human-authored text, dependencies or acceptance criteria expose a reviewable conflict rather than being silently overwritten by a wall clock. A task conflict blocks claim and publication for that task, not reads and unrelated work.
- A backup manifest records format version, repository identity and checksums. Restore previews changes, validates before writing, and never overwrites a newer workspace implicitly. Archive and compaction keep stable IDs, references and enough audit data to explain why an item was closed.

**Acceptance:** Race two processes in linked worktrees: one claim wins. A second independent clone pointing at the same remote must not present its claim as exclusive across both clones. Kill the writer between file replacement and index update; reopening recovers exactly one visible edit. After takeover, the old agent cannot close the task. Rebuild an index containing two branch versions, then restore a corrupt archive in preview; neither action changes tracked Markdown.

#### 4.15.2 GitHub Sync: plan, verify and resume (M7)

- Identify a remote by host and stable repository/issue identity, not by issue number alone. Keep a durable last-synced field snapshot and apply only intended fields. Preserve manually written remote text outside managed sections. A moved or renamed repository needs identity revalidation; remap only on explicit acceptance.
- Show the target, direction, actual field changes, required permissions and unavailable capabilities in the dry run. Dry run must not write local tasks, acknowledge remote diffs or modify the remote. Closing an existing issue and publishing a note are distinct, visible operations; internal notes and credentials never leave the repo by default.
- Each remote mutation has an operation ID and durable result/checkpoint. If a request times out after possible success, reconcile before retrying: use identity or an Issuno marker, not title matching. A failed item can resume independently; distinguish conflict, rate limit, missing permission, unsupported capability, and ambiguous outcome. Retain the last good snapshot when synchronization fails.
- Re-fetch or compare the relevant remote state immediately before applying a reviewed plan. If it changed, regenerate the plan or expose that field as a conflict. Do not approve a gate from an older green commit, skipped job or different workflow.

**Acceptance:** Simulate a successful create followed by a lost response, a rate limit mid-batch, an edited remote body between preview and apply, and unavailable sub-issues. Expect one issue, resumable progress, no lost external text, and an explicit fallback. A second dry run after successful apply is empty.

#### 4.15.3 Agent review and workspace scope (M3, M4, M8, M13)

- Use an explicit project selector for every cross-project mutation. Workspace views retain repository badges and display prerequisites outside the selected project/milestone rather than treating them as resolved. Claim/close rechecks required external state; unknown state is distinct from satisfied. Tags remain contexts within a project unless an explicit migration maps project, task IDs and prerequisites.
- Before starting parallel streams, show write sets, shared services/fixtures, environment requirements and the proposed merge order. A path collision or explicitly shared write resource keeps streams serial unless a separate isolated resource is configured. A handoff carries the task/lease, revision, remaining acceptance criteria and evidence; it never claims verification that did not run.
- Split discovery from execution. AI planning and agent-generated changes are previews with context, scope and acceptance criteria before apply. Built-in model calls show provider/model, which task excerpts or files are sent, and expected or observed usage. No unconfigured outbound model or hidden fallback; show disabled/offline states and make any provider fallback explicit. Keep CLI, TUI and web fully usable for local task work with AI off.

**Acceptance:** With duplicate short IDs in two projects, a bulk mutation without project scope refuses to choose. A filtered graph displays an unresolved dependency outside the filter. Two streams sharing one fixture start serially. Declining an AI proposal writes nothing and leaves the task unchanged.

#### 4.15.4 Architecture provenance, exports and migrations (M11–M12)

- Persist evidence with each observed element: scanner/version, source path and revision, and the reason for inferred task links. Manual links are distinct from inferred links. Keep stable element IDs on confident renames and present uncertain matches for review; missing source creates a ghost, not a silent deletion of manual metadata.
- Historical views are read-only and open matching source at the selected revision. Mark working-tree changes explicitly. Public exports are opt-in snapshots with a manifest and a preview of included projects, tags, sections and revisions. Default to excluding private notes, agent memory, auth data, local absolute paths, hidden records and unpublished source; a dependency outside the export gets an opaque reference, not a content leak.
- The importer previews counts, ID mappings, dropped/unmapped fields and unresolved links for all five sources. Preserve foreign IDs with provenance, stage writes before activation and keep the origin untouched. Re-importing the same version does not create duplicates. Report unsupported data explicitly rather than claiming full fidelity.

**Acceptance:** Re-scan a renamed component and keep its manual task link; inspect a historical revision after the current file moves. Generate a filtered export and verify excluded content is absent from both rendered pages and serialized search data. Run each import fixture twice and match IDs and counts.

#### 4.15.5 Cross-interface behavior and design coverage (M4–M8, then per feature phase)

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
| Task Master | MIT + Commons Clause | Use, but not sell; per `docs/licensing.md`, do not build competing products on its code | Takes only feature ideas, described in its own words; does **not** copy or paraphrase line by line its code, prompts, rules, config schemas, texts or assets |

Clean-room implementation rules:

1. The implementation is written from this specification, not from the source code. A developer (human or agent) writing a module does not open the corresponding code of the sources; if needed, another participant looks it up and passes on a description of the behavior in their own words.
2. AI prompts, instruction texts for agents, comment templates and editor rules are our own.
3. Source formats are read only by importers (`migrate`), based on public documentation and sample files.
4. Icons, logos, fonts and map colors are our own.
5. The `NOTICE` file lists the sources of ideas with links; this is an acknowledgement, not an inclusion of code.
6. Issuno license: MIT or Apache-2.0 is proposed (open question).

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
| **M12. Import and other trackers** | `migrate` from CCPM, Backlog.md, Beads, Task Master, groma; adapters for GitLab, Jira, Linear | Lossless import of demo repositories |
| **M13. Release 1.0** | Documentation, installers, i18n ru/en, Workspace, Statistics | Release checklist |

The first "alpha" slice that is useful every day: M0–M6 + GitHub sync from M7. Use the behavioral acceptance scenarios in section 4.15 alongside the phase checks; later workflows stay marked as planned.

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

---

## 8. References

- CCPM — https://github.com/automazeio/ccpm (v1 branch: https://github.com/automazeio/ccpm/tree/v1)
- Backlog.md — https://github.com/MrLesk/Backlog.md
- Beads — https://github.com/steveyegge/beads
- Task Master — https://github.com/eyaltoledano/claude-task-master
- groma.md — https://github.com/MrLesk/groma.md
- groma.md live demo — https://mrlesk.github.io/groma.md/architecture/auto/?view=iso&hide=
- Kotlin MCP SDK — https://github.com/modelcontextprotocol/kotlin-sdk
- Mosaic — https://github.com/JakeWharton/mosaic
- Clikt — https://github.com/ajalt/clikt
- Ktor — https://ktor.io
- SQLDelight — https://github.com/sqldelight/sqldelight
- okio — https://github.com/square/okio
- GitHub REST API, sub-issues — https://docs.github.com/en/rest/issues/sub-issues

Research screenshots: the `agent-tasks-research/` folder (in the repository — `docs/research/screenshots/`), listed in section 3.

---

## 9. Rule for agents: extend this specification

**Every agent (and human) who reads this file must extend the specification.** If you notice that something is missing, outdated, or contradicts the code or the sources, add it here, not only to your own report.

How to do it:

1. Before starting work, read the sections relevant to your task and check them against the current code and the sources (section 8).
2. If a feature from CCPM, Backlog.md, Beads, Task Master or groma.md is missing, add a row to the inventory (section 2 or 3) stating how it works and where it is in the source code, and describe how it fits into the unified design (section 4).
3. If your implementation decision differs from the specification, update the specification in the same PR and briefly explain why.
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
