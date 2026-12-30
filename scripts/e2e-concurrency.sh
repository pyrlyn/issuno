#!/bin/sh
# Multi-process load on a built issuno binary: concurrent processes must be safe (SPEC 4.15) and a busy lock
# must end in a clear conflict, never a hang (4.19). Scenarios: parallel `new` in hash and counter mode,
# subtasks of one parent, and independent edits of one item (labels, notes, criteria, title renames), each
# with readers running alongside. Checks: unique ids, one file per created item, no lost edit, every exit
# code is 0 or 5 with LOCK_TIMEOUT, readers never fail, `validate` passes.
# Usage: scripts/e2e-concurrency.sh path/to/issuno [processes]   (default 12)
set -eu
BIN=$1
P=${2:-12}
case $BIN in /*|[A-Za-z]:*) ;; *) BIN="$(pwd)/$BIN" ;; esac
WORK=$(mktemp -d 2>/dev/null || mktemp -d -t issuno-load)
trap 'rm -rf "$WORK"' EXIT
export ISSUNO_ACTOR=agent:load NO_COLOR=1
ok() { echo "ok   $*"; }
# Failures are counted in a file because some checks run inside command substitutions (subshells).
fail() { echo "FAIL $*" >&2; echo x >> "$WORK/failed"; }
field() { sed -n "s/.*\"$1\":\"\\([^\"]*\\)\".*/\\1/p" | head -n 1; }

# fanout NAME FN: runs FN 1..P in parallel processes; FN's stdout+stderr go to NAME/<i>.out, its exit code to NAME/<i>.code.
fanout() {
  mkdir -p "$1"
  pids=""
  i=1
  while [ "$i" -le "$P" ]; do
    ( set +e; "$2" "$i" > "$1/$i.out" 2>&1; echo $? > "$1/$i.code" ) &
    pids="$pids $!"
    i=$((i + 1))
  done
  # Only these: the readers are background jobs too and stop after the writers.
  wait $pids
}

# outcomes NAME: every run exited 0, or 5 with LOCK_TIMEOUT; prints the indexes that succeeded.
outcomes() {
  i=1
  while [ "$i" -le "$P" ]; do
    c=$(cat "$1/$i.code")
    if [ "$c" = 0 ]; then echo "$i"
    elif [ "$c" = 5 ] && grep -q LOCK_TIMEOUT "$1/$i.out"; then :
    else fail "$1 run $i exited $c: $(head -c 1000 "$1/$i.out")"
    fi
    i=$((i + 1))
  done
}

# Readers run in a loop until STOP exists; any failure is appended to READ_FAILS.
reader() {
  while [ ! -f "$WORK/stop" ]; do
    set +e
    out=$("$BIN" "$@" 2>&1); c=$?
    set -e
    case $c in 0|2) ;; *) printf '%s exited %s: %s\n' "$*" "$c" "$out" | head -c 400 >> "$WORK/read-fails"; echo >> "$WORK/read-fails" ;; esac
  done
}
start_readers() { rm -f "$WORK/stop"; reader list --json & R1=$!; reader ready --json & R2=$!; }
stop_readers() {
  touch "$WORK/stop"; wait "$R1" "$R2"
  if [ -s "$WORK/read-fails" ]; then fail "$1: readers failed: $(head -c 600 "$WORK/read-fails")"; else ok "$1: readers never failed"; fi
  rm -f "$WORK/read-fails"
}

count_items() { find .issuno/items -name '*.md' -type f | wc -l | tr -d ' '; }
expect_valid() { if "$BIN" validate >/dev/null 2>&1; then ok "$1: validate"; else fail "$1: validate: $("$BIN" validate 2>&1 | head -5)"; fi; }

for mode in hash counter; do
  D="$WORK/$mode"; mkdir -p "$D"; cd "$D"
  "$BIN" init --id-mode "$mode" >/dev/null
  new_one() { "$BIN" new "load $1" --json; }
  start_readers
  fanout runs new_one
  stop_readers "new ($mode)"
  won=$(outcomes runs | wc -l | tr -d ' ')
  ids=$(for i in $(outcomes runs 2>/dev/null); do field id < "runs/$i.out"; done | sort)
  [ "$(echo "$ids" | sort -u | grep -c .)" = "$won" ] && ok "new ($mode): $won of $P created, ids unique" || fail "new ($mode): ids not unique: $ids"
  [ "$(count_items)" = "$won" ] && ok "new ($mode): one file per created item" || fail "new ($mode): $(count_items) files for $won items"
  if [ "$mode" = counter ]; then
    want=$(i=1; while [ "$i" -le "$won" ]; do echo "is-$i"; i=$((i + 1)); done | sort)
    [ "$ids" = "$want" ] && ok "new (counter): ids are is-1..is-$won" || fail "new (counter): ids $ids"
  fi
  expect_valid "new ($mode)"
done

