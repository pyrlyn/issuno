#!/bin/sh
# End-to-end smoke test of a built issuno binary (SPEC 4.22, M1/M2): runs the vertical slice
# init -> new -> edit -> list/show -> dep -> ready/blocked -> close/reopen in a temporary directory
# with a fixed clock and actor, and checks exit codes. Usage: scripts/e2e-smoke.sh path/to/issuno
set -eu
BIN=$1
case $BIN in /*|[A-Za-z]:*) ;; *) BIN="$(pwd)/$BIN" ;; esac
WORK=$(mktemp -d 2>/dev/null || mktemp -d -t issuno)
trap 'rm -rf "$WORK"' EXIT
cd "$WORK"
export ISSUNO_NOW=2026-12-13T10:00:00Z ISSUNO_ACTOR=agent:smoke NO_COLOR=1
fails=0
expect() { # expect <code> <description> -- command...
  want=$1; desc=$2; shift 3
  set +e; out=$("$@" 2>&1); got=$?; set -e
  if [ "$got" = "$want" ]; then echo "ok   $desc"; else echo "FAIL $desc: exit $got, want $want"; echo "$out" | sed 's/^/     /'; fails=$((fails+1)); fi
}
field() { sed -n "s/.*\"$1\":\"\\([^\"]*\\)\".*/\\1/p" | head -n 1; }

"$BIN" --version
expect 6 "list before init is a precondition failure" -- "$BIN" list
expect 0 "init" -- "$BIN" init
expect 2 "init twice is nothing to do" -- "$BIN" init
A=$("$BIN" new "Design schema" -p P1 --ac "Tables listed" --json | field id)
B=$("$BIN" new "Implement API" --dep "$A" --json | field id)
[ -n "$A" ] && [ -n "$B" ] || { echo "FAIL could not create items"; exit 1; }
expect 0 "edit a section" -- "$BIN" edit "$A" --section plan --set "1. tables"
expect 0 "list" -- "$BIN" list
expect 0 "show" -- "$BIN" show "$B"
expect 0 "ready lists the blocker" -- "$BIN" ready
"$BIN" ready --plain | grep -q "^$A" || { echo "FAIL ready does not list $A"; fails=$((fails+1)); }
"$BIN" blocked --plain | grep -q "^$B" || { echo "FAIL blocked does not list $B"; fails=$((fails+1)); }
expect 3 "a dependency cycle is refused" -- "$BIN" dep add "$A" "$B"
expect 0 "check criterion" -- "$BIN" ac check "$A" 1
expect 0 "close" -- "$BIN" close "$A" --reason done
expect 0 "close again is idempotent" -- "$BIN" close "$A"
expect 2 "nothing blocked after close" -- "$BIN" blocked
expect 0 "reopen" -- "$BIN" reopen "$A"
expect 0 "blocked again after reopen" -- "$BIN" blocked
expect 0 "validate" -- "$BIN" validate
expect 4 "unknown id" -- "$BIN" show is-nope
expect 64 "unknown command" -- "$BIN" frobnicate
expect 0 "agents install shows a preview" -- "$BIN" agents install
if [ -e AGENTS.md ]; then echo "FAIL the preview wrote AGENTS.md"; fails=$((fails+1)); fi
expect 0 "agents install writes with --yes" -- "$BIN" agents install --yes
expect 2 "agents install has nothing left to do" -- "$BIN" agents install --yes
expect 0 "reindex" -- "$BIN" reindex
expect 0 "search" -- "$BIN" search schema
if [ "$fails" -ne 0 ]; then echo "$fails check(s) failed"; exit 1; fi
echo "all smoke checks passed"
