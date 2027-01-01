package issuno.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThreeWayTest {
    private val baseText = """
        ---
        id: is-1
        title: Fix it
        status: backlog
        priority: P2
        labels: [a, b]
        deps:
          - {type: blocks, id: is-2}
        created: 2026-12-01T10:00:00Z
        updated: 2026-12-01T10:00:00Z
        field_updated_at: {status: "2026-12-01T10:00:00Z", title: "2026-12-01T10:00:00Z"}
        ---

        A line the user wrote.

        <!-- issuno:description -->
        What to do.
        <!-- /issuno:description -->

        <!-- issuno:ac -->
        - [ ] #1 works
        <!-- /issuno:ac -->
    """.trimIndent() + "\n"

    private fun base() = ItemFormat.parse(baseText)
    private fun edited(change: ItemDoc.() -> Unit) = ItemFormat.parse(ItemFormat.write(base().apply(change)))
    private fun textOf(doc: ItemDoc) = ItemFormat.write(doc)

    private fun merge(ours: ItemDoc, theirs: ItemDoc) = mergeThreeWay(base(), ours, theirs)

    @Test
    fun independentEditsAreAllKept() {
        val ours = edited {
            setStr("status", "in_progress")
            setSection("notes", "Started.")
        }
        val theirs = edited {
            setStr("priority", "P0")
            setStr("milestone", "1.0")
            setSection("description", "What to do, and why.")
            setSection("ac", null)
        }
        val merged = merge(ours, theirs)
        assertEquals(emptyList(), merged.conflicts)
        val expected = edited {
            setStr("status", "in_progress")
            setStr("priority", "P0")
            setStr("milestone", "1.0")
            setSection("description", "What to do, and why.")
            setSection("ac", null)
            setSection("notes", "Started.")
        }
        // How many blank lines stand between sections depends on the order of the edits.
        fun lines(doc: ItemDoc) = textOf(doc).lines().filter { it.isNotBlank() }
        assertEquals(lines(expected), lines(merged.item))
        val swapped = merge(theirs, ours)
        assertEquals(emptyList(), swapped.conflicts)
        assertEquals(lines(expected), lines(swapped.item))
    }

    @Test
    fun aValueChangedInTwoWaysIsReportedWithBothVersions() {
        val ours = edited {
            setStr("status", "done")
            setList("labels", listOf("a", "b", "c"))
            setSection("description", "Ours.")
            setSection("ac", null)
        }
        val theirs = edited {
            setStr("status", "review")
            setList("labels", listOf("a"))
            setSection("description", "Theirs.")
            setSection("ac", "- [x] #1 works")
        }
        val merged = merge(ours, theirs)
        assertEquals(
            listOf(
                Conflict(ConflictPlace.FIELD, "status", "backlog", "done", "review"),
                Conflict(ConflictPlace.FIELD, "labels", "[a, b]", "[a, b, c]", "[a]"),
                Conflict(ConflictPlace.SECTION, "description", "What to do.", "Ours.", "Theirs."),
                Conflict(ConflictPlace.SECTION, "ac", "- [ ] #1 works", null, "- [x] #1 works"),
            ),
            merged.conflicts,
        )
        assertEquals(textOf(ours), textOf(merged.item), "ours stays in place until the caller decides")
    }

    @Test
    fun theSameChangeOnBothSidesIsNoConflict() {
        val both = edited {
            setStr("status", "done")
            setDeps(emptyList())
            setSection("notes", "Done.")
        }
        val merged = merge(both, ItemFormat.parse(textOf(both)))
        assertEquals(emptyList(), merged.conflicts)
        assertEquals(textOf(both), textOf(merged.item))
    }

    @Test
    fun theOrderOfALabelListIsNotAChange() {
        val ours = base().apply { fields["labels"] = YList(listOf(yStr("b"), yStr("a"))) }
        val theirs = edited { setList("labels", listOf("a")) }
        val merged = merge(ours, theirs)
        assertEquals(emptyList(), merged.conflicts)
        assertEquals(listOf("a"), merged.item.list("labels"))
    }

    @Test
    fun changeTimesAreJoinedAndDoNotHideAConflict() {
        fun ItemDoc.at(time: String, vararg keys: String) {
            fields["updated"] = yStr(time)
            fields["field_updated_at"] = YMap((fields["field_updated_at"] as YMap).entries + keys.associateWith { yStr(time) })
        }
        val early = "2026-12-02T08:00:00Z"
        val late = "2026-12-02T09:00:00Z"
        val merged = merge(
            edited { setStr("title", "Ours"); setStr("priority", "P1"); at(late, "title", "priority") },
            edited { setStr("title", "Theirs"); setStr("due", "2027-01-01"); at(early, "title", "due") },
        )
        assertEquals(listOf("title"), merged.conflicts.map { it.name })
        assertEquals(late, merged.item.str("updated"))
        val times = (merged.item.fields["field_updated_at"] as YMap).entries.mapValues { it.value.scalarText }
        assertEquals(mapOf("status" to "2026-12-01T10:00:00Z", "title" to late, "priority" to late, "due" to early), times)
    }

    @Test
    fun aTimeInAnotherFormIsAConflict() {
        val merged = merge(edited { setStr("updated", "yesterday") }, edited { setStr("updated", "2026-12-02T08:00:00Z") })
        assertEquals(listOf("updated"), merged.conflicts.map { it.name })
    }

    @Test
    fun textOutsideTheSectionsIsMergedToo() {
        fun rewritten(text: String) = ItemFormat.parse(baseText.replace("A line the user wrote.", text))
        val ours = edited { setSection("notes", "Started.") }
        val kept = merge(ours, rewritten("Another line."))
        assertEquals(emptyList(), kept.conflicts)
        assertEquals(textOf(ours).replace("A line the user wrote.", "Another line."), textOf(kept.item))

        val two = merge(rewritten("Ours."), rewritten("Theirs."))
        assertEquals(listOf(Conflict(ConflictPlace.TEXT, "", "A line the user wrote.", "Ours.", "Theirs.")), two.conflicts)

        val added = merge(base(), ItemFormat.parse("$baseText\nA new end.\n"))
        assertEquals(listOf(ConflictPlace.TEXT), added.conflicts.map { it.place }, "a new block has no known place")
    }

    @Test
    fun aSectionHeldTwiceIsNotGuessedAt() {
        val twice = ItemFormat.parse("$baseText\n<!-- issuno:notes -->\none\n<!-- /issuno:notes -->\n\n<!-- issuno:notes -->\ntwo\n<!-- /issuno:notes -->\n")
        val merged = merge(base(), twice)
        assertEquals(listOf(Conflict(ConflictPlace.SECTION, "notes", null, null, "one\ntwo")), merged.conflicts)
    }

    @Test
    fun anItemAddedOnBothSidesKeepsWhatOnlyOneHas() {
        val ours = base()
        val theirs = edited { setStr("title", "Another"); setStr("parent", "is-9") }
        val merged = mergeThreeWay(null, ours, theirs)
        assertEquals(listOf(Conflict(ConflictPlace.FIELD, "title", null, "Fix it", "Another")), merged.conflicts)
        assertEquals("is-9", merged.item.str("parent"))
        assertTrue("- [ ] #1 works" in textOf(merged.item))
    }
}