D="$WORK/sub"; mkdir -p "$D"; cd "$D"
"$BIN" init >/dev/null
PARENT=$("$BIN" new "Parent" -t epic --json | field id)
sub_one() { "$BIN" sub add "$PARENT" "part $1" --json; }
start_readers
fanout runs sub_one
stop_readers "sub add"
won=$(outcomes runs | wc -l | tr -d ' ')
ids=$(for i in $(outcomes runs 2>/dev/null); do field id < "runs/$i.out"; done | sort)
want=$(i=1; while [ "$i" -le "$won" ]; do echo "$PARENT.$i"; i=$((i + 1)); done | sort)
[ "$ids" = "$want" ] && ok "sub add: $won of $P subtasks, ids $PARENT.1..$won" || fail "sub add: ids $ids"
kids=$("$BIN" show "$PARENT" --json | sed 's/.*"children":\[\([^]]*\)\].*/\1/' | tr ',' '\n' | grep -c "$PARENT\.")
[ "$kids" = "$won" ] && ok "sub add: the parent lists $won children" || fail "sub add: parent lists $kids children, want $won"
[ "$(count_items)" = $((won + 1)) ] && ok "sub add: one file per subtask" || fail "sub add: $(count_items) files"
expect_valid "sub add"

D="$WORK/edit"; mkdir -p "$D"; cd "$D"
"$BIN" init >/dev/null
X=$("$BIN" new "Shared item" --json | field id)
OTHER=$("$BIN" new "Bystander" -l keep --json | field id)
other_before=$(cat .issuno/items/"$OTHER - "*)
edit_one() {
  "$BIN" edit "$X" --add-label "l$1" --json > "$WORK/edit-label-$1" 2>&1; echo $? > "$WORK/edit-label-$1.code"
  "$BIN" note "$X" "note $1" --json > "$WORK/edit-note-$1" 2>&1; echo $? > "$WORK/edit-note-$1.code"
  "$BIN" ac add "$X" "criterion $1" --json > "$WORK/edit-ac-$1" 2>&1; echo $? > "$WORK/edit-ac-$1.code"
  if [ $(($1 % 4)) = 0 ]; then "$BIN" edit "$X" --title "Shared item renamed by $1" --json; fi
}
start_readers
fanout runs edit_one
stop_readers "edits of one item"
show=$("$BIN" show "$X" --json)
lost=0; done_label=0; done_note=0; done_ac=0
i=1
while [ "$i" -le "$P" ]; do
  for op in label note ac; do
    c=$(cat "$WORK/edit-$op-$i.code")
    if [ "$c" = 0 ]; then
      case $op in
        label) done_label=$((done_label + 1)); printf "%s\n" "$show" | grep -q "\"l$i\"" || { lost=$((lost + 1)); echo "  lost label l$i"; } ;;
        note) done_note=$((done_note + 1)); printf "%s\n" "$show" | grep -q -F -e "note $i\\n" -e "note $i\"" || { lost=$((lost + 1)); echo "  lost note $i"; } ;;
        ac) done_ac=$((done_ac + 1)); printf "%s\n" "$show" | grep -q "\"criterion $i\"" || { lost=$((lost + 1)); echo "  lost criterion $i"; } ;;
      esac
    elif [ "$c" = 5 ] && grep -q LOCK_TIMEOUT "$WORK/edit-$op-$i"; then :
    else fail "edit $op $i exited $c: $(head -c 1000 "$WORK/edit-$op-$i")"
    fi
  done
  i=$((i + 1))
done
[ "$lost" = 0 ] && ok "edits of one item: no lost field ($done_label labels, $done_note notes, $done_ac criteria)" || fail "edits of one item: $lost edits lost"
nums=$(printf "%s\n" "$show" | grep -o '"number":[0-9]*' | sort | uniq -d)
[ -z "$nums" ] && ok "edits of one item: criterion numbers unique" || fail "edits of one item: duplicate criterion numbers $nums"
outcomes runs >/dev/null
[ "$(find .issuno/items -name "$X - *" -type f | wc -l | tr -d ' ')" = 1 ] && ok "edits of one item: one file after renames" || fail "edits of one item: $(find .issuno/items -name "$X - *")"
[ "$(cat .issuno/items/"$OTHER - "*)" = "$other_before" ] && ok "edits of one item: the other item is untouched" || fail "edits of one item: the other item changed"
expect_valid "edits of one item"

D="$WORK/lock"; mkdir -p "$D"; cd "$D"
"$BIN" init >/dev/null
"$BIN" new "Before" >/dev/null
mkdir -p .issuno/.cache/locks
echo held > .issuno/.cache/locks/id.lock
set +e
out=$("$BIN" new "While locked" --json); c=$?
set -e
[ "$c" = 5 ] && printf "%s\n" "$out" | grep -q '"code":"LOCK_TIMEOUT"' && ok "busy lock: exit 5 LOCK_TIMEOUT" || fail "busy lock: exit $c: $out"
printf "%s\n" "$out" | grep -q '"hint":' && ok "busy lock: the error names the next step" || fail "busy lock: no hint: $out"
[ "$(count_items)" = 1 ] && ok "busy lock: nothing written" || fail "busy lock: $(count_items) files"
"$BIN" list --json >/dev/null && ok "busy lock: reads still work" || fail "busy lock: list failed"
rm .issuno/.cache/locks/id.lock
"$BIN" new "After" >/dev/null && ok "busy lock: writes resume once it is released" || fail "busy lock: new failed after release"

if [ -s "$WORK/failed" ]; then echo "$(wc -l < "$WORK/failed" | tr -d ' ') check(s) failed"; exit 1; fi
echo "all concurrency checks passed ($P processes)"
