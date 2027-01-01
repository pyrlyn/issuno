package issuno.mcp

import issuno.core.Category
import issuno.core.Changed
import issuno.core.Dep
import issuno.core.DepType
import issuno.core.ITEM_TYPES
import issuno.core.ItemQuery
import issuno.core.JsonOut
import issuno.core.NewItem
import issuno.core.PRIORITIES
import issuno.core.Summary
import issuno.core.Workspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Tool tiers (SPEC 4.7). They only keep the context small; permissions are in [McpPolicy]. */
enum class Tier(val wire: String) {
    CORE("core"), STANDARD("standard"), ALL("all");

    companion object {
        fun parse(s: String): Tier? = entries.firstOrNull { it.wire == s }
    }
}

class Param(val name: String, val schema: JsonObject, val required: Boolean = false)

/** One tool invocation: the workspace of the resolved project, the arguments and the acting agent. */
class Call(val ws: Workspace, val args: Args, val actor: String)

/**
 * An MCP tool. [readOnly] tools never change data; [mutates] says whether one call with these arguments
 * writes (only `ready` depends on its arguments). [destructive] tools can overwrite or remove data.
 */
class ToolDef(
    val name: String,
    val tier: Tier,
    val title: String,
    val description: String,
    val params: List<Param>,
    val readOnly: Boolean,
    val destructive: Boolean = false,
    val idempotent: Boolean = readOnly,
    val mutates: (Args) -> Boolean = { !readOnly },
    val run: (Call) -> JsonObject,
)

private val ID = Param("id", Schema.str("Item id, with or without the project prefix (is-a1b2 or a1b2)"), required = true)
private val STATUS_HINT = "A configured status name (default set: backlog, in_progress, review, blocked, deferred, done, cancelled)"
private val DEP_TYPES = DepType.entries.map { it.wire }
private const val DEFAULT_LIMIT = 100

