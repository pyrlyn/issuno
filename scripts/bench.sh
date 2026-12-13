#!/bin/sh
# Measures the budgets of SPEC 4.15 (decisions-pending.md D9) on synthetic projects made by
# scripts/bench-gen.sh: warm queries and cold reindex, with p50/p95 wall time and peak RSS.
# Needs hyperfine and jq. Usage: scripts/bench.sh path/to/issuno [N...]   (default N: 1000 10000)
# Env: RUNS (warm runs, default 20), COLD_RUNS (cold reindex runs, default 5), OUT (results dir).
set -eu
BIN=$1; shift
case $BIN in /*) ;; *) BIN="$(pwd)/$BIN" ;; esac
[ $# -gt 0 ] || set -- 1000 10000
HERE=$(cd "$(dirname "$0")" && pwd)
RUNS=${RUNS:-20}
COLD_RUNS=${COLD_RUNS:-5}
WORK=$(mktemp -d 2>/dev/null || mktemp -d -t issuno-bench)
OUT=${OUT:-$WORK/results}
mkdir -p "$OUT"
trap 'rm -rf "$WORK/p"*' EXIT
export ISSUNO_NOW=2026-12-13T10:00:00Z ISSUNO_ACTOR=agent:bench NO_COLOR=1

rss() { # peak RSS in MiB of one run of the command
  if /usr/bin/time -l true >/dev/null 2>&1; then
    /usr/bin/time -l "$@" 2>&1 >/dev/null | awk '/maximum resident set size/ { printf "%.0f", $1 / 1048576 }'
  else
    /usr/bin/time -v "$@" 2>&1 >/dev/null | awk -F: '/Maximum resident set size/ { printf "%.0f", $2 / 1024 }'
  fi
}
pct() { # p50 and p95 in ms from a hyperfine JSON export
  jq -r '.results[0].times | sort | . as $t | length as $n
    | [($t[(($n - 1) * 0.5 | floor)] * 1000 | round), ($t[(($n - 1) * 0.95 | ceil)] * 1000 | round)] | "\(.[0]) \(.[1])"' "$1"
}

"$BIN" --version
printf '%-7s %-16s %8s %8s %8s\n' items command p50_ms p95_ms rss_mib
for n in "$@"; do
  P="$WORK/p$n"
  "$HERE/bench-gen.sh" "$P" "$n"
  cd "$P"
  hyperfine -N --runs "$COLD_RUNS" --prepare "rm -rf $P/.issuno/.cache" \
    --export-json "$OUT/$n-reindex-cold.json" "$BIN reindex --json" >/dev/null
  rm -rf .issuno/.cache
  printf '%-7s %-16s %8s %8s %8s\n' "$n" "reindex (cold)" $(pct "$OUT/$n-reindex-cold.json") "$(rss "$BIN" reindex --json)"
  for cmd in "list --json" "ready --json" "blocked --json" "list --plain"; do
    name=$(echo "$cmd" | tr ' ' '_')
    hyperfine -N --warmup 2 --runs "$RUNS" --export-json "$OUT/$n-$name.json" "$BIN $cmd" >/dev/null 2>&1 || true
    set -- $cmd
    printf '%-7s %-16s %8s %8s %8s\n' "$n" "$cmd" $(pct "$OUT/$n-$name.json") "$(rss "$BIN" "$@")"
  done
  cd - >/dev/null
done
echo "raw hyperfine exports: $OUT"
