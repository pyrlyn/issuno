package issuno.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdsTest {
    @Test
    fun hashIdsAreValidUniqueAndGrowWithTheProject() {
        val rnd = Random(42)
        val existing = mutableSetOf<String>()
        repeat(3000) {
            val id = Ids.hashId("is", "title $it", "2026-12-13T10:00:00Z", "alice", existing, rnd)
            assertTrue(Ids.valid(id), id)
            assertTrue(existing.add(id), "duplicate $id")
        }
        val lengths = existing.map { it.removePrefix("is-").length }
        assertEquals(3, lengths.first(), "a new project starts with 3 characters")
        assertTrue(lengths.max() >= 5, "length grows as the project grows")
    }

    @Test
    fun hashIdRetriesOnCollision() {
        // Every 3-character id is taken: the generator must move to 4 characters rather than collide.
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
        val taken = buildSet { for (a in alphabet) for (b in alphabet) for (c in alphabet) add("is-$a$b$c") }
        val id = Ids.hashId("is", "t", "now", "c", taken, Random(1))
        assertFalse(id in taken)
    }

    @Test
    fun counterAndSubtaskIds() {
        assertEquals("is-1", Ids.counterId("is", emptySet(), 0))
        assertEquals("is-13", Ids.counterId("is", setOf("is-12", "is-3", "is-12.1", "xx-99"), 0))
        assertEquals("is-004", Ids.counterId("is", setOf("is-003"), 3))
        assertEquals("is-a1b.1", Ids.subtaskId("is-a1b", setOf("is-a1b")))
        assertEquals("is-a1b.3", Ids.subtaskId("is-a1b", setOf("is-a1b.1", "is-a1b.2", "is-a1b.2.1")))
    }

    @Test
    fun idValidation() {
        for (ok in listOf("is-a1b2", "is-12", "is-a1b2.1", "is-a1b2.1.10")) assertTrue(Ids.valid(ok), ok)
        for (bad in listOf("IS-a1", "is-", "is-a/b", "../x", "is-a b", "is-a1.", "1s-ab")) assertFalse(Ids.valid(bad), bad)
    }

    @Test
    fun fileNamesArePortable() {
        assertEquals("is-1 - Add login form.md", Ids.fileName("is-1", "Add login form"))
        assertEquals("is-1 - a b c d.md", Ids.fileName("is-1", "a/b\\c:d?"))
        assertEquals("is-1 - trailing.md", Ids.fileName("is-1", "trailing. . ."))
        assertEquals("is-1.md", Ids.fileName("is-1", "<>:\"|?*"))
        assertEquals("is-1 - CON.md", Ids.fileName("is-1", "CON"), "the id prefix keeps reserved Windows names safe")
        val long = Ids.fileName("is-1", "é".repeat(200))
        assertEquals(64, long.removePrefix("is-1 - ").removeSuffix(".md").length)
        assertEquals("is-1 - 😀😀.md", Ids.fileName("is-1", "😀😀"), "surrogate pairs are not split")
    }
}
