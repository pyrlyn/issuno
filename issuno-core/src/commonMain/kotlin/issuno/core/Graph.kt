package issuno.core

import kotlin.time.Instant

/**
 * Why an item is not ready. [blocking] reasons make the item "blocked"; the others only keep it out of
 * `ready` (it is closed, active, deferred, leased, a draft, or waits on its children). [hint] is the step
 * that would remove the reason.
 */
data class Reason(val code: String, val ref: String?, val message: String, val hint: String?, val blocking: Boolean)

data class Readiness(val ready: Boolean, val reasons: List<Reason>) {
    val blocked: Boolean get() = reasons.any { it.blocking }
}

data class Issue(val severity: String, val code: String, val message: String, val id: String? = null, val path: String? = null, val refs: List<String> = emptyList())

data class ParseError(val path: String, val code: String, val message: String)

/** Filters of `list` and the MCP `item_list` tool; every list is "any of", except [label] ("all of"). */
data class ItemQuery(
    val status: List<String> = emptyList(),
    val category: List<String> = emptyList(),
    val type: List<String> = emptyList(),
    val label: List<String> = emptyList(),
    val assignee: List<String> = emptyList(),
    val tag: String? = null,
    val ready: Boolean = false,
    val blocked: Boolean = false,
    val all: Boolean = false,
    val sort: String = "priority",
) {
    companion object {
        val SORTS = listOf("priority", "created", "updated", "id")
    }
}

/** The whole graph at one moment: computed once per command, shared by every query. */
class Graph(val items: List<Summary>, val config: Config, val now: Instant, val parseErrors: List<ParseError> = emptyList()) {
    val byId: Map<String, List<Summary>> = items.groupBy { it.id }
    val children: Map<String, List<Summary>> = items.mapNotNull { s -> s.parent?.let { it to s } }.groupBy({ it.first }, { it.second })
    val duplicates: Map<String, List<Summary>> = byId.filterValues { it.size > 1 }

    fun one(id: String): Summary? = byId[id]?.singleOrNull()

    private fun closed(s: Summary): Boolean = config.category(s.status)?.closed == true

    /** Items inside a cycle of blocking dependencies (Tarjan SCC, deterministic order). */
    val cycles: List<List<String>> by lazy {
        val ids = byId.keys.sorted()
        val pos = ids.withIndex().associate { (i, id) -> id to i }
        val edges = ids.map { id ->
            byId[id].orEmpty().flatMap { s -> s.deps.filter { it.known?.blocking == true }.mapNotNull { pos[it.id] } }.distinct().sorted()
        }
        val index = IntArray(ids.size) { -1 }
        val low = IntArray(ids.size)
        val onStack = BooleanArray(ids.size)
        val stack = ArrayDeque<Int>()
        val out = mutableListOf<List<String>>()
        var counter = 0
        fun strong(v: Int) {
            index[v] = counter; low[v] = counter; counter++
            stack.addLast(v); onStack[v] = true
            for (w in edges[v]) {
                if (index[w] < 0) { strong(w); low[v] = minOf(low[v], low[w]) }
                else if (onStack[w]) low[v] = minOf(low[v], index[w])
            }
            if (low[v] == index[v]) {
                val comp = mutableListOf<String>()
                do { val w = stack.removeLast(); onStack[w] = false; comp += ids[w] } while (w != v)
                if (comp.size > 1 || v in edges[v]) out += comp.sorted()
            }
        }
        ids.indices.forEach { if (index[it] < 0) strong(it) }
        out.sortedBy { it.first() }
    }

    private val inCycle: Set<String> by lazy { cycles.flatten().toSet() }

    private val memo = HashMap<String, Readiness>()

    fun readiness(s: Summary): Readiness = memo.getOrPut(s.path) { compute(s, HashSet()) }

