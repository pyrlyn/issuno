// CI workflow definition (SPEC 4.25). Generate the YAML with scripts/gen-ci.sh; never edit it by hand.
// Actions are pinned by commit: checkout v7.0.1, mise-action v5.6.0, cache v6.1.0,
// setup-gradle (gradle/actions) v6.5.0, upload-artifact v7.0.2, download-artifact v8.0.2.
package ci

import "list"

_pins: {
	checkout:       "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1"
	mise:           "jdx/mise-action@138657d3802327733c2c415677eb495ff96a46ca"
	cache:          "actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9"
	setupGradle:    "gradle/actions/setup-gradle@e8fca55a592a1b6a1217db26eec54c8faaf5aceb"
	uploadArtifact:   "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
	downloadArtifact: "actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333"
}

// Free GitHub-hosted runners only. Kotlin/Native has no arm64 Linux host, so linuxArm64 is
// compiled on x64 (runs: false) and its binaries are executed by the arm64 job below.
_targets: [
	{target: "macosArm64", task: "MacosArm64", os: "macos-latest", bin: "issuno.kexe", runs: true},
	{target: "linuxX64", task: "LinuxX64", os: "ubuntu-latest", bin: "issuno.kexe", runs: true},
	{target: "linuxArm64", task: "LinuxArm64", os: "ubuntu-latest", bin: "issuno.kexe", runs: false},
	{target: "mingwX64", task: "MingwX64", os: "windows-latest", bin: "issuno.exe", runs: true},
]

_release: "issuno-cli/build/bin/${{ matrix.target }}/releaseExecutable/${{ matrix.bin }}"

_setup: [
	{uses: _pins.checkout, with: {"persist-credentials": false}},
	{uses: _pins.mise, with: {install: true, cache: true}},
]

workflow: {
	name: "ci"
	on: {
		pull_request: {}
		push: branches: ["main"]
		workflow_dispatch: {}
	}
	permissions: contents: "read"
	concurrency: {
		group:                "ci-${{ github.ref }}"
		"cancel-in-progress": true
	}
	jobs: {
		generated: {
			name:              "workflow is generated from ci/ci.cue"
			"runs-on":         "ubuntu-latest"
			"timeout-minutes": 10
			steps: list.Concat([_setup, [
				{name: "check drift", run: "sh scripts/gen-ci.sh --check"},
			]])
		}
		build: {
			name:              "build and test (${{ matrix.target }})"
			"runs-on":         "${{ matrix.os }}"
			"timeout-minutes": 60
			strategy: {
				"fail-fast": false
				matrix: include: _targets
			}
			defaults: run: shell: "bash"
			steps: list.Concat([_setup, [
				{
					name: "cache Kotlin/Native toolchain"
					uses: _pins.cache
					with: {
						path: "~/.konan"
						key:  "konan-${{ runner.os }}-${{ runner.arch }}-${{ hashFiles('gradle/libs.versions.toml') }}"
					}
				},
				{uses: _pins.setupGradle},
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
					uses: _pins.uploadArtifact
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
					uses: _pins.uploadArtifact
					with: {
						name:             "issuno-${{ matrix.target }}"
						path:             _release
						"retention-days": 7
					}
				},
				{
					name: "upload test binaries"
					if:   "!matrix.runs"
					uses: _pins.uploadArtifact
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
		"run-linux-arm64": {
			name:              "run tests and binary (linuxArm64)"
			needs:             "build"
			if:                "!cancelled()"
			"runs-on":         "ubuntu-24.04-arm"
			"timeout-minutes": 20
			steps: [
				{uses: _pins.checkout, with: {"persist-credentials": false}},
				{uses: _pins.downloadArtifact, with: {name: "tests-linuxArm64"}},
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
	}
}
