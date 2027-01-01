package issuno.core

/** Body of a record: raw text interleaved with `<!-- issuno:name -->` sections, kept byte for byte. */
sealed interface Part {
    data class Raw(val text: String) : Part
    /** [content] is everything between the opening and closing markers, including the edge newlines. */
    data class Section(val name: String, val content: String) : Part
}

/** A parsed item file. The frontmatter keeps every key, known or not; the body keeps every byte. */
class ItemDoc(fields: Map<String, YValue>, parts: List<Part>) {
    val fields: LinkedHashMap<String, YValue> = LinkedHashMap(fields)
    val parts: MutableList<Part> = parts.toMutableList()

    fun str(key: String): String? = when (val v = fields[key]) {
        is YScalar -> v.text.takeIf { it.isNotEmpty() }
        else -> null
    }

    fun list(key: String): List<String> = when (val v = fields[key]) {
        is YList -> v.items.mapNotNull { it.scalarText }
        is YScalar -> listOf(v.text).filter { it.isNotEmpty() }
        else -> emptyList()
    }

    fun setStr(key: String, value: String?) {
        if (value == null) fields.remove(key) else fields[key] = yStr(value)
    }

    fun setList(key: String, values: List<String>) {
        if (values.isEmpty()) fields.remove(key) else fields[key] = YList(values.distinct().sorted().map { yStr(it) })
    }

    /** `deps` accepts `{type, id}` entries and the short form `blocks: [..]` keyed by type. */
    fun deps(): List<Dep> {
        val out = mutableListOf<Dep>()
        when (val v = fields["deps"]) {
            is YList -> for (e in v.items) {
                val m = (e as? YMap)?.entries ?: continue
                val type = m["type"]?.scalarText ?: continue
                val id = m["id"]?.scalarText ?: continue
                out += Dep(type, id)
            }
            is YMap -> for ((type, ids) in v.entries) {
                val list = (ids as? YList)?.items?.mapNotNull { it.scalarText } ?: listOfNotNull(ids.scalarText)
                list.forEach { out += Dep(type, it) }
            }
            else -> {}
        }
        // Backlog-style shorthand `blocks: [..]` at the top level.
        list("blocks").forEach { out += Dep(DepType.BLOCKS.wire, it) }
        return out.distinct().sorted()
    }

    fun setDeps(deps: List<Dep>) {
        fields.remove("blocks")
        val sorted = deps.distinct().sorted()
        if (sorted.isEmpty()) fields.remove("deps")
        else fields["deps"] = YList(sorted.map { YMap(linkedMapOf("type" to yStr(it.type), "id" to yStr(it.id))) })
    }

    fun section(name: String): String? =
        parts.firstNotNullOfOrNull { (it as? Part.Section)?.takeIf { s -> s.name == name } }?.content?.let { trimEdges(it) }

    /** Replaces (or adds, in canonical position) a section; [text] is stored between single newlines. */
    fun setSection(name: String, text: String?) {
        // A line that is the closing marker would end the section early on the next read and hide
        // the rest of its text, so refuse it instead of writing a section that cannot be read back.
        val closeMarker = "<!-- /issuno:$name -->"
        val markerLine = text != null && text.lines().any { it.trimEnd(' ', '\t') == closeMarker }
        if (markerLine) {
            invalid(
                "SECTION_MARKER",
                "section '$name' text contains the line '<!-- /issuno:$name -->', " +
                    "which would end the section",
                "remove or change that line",
            )
        }
        val idx = parts.indexOfFirst { it is Part.Section && it.name == name }
        if (text == null) {
            if (idx >= 0) {
                parts.removeAt(idx)
                normalizeGaps()
            }
            return
        }
        val section = Part.Section(name, "\n" + text.trimEnd('\n') + "\n")
        if (idx >= 0) {
            parts[idx] = section
            return
        }
        val rank = sectionRank(name)
        val after = parts.indexOfLast { it is Part.Section && sectionRank(it.name) <= rank }
        val insertAt = if (after >= 0) after + 1 else parts.indexOfFirst { it is Part.Section }.let { if (it < 0) parts.size else it }
        parts.add(insertAt, section)
        normalizeGaps()
    }