    /** Own blocking reasons, without parent propagation; used to explain an ancestor's block. */
    private fun ownBlocking(s: Summary): List<Reason> {
        val out = mutableListOf<Reason>()
        duplicates[s.id]?.let { files -> out += Reason("DUPLICATE_ID", s.id, "id ${s.id} is used by ${files.size} files", "run `issuno validate` and give one file a new id", true) }
        if (config.category(s.status) == Category.BLOCKED) out += Reason("STATUS_BLOCKED", null, "status is '${s.status}'", "move it to a backlog status when the blocker is gone", true)
        if (s.id in inCycle) {
            val cycle = cycles.first { s.id in it }
            out += Reason("DEP_CYCLE", cycle.joinToString(","), "dependency cycle: ${cycle.joinToString(" -> ")}", "remove one dependency with `issuno dep rm`", true)
        }
        for (d in s.deps) {
            val type = d.known ?: continue
            if (!type.blocking) continue
            val targets = byId[d.id]
            when {
                targets == null -> out += Reason("DEP_MISSING", d.id, "${d.type} ${d.id}, which does not exist", "fix the id or run `issuno dep rm ${s.id} ${d.id}`", true)
                targets.size > 1 -> out += Reason("DEP_AMBIGUOUS", d.id, "${d.type} ${d.id}, which several files claim", "run `issuno validate`", true)
                !closed(targets[0]) -> out += Reason("DEP_OPEN", d.id, "${d.type} ${d.id} (${targets[0].status}): ${targets[0].title}", "finish ${d.id} or run `issuno dep rm ${s.id} ${d.id}`", true)
            }
        }
        return out
    }

    private fun compute(s: Summary, visiting: HashSet<String>): Readiness {
        val reasons = mutableListOf<Reason>()
        val cat = config.category(s.status)
        when {
            cat == null -> reasons += Reason("STATUS_UNKNOWN", null, "status '${s.status}' is not configured", "move it to a configured status", true)
            cat.closed -> reasons += Reason("CLOSED", null, "item is ${s.status}", "reopen it with `issuno reopen ${s.id}`", false)
            cat == Category.DEFERRED -> reasons += Reason("DEFERRED", null, "status is '${s.status}'", null, false)
            cat == Category.ACTIVE || cat == Category.REVIEW -> reasons += Reason("IN_PROGRESS", null, "status is '${s.status}'", null, false)
            else -> {}
        }
        if (s.draft) reasons += Reason("DRAFT", null, "item is a draft", "promote it to items/", false)
        s.deferUntil?.let { t -> parseTime(t)?.let { if (it > now) reasons += Reason("DEFERRED_UNTIL", t, "deferred until $t", null, false) } }
        s.leaseUntil?.let { t -> parseTime(t)?.let { if (it > now) reasons += Reason("LEASED", t, "claimed until $t", null, false) } }
        if (cat?.closed != true) {
            reasons += ownBlocking(s)
            // A blocked ancestor blocks its descendants.
            var p = s.parent
            visiting += s.id
            while (p != null && p !in visiting) {
                visiting += p
                val parent = one(p) ?: break
                val r = ownBlocking(parent)
                if (r.isNotEmpty()) {
                    reasons += Reason("PARENT_BLOCKED", p, "ancestor $p is blocked: ${r.first().message}", r.first().hint, true)
                    break
                }
                p = parent.parent
            }
            val open = children[s.id].orEmpty().filter { !closed(it) }
            if (open.isNotEmpty()) reasons += Reason("OPEN_CHILDREN", open.sortedWith(SUMMARY_ORDER).joinToString(",") { it.id }, "${open.size} open child item(s)", "work on the children; the parent closes after them", false)
        }
        return Readiness(reasons.isEmpty() && cat == Category.BACKLOG, reasons)
    }

    fun ready(): List<Summary> = items.filter { readiness(it).ready }.sortedWith(SUMMARY_ORDER)
    fun blocked(): List<Summary> = items.filter { readiness(it).blocked }.sortedWith(SUMMARY_ORDER)

    /** The single best item to start now and why, or null when nothing is ready. */
    fun next(): Pair<Summary, String>? {
        val ready = ready()
        val pick = ready.firstOrNull() ?: return null
        return pick to "highest priority ready item (${pick.priority}), oldest first; ${ready.size - 1} other ready item(s)"
    }

