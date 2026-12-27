---
title: Build and test
tags:
  - issuno
  - guide
---

# Build and test

## Toolchain

| Tool | Version pinned in |
|---|---|
| JDK (build time only), CUE (CI generation) | [mise.toml](../mise.toml) |
| Kotlin Multiplatform, Clikt, okio, kotlinx-serialization-json, kaml | [gradle/libs.versions.toml](../gradle/libs.versions.toml) |
| SQLite amalgamation | [issuno-core/build.gradle.kts](../issuno-core/build.gradle.kts) |

`mise install` installs the JDK and CUE. Gradle runs through the wrapper (`./gradlew`). The first
build downloads the Kotlin/Native toolchain and the SQLite amalgamation.

## Build

```sh
./gradlew :issuno-cli:linkReleaseExecutableMacosArm64     # or LinuxX64, LinuxArm64, MingwX64
```

The binary is `issuno-cli/build/bin/<target>/releaseExecutable/issuno.kexe` (`issuno.exe` for
`mingwX64`). It needs no JVM and no system SQLite.

## Test

```sh
./gradlew :issuno-core:macosArm64Test :issuno-cli:macosArm64Test
sh scripts/e2e-smoke.sh issuno-cli/build/bin/macosArm64/releaseExecutable/issuno.kexe
sh scripts/e2e-concurrency.sh issuno-cli/build/bin/macosArm64/releaseExecutable/issuno.kexe
```

Replace `macosArm64` with the target of the host. The unit and end-to-end tests are Kotlin tests
in each module's `nativeTest` source set. The two scripts run a built binary in a temporary
directory; `e2e-concurrency.sh` takes an optional number of processes (default 12).

## Benchmarks

```sh
sh scripts/bench.sh path/to/issuno [N...]
```

`bench.sh` needs hyperfine and jq. It generates synthetic projects with `scripts/bench-gen.sh`
(default sizes 1000 and 10000 items) and reports p50 and p95 wall time and peak memory. Measured
numbers are recorded under D9 in [[decisions-pending]]. No CI job runs the benchmark.

## SQLite

The `fetchSqlite` task in [issuno-core/build.gradle.kts](../issuno-core/build.gradle.kts)
downloads the amalgamation archive from sqlite.org, checks it against a pinned SHA3-256 and
unpacks `sqlite3.c` and `sqlite3.h` into the build directory. Every `cinteropSqlite3*` task
depends on it. The compile options are in
[sqlite3.def](../issuno-core/src/nativeInterop/cinterop/sqlite3.def): FTS5 enabled, extension
loading omitted.

## Dependency pinning

Every configuration is locked (`gradle.lockfile` in each module, `settings-gradle.lockfile`), and
[gradle/verification-metadata.xml](../gradle/verification-metadata.xml) pins the SHA-256 of every
downloaded artifact. After a version change, refresh both as described in the comment at the top
of [build.gradle.kts](../build.gradle.kts):

```sh
./gradlew lockDependencies --write-locks --write-verification-metadata sha256 <build and link tasks>
```

The Kotlin/Native compiler archive differs per build host; the same comment explains that the
Linux and Windows archives are added to the verification metadata by hand.

## CI

The workflows [ci.yml](../.github/workflows/ci.yml) and
[ci-command.yml](../.github/workflows/ci-command.yml) are generated from
[ci/cue](../ci/cue), with the shared rules of [pyrlyn/ci](https://github.com/pyrlyn/ci). Do not edit the YAML by hand:

```sh
bash ci/cue/gen.sh          # regenerate
bash ci/cue/gen.sh check    # fail when a committed file differs
bash ci/cue/gen.sh update   # take the newest pyrlyn/ci, then regenerate
```

CI runs on pushes to `main` and once per pull request, when it is opened, reopened or marked ready
for review. Drafts and later pushes start nothing. To run it again for the last commit, someone
with write access comments `/ci` or `run ci` on the pull request.

The jobs run in this order; each one needs the one before it, so a failure stops the rest:

| Job | Runs on | What it does |
|---|---|---|
| `generated` | Linux | `bash ci/cue/gen.sh check` |
| `build-linux` | Linux x64 (linuxX64 and linuxArm64) | Runs the tests of both modules, links the release binary, runs the smoke and concurrency scripts, reports the binary size and uploads the binary |
| `run-linux-arm64` | Linux arm64 | Downloads the linuxArm64 test binaries and release binary built on x64 and runs the tests and both scripts |
| `build-desktop` | macOS (macosArm64) and Windows (mingwX64) | The same steps as `build-linux` |
| `manual-result` | Linux | After a run started by a comment, copies the result to the commit |

For `linuxArm64`, `build-linux` only links the test binaries, because the x64 runner cannot run
them; `run-linux-arm64` runs them on an arm64 runner.

There is no separate lint or format task in the build.
