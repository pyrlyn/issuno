package issuno.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val cfg = Config(1, "t", "is", IdMode.HASH, 0, "backlog", Config.DEFAULT_STATUSES)
private val now = Instant.parse("2026-12-13T12:00:00Z")

private fun s(
    id: String, status: String = "backlog", priority: String = "P2", deps: List<Dep> = emptyList(), parent: String? = null,
    created: String = "2026-12-13T10:00:00Z", defer: String? = null, lease: String? = null, draft: Boolean = false, path: String = "items/$id.md",
    tag: String? = null,
) = Summary(path, id, "title $id", "task", status, priority, tag, parent, emptyList(), emptyList(), deps, defer, lease, created, null, draft)

private fun blocks(id: String) = Dep("blocks", id)

class GraphTest {
    private fun codes(g: Graph, id: String) = g.readiness(g.one(id)!!).reasons.map { it.code }

    @Test
    fun readinessIsComputedAndSeparateFromStatus() {
        val g = Graph(listOf(s("is-a"), s("is-b", status = "in_progress"), s("is-c", status = "done"), s("is-d", status = "blocked")), cfg, now)
        assertTrue(g.readiness(g.one("is-a")!!).ready)
        val active = g.readiness(g.one("is-b")!!)
        assertFalse(active.ready); assertFalse(active.blocked, "an active item is not ready but not blocked either")
        assertEquals(listOf("CLOSED"), codes(g, "is-c"))
        assertTrue(g.readiness(g.one("is-d")!!).blocked, "explicit blocked status")
        assertEquals(listOf("is-a"), g.ready().map { it.id })
    }

    @Test
    fun openAndMissingDependenciesBlockWithAnUnblockStep() {
        val g = Graph(listOf(s("is-a"), s("is-b", deps = listOf(blocks("is-a"))), s("is-c", deps = listOf(blocks("is-gone"))), s("is-d", deps = listOf(Dep("related", "is-a")))), cfg, now)
        val r = g.readiness(g.one("is-b")!!)
        assertTrue(r.blocked)
        assertEquals("DEP_OPEN", r.reasons.single().code)
        assertTrue(r.reasons.single().hint!!.contains("issuno dep rm is-b is-a"))
        assertEquals(listOf("DEP_MISSING"), codes(g, "is-c"))
        assertTrue(g.readiness(g.one("is-d")!!).ready, "related does not block")
    }

    @Test
    fun closedOrCancelledBlockersReleaseTheDependent() {
        for (st in listOf("done", "cancelled")) {
            val g = Graph(listOf(s("is-a", status = st), s("is-b", deps = listOf(blocks("is-a")))), cfg, now)
            assertTrue(g.readiness(g.one("is-b")!!).ready, "blocker in $st")
        }
    }

    @Test
    fun cyclesAreFoundDeterministicallyAndBlock() {
        val items = listOf(s("is-c", deps = listOf(blocks("is-a"))), s("is-a", deps = listOf(blocks("is-b"))), s("is-b", deps = listOf(blocks("is-c"))), s("is-z", deps = listOf(blocks("is-z"))))
        val g = Graph(items, cfg, now)
        assertEquals(listOf(listOf("is-a", "is-b", "is-c"), listOf("is-z")), g.cycles)
        assertTrue("DEP_CYCLE" in codes(g, "is-a"))
        assertEquals(2, g.validate().count { it.code == "DEP_CYCLE" })
    }

    @Test
    fun wouldCycleDetectsTheClosingEdge() {
        val g = Graph(listOf(s("is-a", deps = listOf(blocks("is-b"))), s("is-b", deps = listOf(blocks("is-c"))), s("is-c")), cfg, now)
        assertEquals(listOf("is-c", "is-a", "is-b", "is-c"), g.wouldCycle("is-c", "is-a"))
        assertNull(g.wouldCycle("is-a", "is-c"))
        assertNotNull(g.wouldCycle("is-a", "is-a"))
    }

    @Test
    fun duplicateIdsAreReportedAndBlock() {
        val g = Graph(listOf(s("is-a", path = "items/is-a - one.md"), s("is-a", path = "items/is-a - two.md"), s("is-b", deps = listOf(blocks("is-a")))), cfg, now)
        val dup = g.validate().single { it.code == "DUPLICATE_ID" }
        assertEquals(listOf("items/is-a - one.md", "items/is-a - two.md"), dup.refs)
        assertTrue(g.items.filter { it.id == "is-a" }.all { g.readiness(it).blocked })
        assertEquals(listOf("DEP_AMBIGUOUS"), codes(g, "is-b"))
    }

