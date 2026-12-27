// The CI workflow (SPEC 4.25). Generate the YAML with `bash ci/cue/gen.sh`; never edit it by hand.
//
// Order: the drift check, the Linux builds, the arm64 Linux run, then macOS and Windows. A failed job stops the rest.
// A pull request starts CI once, when it is opened or marked ready for review; drafts and later pushes start
// nothing. Comment `/ci` or `run ci` on the pull request to run it for the last commit. GitHub does not count such a
// run on the pull request, so `manual-result` copies its result to the commit.
package ci

import (
	"list"

	"github.com/pyrlyn/ci/pipeline"
	shared "github.com/pyrlyn/ci/steps"
)

// Free GitHub-hosted runners only. Kotlin/Native has no arm64 Linux host, so linuxArm64 is
// compiled on x64 (runs: false) and its binaries are executed by the arm64 job below.
_linux: [
	{target: "linuxX64", task: "LinuxX64", os: "ubuntu-latest", bin: "issuno.kexe", runs: true},
	{target: "linuxArm64", task: "LinuxArm64", os: "ubuntu-latest", bin: "issuno.kexe", runs: false},
]
_desktop: [
	{target: "macosArm64", task: "MacosArm64", os: "macos-latest", bin: "issuno.kexe", runs: true},
	{target: "mingwX64", task: "MingwX64", os: "windows-latest", bin: "issuno.exe", runs: true},
]

_release: "issuno-cli/build/bin/${{ matrix.target }}/releaseExecutable/${{ matrix.bin }}"

_setup: [
	{uses: shared.#Actions.checkout.ref, with: {"persist-credentials": false}},
	{uses: shared.#Actions.mise.ref, with: {install: true, cache: true}},
]

workflows: ci: {
	name: "ci"
	on: {
		pull_request: types: pipeline.#PullRequestTypes
		push: branches:      ["main"]
		workflow_dispatch: {}
	}
	permissions: contents: "read"
	concurrency: pipeline.#Concurrency & {#push: "ref"}
	jobs: {
		generated: pipeline.#Generated & {name: "workflow is generated from ci/cue"}
		// The build of one target; `build-linux` and `build-desktop` add the targets.
		_build: {
			needs:             [...string]
			name:              "build and test (${{ matrix.target }})"
			"runs-on":         "${{ matrix.os }}"
			"timeout-minutes": 60
			strategy: {
				"fail-fast": true
				matrix: include: [...]
			}
			defaults: run: shell: "bash"
			steps: list.Concat([_setup, [
				{
					name: "cache Kotlin/Native toolchain"
					uses: shared.#Actions.cache.ref
					with: {
						path: "~/.konan"
						key:  "konan-${{ runner.os }}-${{ runner.arch }}-${{ hashFiles('gradle/libs.versions.toml') }}"
					}
				},
				{uses: shared.#Actions.setupGradle.ref},
				{
					name: "unit, format and e2e tests"
					if:   "matrix.runs"
					run:  "./gradlew --no-daemon :issuno-core:${{ matrix.target }}Test :issuno-mcp:${{ matrix.target }}Test :issuno-cli:${{ matrix.target }}Test"
				},
				{
					name: "link test binaries for the arm64 runner"
					if:   "!matrix.runs"
					run:  "./gradlew --no-daemon :issuno-core:linkDebugTest${{ matrix.task }} :issuno-mcp:linkDebugTest${{ matrix.task }} :issuno-cli:linkDebugTest${{ matrix.task }}"
				},
				{
					name: "upload test reports"
					if:   "failure()"
					uses: shared.#Actions.uploadArtifact.ref
					with: {
						name:             "test-reports-${{ matrix.target }}"
						path:             "*/build/reports/tests/"
						"retention-days": 7
					}
				},
				{
					name: "link release binary"
					run:  "./gradlew --no-daemon :issuno-cli:linkReleaseExecutable${{ matrix.task }}"
				},
				{
					name: "smoke test the binary on this OS"
					if:   "matrix.runs"
					run:  "sh scripts/e2e-smoke.sh \(_release)"
				},
				{
					name: "concurrent CLI processes on this OS"
					if:   "matrix.runs"
					run:  "sh scripts/e2e-concurrency.sh \(_release)"
				},
				{
					name: "MCP over stdio on this OS"
					if:   "matrix.runs"
					run:  "sh scripts/e2e-mcp.sh \(_release)"
				},
				{
					name: "report binary size"
					run:  "ls -l \(_release) | tee -a \"$GITHUB_STEP_SUMMARY\""
				},
				{
					name: "upload binary"
					uses: shared.#Actions.uploadArtifact.ref
					with: {
						name:             "issuno-${{ matrix.target }}"
						path:             _release
						"retention-days": 7
					}
				},
				{
					name: "upload test binaries"
					if:   "!matrix.runs"
					uses: shared.#Actions.uploadArtifact.ref
					with: {
						name: "tests-${{ matrix.target }}"
						path: """
							issuno-core/build/bin/${{ matrix.target }}/debugTest/test.kexe
							issuno-mcp/build/bin/${{ matrix.target }}/debugTest/test.kexe
							issuno-cli/build/bin/${{ matrix.target }}/debugTest/test.kexe
							\(_release)
							"""
						"retention-days": 1
					}
				},
			]])
		}
		"build-linux": _build & {
			needs: ["generated"]
			strategy: matrix: include: _linux
		}
		"run-linux-arm64": {
			name:              "run tests and binary (linuxArm64)"
			needs:             "build-linux"
			"runs-on":         "ubuntu-24.04-arm"
			"timeout-minutes": 20
			steps: [
				{uses: shared.#Actions.checkout.ref, with: {"persist-credentials": false}},
				{uses: shared.#Actions.downloadArtifact.ref, with: {name: "tests-linuxArm64"}},
				{
					name: "unit, format and e2e tests"
					run: """
						chmod +x issuno-core/build/bin/linuxArm64/debugTest/test.kexe issuno-mcp/build/bin/linuxArm64/debugTest/test.kexe issuno-cli/build/bin/linuxArm64/debugTest/test.kexe issuno-cli/build/bin/linuxArm64/releaseExecutable/issuno.kexe
						(cd issuno-core && ISSUNO_TESTDATA=src/commonTest/testdata ./build/bin/linuxArm64/debugTest/test.kexe)
						(cd issuno-mcp && ./build/bin/linuxArm64/debugTest/test.kexe)
						(cd issuno-cli && ./build/bin/linuxArm64/debugTest/test.kexe)
						"""
				},
				{
					name: "smoke test the binary on this OS"
					run:  "sh scripts/e2e-smoke.sh issuno-cli/build/bin/linuxArm64/releaseExecutable/issuno.kexe"
				},
				{
					name: "concurrent CLI processes on this OS"
					run:  "sh scripts/e2e-concurrency.sh issuno-cli/build/bin/linuxArm64/releaseExecutable/issuno.kexe"
				},
				{
					name: "MCP over stdio on this OS"
					run:  "sh scripts/e2e-mcp.sh issuno-cli/build/bin/linuxArm64/releaseExecutable/issuno.kexe"
				},
			]
		}
		"build-desktop": _build & {
			needs: ["build-linux", "run-linux-arm64"]
			strategy: matrix: include: _desktop
		}
		"manual-result": pipeline.#ManualResult & {needs: ["generated", "build-linux", "run-linux-arm64", "build-desktop"]}
	}
}