    /**
     * Items matching [q], in its sort order. Closed items are hidden unless [ItemQuery.all] is set or a
     * status or category filter is given. [parentId] must already be resolved. An item without a tag
     * belongs to [DEFAULT_TAG], as `tag list` counts it.
     */
    fun query(q: ItemQuery, parentId: String? = null): List<Summary> {
        val hits = items.filter { s ->
            val cat = config.category(s.status)
            (q.all || q.status.isNotEmpty() || q.category.isNotEmpty() || cat?.closed != true) &&
                (q.status.isEmpty() || s.status in q.status) &&
                (q.category.isEmpty() || cat?.wire in q.category) &&
                (q.type.isEmpty() || s.type in q.type) &&
                (q.label.isEmpty() || q.label.all { it in s.labels }) &&
                (q.assignee.isEmpty() || q.assignee.any { it in s.assignees }) &&
                (q.tag == null || (s.tag ?: DEFAULT_TAG) == q.tag) &&
                (parentId == null || s.parent == parentId) &&
                (!q.ready || readiness(s).ready) &&
                (!q.blocked || readiness(s).blocked)
        }
        return when (q.sort) {
            "created" -> hits.sortedWith(compareBy<Summary>({ it.created ?: "" }, { it.id }))
            "updated" -> hits.sortedWith(compareByDescending<Summary> { it.updated ?: "" }.thenBy { it.id })
            "id" -> hits.sortedBy { it.id }
            else -> hits.sortedWith(SUMMARY_ORDER)
        }
    }

