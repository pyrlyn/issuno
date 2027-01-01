package issuno.core

import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Result of a change: the item after it, and a note when nothing had to change (idempotent retry). */
class Changed(val summary: Summary, val doc: ItemDoc, val graph: Graph, val note: String? = null)

class NewItem(
    val title: String,
    val type: String = "task",
    val priority: String = "P2",
    val status: String? = null,
    val parent: String? = null,
    val tag: String? = null,
    val labels: List<String> = emptyList(),
    val assignees: List<String> = emptyList(),
    val deps: List<Dep> = emptyList(),
    val description: String? = null,
    val acceptance: List<String> = emptyList(),
    val subtask: Boolean = false,
)

/**
 * The application API every interface uses (CLI now; MCP, TUI and web later). Files under `.issuno/`
 * are the source of truth; the index under `.issuno/.cache/` is rebuilt from them on demand.
 */
class Workspace(
    val fs: FileSystem,
    val root: Path,
    private val clock: () -> Instant = Platform::now,
    private val actorProvider: () -> String = Platform::actor,
    private val wallMillis: () -> Long = Platform::wallMillis,
    private val inMemoryIndex: Boolean = false,
    private val timings: Timings = Timings.OFF,
) : AutoCloseable {
    val dir: Path = root / DIR
    val config: Config by lazy { loadConfig() }
    private var index: Index? = null
    private var indexBroken = false
    val actor: String by lazy { actorProvider() }

    // ---------------------------------------------------------------- loading

    private fun loadConfig(): Config {
        val file = dir / "config.yml"
        if (!fs.exists(file)) precondition("NOT_INITIALIZED", "no .issuno/config.yml under $root", "run `issuno init`")
        val c = ConfigFormat.parse(fs.read(file) { readUtf8() })
        if (c.schemaVersion > Config.SCHEMA_VERSION) {
            precondition("SCHEMA_TOO_NEW", "this repository uses schema_version ${c.schemaVersion}; this binary supports ${Config.SCHEMA_VERSION}", "upgrade issuno")
        }
        return c
    }

    private fun itemFiles(): Map<String, ItemFile> {
        val out = mutableMapOf<String, ItemFile>()
        for (sub in listOf("items", "drafts")) {
            for (f in listItemFiles(fs, dir / sub)) out["$sub/${f.name}"] = f
        }
        return out.entries.sortedBy { it.key }.associate { it.key to it.value }
    }

    private fun openIndex(): Index? {
        if (indexBroken) return null
        index?.let { return it }
        return try {
            val idx = if (inMemoryIndex) Index.open(":memory:", null) else {
                val cache = dir / ".cache"
                fs.createDirectories(cache)
                val file = cache / "index.db"
                Index.open(file.toString()) {
                    for (suffix in listOf("", "-wal", "-shm")) fs.delete("$file$suffix".toPath(), mustExist = false)
                }
            }
            index = idx
            idx
        } catch (e: SqliteException) {
            // Degraded mode (SPEC 4.21): fall back to scanning files.
            indexBroken = true
            null
        } catch (e: IOException) {
            // The cache directory cannot be created or the broken index cannot be deleted: same fallback.
            indexBroken = true
            null
        }
    }

    /** Current state of all items: the graph every query and mutation works on. */
    fun graph(): Graph {
        config
        var attempt = 1
        var scanned: List<Scanned>
        while (true) {
            // Readers take no lock, so a writer may rename or delete a listed file before it is read. Such a
            // listing is stale: take it again; the last attempt treats vanished files as deleted.
            val last = attempt == SCAN_ATTEMPTS
            val files = timings.phase("scan") { itemFiles() }
            try {
                scanned = timings.phase("index") { scan(files, last) }
                break
            } catch (e: Vanished) {
                attempt++
                // Give the writer a moment to finish its rename, so the next listing is not stale too.
                platform.posix.usleep(10_000u)
            }
        }
        return timings.phase("query") {
            val g = Graph(scanned.mapNotNull { it.summary }, config, clock(), scanned.mapNotNull { it.error })
            // Readiness is otherwise computed lazily while rendering; force it so the phases stay apart.
            if (timings.enabled) g.items.forEach { g.readiness(it) }
            g
        }
    }

    private fun scan(files: Map<String, ItemFile>, skipVanished: Boolean): List<Scanned> =
        openIndex()?.let { idx ->
            try {
                idx.sync(fs, files, wallMillis(), skipVanished)
            } catch (e: SqliteException) {
                indexBroken = true
                null
            }
        } ?: files.mapNotNull { (rel, f) -> Index.readOrNull(fs, f, skipVanished)?.let { Index.scan(rel, it.utf8()) } }

    fun resolve(ref: String, g: Graph = graph()): Summary {
        val id = ref.trim().lowercase()
        val candidates = listOf(id, "${config.prefix}-$id")
        for (c in candidates) {
            val hits = g.byId[c] ?: continue
            if (hits.size > 1) conflict("ID_AMBIGUOUS", "id $c is used by ${hits.size} files: ${hits.joinToString { it.path }}", "run `issuno validate`")
            return hits[0]
        }
        notFound("ITEM_NOT_FOUND", "no item with id '$ref'", "run `issuno list` to see ids")
    }

    fun load(s: Summary): ItemDoc = ItemFormat.parse(fs.read(dir / s.path) { readUtf8() })

    fun search(text: String): Pair<Graph, List<Summary>> {
        val g = graph()
        val idx = openIndex()
        val hits = if (idx != null) {
            val byPath = g.items.associateBy { it.path }
            idx.search(text).mapNotNull { byPath[it] }
        } else {
            val needle = text.lowercase()
            g.items.filter { s -> s.title.lowercase().contains(needle) || load(s).bodyText().lowercase().contains(needle) }.sortedWith(SUMMARY_ORDER)
        }
        return g to hits
    }

    // ---------------------------------------------------------------- mutations

    fun create(n: NewItem): Changed {
        config // Preserve the not-initialized error without creating a lock directory.
        return withLock("id") { createLocked(n) }
    }

    // Hold the lock from the graph snapshot through publication so neither counter, hash
    // nor subtask IDs can be selected twice by concurrent local writers.
    private fun createLocked(n: NewItem): Changed {
        val g = graph()
        val title = n.title.trim()
        if (title.isEmpty()) invalid("TITLE_MISSING", "title must not be empty")
        if (title.contains('\n')) invalid("TITLE_INVALID", "title must be a single line")
        checkType(n.type)
        checkPriority(n.priority)
        val status = n.status ?: config.defaultStatus
        checkStatus(status)
        val parent = n.parent?.let { resolve(it, g).id }
        if (n.subtask && parent == null) invalid("PARENT_MISSING", "a subtask needs a parent")
        val deps = n.deps.map { checkDep(it, g) }
        val now = clock().rfc3339()
        val existing = g.byId.keys
        val id = when {
            n.subtask -> Ids.subtaskId(parent!!, existing)
            config.idMode == IdMode.COUNTER -> Ids.counterId(config.prefix, existing, config.zeroPad)
            else -> Ids.hashId(config.prefix, title, now, actor, existing)
        }
        if (deps.any { it.id == id }) invalid("DEP_SELF", "an item cannot depend on itself")
        val doc = ItemDoc(emptyMap(), emptyList())
        doc.setStr("id", id)
        doc.setStr("title", title)
        doc.setStr("type", if (n.subtask) "subtask" else n.type)
        doc.setStr("status", status)
        doc.setStr("priority", n.priority)
        doc.setStr("tag", n.tag)
        doc.setStr("parent", parent)
        doc.setList("assignees", n.assignees)
        doc.setList("labels", n.labels)
        doc.setDeps(deps)
        doc.setStr("created", now)
        doc.setStr("updated", now)
        val sections = buildList {
            n.description?.takeIf { it.isNotBlank() }?.let { add(ItemDoc.SEC_DESCRIPTION to it.trim()) }
            if (n.acceptance.isNotEmpty()) add(ItemDoc.SEC_AC to n.acceptance.mapIndexed { i, t -> "- [ ] #${i + 1} ${oneLine(t)}" }.joinToString("\n"))
        }
        doc.parts.addAll(ItemFormat.newBody(sections))
        val path = "items/" + Ids.fileName(id, title)
        writeItem(null, path, doc)
        return changed(path)
    }

    /** Applies [edit] to one item; [edit] returns the changed field names, or empty for no change. */
    fun mutate(ref: String, edit: (ItemDoc, Graph) -> Set<String>): Changed {
        config
        return withLock("id") { mutateLocked(ref, edit) }
    }

    private fun mutateLocked(ref: String, edit: (ItemDoc, Graph) -> Set<String>): Changed {
        val g = graph()
        val s = resolve(ref, g)
        val doc = load(s)
        val fields = edit(doc, g)
        if (fields.isEmpty()) return Changed(s, doc, g, "no change")
        val now = clock().rfc3339()
        doc.setStr("updated", now)
        val fua = LinkedHashMap((doc.fields["field_updated_at"] as? YMap)?.entries.orEmpty())
        for (f in fields) fua[f] = yStr(now)
        doc.fields["field_updated_at"] = YMap(fua)
        val dirName = s.path.substringBefore('/')
        val path = "$dirName/" + Ids.fileName(s.id, doc.str("title") ?: s.title)
        writeItem(s.path, path, doc)
        return changed(path)
    }

    fun edit(ref: String, title: String? = null, type: String? = null, priority: String? = null, tag: String? = null,
             parent: String? = null, addLabels: List<String> = emptyList(), rmLabels: List<String> = emptyList(),
             addAssignees: List<String> = emptyList(), rmAssignees: List<String> = emptyList(),
             section: String? = null, setText: String? = null, appendText: String? = null, status: String? = null): Changed =
        mutate(ref) { doc, g ->
            val changed = mutableSetOf<String>()
            fun set(key: String, v: String?) { if (v != null && doc.str(key) != v) { doc.setStr(key, v); changed += key } }
            title?.let { t ->
                val tt = t.trim()
                if (tt.isEmpty() || tt.contains('\n')) invalid("TITLE_INVALID", "title must be a non-empty single line")
                set("title", tt)
            }
            type?.let { checkType(it); set("type", it) }
            priority?.let { checkPriority(it); set("priority", it) }
            tag?.let { t ->
                val v = t.trim().ifEmpty { null }
                if (doc.str("tag") != v) { doc.setStr("tag", v); changed += "tag" }
            }
            parent?.let { p ->
                val id = doc.str("id")!!
                if (p.isEmpty()) { if (doc.str("parent") != null) { doc.setStr("parent", null); changed += "parent" } }
                else {
                    val target = resolve(p, g).id
                    var c: String? = target
                    val seen = mutableSetOf<String>()
                    while (c != null) {
                        if (c == id || !seen.add(c)) {
                            invalid("PARENT_CYCLE", "linking $id to $target would create or join a parent cycle")
                        }
                        c = g.one(c)?.parent
                    }
                    set("parent", target)
                }
            }
            fun listEdit(key: String, add: List<String>, rm: List<String>) {
                val before = doc.list(key)
                val after = (before + add).filter { it !in rm }.distinct().sorted()
                if (after != before.sorted()) { doc.setList(key, after); changed += key }
            }
            listEdit("labels", addLabels, rmLabels)
            listEdit("assignees", addAssignees, rmAssignees)
            if (section == null && (setText != null || appendText != null)) {
                invalid(
                    "SECTION_MISSING",
                    "--set and --append need --section",
                    "pass --section NAME",
                )
            }
            if (setText != null && appendText != null) {
                invalid("SECTION_TEXT_CONFLICT", "--set and --append cannot be combined", "pass one of them")
            }
            if (section != null) {
                if (!Regex("^[a-z0-9][a-z0-9-]*$").matches(section)) invalid("SECTION_INVALID", "section name '$section' must be lowercase letters, digits and dashes")
                val before = doc.section(section)
                val after = when {
                    setText != null -> setText.trimEnd('\n')
                    appendText != null -> listOfNotNull(before?.takeIf { it.isNotEmpty() }, appendText.trimEnd('\n')).joinToString("\n")
                    else -> invalid("SECTION_TEXT_MISSING", "--section needs --set or --append")
                }
                if (after != before) { doc.setSection(section, after); changed += "section:$section" }
            }
            status?.let { changed += applyStatus(doc, g, it, null) }
            changed
        }

    fun move(ref: String, status: String): Changed = mutate(ref) { doc, g -> applyStatus(doc, g, status, null) }

    /**
     * Claims [ref], or the first item of `ready` when [ref] is null, for [agent]: moves it to the first
     * status of category active and adds [agent] to its assignees, atomically under the id lock, so two
     * claimers never get the same item. Returns null when nothing is ready. Repeating a claim the agent
     * already holds is a no-op with a note. Interim claim without a lease or expiry until M3 decides
     * leases (docs/decisions-pending.md D16).
     */
    fun claim(ref: String?, agent: String): Changed? {
        config
        val who = agent.trim()
        if (who.isEmpty() || who.contains('\n')) invalid("AGENT_INVALID", "agent must be a non-empty single line")
        return withLock("id") {
            val g = graph()
            val s = if (ref != null) resolve(ref, g) else g.ready().firstOrNull()
            if (s == null) return@withLock null
            val r = g.readiness(s)
            if (!r.ready) {
                if (config.category(s.status) == Category.ACTIVE && who in s.assignees) {
                    return@withLock Changed(s, load(s), g, "already claimed by $who")
                }
                val first = r.reasons.firstOrNull()
                conflict(
                    "NOT_READY", "${s.id} cannot be claimed: ${first?.message ?: "status ${s.status} is not a backlog status"}",
                    first?.hint ?: "run `issuno ready` to see what can be claimed",
                    mapOf("id" to s.id, "reasons" to r.reasons.joinToString(",") { it.code }),
                )
            }
            val active = config.firstOf(Category.ACTIVE)
            mutateLocked(s.id) { doc, g2 ->
                val out = applyStatus(doc, g2, active, null).toMutableSet()
                val assignees = doc.list("assignees")
                if (who !in assignees) { doc.setList("assignees", (assignees + who).sorted()); out += "assignees" }
                out
            }
        }
    }

    fun close(ref: String, reason: String?): Changed = mutate(ref) { doc, g ->
        val cat = config.category(doc.str("status") ?: "")
        if (cat?.closed == true) emptySet() else applyStatus(doc, g, config.firstOf(Category.DONE), reason)
    }

    fun reopen(ref: String): Changed = mutate(ref) { doc, g ->
        val cat = config.category(doc.str("status") ?: "")
        if (cat?.closed != true) emptySet() else {
            val c = applyStatus(doc, g, config.defaultStatus, null).toMutableSet()
            if (doc.str("close_reason") != null) { doc.setStr("close_reason", null); c += "close_reason" }
            c
        }
    }

    private fun applyStatus(doc: ItemDoc, g: Graph, status: String, reason: String?): Set<String> {
        checkStatus(status)
        val out = mutableSetOf<String>()
        val target = config.category(status)!!
        if (target.closed) {
            val id = doc.str("id")!!
            val open = g.children[id].orEmpty().filter { config.category(it.status)?.closed != true }
            if (open.isNotEmpty()) {
                precondition("OPEN_CHILDREN", "$id has ${open.size} open child item(s): ${open.sortedWith(SUMMARY_ORDER).joinToString { it.id }}", "close or cancel the children first")
            }
            reason?.let { if (doc.str("close_reason") != it) { doc.setStr("close_reason", oneLine(it)); out += "close_reason" } }
        }
        if (doc.str("status") != status) { doc.setStr("status", status); out += "status" }
        return out
    }

    fun acAdd(ref: String, text: String): Changed = mutate(ref) { doc, _ ->
        val items = doc.acceptance()
        val next = (items.mapNotNull { it.number }.maxOrNull() ?: 0) + 1
        val before = doc.section(ItemDoc.SEC_AC)
        val line = "- [ ] #$next ${oneLine(text)}"
        doc.setSection(ItemDoc.SEC_AC, listOfNotNull(before?.takeIf { it.isNotEmpty() }, line).joinToString("\n"))
        setOf("section:ac")
    }

    /** Checks, unchecks or removes criteria by number. Numbers are stable: removal does not renumber. */
    fun acSet(ref: String, numbers: List<Int>, op: String): Changed = mutate(ref) { doc, _ ->
        val lines = (doc.section(ItemDoc.SEC_AC) ?: "").lines().toMutableList()
        val found = mutableSetOf<Int>()
        val out = mutableListOf<String>()
        for (line in lines) {
            val ac = ItemDoc.parseAcLine(line)
            if (ac?.number == null || ac.number !in numbers) { out += line; continue }
            found += ac.number
            when (op) {
                "check" -> out += "- [x] #${ac.number} ${ac.text}"
                "uncheck" -> out += "- [ ] #${ac.number} ${ac.text}"
                "rm" -> {}
            }
        }
        val missing = numbers.toSet() - found
        if (missing.isNotEmpty()) notFound("AC_NOT_FOUND", "no acceptance criterion #${missing.sorted().joinToString(", #")}", "run `issuno show $ref`")
        val text = out.joinToString("\n")
        if (text == (doc.section(ItemDoc.SEC_AC) ?: "")) emptySet() else { doc.setSection(ItemDoc.SEC_AC, text); setOf("section:ac") }
    }

    fun note(ref: String, text: String): Changed = mutate(ref) { doc, _ ->
        if (text.isBlank()) invalid("NOTE_EMPTY", "note text must not be empty")
        val entry = "- ${clock().rfc3339()} $actor — ${indentContinuation(text.trim())}"
        val before = doc.section(ItemDoc.SEC_NOTES)
        doc.setSection(ItemDoc.SEC_NOTES, listOfNotNull(before?.takeIf { it.isNotEmpty() }, entry).joinToString("\n"))
        setOf("section:notes")
    }

    fun comment(ref: String, text: String): Changed = mutate(ref) { doc, _ ->
        if (text.isBlank()) invalid("COMMENT_EMPTY", "comment text must not be empty")
        val entry = "### ${clock().rfc3339()} · $actor\n\n${text.trim()}"
        val before = doc.section(ItemDoc.SEC_COMMENTS)
        doc.setSection(ItemDoc.SEC_COMMENTS, listOfNotNull(before?.takeIf { it.isNotEmpty() }, entry).joinToString("\n\n"))
        setOf("section:comments")
    }

    fun depAdd(ref: String, target: String, type: String): Changed = mutate(ref) { doc, g ->
        val id = doc.str("id")!!
        val dep = checkDep(Dep(type, target), g)
        if (dep.id == id) invalid("DEP_SELF", "an item cannot depend on itself")
        if (dep.known?.blocking == true) {
            g.wouldCycle(id, dep.id)?.let { invalid("DEP_CYCLE", "adding $id ${dep.type} ${dep.id} would create a cycle: ${it.joinToString(" -> ")}", "remove another dependency first") }
        }
        val before = doc.deps()
        if (dep in before) emptySet() else { doc.setDeps(before + dep); setOf("deps") }
    }

    fun depRm(ref: String, target: String, type: String?): Changed = mutate(ref) { doc, g ->
        val t = g.byId[target.lowercase()]?.firstOrNull()?.id ?: g.byId["${config.prefix}-${target.lowercase()}"]?.firstOrNull()?.id ?: target.lowercase()
        val before = doc.deps()
        val after = before.filterNot { it.id == t && (type == null || it.type == type) }
        if (after.size == before.size) notFound("DEP_NOT_FOUND", "${doc.str("id")} has no ${type ?: "dependency"} on $t")
        doc.setDeps(after)
        setOf("deps")
    }

    // ---------------------------------------------------------------- init

    class InitResult(val root: Path, val created: List<String>, val alreadyInitialized: Boolean)

    fun init(name: String?, prefix: String, idMode: IdMode): InitResult {
        if (fs.exists(dir / "config.yml")) return InitResult(root, emptyList(), true)
        if (!ConfigFormat.validPrefix(prefix)) invalid("PREFIX_INVALID", "prefix '$prefix' must be 1-10 lowercase letters or digits, starting with a letter")
        val created = mutableListOf<String>()
        for (sub in listOf("items", "drafts")) {
            fs.createDirectories(dir / sub)
            val keep = dir / sub / ".gitkeep"
            if (!fs.exists(keep)) { fs.write(keep) {}; created += "$DIR/$sub/.gitkeep" }
        }
        val cfg = Config(Config.SCHEMA_VERSION, name ?: root.name, prefix, idMode, 0, "backlog", Config.DEFAULT_STATUSES)
        atomicWrite(dir / "config.yml", ConfigFormat.write(cfg)); created += "$DIR/config.yml"
        atomicWrite(dir / ".gitignore", ".cache/\nconfig.local.yml\n"); created += "$DIR/.gitignore"
        atomicWrite(dir / ".gitattributes", "* text eol=lf\n"); created += "$DIR/.gitattributes"
        return InitResult(root, created.sorted(), false)
    }

    // ---------------------------------------------------------------- helpers

    private fun changed(path: String): Changed {
        val g = graph()
        val s = g.items.first { it.path == path }
        return Changed(s, load(s), g)
    }

    private fun writeItem(oldPath: String?, newPath: String, doc: ItemDoc) {
        val text = ItemFormat.write(doc)
        // Never trust our own output blindly: it must read back to the same document.
        val back = ItemFormat.write(ItemFormat.parse(text))
        check(back == text) { "internal error: item does not round-trip" }
        val target = dir / newPath
        // Rename first, then replace the content. Writing the new name and deleting the old one would
        // delete the only copy when the names differ only in case (a title edit from "fix" to "Fix"):
        // on case-insensitive file systems (macOS, Windows) both names are the same file.
        if (oldPath != null && oldPath != newPath) atomicReplace(fs, dir / oldPath, target)
        atomicWrite(target, text)
    }

    /** Write to a temporary file in the same directory, then rename over the target (SPEC 4.5, 4.15). */
    fun atomicWrite(target: Path, text: String) {
        val parent = target.parent!!
        fs.createDirectories(parent)
        val tmp = parent / ".${target.name}.${wallMillis()}.tmp"
        try {
            fs.write(tmp, mustCreate = true) { writeUtf8(text) }
            atomicReplace(fs, tmp, target)
        } finally {
            fs.delete(tmp, mustExist = false)
        }
    }

    /** Exclusive lock file under `.cache/locks`; fails with a conflict instead of hanging (SPEC 4.19). */
    private fun <T> withLock(name: String, block: () -> T): T {
        val locks = dir / ".cache" / "locks"
        try {
            fs.createDirectories(locks)
        } catch (e: IOException) {
            precondition("LOCK_UNAVAILABLE", "cannot create the lock directory $locks: ${e.message}", "make $DIR/.cache a writable directory")
        }
        val lock = locks / "$name.lock"
        val deadline = wallMillis() + LOCK_TIMEOUT.inWholeMilliseconds
        while (true) {
            val acquired = try {
                tryCreateLock(fs, lock)
            } catch (e: IOException) {
                precondition("LOCK_UNAVAILABLE", "cannot create lock $lock: ${e.message}", "make $DIR/.cache writable and check available disk space")
            }
            if (acquired) break
            if (wallMillis() > deadline) conflict("LOCK_TIMEOUT", "lock $lock is held by another process", "if no issuno process is running, delete $lock")
            platform.posix.usleep(20_000u)
        }
        try { return block() } finally { fs.delete(lock, mustExist = false) }
    }

    private fun checkType(t: String) { if (t !in ITEM_TYPES) invalid("TYPE_INVALID", "type '$t' is not one of ${ITEM_TYPES.joinToString()}") }
    private fun checkPriority(p: String) { if (p !in PRIORITIES) invalid("PRIORITY_INVALID", "priority '$p' is not one of ${PRIORITIES.joinToString()}") }
    private fun checkStatus(s: String) {
        if (config.category(s) == null) invalid("STATUS_INVALID", "status '$s' is not configured", "use one of ${config.statuses.joinToString { it.name }}")
    }

    private fun checkDep(d: Dep, g: Graph): Dep {
        if (DepType.parse(d.type) == null) invalid("DEP_TYPE_INVALID", "dependency type '${d.type}' is not one of ${DepType.entries.joinToString { it.wire }}")
        return Dep(d.type, resolve(d.id, g).id)
    }

    private fun oneLine(s: String) = s.replace(Regex("\\s*\\n\\s*"), " ").trim()
    private fun indentContinuation(s: String) = s.lines().joinToString("\n  ")

    override fun close() {
        index?.close()
        index = null
    }

    companion object {
        const val DIR = ".issuno"
        private val LOCK_TIMEOUT = 5.seconds
        private const val SCAN_ATTEMPTS = 3

        /** Finds the directory holding `.issuno/`, from [start] upwards. */
        fun discover(fs: FileSystem, start: Path): Path? {
            var cur: Path? = start
            while (cur != null) {
                if (fs.exists(cur / DIR / "config.yml")) return cur
                cur = cur.parent
            }
            return null
        }
    }
}
