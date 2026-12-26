package issuno.core

import com.charleskorn.kaml.AnchorsAndAliases
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode

/** A YAML value as Issuno keeps it: enough to re-emit any field it does not understand without loss. */
sealed interface YValue

/**
 * A scalar. [str] is true when the value is a string that must stay a string: it was quoted in the
 * source, or it does not look like a boolean, null or number. Typed scalars (`true`, `3`) keep [str] false
 * so they are written back unquoted.
 */
data class YScalar(val text: String, val str: Boolean = true) : YValue

data class YList(val items: List<YValue>) : YValue

/** Insertion-ordered map. */
data class YMap(val entries: Map<String, YValue>) : YValue

data object YNull : YValue

fun yStr(text: String): YScalar = YScalar(text, str = true)

val YValue.scalarText: String? get() = (this as? YScalar)?.text

/** Reads YAML with kaml (aliases forbidden, size-capped by the caller) and converts it to [YValue]. */
object YamlReader {
    private val yaml = Yaml(
        configuration = YamlConfiguration(anchorsAndAliases = AnchorsAndAliases.Forbidden),
    )

    /** Deepest flow nesting accepted; real frontmatter and config stay far below it. */
    const val MAX_FLOW_DEPTH = 100

    fun parseMap(text: String): YMap {
        if (text.isBlank()) return YMap(emptyMap())
        // Deeply nested flow collections overflow the stack inside the YAML parser, which kills the
        // process instead of raising an error (SPEC 4.22 asks for a YAML depth limit). Check first.
        val depth = YamlDepth.flowDepth(text)
        if (depth > MAX_FLOW_DEPTH) {
            invalid(
                "YAML_TOO_DEEP",
                "YAML nesting is $depth levels deep; the limit is $MAX_FLOW_DEPTH",
            )
        }
        val node = try {
            yaml.parseToYamlNode(text)
        } catch (e: YamlException) {
            invalid("YAML_INVALID", "invalid YAML at line ${e.line}, column ${e.column}: ${e.message?.lineSequence()?.firstOrNull()}")
        } catch (e: IllegalArgumentException) {
            invalid("YAML_INVALID", "invalid YAML: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        val lines = text.lines()
        return when (val v = convert(node, lines)) {
            is YMap -> v
            YNull -> YMap(emptyMap())
            else -> invalid("YAML_NOT_MAP", "frontmatter must be a mapping of keys to values")
        }
    }

    private fun convert(node: YamlNode, lines: List<String>): YValue = when (node) {
        is YamlNull -> YNull
        is YamlScalar -> {
            val line = lines.getOrNull(node.location.line - 1)
            val first = line?.getOrNull(node.location.column - 1)
            val quoted = first == '"' || first == '\''
            YScalar(node.content, str = quoted || !Scalars.looksTyped(node.content))
        }
        is YamlList -> YList(node.items.map { convert(it, lines) })
        is YamlMap -> {
            val out = LinkedHashMap<String, YValue>()
            for ((k, v) in node.entries) out[k.content] = convert(v, lines)
            YMap(out)
        }
        is YamlTaggedNode -> convert(node.innerNode, lines)
    }
}

internal object Scalars {
    private val number = Regex("""[-+]?(\d[\d_]*)(\.\d*)?([eE][-+]?\d+)?|[-+]?\.\d+([eE][-+]?\d+)?|0x[0-9a-fA-F]+|0o[0-7]+|[-+]?\.(inf|Inf|INF)|\.(nan|NaN|NAN)""")
    private val words = setOf(
        "true", "false", "True", "False", "TRUE", "FALSE", "yes", "no", "Yes", "No", "YES", "NO",
        "on", "off", "On", "Off", "ON", "OFF", "y", "n", "Y", "N", "null", "Null", "NULL", "~",
    )

    fun looksTyped(s: String): Boolean = s in words || number.matches(s)
}

/**
 * Deterministic YAML writer for frontmatter: block mapping at the top level, flow style for scalar
 * lists and small maps, double quotes only where a plain scalar would change meaning.
 */
object YamlWriter {
    private const val FLOW_MAP_MAX = 100

    fun write(map: YMap): String = buildString {
        for ((k, v) in map.entries) entry(this, k, v, 0)
    }

    private fun entry(sb: StringBuilder, key: String, v: YValue, indent: Int) {
        val pad = " ".repeat(indent)
        sb.append(pad).append(scalar(YScalar(key, true), flow = false)).append(':')
        when (v) {
            is YScalar, YNull -> sb.append(' ').append(flow(v)).append('\n')
            is YList -> if (v.items.isEmpty() || v.items.all { it is YScalar || it == YNull }) {
                sb.append(' ').append(flow(v)).append('\n')
            } else {
                sb.append('\n')
                for (item in v.items) sb.append(pad).append("  - ").append(flow(item)).append('\n')
            }
            is YMap -> {
                val f = flow(v)
                if (v.entries.isEmpty() || (v.entries.values.none { it is YMap && it.entries.isNotEmpty() } && f.length <= FLOW_MAP_MAX)) {
                    sb.append(' ').append(f).append('\n')
                } else {
                    sb.append('\n')
                    for ((k2, v2) in v.entries) entry(sb, k2, v2, indent + 2)
                }
            }
        }
    }

    fun flow(v: YValue): String = when (v) {
        YNull -> "null"
        is YScalar -> scalar(v, flow = true)
        is YList -> v.items.joinToString(", ", "[", "]") { flow(it) }
        is YMap -> v.entries.entries.joinToString(", ", "{", "}") { (k, x) -> scalar(YScalar(k, true), true) + ": " + flow(x) }
    }

    fun scalar(s: YScalar, flow: Boolean): String {
        val t = s.text
        if (!s.str && t.isNotEmpty() && Scalars.looksTyped(t)) return t
        return if (plainOk(t, flow)) t else quote(t)
    }

    private fun plainOk(s: String, flow: Boolean): Boolean {
        if (s.isEmpty() || s != s.trim()) return false
        if (s[0] in "-?:,[]{}#&*!|>'\"%@`") return false
        if (Scalars.looksTyped(s)) return false
        if (s.contains(": ") || s.contains(" #") || s.endsWith(":")) return false
        if (s.any { it < ' ' || it == '\u007f' || it == ' ' || it == ' ' || it == '﻿' }) return false
        if (flow && s.any { it in ",[]{}" }) return false
        return true
    }

    private fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\t' -> append("\\t")
            c == '\r' -> append("\\r")
            c < ' ' || c == '\u007f' || c == ' ' || c == ' ' || c == '﻿' ->
                append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> append(c)
        }
        append('"')
    }
}