    @Test
    fun timestampsAreOrderedByTimeNotByText() {
        // As text: is-half < is-utc, and is-offset (an hour before is-early) comes last.
        val g = Graph(
            listOf(
                s("is-utc", created = "2026-12-13T10:00:00Z"),
                s("is-half", created = "2026-12-13T10:00:00.5Z"),
                s("is-early", created = "2026-12-13T08:00:00Z"),
                s("is-offset", created = "2026-12-13T09:00:00+02:00"),
                s("is-bad", created = "yesterday"),
            ).map { it.copy(updated = it.created) },
            cfg, now,
        )
        val byTime = listOf("is-offset", "is-early", "is-utc", "is-half")
        assertEquals(byTime + "is-bad", g.ready().map { it.id }, "an unreadable time sorts last, like a missing one")
        assertEquals(byTime + "is-bad", g.query(ItemQuery()).map { it.id })
        assertEquals(listOf("is-bad") + byTime, g.query(ItemQuery(sort = "created")).map { it.id })
        assertEquals(byTime.reversed() + "is-bad", g.query(ItemQuery(sort = "updated")).map { it.id })
    }

    @Test
    fun parentChildRules() {
        val g = Graph(listOf(
            s("is-e"), s("is-e.1", parent = "is-e"), s("is-e.2", parent = "is-e", status = "done"),
            s("is-x"), s("is-p", deps = listOf(blocks("is-x"))), s("is-p.1", parent = "is-p"),
        ), cfg, now)
        assertEquals(listOf("OPEN_CHILDREN"), codes(g, "is-e"), "a parent waits for its open children")
        assertTrue(g.readiness(g.one("is-e.1")!!).ready)
        assertEquals("PARENT_BLOCKED", g.readiness(g.one("is-p.1")!!).reasons.single().code, "a blocked ancestor blocks descendants")
    }

    @Test
    fun deferLeaseAndDraftKeepItemsOutOfReadyWithoutBlocking() {
        val g = Graph(listOf(
            s("is-a", defer = "2026-12-14T00:00:00Z"), s("is-b", defer = "2026-12-01T00:00:00Z"),
            s("is-c", lease = "2026-12-13T13:00:00Z"), s("is-d", lease = "2026-12-13T11:00:00Z"),
            s("is-e", draft = true),
        ), cfg, now)
        assertEquals(listOf("DEFERRED_UNTIL"), codes(g, "is-a"))
        assertEquals(listOf("LEASED"), codes(g, "is-c"))
        assertEquals(listOf("DRAFT"), codes(g, "is-e"))
        assertEquals(listOf("is-b", "is-d"), g.ready().map { it.id }, "expired defer and lease no longer count")
        assertTrue(g.blocked().isEmpty())
    }

    @Test
    fun orderingIsStableUnderShuffledInput() {
        val items = (1..60).map { i -> s("is-${i.toString(36)}", priority = PRIORITIES[i % 5], created = "2026-12-13T10:${(i % 7).toString().padStart(2, '0')}:00Z") }
        val expected = Graph(items, cfg, now).ready().map { it.id }
        repeat(20) { seed ->
            assertEquals(expected, Graph(items.shuffled(Random(seed)), cfg, now).ready().map { it.id })
        }
        assertEquals(expected, expected.let { ids -> items.sortedWith(SUMMARY_ORDER).map { it.id }.filter { it in ids } })
    }

    @Test
    fun validateReportsMissingReferencesAndParentCycles() {
        val g = Graph(listOf(s("is-a", parent = "is-b"), s("is-b", parent = "is-a"), s("is-c", parent = "is-gone", deps = listOf(blocks("is-nope")))), cfg, now)
        val codes = g.validate().map { it.code }
        assertTrue("PARENT_CYCLE" in codes)
        assertTrue("PARENT_MISSING" in codes)
        assertTrue("DEP_MISSING" in codes)
    }

    @Test
    fun treeShowsUpstreamWaitsAndMarksCycles() {
        val g = Graph(listOf(s("is-a", deps = listOf(blocks("is-b"))), s("is-b", deps = listOf(blocks("is-a")))), cfg, now)
        val t = g.tree("is-a")
        assertEquals(listOf(0, 1, 2), t.map { it.first })
        assertTrue(t.last().second.endsWith("(cycle)"))
    }

    @Test
    fun anUntaggedItemIsInTheMainTag() {
        // `tag list` counts untagged items under main, so a filter on main must return them too.
        val g = Graph(listOf(s("is-a"), s("is-b", tag = "main"), s("is-c", tag = "ui")), cfg, now)
        assertEquals(listOf("is-a", "is-b"), g.query(ItemQuery(tag = "main", sort = "id")).map { it.id })
        assertEquals(listOf("is-c"), g.query(ItemQuery(tag = "ui")).map { it.id })
        assertEquals(listOf("is-a", "is-b", "is-c"), g.query(ItemQuery(sort = "id")).map { it.id })
    }
}
