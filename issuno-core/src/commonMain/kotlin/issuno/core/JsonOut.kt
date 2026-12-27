package issuno.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Machine output (SPEC 4.18). Every document carries `schema` (`issuno.<kind>/<n>`); keys are emitted
 * in a fixed order; fields are only added within a version. Documented in docs/cli.md.
 */
object JsonOut {
    val json = Json { prettyPrint = false }

    /**
     * Compact text of [e], byte for byte what [json] prints. kotlinx's tree encoder costs about 1.5 µs per
     * value on native, which made it the largest phase of `list --json` at 10,000 items (335 of 646 ms);
     * JsonOutTest checks this printer against kotlinx.
     */
    fun encode(e: JsonElement): String = StringBuilder().also { write(it, e) }.toString()

    private fun write(sb: StringBuilder, e: JsonElement) {
        when (e) {
            is JsonObject -> {
                sb.append('{')
                var first = true
                for ((k, v) in e) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k)
                    sb.append(':')
                    write(sb, v)
                }
                sb.append('}')
            }
            is JsonArray -> {
                sb.append('[')
                e.forEachIndexed { i, v ->
                    if (i > 0) sb.append(',')
                    write(sb, v)
                }
                sb.append(']')
            }
            // JsonNull is a primitive whose content is "null".
            is JsonPrimitive -> if (e.isString) quote(sb, e.content) else sb.append(e.content)
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        var from = 0
        for (i in s.indices) {
            val c = s[i]
            val esc = when {
                c == '"' -> "\\\""
                c == '\\' -> "\\\\"
                c >= ' ' -> continue
                c == '\n' -> "\\n"
                c == '\r' -> "\\r"
                c == '\t' -> "\\t"
                c == '\b' -> "\\b"
                c == '\u000c' -> "\\f"
                else -> "\\u00" + HEX[c.code shr 4] + HEX[c.code and 0xf]
            }
            sb.appendRange(s, from, i).append(esc)
            from = i + 1
        }
        sb.appendRange(s, from, s.length).append('"')
    }

    private const val HEX = "0123456789abcdef"

    fun error(e: IssunoException): JsonObject = buildJsonObject {
        put("schema", "issuno.error/1")
        putJsonObject("error") {
            put("code", e.code)
            put("exit", e.exit.code)
            put("message", e.message)
            e.hint?.let { put("hint", it) }
            if (e.details.isNotEmpty()) putJsonObject("details") { e.details.toSortedMap().forEach { (k, v) -> put(k, v) } }
        }
    }

    fun reason(r: Reason): JsonObject = buildJsonObject {
        put("code", r.code)
        put("blocking", r.blocking)
        r.ref?.let { put("ref", it) }
        put("message", r.message)
        r.hint?.let { put("hint", it) }
    }

    fun summary(s: Summary, g: Graph): JsonObject = buildJsonObject {
        val r = g.readiness(s)
        put("id", s.id)
        put("title", s.title)
        put("type", s.type)
        put("status", s.status)
        put("category", g.config.category(s.status)?.wire)
        put("priority", s.priority)
        put("tag", s.tag)
        put("parent", s.parent)
        putJsonArray("labels") { s.labels.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("assignees") { s.assignees.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("deps") { s.deps.forEach { add(buildJsonObject { put("type", it.type); put("id", it.id) }) } }
        put("ready", r.ready)
        put("blocked", r.blocked)
        putJsonArray("reasons") { r.reasons.forEach { add(reason(it)) } }
        put("created", s.created)
        put("updated", s.updated)
        put("draft", s.draft)
        put("path", s.path)
    }

    fun list(schema: String, items: List<Summary>, g: Graph): JsonObject = buildJsonObject {
        put("schema", schema)
        put("count", items.size)
        put("items", JsonArray(items.map { summary(it, g) }))
    }

    fun tags(g: Graph): JsonObject = buildJsonObject {
        val counts = g.items.groupBy { it.tag ?: DEFAULT_TAG }.mapValues { it.value.size }.entries.sortedBy { it.key }
        put("schema", "issuno.tags/1")
        putJsonArray("tags") { counts.forEach { (t, n) -> add(buildJsonObject { put("tag", t); put("count", n) }) } }
    }

    fun next(g: Graph): JsonObject = buildJsonObject {
        val pick = g.next()
        put("schema", "issuno.next/1")
        put("item", pick?.let { summary(it.first, g) } ?: JsonNull)
        put("reason", pick?.second)
    }

    fun item(s: Summary, doc: ItemDoc, g: Graph, note: String? = null): JsonObject = buildJsonObject {
        put("schema", "issuno.item/1")
        note?.let { put("note", it) }
        put("item", buildJsonObject {
            summary(s, g).forEach { (k, v) -> put(k, v) }
            putJsonArray("acceptance") {
                doc.acceptance().forEach { a ->
                    add(buildJsonObject { put("number", a.number); put("checked", a.checked); put("text", a.text) })
                }
            }
            putJsonObject("sections") {
                doc.parts.filterIsInstance<Part.Section>().forEach { put(it.name, ItemDoc.trimEdges(it.content)) }
            }
            putJsonObject("fields") {
                doc.fields.keys.sorted().forEach { k -> put(k, yaml(doc.fields.getValue(k))) }
            }
            putJsonArray("children") { g.children[s.id].orEmpty().sortedWith(SUMMARY_ORDER).forEach { add(JsonPrimitive(it.id)) } }
            putJsonArray("dependents") {
                g.items.filter { o -> o.deps.any { it.id == s.id } }.sortedWith(SUMMARY_ORDER).forEach { o ->
                    o.deps.filter { it.id == s.id }.forEach { d -> add(buildJsonObject { put("id", o.id); put("type", d.type) }) }
                }
            }
        })
    }

    fun issues(list: List<Issue>): JsonObject = buildJsonObject {
        put("schema", "issuno.validate/1")
        put("ok", list.none { it.severity == "error" })
        put("errors", list.count { it.severity == "error" })
        put("warnings", list.count { it.severity == "warning" })
        putJsonArray("issues") {
            list.forEach { i ->
                add(buildJsonObject {
                    put("severity", i.severity)
                    put("code", i.code)
                    put("message", i.message)
                    i.id?.let { put("id", it) }
                    i.path?.let { put("path", it) }
                    if (i.refs.isNotEmpty()) putJsonArray("refs") { i.refs.forEach { add(JsonPrimitive(it)) } }
                })
            }
        }
    }

    fun yaml(v: YValue): JsonElement = when (v) {
        YNull -> JsonNull
        is YScalar -> if (!v.str) v.text.toLongOrNull()?.let { JsonPrimitive(it) } ?: v.text.toBooleanStrictOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(v.text) else JsonPrimitive(v.text)
        is YList -> buildJsonArray { v.items.forEach { add(yaml(it)) } }
        is YMap -> buildJsonObject { v.entries.forEach { (k, x) -> put(k, yaml(x)) } }
    }

    private fun <V> Map<String, V>.toSortedMap(): Map<String, V> = entries.sortedBy { it.key }.associate { it.key to it.value }
}