/**
 * Nesting depth of flow collections in YAML text, counted without recursion.
 * Quoted scalars, comments and block scalar bodies are skipped so brackets in text do not count.
 */
internal object YamlDepth {
    fun flowDepth(text: String): Int {
        var depth = 0
        var max = 0
        var i = 0
        var lineStart = true
        var prev = '\n' // last significant char before the current one; '\n' at line start
        var blockIndent = -1 // parent indentation of an open block scalar, -1 when none
        var spaced = true // whitespace (or line start) right before the current char
        var indent = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') {
                i++; lineStart = true; indent = 0; prev = '\n'; spaced = true
                continue
            }
            if (lineStart) {
                // Blank lines belong to an open block scalar body.
                if (c == '\r' && blockIndent >= 0) { i++; continue }
                if (c == ' ') { indent++; i++; continue }
                if (blockIndent >= 0) {
                    if (indent > blockIndent) {
                        while (i < text.length && text[i] != '\n') i++
                        continue
                    }
                    blockIndent = -1
                }
                lineStart = false
            }
            when {
                c == '#' && (prev == '\n' || spaced) -> {
                    while (i < text.length && text[i] != '\n') i++
                    continue
                }
                c == '\'' -> {
                    i++
                    while (i < text.length) {
                        if (text[i] == '\'') {
                            if (i + 1 < text.length && text[i + 1] == '\'') { i += 2; continue }
                            break
                        }
                        i++
                    }
                    prev = '\''
                }
                c == '"' -> {
                    i++
                    while (i < text.length) {
                        if (text[i] == '\\') { i += 2; continue }
                        if (text[i] == '"') break
                        i++
                    }
                    prev = '"'
                }
                (c == '|' || c == '>') && (prev == ':' || prev == '-' || prev == '\n') -> {
                    // Block scalar header: |, >, |-, |2, >+ ... then optional spaces and a comment.
                    var j = i + 1
                    while (j < text.length && text[j] in "+-0123456789") j++
                    while (j < text.length && (text[j] == ' ' || text[j] == '\t')) j++
                    if (j >= text.length || text[j] == '\n' || text[j] == '#') {
                        blockIndent = indent
                        i = j
                        continue
                    }
                    prev = c
                }
                c == '[' || c == '{' -> { depth++; if (depth > max) max = depth; prev = c }
                c == ']' || c == '}' -> { if (depth > 0) depth--; prev = c }
                c == ' ' || c == '\t' -> spaced = true
                else -> prev = c
            }
            if (c != ' ' && c != '\t') spaced = false
            i++
        }
        return max
    }
}
