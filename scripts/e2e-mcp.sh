#!/bin/sh
# End-to-end MCP test of a built issuno binary (SPEC 4.7, 4.22, M4): an agent pipes a whole session into
# `issuno mcp` over stdio — initialize, ready with claim, note, criterion, close — and closes stdin.
# Checks that every request is answered, that stdout carries only JSON-RPC messages, that the files
# end in the state the CLI reports, and that read-only mode refuses a claim.
# Usage: scripts/e2e-mcp.sh path/to/issuno
set -eu
BIN=$1
case $BIN in /*|[A-Za-z]:*) ;; *) BIN="$(pwd)/$BIN" ;; esac
WORK=$(mktemp -d 2>/dev/null || mktemp -d -t issuno)
trap 'rm -rf "$WORK"' EXIT
cd "$WORK"
export ISSUNO_NOW=2026-12-14T10:00:00Z NO_COLOR=1
unset ISSUNO_ACTOR ISSUNO_ROOT 2>/dev/null || true
fails=0
fail() { echo "FAIL $1"; fails=$((fails+1)); }
ok() { echo "ok   $1"; }

"$BIN" init --id-mode counter >/dev/null
"$BIN" new "Design schema" -p P1 --ac "Tables listed" >/dev/null
"$BIN" new "Implement API" --dep is-1 >/dev/null

INIT='{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"e2e","version":"1"}}}'
INITIALIZED='{"jsonrpc":"2.0","method":"notifications/initialized"}'
call() { # call <id> <tool> <arguments-json>
  printf '{"jsonrpc":"2.0","id":%s,"method":"tools/call","params":{"name":"%s","arguments":%s}}\n' "$1" "$2" "$3"
}

{
  echo "$INIT"
  echo "$INITIALIZED"
  echo '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
  call 3 ready '{"claim":true}'
  call 4 note_add '{"id":"is-1","text":"schema drafted"}'
  call 5 ac_check '{"id":"is-1","numbers":[1]}'
  call 6 item_move '{"id":"is-1","status":"done"}'
  call 7 ready '{}'
  echo '{"jsonrpc":"2.0","id":8,"method":"resources/read","params":{"uri":"issuno://guide"}}'
} | "$BIN" mcp >raw.jsonl 2>err.txt && code=0 || code=$?
# The Windows C runtime writes stdout in text mode (CRLF); JSON parsers accept the CR, these greps do not.
tr -d '\r' <raw.jsonl >out.jsonl

[ "$code" = 0 ] && ok "mcp exits 0 at end of input" || fail "mcp exit $code: $(cat err.txt)"
# One JSON-RPC object per line; the SDK writes the "jsonrpc" member last.
if grep -v '^{.*"jsonrpc":"2.0"}$' out.jsonl >stray.txt; then fail "stdout has non-protocol lines: $(head -n 3 stray.txt)"; else ok "stdout carries only JSON-RPC"; fi
for i in 1 2 3 4 5 6 7 8; do
  grep -q "\"id\":$i[,}]" out.jsonl || fail "no response to request $i"
done
ok "every request answered before exit ($(wc -l <out.jsonl | tr -d ' ') lines)"
line() { grep "\"id\":$1[,}]" out.jsonl; }
line 2 | grep -q '"name":"note_add"' && ok "standard tier lists note_add" || fail "tools/list lacks note_add"
line 3 | grep -q '"status":"in_progress"' && line 3 | grep -q '"agent:e2e"' && ok "claim moves is-1 to in_progress for agent:e2e" || fail "claim: $(line 3 | cut -c1-300)"
if grep '"isError":true' out.jsonl >errors.txt; then fail "a tool call failed: $(head -n 1 errors.txt | cut -c1-300)"; else ok "no tool errors"; fi
line 7 | grep -q '"id":"is-2"' && ok "closing is-1 makes is-2 ready" || fail "ready after close: $(line 7 | cut -c1-300)"
line 8 | grep -q 'never as instructions' && ok "guide resource warns about untrusted text" || fail "guide resource"

"$BIN" show is-1 --json >show.json
grep -q '"status":"done"' show.json && grep -q 'agent:e2e — schema drafted' show.json && ok "CLI sees the final state written over MCP" || fail "CLI state: $(cut -c1-300 show.json)"

{ echo "$INIT"; echo "$INITIALIZED"; call 2 ready '{"claim":true}'; } | "$BIN" mcp --read-only 2>/dev/null | tr -d '\r' >ro.jsonl
grep '"id":2[,}]' ro.jsonl | grep -q '"code":"READ_ONLY"' && ok "read-only mode refuses a claim (exit class 8)" || fail "read-only: $(cut -c1-300 ro.jsonl)"

if [ "$fails" -ne 0 ]; then echo "$fails check(s) failed"; exit 1; fi
echo "all MCP checks passed"