    /** Keeps exactly one blank line between adjacent sections we inserted, without touching user text. */
    private fun normalizeGaps() {
        var i = 0
        while (i < parts.size) {
            val a = parts[i]
            val b = parts.getOrNull(i + 1)
            if (a is Part.Section && b is Part.Section) {
                parts.add(i + 1, Part.Raw("\n\n"))
            }
            i++
        }
        if (parts.firstOrNull() is Part.Section) parts.add(0, Part.Raw("\n"))
        if (parts.lastOrNull() is Part.Section) parts.add(Part.Raw("\n"))
        // Collapse a raw separator that lost its neighbours.
        parts.removeAll { it is Part.Raw && it.text.isEmpty() }
    }

    fun acceptance(): List<AcItem> = (section(SEC_AC) ?: "").lines().mapNotNull { parseAcLine(it) }

    fun summary(path: String, draft: Boolean): Summary {
        val leaseUntil = ((fields["lease"] as? YMap)?.entries?.get("until"))?.scalarText
        return Summary(
            path = path,
            id = str("id") ?: "",
            title = str("title") ?: "",
            type = str("type") ?: "task",
            status = str("status") ?: "",
            priority = str("priority") ?: "P2",
            tag = str("tag"),
            parent = str("parent"),
            labels = list("labels").sorted(),
            assignees = list("assignees").sorted(),
            deps = deps(),
            deferUntil = str("defer_until"),
            leaseUntil = leaseUntil,
            created = str("created"),
            updated = str("updated"),
            draft = draft,
        )
    }

    fun bodyText(): String = parts.joinToString("") {
        when (it) {
            is Part.Raw -> it.text
            is Part.Section -> "<!-- issuno:${it.name} -->${it.content}<!-- /issuno:${it.name} -->"
        }
    }

    companion object {
        const val SEC_DESCRIPTION = "description"
        const val SEC_AC = "ac"
        const val SEC_NOTES = "notes"
        const val SEC_COMMENTS = "comments"

        /** Canonical order used only when a section is added. */
        val SECTION_ORDER = listOf(
            "description", "ac", "dod", "plan", "details", "test-strategy", "notes", "comments", "qa", "summary",
        )

        private fun sectionRank(name: String): Int = SECTION_ORDER.indexOf(name).let { if (it < 0) SECTION_ORDER.size else it }

        private val acLine = Regex("""^- \[([ xX])] (?:#(\d+) )?(.*)$""")

        fun parseAcLine(line: String): AcItem? = acLine.matchEntire(line)?.let {
            AcItem(it.groupValues[2].toIntOrNull(), it.groupValues[1] != " ", it.groupValues[3])
        }

        internal fun trimEdges(s: String): String = s.removePrefix("\n").removeSuffix("\n")
    }
}

/** Reads and writes item files: `---` YAML frontmatter `---` then the body. */
object ItemFormat {
    const val MAX_FILE_BYTES = 1 shl 20

    /** Fixed frontmatter key order (SPEC 4.15). Unknown keys follow in sorted order, before the timestamps. */
    val KEY_ORDER = listOf(
        "id", "title", "type", "status", "priority", "tag", "parent", "milestone", "assignees", "reporter",
        "labels", "deps", "due", "defer_until", "estimate", "references", "docs", "decisions",
        "modified_files", "arch", "complexity", "parallel", "conflicts_with", "streams", "worktree", "branch", "github",
        "external", "lease", "close_reason", "pinned", "ordinal", "on_status_change",
    )
    val TIME_KEYS = listOf("created", "updated", "field_updated_at")

    /** Set-like lists whose order carries no meaning; sorted on write. */
    private val SORTED_LISTS = setOf("assignees", "labels", "references", "docs", "decisions", "modified_files", "arch", "conflicts_with")

    private val open = Regex("""<!-- issuno:([a-z0-9][a-z0-9-]*) -->""")

