#!/bin/sh
# Generates .github/workflows/ci.yml from ci/ci.cue (SPEC 4.25). With --check, fails when the committed
# file differs from a fresh generation.
set -eu
cd "$(dirname "$0")/.."
out=.github/workflows/ci.yml
gen() {
  echo "# Generated from ci/ci.cue by scripts/gen-ci.sh. Do not edit by hand."
  cue export ./ci --expression workflow --out yaml
}
if [ "${1:-}" = "--check" ]; then
  gen | diff -u "$out" - || { echo "ci.yml is out of date: run scripts/gen-ci.sh" >&2; exit 1; }
else
  gen > "$out"
fi
