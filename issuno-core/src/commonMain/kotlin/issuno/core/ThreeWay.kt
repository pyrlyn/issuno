package issuno.core

/** What a [Conflict] is about. */
enum class ConflictPlace {
    /** A frontmatter key. */
    FIELD,

    /** A `<!-- issuno:name -->` section. */
    SECTION,

    /** The text outside the sections; it has no name. */
    TEXT,
}

/**
 * One value both sides changed in different ways. Null means the value is absent there; a field is given as YAML text.
 * Nothing is chosen here: which side wins, if any, is for the caller's policy (D11, B1 to B4).
 */
data class Conflict(
    val place: ConflictPlace,
    val name: String,
    val base: String?,
    val ours: String?,
    val theirs: String?,
)

/** [item] has every change only one side made; where [conflicts] names a value, it still holds ours. */
class ThreeWayResult(val item: ItemDoc, val conflicts: List<Conflict>)

/**
 * Brings together two versions of one item that grew from [base] (null when both sides added the file). A change made on
 * one side is kept, the same change on both sides counts once, and a value changed in two ways is reported with both
 * versions. Lists, dependencies and criteria are compared whole.
 */
fun mergeThreeWay(base: ItemDoc?, ours: ItemDoc, theirs: ItemDoc): ThreeWayResult {
    val from = base ?: ItemDoc(emptyMap(), emptyList())
    val item = ItemDoc(ours.fields, ours.parts)
    val conflicts = mergeFields(from, item, theirs) + mergeSections(from, item, theirs) + mergeText(from, item, theirs)
    return ThreeWayResult(item, conflicts)
}

private sealed interface Outcome<out T> {
    data object KeepOurs : Outcome<Nothing>
    data class TakeTheirs<T>(val value: T) : Outcome<T>
    data object Diverged : Outcome<Nothing>
}

private fun <T> compare(base: T, ours: T, theirs: T): Outcome<T> = when {
    theirs == ours || theirs == base -> Outcome.KeepOurs
    ours == base -> Outcome.TakeTheirs(theirs)
    else -> Outcome.Diverged
}

private const val FIELD_TIMES = "field_updated_at"
private const val UPDATED = "updated"

private fun mergeFields(base: ItemDoc, item: ItemDoc, theirs: ItemDoc): List<Conflict> =
    (base.fields.keys + item.fields.keys + theirs.fields.keys).mapNotNull { key ->
        val b = base.comparable(key)
        val o = item.comparable(key)
        val t = theirs.comparable(key)
        when (val outcome = compare(b, o, t)) {
            Outcome.KeepOurs -> null
            is Outcome.TakeTheirs -> null.also { item.put(key, theirs.fields[key]) }
            Outcome.Diverged -> {
                val joined = joinTimes(key, b, o, t)
                if (joined == null) fieldConflict(key, b, o, t) else null.also { item.fields[key] = joined }
            }
        }
    }

private fun ItemDoc.put(key: String, value: YValue?) {
    if (value == null) fields.remove(key) else fields[key] = value
}

/** The value as it would be written, so that the order of a set-like list is not a change. */
private fun ItemDoc.comparable(key: String): YValue? = fields[key]?.let { ItemFormat.canonical(key, it) }

private fun fieldConflict(key: String, base: YValue?, ours: YValue?, theirs: YValue?) =
    Conflict(ConflictPlace.FIELD, key, base?.let(YamlWriter::flow), ours?.let(YamlWriter::flow), theirs?.let(YamlWriter::flow))

/**
 * The two fields that record when something changed would differ after any two edits, so they are joined: `updated` is
 * the later one, and `field_updated_at` is merged key by key, the later time standing for a field both sides changed.
 * This says when a field last changed, not who wins. Null when a value is not such a time.
 */
private fun joinTimes(key: String, base: YValue?, ours: YValue?, theirs: YValue?): YValue? = when (key) {
    UPDATED -> later(ours, theirs)
    FIELD_TIMES -> if (ours is YMap && theirs is YMap) joinFieldTimes((base as? YMap)?.entries.orEmpty(), ours.entries, theirs.entries) else null
    else -> null
}

private fun joinFieldTimes(base: Map<String, YValue>, ours: Map<String, YValue>, theirs: Map<String, YValue>): YMap? {
    val joined = LinkedHashMap(ours)
    for (key in base.keys + theirs.keys) {
        val value = when (val outcome = compare(base[key], ours[key], theirs[key])) {
            Outcome.KeepOurs -> ours[key]
            is Outcome.TakeTheirs -> outcome.value
            Outcome.Diverged -> later(ours[key], theirs[key]) ?: return null
        }
        if (value == null) joined.remove(key) else joined[key] = value
    }
    return YMap(joined)
}

private val utcTime = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z""")

/** Times in the one form Issuno writes sort as text; any other form is not compared. */
private fun later(a: YValue?, b: YValue?): YValue? {
    val comparable = listOf(a, b).all { it?.scalarText?.matches(utcTime) == true }
    return if (comparable) maxOf(a, b, compareBy { it?.scalarText }) else null
}

/** The contents under each name; a hand-edited file may hold a name twice. */
private fun ItemDoc.sections(): Map<String, List<String>> =
    parts.filterIsInstance<Part.Section>().groupBy({ it.name }, { it.content })

private fun mergeSections(base: ItemDoc, item: ItemDoc, theirs: ItemDoc): List<Conflict> {
    val b = base.sections()
    val o = item.sections()
    val t = theirs.sections()
    return (b.keys + o.keys + t.keys).mapNotNull { name ->
        val single = listOf(b, o, t).all { (it[name]?.size ?: 0) <= 1 }
        val outcome = compare(b[name], o[name], t[name])
        when {
            outcome == Outcome.KeepOurs -> null
            // With a name used twice there is no telling which section a change belongs to.
            outcome is Outcome.TakeTheirs && single -> null.also { item.putSection(name, t[name]?.single()) }
            else -> Conflict(ConflictPlace.SECTION, name, b.text(name), o.text(name), t.text(name))
        }
    }
}

private fun Map<String, List<String>>.text(name: String): String? = get(name)?.joinToString("\n") { ItemDoc.trimEdges(it) }

/** Like [ItemDoc.setSection], but the text stays byte for byte as the other side has it. */
private fun ItemDoc.putSection(name: String, content: String?) {
    setSection(name, content?.let { "" })
    if (content != null) parts[parts.indexOfFirst { it is Part.Section && it.name == name }] = Part.Section(name, content)
}

/** The text outside the sections, without the blank lines that only separate them. */
private fun ItemDoc.text(): List<String> = parts.filterIsInstance<Part.Raw>().map { it.text }.filter { it.isNotBlank() }

private fun mergeText(base: ItemDoc, item: ItemDoc, theirs: ItemDoc): List<Conflict> {
    val b = base.text()
    val o = item.text()
    val t = theirs.text()
    val outcome = compare(b, o, t)
    if (outcome == Outcome.KeepOurs) return emptyList()
    // Blocks are replaced in place; one added or removed has no known place among the sections of our side.
    if (outcome is Outcome.TakeTheirs && t.size == o.size) {
        val blocks = t.iterator()
        for ((at, part) in item.parts.withIndex()) {
            if (part is Part.Raw && part.text.isNotBlank()) item.parts[at] = Part.Raw(blocks.next())
        }
        return emptyList()
    }
    return listOf(Conflict(ConflictPlace.TEXT, "", b.orNull(), o.orNull(), t.orNull()))
}

private fun List<String>.orNull(): String? = takeIf { it.isNotEmpty() }?.joinToString("\n") { it.trim('\n') }
