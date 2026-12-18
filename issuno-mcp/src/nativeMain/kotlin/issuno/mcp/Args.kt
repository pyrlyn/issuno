package issuno.mcp

import issuno.core.Exit
import issuno.core.IssunoException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Typed access to tool arguments. Wrong types and unknown names are usage errors (exit 64 in the
 * error document), so an agent sees exactly which argument to fix. JSON null counts as absent.
 */
class Args(private val obj: JsonObject, private val tool: String) {
    private fun raw(name: String) = obj[name]?.takeIf { it !is JsonNull }

    private fun bad(name: String, want: String): Nothing =
        throw usage("ARGUMENT_INVALID", "$tool: argument '$name' must be $want")

    fun has(name: String) = raw(name) != null

    fun strOrNull(name: String): String? = when (val v = raw(name)) {
        null -> null
        is JsonPrimitive -> if (v.isString) v.content else bad(name, "a string")
        else -> bad(name, "a string")
    }

    fun str(name: String): String = strOrNull(name) ?: throw usage("ARGUMENT_MISSING", "$tool: argument '$name' is required")

    fun bool(name: String, default: Boolean = false): Boolean = when (val v = raw(name)) {
        null -> default
        is JsonPrimitive -> if (v.isString) bad(name, "a boolean") else v.booleanOrNull ?: bad(name, "a boolean")
        else -> bad(name, "a boolean")
    }

    fun intOrNull(name: String): Int? = when (val v = raw(name)) {
        null -> null
        is JsonPrimitive -> if (v.isString) bad(name, "an integer") else v.intOrNull ?: bad(name, "an integer")
        else -> bad(name, "an integer")
    }

    /** A list of strings; a single string is accepted as a one-element list. */
    fun strings(name: String): List<String> = when (val v = raw(name)) {
        null -> emptyList()
        is JsonPrimitive -> if (v.isString) listOf(v.content) else bad(name, "a list of strings")
        is JsonArray -> v.map { e -> (e as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad(name, "a list of strings") }
        else -> bad(name, "a list of strings")
    }

    fun ints(name: String): List<Int> = when (val v = raw(name)) {
        null -> emptyList()
        is JsonArray -> v.map { e -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: bad(name, "a list of integers") }
        is JsonPrimitive -> listOf(v.takeIf { !it.isString }?.intOrNull ?: bad(name, "a list of integers"))
        else -> bad(name, "a list of integers")
    }

    fun oneOf(name: String, allowed: List<String>): String? = strOrNull(name)?.also {
        if (it !in allowed) throw usage("ARGUMENT_INVALID", "$tool: argument '$name' is '$it', not one of ${allowed.joinToString()}")
    }

    /** Refuses names the tool does not declare: a misspelled filter must not silently match everything. */
    fun checkKnown(known: Set<String>) {
        val unknown = obj.keys - known
        if (unknown.isNotEmpty()) {
            throw usage("ARGUMENT_UNKNOWN", "$tool: unknown argument(s) ${unknown.sorted().joinToString()}", "accepted: ${known.sorted().joinToString()}")
        }
    }

    companion object {
        fun usage(code: String, message: String, hint: String? = null) = IssunoException(Exit.USAGE, code, message, hint)
    }
}

/** JSON Schema fragments for tool parameters. */
object Schema {
    fun str(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
    fun enum(values: List<String>, description: String) = buildJsonObject {
        put("type", "string")
        putJsonArray("enum") { values.forEach { add(JsonPrimitive(it)) } }
        put("description", description)
    }
    fun int(description: String) = buildJsonObject { put("type", "integer"); put("description", description) }
    fun bool(description: String) = buildJsonObject { put("type", "boolean"); put("description", description) }
    fun strList(description: String) = buildJsonObject {
        put("type", "array")
        put("items", buildJsonObject { put("type", "string") })
        put("description", description)
    }
    fun intList(description: String) = buildJsonObject {
        put("type", "array")
        put("items", buildJsonObject { put("type", "integer") })
        put("description", description)
    }
}