    /** True if adding `from -> to` (from waits for to) would close a cycle of blocking dependencies. */
    fun wouldCycle(from: String, to: String): List<String>? {
        if (from == to) return listOf(from, to)
        val prev = HashMap<String, String>()
        val queue = ArrayDeque(listOf(to))
        val seen = hashSetOf(to)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v == from) {
                val path = mutableListOf(from)
                var c = from
                while (c != to) { c = prev.getValue(c); path += c }
                return listOf(from) + path.reversed()
            }
            for (s in byId[v].orEmpty()) for (d in s.deps) if (d.known?.blocking == true && seen.add(d.id)) {
                prev[d.id] = v
                queue.addLast(d.id)
            }
        }
        return null
    }

    fun validate(): List<Issue> {
        val out = mutableListOf<Issue>()
        parseErrors.forEach { out += Issue("error", it.code, it.message, path = it.path) }
        duplicates.toSortedMap().forEach { (id, list) ->
            out += Issue("error", "DUPLICATE_ID", "id $id is used by ${list.size} files", id = id, refs = list.map { it.path }.sorted())
        }
        for (s in items.sortedBy { it.path }) {
            if (s.id.isEmpty()) { out += Issue("error", "ID_MISSING", "item has no id", path = s.path); continue }
            if (!Ids.valid(s.id)) out += Issue("error", "ID_INVALID", "id '${s.id}' is not a valid id", s.id, s.path)
            if (s.title.isEmpty()) out += Issue("error", "TITLE_MISSING", "item has no title", s.id, s.path)
            if (config.category(s.status) == null) out += Issue("error", "STATUS_UNKNOWN", "status '${s.status}' is not configured", s.id, s.path)
            if (s.priority !in PRIORITIES) out += Issue("error", "PRIORITY_INVALID", "priority '${s.priority}' is not one of ${PRIORITIES.joinToString()}", s.id, s.path)
            if (s.type !in ITEM_TYPES) out += Issue("warning", "TYPE_UNKNOWN", "type '${s.type}' is not a known type", s.id, s.path)
            val base = s.path.substringAfterLast('/')
            if (!base.startsWith(s.id + " ") && base != "${s.id}.md") out += Issue("warning", "FILENAME_MISMATCH", "file name does not start with the id ${s.id}", s.id, s.path)
            s.parent?.let { if (it !in byId) out += Issue("error", "PARENT_MISSING", "parent $it does not exist", s.id, s.path, listOf(it)) }
            for (d in s.deps) {
                if (d.known == null) out += Issue("warning", "DEP_TYPE_UNKNOWN", "dependency type '${d.type}' is unknown", s.id, s.path, listOf(d.id))
                if (d.id !in byId) out += Issue("error", "DEP_MISSING", "${d.type} ${d.id} does not exist", s.id, s.path, listOf(d.id))
            }
            for (t in listOfNotNull(s.created, s.updated)) {
                val at = parseTime(t)
                if (at == null) out += Issue("error", "TIME_INVALID", "timestamp '$t' is not RFC 3339", s.id, s.path)
                else if (at > now + kotlin.time.Duration.parse("5m")) out += Issue("warning", "TIME_FUTURE", "timestamp $t is in the future (clock skew?)", s.id, s.path)
            }
        }
        cycles.forEach { out += Issue("error", "DEP_CYCLE", "dependency cycle: ${it.joinToString(" -> ")}", refs = it) }
        // Parent chains must terminate.
        val reported = HashSet<String>()
        for (s in items.sortedBy { it.id }) {
            val seen = LinkedHashSet<String>()
            var c: String? = s.id
            while (c != null && seen.add(c)) c = one(c)?.parent
            if (c != null && c in seen && reported.add(c)) {
                val loop = seen.toList().dropWhile { it != c }
                out += Issue("error", "PARENT_CYCLE", "parent cycle: ${loop.joinToString(" -> ")} -> $c", refs = loop.sorted())
                reported += loop
            }
        }
        return out
    }

    /** Upstream tree of what [id] waits for; a text alternative to the graph view. */
    fun tree(id: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        fun walk(cur: String, depth: Int, path: Set<String>) {
            val s = one(cur)
            val label = when {
                s == null -> "$cur (missing)"
                else -> "${s.id} [${s.status}] ${s.title}"
            }
            if (cur in path) { out += depth to "$label (cycle)"; return }
            out += depth to label
            s?.deps?.filter { it.known?.blocking == true }?.forEach { walk(it.id, depth + 1, path + cur) }
        }
        walk(id, 0, emptySet())
        return out
    }

    fun dot(): String = buildString {
        append("digraph issuno {\n  rankdir=LR;\n")
        for (s in items.sortedBy { it.id }) append("  \"${esc(s.id)}\" [label=\"${esc(s.id)}\\n${esc(s.title)}\\n${esc(s.status)}\"];\n")
        for (s in items.sortedBy { it.id }) {
            for (d in s.deps) append("  \"${esc(s.id)}\" -> \"${esc(d.id)}\" [label=\"${esc(d.type)}\"${if (d.known?.blocking == true) "" else ", style=dashed"}];\n")
            s.parent?.let { append("  \"${esc(it)}\" -> \"${esc(s.id)}\" [label=\"parent-child\", style=dotted];\n") }
        }
        append("}\n")
    }

    fun mermaid(): String = buildString {
        append("flowchart LR\n")
        val key = items.map { it.id }.distinct().sorted().withIndex().associate { (i, id) -> id to "n$i" }
        fun node(id: String) = key[id] ?: "x_" + id.filter { it.isLetterOrDigit() }
        for (s in items.sortedBy { it.id }) append("  ${node(s.id)}[\"${s.id}: ${s.title.replace("\"", "'")} (${s.status})\"]\n")
        for (s in items.sortedBy { it.id }) {
            for (d in s.deps) append("  ${node(s.id)} ${if (d.known?.blocking == true) "-->" else "-.->"}|${d.type}| ${node(d.id)}\n")
            s.parent?.let { append("  ${node(it)} -.-o|parent| ${node(s.id)}\n") }
        }
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        fun parseTime(s: String): Instant? = try { Instant.parse(s) } catch (_: IllegalArgumentException) { null }
    }
}

private fun <V> Map<String, V>.toSortedMap(): Map<String, V> = entries.sortedBy { it.key }.associate { it.key to it.value }
