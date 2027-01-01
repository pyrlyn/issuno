package issuno.cli

import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.NoOpCliktCommand
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.int
import issuno.core.Category
import issuno.core.Changed
import issuno.core.DEFAULT_TAG
import issuno.core.Dep
import issuno.core.DepType
import issuno.core.Exit
import issuno.core.Graph
import issuno.core.IdMode
import issuno.core.IssunoException
import issuno.core.McpConfig
import issuno.core.Platform
import issuno.mcp.IssunoMcp
import issuno.mcp.McpOptions
import issuno.mcp.serveStdio
import issuno.core.ITEM_TYPES
import issuno.core.ItemQuery
import issuno.core.JsonOut
import issuno.core.NewItem
import issuno.core.PRIORITIES
import issuno.core.Readiness
import issuno.core.SUMMARY_ORDER
import issuno.core.Summary
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okio.Path.Companion.toPath

private val depTypes = DepType.entries.map { it.wire }

// ---------------------------------------------------------------------------------------- rendering

internal fun Cmd.row(s: Summary, g: Graph, plain: Boolean): String {
    val r = g.readiness(s)
    val flag = readinessLabel(r)
    val cols = listOf(s.id, s.status, s.priority, s.type, s.title, flag)
    return if (plain) cols.joinToString("\t") else "%-12s %-12s %-3s %-8s %s  %s".fmt(*cols.toTypedArray())
}

internal fun readinessLabel(r: Readiness): String = when {
    r.ready -> "[ready]"
    r.blocked -> "[blocked: " + r.reasons.first { it.blocking }.message + "]"
    else -> ""
}

private fun String.fmt(vararg a: String): String {
    // Minimal %-Ns formatter (no java.lang.String.format on native).
    val out = StringBuilder()
    var i = 0
    var arg = 0
    while (i < length) {
        if (this[i] == '%' && i + 1 < length) {
            var j = i + 1
            val left = this[j] == '-'
            if (left) j++
            var w = 0
            while (this[j].isDigit()) { w = w * 10 + (this[j] - '0'); j++ }
            val v = a[arg++]
            out.append(if (left) v.padEnd(w) else v.padStart(w))
            i = j + 1
        } else out.append(this[i++])
    }
    return out.toString()
}