    fun parse(text: String): ItemDoc {
        if (text.length > MAX_FILE_BYTES) invalid("FILE_TOO_LARGE", "file is larger than ${MAX_FILE_BYTES / 1024} KiB")
        val src = text.removePrefix("﻿").replace("\r\n", "\n")
        if (!src.startsWith("---\n")) invalid("FRONTMATTER_MISSING", "file does not start with a --- frontmatter block")
        val end = src.indexOf("\n---\n", 3).let { if (it < 0 && src.endsWith("\n---")) src.length - 4 else it }
        if (end < 0) invalid("FRONTMATTER_UNCLOSED", "frontmatter block is not closed with ---")
        val yaml = src.substring(4, end + 1)
        val body = if (end + 5 <= src.length) src.substring(end + 5) else ""
        val fields = YamlReader.parseMap(yaml).entries
        return ItemDoc(fields, parseBody(body))
    }

    fun parseBody(body: String): List<Part> {
        val parts = mutableListOf<Part>()
        var pos = 0
        while (pos < body.length) {
            val m = findMarkerLine(open, body, pos) ?: break
            val name = m.groupValues[1]
            val closeAt = findCloseLine(body, name, m.range.last + 1)
            if (closeAt < 0) break
            if (m.range.first > pos) parts += Part.Raw(body.substring(pos, m.range.first))
            parts += Part.Section(name, body.substring(m.range.last + 1, closeAt))
            pos = closeAt + "<!-- /issuno:$name -->".length
        }
        if (pos < body.length) parts += Part.Raw(body.substring(pos))
        return parts
    }

    /**
     * Section markers are whole lines: the writer puts each marker on its own line, so a marker
     * that appears inside a line of section text is text, not a boundary.
     */
    private fun wholeLine(body: String, start: Int, end: Int): Boolean {
        if (start > 0 && body[start - 1] != '\n') return false
        var j = end
        while (j < body.length && (body[j] == ' ' || body[j] == '\t')) j++
        return j == body.length || body[j] == '\n'
    }

    private fun findMarkerLine(re: Regex, body: String, from: Int): MatchResult? {
        var m = re.find(body, from)
        while (m != null && !wholeLine(body, m.range.first, m.range.last + 1)) {
            m = re.find(body, m.range.first + 1)
        }
        return m
    }

    private fun findCloseLine(body: String, name: String, from: Int): Int {
        val close = "<!-- /issuno:$name -->"
        var at = body.indexOf(close, from)
        while (at >= 0 && !wholeLine(body, at, at + close.length)) at = body.indexOf(close, at + 1)
        return at
    }

    fun write(doc: ItemDoc): String {
        val ordered = LinkedHashMap<String, YValue>()
        fun put(k: String) {
            val v = doc.fields[k] ?: return
            ordered[k] = canonical(k, v)
        }
        KEY_ORDER.forEach(::put)
        doc.fields.keys.filter { it !in KEY_ORDER && it !in TIME_KEYS }.sorted().forEach(::put)
        TIME_KEYS.forEach(::put)
        val body = doc.bodyText()
        return "---\n" + YamlWriter.write(YMap(ordered)) + "---\n" + body
    }

    internal fun canonical(key: String, v: YValue): YValue = when {
        key in SORTED_LISTS && v is YList && v.items.all { it is YScalar } ->
            YList(v.items.map { it as YScalar }.distinctBy { it.text }.sortedBy { it.text })
        key == "field_updated_at" && v is YMap -> YMap(v.entries.toSortedMap().let { LinkedHashMap(it) })
        else -> v
    }

    /** Builds the body of a new item: one section per non-null value, in canonical order. */
    fun newBody(sections: List<Pair<String, String>>): List<Part> {
        if (sections.isEmpty()) return emptyList()
        val doc = ItemDoc(emptyMap(), emptyList())
        sections.forEach { (n, t) -> doc.setSection(n, t) }
        return doc.parts
    }
}

private fun <V> Map<String, V>.toSortedMap(): Map<String, V> = entries.sortedBy { it.key }.associate { it.key to it.value }
