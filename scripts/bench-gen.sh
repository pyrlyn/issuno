#!/bin/sh
# Writes a deterministic synthetic Issuno project with N items into DIR, for the budgets of SPEC 4.15
# (decisions-pending.md D9). Files are written directly, in the canonical format, because creating
# 10,000 items through `issuno new` re-reads the whole project per call.
# Usage: scripts/bench-gen.sh DIR N
#
# Shape, chosen to exercise every readiness rule: one epic per 20 items with five children, blocking
# chains (every third item waits for the previous one), non-blocking links, 25% closed, some
# active/blocked/deferred items, labels, assignees, a description, criteria and a note per item.
set -eu
DIR=$1
N=$2
mkdir -p "$DIR/.issuno/items" "$DIR/.issuno/drafts"
cat > "$DIR/.issuno/config.yml" <<'EOF'
# Issuno project configuration (SPEC 4.17). Personal overrides go in config.local.yml.
schema_version: 1
project: {name: bench, prefix: is}
id_mode: hash
default_status: backlog
statuses:
  - {name: backlog, category: backlog}
  - {name: in_progress, category: active}
  - {name: review, category: review}
  - {name: blocked, category: blocked}
  - {name: deferred, category: deferred}
  - {name: done, category: done}
  - {name: cancelled, category: cancelled}
EOF
printf '.cache/\nconfig.local.yml\n' > "$DIR/.issuno/.gitignore"
awk -v n="$N" -v out="$DIR/.issuno/items" '
function b36(x,   s, d) { s = ""; do { d = x % 36; s = substr("0123456789abcdefghijklmnopqrstuvwxyz", d + 1, 1) s; x = int(x / 36) } while (x > 0); return s }
function id(i) { return "is-" b36(i + 46656) }
function ts(i,   m, h, d) { m = i % 60; h = int(i / 60) % 24; d = int(i / 1440) % 28 + 1; return sprintf("2026-01-%02dT%02d:%02d:00Z", d, h, m) }
BEGIN {
  for (i = 0; i < n; i++) {
    epic = (i % 20 == 0)
    title = (epic ? "Synthetic epic " : "Synthetic task ") i " for load"
    st = "backlog"
    if (i % 4 == 0 && !epic) st = "done"
    else if (i % 10 == 1) st = "in_progress"
    else if (i % 50 == 7) st = "blocked"
    else if (i % 50 == 9) st = "deferred"
    f = out "/" id(i) " - " title ".md"
    printf "---\nid: %s\ntitle: %s\ntype: %s\nstatus: %s\npriority: P%d\n", id(i), title, (epic ? "epic" : "task"), st, i % 4 > f
    if (!epic && i % 20 <= 5) printf "parent: %s\n", id(i - i % 20) > f
    if (i % 7 == 0) printf "assignees: [agent:bench-%d]\n", i % 3 > f
    printf "labels: [area-%d, kind-%d]\n", i % 10, i % 3 > f
    deps = ""
    if (i % 3 == 0 && i > 0) deps = deps sprintf("  - {type: blocks, id: %s}\n", id(i - 1))
    if (i % 5 == 0 && i > 7) deps = deps sprintf("  - {type: related, id: %s}\n", id(i - 7))
    if (deps != "") printf "deps:\n%s", deps > f
    printf "created: %s\nupdated: %s\n---\n\n", ts(i), ts(i) > f
    printf "<!-- issuno:description -->\nSynthetic item %d. It exists to measure listing, readiness and indexing\nat scale; the text is long enough to give the full-text index real work.\n<!-- /issuno:description -->\n\n", i > f
    printf "<!-- issuno:ac -->\n- [x] #1 First criterion of item %d\n- [ ] #2 Second criterion of item %d\n<!-- /issuno:ac -->\n\n", i, i > f
    printf "<!-- issuno:notes -->\n- %s agent:bench — created by bench-gen\n<!-- /issuno:notes -->\n", ts(i) > f
    close(f)
  }
}'