internal fun Cmd.renderItem(c: Changed, plain: Boolean): String = buildString {
    val s = c.summary
    val g = c.graph
    val r = g.readiness(s)
    appendLine("${s.id}  ${s.title}")
    appendLine("status: ${s.status} (${g.config.category(s.status)?.wire})   priority: ${s.priority}   type: ${s.type}")
    s.parent?.let { appendLine("parent: $it") }
    s.tag?.let { appendLine("tag: $it") }
    if (s.labels.isNotEmpty()) appendLine("labels: ${s.labels.joinToString(", ")}")
    if (s.assignees.isNotEmpty()) appendLine("assignees: ${s.assignees.joinToString(", ")}")
    appendLine("readiness: " + when { r.ready -> "ready"; r.blocked -> "blocked"; else -> "not ready" })
    for (reason in r.reasons) {
        appendLine("  - ${reason.message}" + (reason.hint?.let { " -> $it" } ?: ""))
    }
    if (s.deps.isNotEmpty()) {
        appendLine("depends on:")
        s.deps.forEach { d -> appendLine("  - ${d.type} ${d.id}" + (g.one(d.id)?.let { " [${it.status}] ${it.title}" } ?: " (missing)")) }
    }
    val dependents = g.items.filter { o -> o.deps.any { it.id == s.id } }.sortedWith(SUMMARY_ORDER)
    if (dependents.isNotEmpty()) {
        appendLine("needed by:")
        dependents.forEach { o -> appendLine("  - ${o.id} [${o.status}] ${o.title}") }
    }
    g.children[s.id]?.sortedWith(SUMMARY_ORDER)?.let { kids ->
        appendLine("children:")
        kids.forEach { k -> appendLine("  - ${k.id} [${k.status}] ${k.title}") }
    }
    val ac = c.doc.acceptance()
    if (ac.isNotEmpty()) {
        appendLine("acceptance (${ac.count { it.checked }}/${ac.size}):")
        ac.forEach { a -> appendLine("  [${if (a.checked) "x" else " "}] ${a.number?.let { "#$it " } ?: ""}${a.text}") }
    }
    for (name in listOf("description", "notes", "comments")) {
        c.doc.section(name)?.takeIf { it.isNotBlank() }?.let { appendLine("$name:"); it.lines().forEach { l -> appendLine("  $l") } }
    }
    c.note?.let { appendLine("note: $it") }
    appendLine("file: .issuno/${s.path}")
}

internal fun Cmd.emitItem(c: Changed) = emit(JsonOut.item(c.summary, c.doc, c.graph, c.note)) {
    if (c.note == null) renderItem(c, false) else "${c.summary.id}: ${c.note}"
}

internal fun Cmd.emitChanged(c: Changed, verb: String) = emit(JsonOut.item(c.summary, c.doc, c.graph, c.note)) {
    "${c.summary.id}: ${c.note ?: verb}"
}

internal fun parseDep(spec: String): Dep = Dep.parse(spec)

// ---------------------------------------------------------------------------------------- commands

class InitCmd : Cmd("init", "Create .issuno/ in the current (or --root) directory.") {
    private val name by option("--name", help = "Project display name (default: directory name)")
    private val prefix by option("--prefix", help = "Id prefix (default: is)").default("is")
    private val idMode by option("--id-mode", help = "hash (default) or counter").choice("hash", "counter").default("hash")

    override fun run() {
        val dir = state.startDir()
        val r = state.open(dir).use { it.init(name, prefix, if (idMode == "counter") IdMode.COUNTER else IdMode.HASH) }
        emit(buildJsonObject {
            put("schema", "issuno.init/1")
            put("root", r.root.toString())
            put("already_initialized", r.alreadyInitialized)
            putJsonArray("created") { r.created.forEach { add(JsonPrimitive(it)) } }
        }) { if (r.alreadyInitialized) "already initialized: ${r.root}/.issuno" else "initialized ${r.root}/.issuno" }
        if (r.alreadyInitialized) exit(Exit.NOTHING)
    }
}

class NewCmd : Cmd("new", "Create an item.") {
    private val title by argument(help = "Title (one line)")
    private val type by option("--type", "-t").choice(*ITEM_TYPES.toTypedArray()).default("task")
    private val priority by option("--priority", "-p").choice(*PRIORITIES.toTypedArray()).default("P2")
    private val status by option("--status", "-s")
    private val parent by option("--parent")
    private val tag by option("--tag")
    private val labels by option("--label", "-l").multiple()
    private val assignees by option("--assignee", "-a").multiple()
    private val deps by option("--dep", help = "Dependency as ID or TYPE:ID (default type blocks); repeatable").multiple()
    private val description by option("--description", "-d")
    private val acceptance by option("--ac", help = "Acceptance criterion; repeatable").multiple()

    override fun run() = emitItem(
        ws.create(NewItem(title, type, priority, status, parent, tag, labels, assignees, deps.map(::parseDep), description, acceptance)),
    )
}

class SubCmd : NoOpCliktCommand(name = "sub") {
    override fun help(context: Context) = "Subtasks (ids <parent>.<n>)."
}

class SubAddCmd : Cmd("add", "Add a subtask to PARENT.") {
    private val parent by argument()
    private val title by argument()
    private val priority by option("--priority", "-p").choice(*PRIORITIES.toTypedArray()).default("P2")
    private val description by option("--description", "-d")
    override fun run() = emitItem(ws.create(NewItem(title, "subtask", priority, parent = parent, description = description, subtask = true)))
}

class EditCmd : Cmd("edit", "Change fields or one body section of an item.") {
    private val id by argument()
    private val title by option("--title")
    private val type by option("--type").choice(*ITEM_TYPES.toTypedArray())
    private val priority by option("--priority", "-p").choice(*PRIORITIES.toTypedArray())
    private val status by option("--status", "-s")
    private val tag by option("--tag", help = "Set the tag; empty string clears it")
    private val parent by option("--parent", help = "Set the parent; empty string clears it")
    private val addLabel by option("--add-label").multiple()
    private val rmLabel by option("--rm-label").multiple()
    private val addAssignee by option("--add-assignee").multiple()
    private val rmAssignee by option("--rm-assignee").multiple()
    private val section by option("--section", help = "Body section name (description, plan, notes, ...)")
    private val set by option("--set", help = "Replace the section text")
    private val append by option("--append", help = "Append a line to the section")

    override fun run() = emitItem(
        ws.edit(id, title, type, priority, tag, parent, addLabel, rmLabel, addAssignee, rmAssignee, section, set, append, status),
    )
}

class ShowCmd : Cmd("show", "Show an item with its readiness, dependencies and criteria.") {
    private val id by argument()
    override fun run() {
        val g = ws.graph()
        val s = ws.resolve(id, g)
        emitItem(Changed(s, ws.load(s), g))
    }
}

class ListCmd : Cmd("list", "List items (open ones by default), sorted by priority, creation time and id.") {
    private val status by option("--status", "-s").multiple()
    private val category by option("--category").choice(*Category.entries.map { it.wire }.toTypedArray()).multiple()
    private val type by option("--type", "-t").multiple()
    private val label by option("--label", "-l").multiple()
    private val assignee by option("--assignee", "-a").multiple()
    private val tag by option("--tag")
    private val parent by option("--parent")
    private val ready by option("--ready").flag()
    private val blocked by option("--blocked").flag()
    private val all by option("--all", help = "Include done and cancelled items").flag()
    private val sort by option("--sort").choice(*ItemQuery.SORTS.toTypedArray()).default("priority")

    override fun run() {
        val g = ws.graph()
        val parentId = parent?.let { ws.resolve(it, g).id }
        val items = g.query(ItemQuery(status, category, type, label, assignee, tag, ready, blocked, all, sort), parentId)
        emit(JsonOut.list("issuno.list/1", items, g)) { items.joinToString("\n") { row(it, g, state.plain) } }
    }
}

class MoveCmd : Cmd("move", "Change the status of an item.") {
    private val id by argument()
    private val status by option("--status", "-s").required()
    override fun run() = emitChanged(ws.move(id, status), "moved to $status")
}

class CloseCmd : Cmd("close", "Close an item (first status of category done). Refused while children are open.") {
    private val id by argument()
    private val reason by option("--reason")
    override fun run() = emitChanged(ws.close(id, reason), "closed")
}

class ReopenCmd : Cmd("reopen", "Reopen a closed item (back to the default status).") {
    private val id by argument()
    override fun run() = emitChanged(ws.reopen(id), "reopened")
}

class AcCmd : NoOpCliktCommand(name = "ac") {
    override fun help(context: Context) = "Acceptance criteria (numbered checkboxes; numbers never change)."
}

class AcAddCmd : Cmd("add", "Add an acceptance criterion.") {
    private val id by argument()
    private val text by argument()
    override fun run() = emitChanged(ws.acAdd(id, text), "criterion added")
}

class AcMarkCmd(private val op: String) : Cmd(op, when (op) { "check" -> "Check criteria by number."; "uncheck" -> "Uncheck criteria by number."; else -> "Remove criteria by number." }) {
    private val id by argument()
    private val numbers by argument().int().multiple(required = true)
    override fun run() = emitChanged(ws.acSet(id, numbers, op), "criteria " + mapOf("check" to "checked", "uncheck" to "unchecked", "rm" to "removed").getValue(op))
}

class CommentCmd : Cmd("comment", "Add a comment to an item.") {
    private val id by argument()
    private val text by argument()
    override fun run() = emitChanged(ws.comment(id, text), "comment added")
}

class NoteCmd : Cmd("note", "Append a timestamped note to an item.") {
    private val id by argument()
    private val text by argument()
    override fun run() = emitChanged(ws.note(id, text), "note added")
}

class DepCmd : NoOpCliktCommand(name = "dep") {
    override fun help(context: Context) = "Typed dependencies. `dep add A B` records that A waits for B (type blocks)."
}

class DepAddCmd : Cmd("add", "Record that ID depends on TARGET. Blocking types are refused if they would form a cycle.") {
    private val id by argument()
    private val target by argument()
    private val type by option("--type").choice(*depTypes.toTypedArray()).default("blocks")
    override fun run() = emitChanged(ws.depAdd(id, target, type), "now ${type} $target")
}

class DepRmCmd : Cmd("rm", "Remove the dependency of ID on TARGET.") {
    private val id by argument()
    private val target by argument()
    private val type by option("--type").choice(*depTypes.toTypedArray())
    override fun run() = emitChanged(ws.depRm(id, target, type), "dependency on $target removed")
}

class DepTreeCmd : Cmd("tree", "Show what ID waits for, as an indented tree (text alternative to the graph).") {
    private val id by argument()
    override fun run() {
        val g = ws.graph()
        val s = ws.resolve(id, g)
        val tree = g.tree(s.id)
        emit(buildJsonObject {
            put("schema", "issuno.tree/1")
            put("root", s.id)
            putJsonArray("nodes") { tree.forEach { (d, l) -> add(buildJsonObject { put("depth", d); put("label", l) }) } }
        }) { tree.joinToString("\n") { (d, l) -> "  ".repeat(d) + (if (d > 0) "<- " else "") + l } }
    }
}

class ReadyCmd : Cmd("ready", "Items that can be started now (exit 2 when there are none). See docs/cli.md for the rules.") {
    private val limit by option("--limit", "-n").int()
    private val claim by option("--claim", help = "Claim the first ready item (or --id): move it to the active status and assign the agent").flag()
    private val agent by option("--agent", help = "Who claims (default: the actor, ISSUNO_ACTOR or git user.name)")
    private val id by option("--id", help = "With --claim: claim this item instead of the first ready one")
    override fun run() {
        if (claim) return claimOne()
        if (agent != null || id != null) throw UsageError("--agent and --id need --claim")
        val g = ws.graph()
        limit?.let {
            if (it < 0) {
                throw IssunoException(
                    Exit.INVALID,
                    "LIMIT_INVALID",
                    "--limit must not be negative, got $it",
                )
            }
        }
        val items = g.ready().let { l -> limit?.let { l.take(it) } ?: l }
        emit(JsonOut.list("issuno.ready/1", items, g)) { if (items.isEmpty()) "nothing is ready" else items.joinToString("\n") { row(it, g, state.plain) } }
        if (items.isEmpty()) exit(Exit.NOTHING)
    }

    private fun claimOne() {
        val c = ws.claim(id, agent ?: ws.actor)
        if (c == null) {
            emit(JsonOut.list("issuno.ready/1", emptyList(), ws.graph())) { "nothing is ready" }
            exit(Exit.NOTHING)
        }
        emitChanged(c, "claimed by ${agent ?: ws.actor}")
    }
}

class BlockedCmd : Cmd("blocked", "Items that cannot proceed, with the reason and the step that unblocks them.") {
    override fun run() {
        val g = ws.graph()
        val items = g.blocked()
        emit(JsonOut.list("issuno.blocked/1", items, g)) {
            if (items.isEmpty()) "nothing is blocked" else items.joinToString("\n") { s ->
                val r = g.readiness(s).reasons.filter { it.blocking }
                "${s.id}  ${s.title}\n" + r.joinToString("\n") { "  - ${it.message}" + (it.hint?.let { h -> "\n    unblock: $h" } ?: "") }
            }
        }
        if (items.isEmpty()) exit(Exit.NOTHING)
    }
}

class NextCmd : Cmd("next", "The single best item to start now, with the reason it was chosen.") {
    override fun run() {
        val g = ws.graph()
        val pick = g.next()
        emit(JsonOut.next(g)) { pick?.let { (s, why) -> "${row(s, g, state.plain)}\nwhy: $why" } ?: "nothing is ready" }
        if (pick == null) exit(Exit.NOTHING)
    }
}

class ValidateCmd : Cmd("validate", "Check ids, references, cycles, statuses and timestamps (exit 3 on errors).") {
    override fun run() {
        val issues = ws.graph().validate()
        emit(JsonOut.issues(issues)) {
            if (issues.isEmpty()) "ok" else issues.joinToString("\n") { i ->
                "${i.severity}: ${i.code}: ${i.message}" + listOfNotNull(i.id, i.path).joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }
            }
        }
        if (issues.any { it.severity == "error" }) exit(Exit.INVALID)
    }
}

class SearchCmd : Cmd("search", "Full-text search over titles and bodies.") {
    private val text by argument()
    override fun run() {
        val (g, hits) = ws.search(text)
        emit(JsonOut.list("issuno.search/1", hits, g)) { hits.joinToString("\n") { row(it, g, state.plain) } }
    }
}

class GraphCmd : Cmd("graph", "Print the dependency graph as DOT, Mermaid or a text edge list.") {
    private val format by option("--format", "-f").choice("text", "dot", "mermaid").default("text")
    override fun run() {
        val g = ws.graph()
        val text = when (format) {
            "dot" -> g.dot()
            "mermaid" -> g.mermaid()
            else -> g.items.sortedBy { it.id }.flatMap { s ->
                s.deps.map { "${s.id} --${it.type}--> ${it.id}" } + listOfNotNull(s.parent?.let { "$it --parent-of--> ${s.id}" })
            }.joinToString("\n")
        }
        emit(buildJsonObject { put("schema", "issuno.graph/1"); put("format", format); put("text", text) }) { text }
    }
}

class TagCmd : NoOpCliktCommand(name = "tag") {
    override fun help(context: Context) = "Tag contexts."
}

class TagListCmd : Cmd("list", "List tags with item counts.") {
    override fun run() {
        val g = ws.graph()
        val counts = g.items.groupBy { it.tag ?: DEFAULT_TAG }.mapValues { it.value.size }.entries.sortedBy { it.key }
        emit(JsonOut.tags(g)) { counts.joinToString("\n") { "${it.key}\t${it.value}" } }
    }
}

class McpCmd : Cmd("mcp", "Serve the MCP protocol over stdio until stdin ends (docs/mcp.md). stdout carries only protocol messages.") {
    private val tier by option("--tier", help = "Tools listed at start (default: mcp.tier, else standard); issuno_discover adds others").choice(*McpConfig.TIERS.toTypedArray())
    private val readOnly by option("--read-only", help = "Refuse every tool call that would change data").flag()
    private val transport by option("--transport").choice("stdio", "http").default("stdio")

    override fun run() {
        if (transport == "http") {
            throw IssunoException(Exit.PRECONDITION, "TRANSPORT_UNAVAILABLE", "Streamable HTTP is served by `issuno web` at /mcp, which is not built yet (M6)", "use --transport stdio")
        }
        // --root, then ISSUNO_ROOT, then the current directory (SPEC 4.7).
        val start = if (state.root != null) state.startDir() else Platform.env("ISSUNO_ROOT")?.toPath()?.let { if (it.isAbsolute) it else state.cwd / it } ?: state.cwd
        serveStdio(IssunoMcp(state.fs, start, BuildInfo.VERSION, McpOptions(tier, readOnly)))
    }
}

class AgentsCmd : NoOpCliktCommand(name = "agents") {
    override fun help(context: Context) = "Connect coding agents to this project."
}

class AgentsInstallCmd : Cmd("install", "Preview or write the instruction block and the MCP entry for coding agents (docs/mcp.md). Writes only with --yes.") {
    private val agents by argument(help = "Agents to connect (default: all)").choice(Agent.entries.associateBy { it.wire }).multiple()
    private val yes by option("--yes", "-y", help = "Write the files; without it they are only shown").flag()

    override fun run() {
        val w = ws
        val changes = AgentsInstall(state.fs, w.root).plan(agents.ifEmpty { Agent.entries })
        val writes = changes.filter { it.writes }
        if (yes) writes.forEach { w.atomicWrite(it.target, it.after) }
        emit(buildJsonObject {
            put("schema", "issuno.agents-install/1")
            put("applied", yes && writes.isNotEmpty())
            putJsonArray("files") {
                changes.forEach { c ->
                    val (removed, added) = c.diff()
                    add(buildJsonObject {
                        put("path", c.path)
                        put("action", c.action.wire)
                        putJsonArray("removed") { removed.forEach { add(JsonPrimitive(it)) } }
                        putJsonArray("added") { added.forEach { add(JsonPrimitive(it)) } }
                    })
                }
            }
        }) { human(changes, writes.isNotEmpty()) }
        if (writes.isEmpty()) exit(Exit.NOTHING)
    }

    private fun human(changes: List<AgentsInstall.Change>, any: Boolean): String = buildString {
        changes.forEach { c ->
            appendLine("${c.action.wire} ${c.path}")
            if (c.writes && !yes) c.diff().let { (removed, added) ->
                removed.forEach { appendLine("- $it".trimEnd()) }
                added.forEach { appendLine("+ $it".trimEnd()) }
            }
        }
        append(if (!any) "nothing to change" else if (yes) "written" else "nothing written yet: run again with --yes to write these files")
    }
}

class ReindexCmd : Cmd("reindex", "Delete and rebuild the SQLite index from the files.") {
    override fun run() {
        val w = ws
        val cache = w.dir / ".cache"
        for (suffix in listOf("", "-wal", "-shm")) state.fs.delete("${cache / "index.db"}$suffix".toPath(), mustExist = false)
        val g = w.graph()
        emit(buildJsonObject { put("schema", "issuno.reindex/1"); put("items", g.items.size); put("errors", g.parseErrors.size) }) {
            "indexed ${g.items.size} item(s)" + if (g.parseErrors.isNotEmpty()) ", ${g.parseErrors.size} file(s) failed to parse" else ""
        }
    }
}
