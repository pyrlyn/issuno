package issuno.core

import kotlin.time.Instant

/** Fixed classes that configurable statuses belong to (SPEC 4.4). `ready` is computed, never a status. */
enum class Category(val wire: String) {
    BACKLOG("backlog"), ACTIVE("active"), REVIEW("review"), BLOCKED("blocked"),
    DEFERRED("deferred"), DONE("done"), CANCELLED("cancelled");

    val closed: Boolean get() = this == DONE || this == CANCELLED

    companion object {
        fun parse(s: String): Category? = entries.firstOrNull { it.wire == s }
    }
}

data class StatusDef(val name: String, val category: Category)

enum class IdMode(val wire: String) { HASH("hash"), COUNTER("counter") }

data class Config(
    val schemaVersion: Int,
    val projectName: String,
    val prefix: String,
    val idMode: IdMode,
    val zeroPad: Int,
    val defaultStatus: String,
    val statuses: List<StatusDef>,
    val mcp: McpConfig = McpConfig(),
) {
    fun category(status: String): Category? = statuses.firstOrNull { it.name == status }?.category
    fun firstOf(category: Category): String =
        statuses.firstOrNull { it.category == category }?.name
            ?: invalid("CONFIG_NO_STATUS", "no status with category ${category.wire} in config.yml")

    companion object {
        const val SCHEMA_VERSION = 1
        val DEFAULT_STATUSES = listOf(
            StatusDef("backlog", Category.BACKLOG),
            StatusDef("in_progress", Category.ACTIVE),
            StatusDef("review", Category.REVIEW),
            StatusDef("blocked", Category.BLOCKED),
            StatusDef("deferred", Category.DEFERRED),
            StatusDef("done", Category.DONE),
            StatusDef("cancelled", Category.CANCELLED),
        )
    }
}

/**
 * `mcp.*` keys (SPEC 4.17, 4.16). [tier] null means the built-in default. [allow] null means every tool;
 * [deny] wins over [allow]. Tiers only save context; these permissions are the security boundary.
 */
data class McpConfig(
    val tier: String? = null,
    val readOnly: Boolean = false,
    val allow: List<String>? = null,
    val deny: List<String> = emptyList(),
) {
    companion object {
        val TIERS = listOf("core", "standard", "all")
    }
}

/** Dependency types (SPEC 4.2). [blocking] types keep the dependent item out of `ready`. */
enum class DepType(val wire: String, val blocking: Boolean) {
    BLOCKS("blocks", true),
    CONDITIONAL_BLOCKS("conditional-blocks", true),
    WAITS_FOR("waits-for", true),
    CONFLICTS_WITH("conflicts-with", false),
    RELATED("related", false),
    DISCOVERED_FROM("discovered-from", false),
    REPLIES_TO("replies-to", false),
    DUPLICATES("duplicates", false),
    SUPERSEDES("supersedes", false),
    FOLLOW_UP("follow-up", false);

    companion object {
        fun parse(s: String): DepType? = entries.firstOrNull { it.wire == s }
    }
}

/** `deps` entry on item A: A has a [type] relation to [id]; for blocking types, A waits for [id]. */
data class Dep(val type: String, val id: String) : Comparable<Dep> {
    val known: DepType? get() = DepType.parse(type)
    override fun compareTo(other: Dep): Int = compareValuesBy(this, other, { it.type }, { it.id })

    companion object {
        /** `ID` or `TYPE:ID`; the default type is blocks. */
        fun parse(spec: String): Dep {
            val idx = spec.indexOf(':')
            return if (idx > 0 && DepType.parse(spec.substring(0, idx)) != null) Dep(spec.substring(0, idx), spec.substring(idx + 1)) else Dep("blocks", spec)
        }
    }
}

/** The tag context of an item that names none (SPEC: "a task belongs to one tag, `main` by default"). */
const val DEFAULT_TAG = "main"

val ITEM_TYPES = listOf("epic", "feature", "task", "subtask", "bug", "chore", "spike", "decision-task", "gate", "message")
val PRIORITIES = listOf("P0", "P1", "P2", "P3", "P4")

/** The fields of an item that listing, readiness and the graph need; one row of the index. */
data class Summary(
    val path: String,
    val id: String,
    val title: String,
    val type: String,
    val status: String,
    val priority: String,
    val tag: String?,
    val parent: String?,
    val labels: List<String>,
    val assignees: List<String>,
    val deps: List<Dep>,
    val deferUntil: String?,
    val leaseUntil: String?,
    val created: String?,
    val updated: String?,
    val draft: Boolean,
) {
    /**
     * [created] and [updated] as moments, for ordering: files are also edited by hand, and text puts
     * `09:00+02:00` after `08:00Z`. Null when absent or not RFC 3339 (`validate` reports the latter).
     */
    val createdAt: Instant? by lazy(LazyThreadSafetyMode.NONE) { created?.let(Graph::parseTime) }
    val updatedAt: Instant? by lazy(LazyThreadSafetyMode.NONE) { updated?.let(Graph::parseTime) }
}

/** Default ordering everywhere: priority, then creation time, then id. Stable across runs. */
val SUMMARY_ORDER: Comparator<Summary> = compareBy<Summary>(
    { PRIORITIES.indexOf(it.priority).let { p -> if (p < 0) PRIORITIES.size else p } },
    { it.createdAt ?: Instant.DISTANT_FUTURE },
    { it.id },
)

data class AcItem(val number: Int?, val checked: Boolean, val text: String)