/** Every tool Issuno implements so far, in a stable order. Planned tools of 4.7 are not listed until they exist. */
object IssunoTools {
    val all: List<ToolDef> = listOf(
        // ------------------------------------------------------------------ core
        ToolDef(
            "item_list", Tier.CORE, "List items",
            "List items, open ones by default, sorted by priority, creation time and id. Filters combine with AND; " +
                "each list filter matches any of its values, except label (all of them).",
            listOf(
                Param("status", Schema.strList(STATUS_HINT)),
                Param("category", Schema.strList("Status categories: ${Category.entries.joinToString { it.wire }}")),
                Param("type", Schema.strList("Item types: ${ITEM_TYPES.joinToString()}")),
                Param("label", Schema.strList("Labels the item must all have")),
                Param("assignee", Schema.strList("Assignees, any of")),
                Param("tag", Schema.str("Tag context")),
                Param("parent", Schema.str("Only children of this item")),
                Param("ready", Schema.bool("Only items that can be started now")),
                Param("blocked", Schema.bool("Only blocked items")),
                Param("all", Schema.bool("Include done and cancelled items")),
                Param("sort", Schema.enum(ItemQuery.SORTS, "Sort order (default priority)")),
                Param("limit", Schema.int("At most this many items (default $DEFAULT_LIMIT)")),
            ),
            readOnly = true,
        ) { c ->
            val a = c.args
            val g = c.ws.graph()
            val parent = a.strOrNull("parent")?.let { c.ws.resolve(it, g).id }
            val q = ItemQuery(
                a.strings("status"), a.strings("category"), a.strings("type"), a.strings("label"), a.strings("assignee"),
                a.strOrNull("tag"), a.bool("ready"), a.bool("blocked"), a.bool("all"), a.oneOf("sort", ItemQuery.SORTS) ?: "priority",
            )
            limited("issuno.list/1", g.query(q, parent), g, a)
        },
        ToolDef(
            "item_show", Tier.CORE, "Show an item",
            "One item with readiness and reasons, dependencies, dependents, children, acceptance criteria, body sections and all fields.",
            listOf(ID), readOnly = true,
        ) { c ->
            val g = c.ws.graph()
            val s = c.ws.resolve(c.args.str("id"), g)
            JsonOut.item(s, c.ws.load(s), g)
        },
        ToolDef(
            "item_create", Tier.CORE, "Create an item",
            "Create an item. Dependencies are ids or TYPE:ID (default type blocks: the new item waits for that id).",
            listOf(
                Param("title", Schema.str("Single-line title"), required = true),
                Param("type", Schema.enum(ITEM_TYPES, "Item type (default task)")),
                Param("priority", Schema.enum(PRIORITIES, "Priority (default P2)")),
                Param("status", Schema.str("$STATUS_HINT; default: the configured default status")),
                Param("parent", Schema.str("Parent item id")),
                Param("tag", Schema.str("Tag context")),
                Param("labels", Schema.strList("Labels")),
                Param("assignees", Schema.strList("Assignees")),
                Param("deps", Schema.strList("Dependencies: ID or TYPE:ID, types ${DEP_TYPES.joinToString()}")),
                Param("description", Schema.str("Markdown description")),
                Param("acceptance", Schema.strList("Acceptance criteria, numbered from 1 in this order")),
            ),
            readOnly = false,
        ) { c ->
            val a = c.args
            changed(
                c.ws.create(
                    NewItem(
                        a.str("title"), a.oneOf("type", ITEM_TYPES) ?: "task", a.oneOf("priority", PRIORITIES) ?: "P2",
                        a.strOrNull("status"), a.strOrNull("parent"), a.strOrNull("tag"), a.strings("labels"), a.strings("assignees"),
                        a.strings("deps").map(Dep::parse), a.strOrNull("description"), a.strings("acceptance"),
                    ),
                ),
            )
        },
        ToolDef(
            "item_update", Tier.CORE, "Update an item",
            "Change fields and at most one body section of an item. section with set replaces that section's text; " +
                "with append adds a line. Empty tag or parent clears it. Unchanged values are a no-op with note \"no change\".",
            listOf(
                ID,
                Param("title", Schema.str("New single-line title")),
                Param("type", Schema.enum(ITEM_TYPES, "New type")),
                Param("priority", Schema.enum(PRIORITIES, "New priority")),
                Param("status", Schema.str(STATUS_HINT)),
                Param("tag", Schema.str("New tag; empty string clears it")),
                Param("parent", Schema.str("New parent id; empty string clears it")),
                Param("add_labels", Schema.strList("Labels to add")),
                Param("remove_labels", Schema.strList("Labels to remove")),
                Param("add_assignees", Schema.strList("Assignees to add")),
                Param("remove_assignees", Schema.strList("Assignees to remove")),
                Param("section", Schema.str("Body section name: description, plan, notes or any lowercase name")),
                Param("set", Schema.str("Replace the section text (needs section)")),
                Param("append", Schema.str("Append a line to the section (needs section)")),
            ),
            readOnly = false, destructive = true,
        ) { c ->
            val a = c.args
            if (a.has("section") && !a.has("set") && !a.has("append")) throw Args.usage("ARGUMENT_MISSING", "item_update: section needs set or append")
            if (a.has("set") && a.has("append")) throw Args.usage("ARGUMENT_INVALID", "item_update: set and append cannot be combined")
            if (!a.has("section") && (a.has("set") || a.has("append"))) throw Args.usage("ARGUMENT_MISSING", "item_update: set and append need section")
            changed(
                c.ws.edit(
                    a.str("id"), a.strOrNull("title"), a.oneOf("type", ITEM_TYPES), a.oneOf("priority", PRIORITIES), a.strOrNull("tag"),
                    a.strOrNull("parent"), a.strings("add_labels"), a.strings("remove_labels"), a.strings("add_assignees"),
                    a.strings("remove_assignees"), a.strOrNull("section"), a.strOrNull("set"), a.strOrNull("append"), a.strOrNull("status"),
                ),
            )
        },
        ToolDef(
            "item_move", Tier.CORE, "Change status",
            "Move an item to another status. Moving to a done or cancelled status is refused while it has open children.",
            listOf(ID, Param("status", Schema.str(STATUS_HINT), required = true)),
            readOnly = false, idempotent = true,
        ) { c -> changed(c.ws.move(c.args.str("id"), c.args.str("status"))) },
        ToolDef(
            "ready", Tier.CORE, "Ready items, optionally claim one",
            "Items that can be started now, best first. With claim=true, atomically claims the first ready item (or id): " +
                "it moves to the active status and the agent is added to its assignees, so no other agent gets it. " +
                "A claim returns the item; with nothing ready it returns an empty list. Claims have no expiry yet (M3 adds leases).",
            listOf(
                Param("claim", Schema.bool("Claim one item instead of only listing")),
                Param("id", Schema.str("With claim: claim this item instead of the first ready one")),
                Param("agent", Schema.str("With claim: who claims (default: this MCP client, agent:<name>)")),
                Param("limit", Schema.int("Without claim: at most this many items (default $DEFAULT_LIMIT)")),
            ),
            readOnly = false, idempotent = false, mutates = { it.bool("claim") },
        ) { c ->
            val a = c.args
            if (!a.bool("claim")) {
                if (a.has("id") || a.has("agent")) throw Args.usage("ARGUMENT_INVALID", "ready: id and agent need claim=true")
                val g = c.ws.graph()
                limited("issuno.ready/1", g.ready(), g, a)
            } else {
                if (a.has("limit")) throw Args.usage("ARGUMENT_INVALID", "ready: limit cannot be combined with claim=true, which takes one item")
                val claimed = c.ws.claim(a.strOrNull("id"), a.strOrNull("agent") ?: c.actor)
                claimed?.let(::changed) ?: JsonOut.list("issuno.ready/1", emptyList(), c.ws.graph())
            }
        },
        ToolDef(
            "next", Tier.CORE, "Best next item",
            "The single best item to start now, with the reason it was chosen; item is null when nothing is ready.",
            emptyList(), readOnly = true,
        ) { c -> JsonOut.next(c.ws.graph()) },
        ToolDef(
            "comment_add", Tier.CORE, "Add a comment",
            "Add a comment (Markdown, may span lines) to an item, stamped with the time and the agent.",
            listOf(ID, Param("text", Schema.str("Comment text"), required = true)),
            readOnly = false,
        ) { c -> changed(c.ws.comment(c.args.str("id"), c.args.str("text"))) },
        ToolDef(
            "ac_check", Tier.CORE, "Check acceptance criteria",
            "Check (or with checked=false uncheck) acceptance criteria of an item by their stable numbers.",
            listOf(ID, Param("numbers", Schema.intList("Criterion numbers, as shown by item_show"), required = true), Param("checked", Schema.bool("false unchecks (default true)"))),
            readOnly = false, idempotent = true,
        ) { c ->
            val numbers = c.args.ints("numbers")
            if (numbers.isEmpty()) throw Args.usage("ARGUMENT_MISSING", "ac_check: numbers must list at least one criterion")
            changed(c.ws.acSet(c.args.str("id"), numbers, if (c.args.bool("checked", true)) "check" else "uncheck"))
        },
        ToolDef(
            "search", Tier.CORE, "Full-text search",
            "Full-text search over titles and bodies, best match first.",
            listOf(Param("text", Schema.str("Words to find"), required = true), Param("limit", Schema.int("At most this many items (default $DEFAULT_LIMIT)"))),
            readOnly = true,
        ) { c ->
            val (g, hits) = c.ws.search(c.args.str("text"))
            limited("issuno.search/1", hits, g, c.args)
        },
        // ------------------------------------------------------------------ standard
        ToolDef(
            "note_add", Tier.STANDARD, "Add a progress note",
            "Append a timestamped one-entry note to an item's notes log (progress, findings, handoff).",
            listOf(ID, Param("text", Schema.str("Note text"), required = true)),
            readOnly = false,
        ) { c -> changed(c.ws.note(c.args.str("id"), c.args.str("text"))) },
        ToolDef(
            "sub_add", Tier.STANDARD, "Add a subtask",
            "Add a subtask to a parent item; its id is <parent>.<n>.",
            listOf(
                Param("parent", Schema.str("Parent item id"), required = true),
                Param("title", Schema.str("Single-line title"), required = true),
                Param("priority", Schema.enum(PRIORITIES, "Priority (default P2)")),
                Param("description", Schema.str("Markdown description")),
            ),
            readOnly = false,
        ) { c ->
            val a = c.args
            changed(c.ws.create(NewItem(a.str("title"), "subtask", a.oneOf("priority", PRIORITIES) ?: "P2", parent = a.str("parent"), description = a.strOrNull("description"), subtask = true)))
        },
        ToolDef(
            "dep_add", Tier.STANDARD, "Add a dependency",
            "Record that id depends on target. For blocking types (blocks, conditional-blocks, waits-for) id waits for target; " +
                "a change that would form a cycle is refused.",
            listOf(ID, Param("target", Schema.str("The item id depends on"), required = true), Param("type", Schema.enum(DEP_TYPES, "Dependency type (default blocks)"))),
            readOnly = false, idempotent = true,
        ) { c -> changed(c.ws.depAdd(c.args.str("id"), c.args.str("target"), c.args.oneOf("type", DEP_TYPES) ?: "blocks")) },
        ToolDef(
            "dep_rm", Tier.STANDARD, "Remove a dependency",
            "Remove the dependency of id on target (of one type, or of any type).",
            listOf(ID, Param("target", Schema.str("The item id no longer depends on"), required = true), Param("type", Schema.enum(DEP_TYPES, "Only this type"))),
            readOnly = false, destructive = true,
        ) { c -> changed(c.ws.depRm(c.args.str("id"), c.args.str("target"), c.args.oneOf("type", DEP_TYPES))) },
        ToolDef(
            "dep_validate", Tier.STANDARD, "Validate the project",
            "Check ids, references, dependency and parent cycles, statuses and timestamps.",
            emptyList(), readOnly = true,
        ) { c -> JsonOut.issues(c.ws.graph().validate()) },
        ToolDef(
            "tag_list", Tier.STANDARD, "List tags",
            "Tag contexts with their item counts.",
            emptyList(), readOnly = true,
        ) { c -> JsonOut.tags(c.ws.graph()) },
    )

    val byName: Map<String, ToolDef> = all.associateBy { it.name }

    private fun changed(c: Changed): JsonObject = JsonOut.item(c.summary, c.doc, c.graph, c.note)

    /** A list document cut to `limit`; `total` and `truncated` tell the agent when more exist. */
    private fun limited(schema: String, items: List<Summary>, g: issuno.core.Graph, a: Args): JsonObject {
        val limit = a.intOrNull("limit") ?: DEFAULT_LIMIT
        if (limit < 1) throw Args.usage("ARGUMENT_INVALID", "limit must be at least 1")
        val doc = JsonOut.list(schema, items.take(limit), g)
        return if (items.size <= limit) doc else JsonObject(doc + mapOf("total" to JsonPrimitive(items.size), "truncated" to JsonPrimitive(true)))
    }
}
