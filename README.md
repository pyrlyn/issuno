> [!WARNING]
> **In development.** This project has no stable release yet.

<h1><picture><source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg"><img src="assets/logo.svg" width="32" height="32" align="absmiddle" alt=""></picture> Issuno</h1>

Issuno is a unified task tracker for agents, written in Kotlin/Native. It brings together the
capabilities of CCPM, Backlog.md, Beads, Task Master and groma.md. See [SPEC.md](SPEC.md).

**Status: alpha, phases M0–M2.** Implemented: a local tracker in one native binary. Markdown files under
`.issuno/` are the source of truth, and a disposable SQLite index serves queries. Items have typed
dependencies, a computed `ready`/`blocked` with reasons, acceptance criteria, comments and notes. The rest
of the specification is planned; see [docs/requirements-matrix.md](docs/requirements-matrix.md).

## Use

```sh
issuno init
issuno new "Design schema" -p P1 --ac "Tables listed"
issuno new "Implement API" --dep is-xxx          # waits for is-xxx
issuno ready                                      # what can start now
issuno blocked                                    # what cannot, why, and how to unblock it
issuno close is-xxx --reason merged
issuno list --json                                # stable machine output
```

The command reference, JSON schemas, exit codes and the exact readiness rules are in [docs/cli.md](docs/cli.md).

Agents can use Issuno through MCP over stdio. `issuno agents install` shows the instructions and the MCP
entry it would add for Claude Code and Codex, and `--yes` writes them. For another client, register the
command `issuno mcp`.
Tools, resources, prompts, permissions and root rules are in [docs/mcp.md](docs/mcp.md).

## Build

You need a JDK 21 (build time only), for example via [mise](https://mise.jdx.dev) (`mise install`). The
first build downloads the Kotlin/Native toolchain and the SQLite amalgamation; the download is checked
against a pinned SHA3-256.

```sh
./gradlew :issuno-cli:linkReleaseExecutableMacosArm64     # or LinuxX64, LinuxArm64, MingwX64
./gradlew :issuno-core:macosArm64Test :issuno-cli:macosArm64Test
sh scripts/e2e-smoke.sh issuno-cli/build/bin/macosArm64/releaseExecutable/issuno.kexe
```

The binary is `issuno-cli/build/bin/<target>/releaseExecutable/issuno.kexe` (`issuno.exe` on Windows). It
needs no JVM and no system SQLite.

CI is generated from [ci/cue](ci/cue); run `bash ci/cue/gen.sh` after editing it. It checks the
generated files first, then builds and tests on Linux, then on macOS and Windows. It starts once per pull
request, when it is opened, reopened or marked ready for review; drafts and later pushes start nothing. Comment
`/ci` or `run ci` on the pull request to run it for the last commit.

Open implementation decisions waiting for review are listed in [docs/decisions-pending.md](docs/decisions-pending.md).

The documentation is an Obsidian vault that starts at [docs/Home.md](docs/Home.md).
