# AGENTS.md

If an AGENTS.md or CLAUDE.md exists higher in the tree, follow it too; on conflict, ask the creator.

## What this repo is

Issuno is a task tracker for people and agents, written in Kotlin/Native and built as one binary
with no JVM at runtime. Markdown files under `.issuno/` are the source of truth, and a disposable
SQLite index serves queries. Phases M0–M2 of `SPEC.md` are implemented (CLI, file format, index,
dependencies, readiness), and the first slice of M4 (MCP over stdio); the rest of the specification is planned. The repository tracks its own
work in `.issuno/`.

| Path | Role |
| --- | --- |
| `issuno-core/` | Model, file format, index, graph and use cases |
| `issuno-mcp/` | The MCP server behind `issuno mcp` |
| `issuno-cli/` | The `issuno` executable (Clikt commands) |
| `ci/cue/`, `ci/cue/gen.sh` | Source and generator of `.github/workflows/` |
| `SPEC.md`, `docs/` | Specification and documentation |

## Documentation

Docs and specs are kept in Obsidian format. The repository root is the vault (`.obsidian/`);
notes live in `docs/` and start from `docs/Home.md`.

- Every note starts with YAML frontmatter: `title` and `tags` (the repository name plus the note
  type: `moc`, `overview`, `architecture`, `module`, `guide`, `reference`, `spec`, `research` or
  `adr`).
- Link notes with wiki-links (`[[Note]]`, `[[Note#Heading]]`, `[[Note|text]]`) and embed with
  `![[file]]`. Use Markdown links only for URLs and for source files and folders.
- Every new note is linked from `docs/Home.md` or from a note it links to. No orphan notes and no
  broken wiki-links.
- `README.md`, `AGENTS.md`, `CONTRIBUTING.md`, the changelog and the plan files stay plain GitHub
  Markdown.
- A change that alters behavior a note describes updates that note in the same pull request.
