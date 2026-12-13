package issuno.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The fast printer must print exactly what kotlinx prints: the --json contract is byte-stable (SPEC 4.18). */
class JsonOutTest {
    private fun kotlinx(e: JsonElement) = JsonOut.json.encodeToString(JsonElement.serializer(), e)

    private fun same(e: JsonElement) = assertEquals(kotlinx(e), JsonOut.encode(e))

    @Test
    fun stringsEscapeLikeKotlinx() {
        val corpus = (0..0x7f).map { it.toChar().toString() } + listOf(
            "", "plain", "quote \" and backslash \\", "tab\tnew\nline\r\n", "\u0000\u001f\u007f\u0085",
            "é 日本 😀", "  ﻿", "\ud800 lone high", "lone low \udc00", "a\"b\\c\u0001d",
        )
        corpus.forEach { same(JsonPrimitive(it)) }
        same(JsonPrimitive(corpus.joinToString("")))
        same(JsonObject(corpus.associateWith { JsonPrimitive(it) }))
    }

    @Test
    fun structuresAndLiteralsPrintLikeKotlinx() {
        same(JsonObject(emptyMap()))
        same(JsonArray(emptyList()))
        same(JsonNull)
        same(JsonArray(listOf(JsonPrimitive(0), JsonPrimitive(-7L), JsonPrimitive(Long.MAX_VALUE), JsonPrimitive(1.5),
            JsonPrimitive(true), JsonPrimitive(false), JsonNull, JsonPrimitive(null as String?), JsonPrimitive("3"))))
        same(JsonObject(mapOf("a" to JsonObject(mapOf("b" to JsonArray(listOf(JsonObject(emptyMap()), JsonArray(emptyList()))))))))
    }

    @Test
    fun workspaceDocumentsPrintLikeKotlinx() {
        val root = tempDir()
        try {
            Workspace(FileSystem.SYSTEM, root, clock = { Instant.parse("2026-12-13T10:00:00Z") }, actorProvider = { "agent:t" }).use { w ->
                w.init("demo", "is", IdMode.HASH)
                val a = w.create(NewItem("Design \"schema\"", priority = "P1", labels = listOf("db", "é"), acceptance = listOf("Tables\tlisted"))).summary
                val b = w.create(NewItem("Implement API", deps = listOf(Dep("blocks", a.id)), description = "line 1\nline 2")).summary
                w.create(NewItem("Child", parent = b.id, subtask = true))
                w.note(a.id, "multi\nline note")
                val g = w.graph()
                same(JsonOut.list("issuno.list/1", g.items.sortedWith(SUMMARY_ORDER), g))
                g.items.forEach { s -> same(JsonOut.item(s, w.load(s), g, "no change")) }
                same(JsonOut.issues(g.validate()))
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }
}
