---
title: Build and test
tags:
  - issuno
  - guide
---

# Build and test

## Toolchain

| Tool | Version | Source |
|---|---|---|
| JDK (build time only) | Temurin 21 | [mise.toml](../mise.toml) |
| CUE (CI generation) | 0.18.0 | [mise.toml](../mise.toml) |
| Kotlin Multiplatform | 2.5.0 | [gradle/libs.versions.toml](../gradle/libs.versions.toml) |
| Clikt | 5.2.1 | same |
| okio | 3.18.2 | same |
| kotlinx-serialization-json | 1.13.0 | same |
| kaml | 0.83.0 | same |
| SQLite amalgamation | 3.55.0 | [issuno-core/build.gradle.kts](../issuno-core/build.gradle.kts) |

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

The workflow [.github/workflows/ci.yml](../.github/workflows/ci.yml) is generated from
[ci/ci.cue](../ci/ci.cue). Do not edit the YAML by hand:

```sh
sh scripts/gen-ci.sh           # regenerate
sh scripts/gen-ci.sh --check   # fail when the committed file differs
```

It runs on pull requests, on pushes to `main` and on manual dispatch, with three jobs:

| Job | Runner | What it does |
|---|---|---|
| `generated` | `ubuntu-latest` | `sh scripts/gen-ci.sh --check` |
| `build` | `macos-latest` (macosArm64), `ubuntu-latest` (linuxX64 and linuxArm64), `windows-latest` (mingwX64) | Runs the tests of both modules, links the release binary, runs the smoke and concurrency scripts, reports the binary size and uploads the binary |
| `run-linux-arm64` | `ubuntu-24.04-arm` | Downloads the linuxArm64 test binaries and release binary built on x64 and runs the tests and both scripts |

For `linuxArm64` the `build` job only links the test binaries, because the x64 runner cannot run
them; `run-linux-arm64` runs them on an arm64 runner.

There is no separate lint or format task in the build.
