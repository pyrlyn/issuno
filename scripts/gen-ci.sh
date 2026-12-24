#!/bin/sh
# Generates .github/workflows/ci.yml and ci-command.yml from ci/ci.cue (SPEC 4.25). With --check, fails when a
# committed file differs from a fresh generation.
set -eu
cd "$(dirname "$0")/.."
gen() {
  echo "# Generated from ci/ci.cue by scripts/gen-ci.sh. Do not edit by hand."
  cue export ./ci --expression "$1" --out yaml
}
# The CUE field and the file it becomes.
for pair in workflow:ci.yml command:ci-command.yml; do
  file=${pair#*:}
  out=.github/workflows/$file
  if [ "${1:-}" = "--check" ]; then
    gen "${pair%%:*}" | diff -u "$out" - || { echo "$file is out of date: run scripts/gen-ci.sh" >&2; exit 1; }
  else
    gen "${pair%%:*}" > "$out"
  fi
done
