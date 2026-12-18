package issuno.core

import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

internal fun testdata(name: String): String {
    val dir = Platform.env("ISSUNO_TESTDATA") ?: error("ISSUNO_TESTDATA is not set (run through Gradle)")
    return FileSystem.SYSTEM.read("$dir/$name".toPath()) { readUtf8() }
}

class FormatTest {
    private fun roundTrip(text: String) = ItemFormat.write(ItemFormat.parse(text))

    @Test
    fun canonicalGoldensRoundTripByteForByte() {
        for (name in listOf("golden/full.md", "golden/minimal.md", "golden/noncanonical.expected.md")) {
            val text = testdata(name)
            assertEquals(text, roundTrip(text), "round trip changed $name")
        }
    }

    @Test
    fun nonCanonicalInputIsCanonicalizedThenStable() {
        val once = roundTrip(testdata("golden/noncanonical.md"))
        assertEquals(testdata("golden/noncanonical.expected.md"), once)
        assertEquals(once, roundTrip(once))
    }

    @Test
    fun unknownFieldsSectionsAndFreeTextSurvive() {
        val doc = ItemFormat.parse(testdata("golden/full.md"))
        assertEquals(YScalar("true", str = true), doc.fields["x-custom"], "a quoted 'true' must stay a string")
        assertEquals(YScalar("true", str = false), doc.fields["parallel"], "an unquoted true stays a boolean")
        assertEquals("An unknown section survives.", doc.section("custom-section"))
        assertTrue(doc.bodyText().contains("Free text the user wrote above the sections is kept."))
        doc.setSection("plan", "1. do it")
        val out = ItemFormat.write(doc)
        assertTrue(out.contains("x-nested:\n  inner: {a: 1}\n"))
        assertTrue(out.contains("<!-- issuno:custom-section -->\nAn unknown section survives.\n<!-- /issuno:custom-section -->"))
        // plan sorts between ac and notes in canonical order, inserted after the last earlier section
        assertTrue(out.indexOf("issuno:plan") > out.indexOf("issuno:ac") && out.indexOf("issuno:plan") < out.indexOf("issuno:notes"))
    }

    @Test
    fun summaryReadsTypedFields() {
        val s = ItemFormat.parse(testdata("golden/full.md")).summary("items/x.md", false)
        assertEquals(listOf(Dep("blocks", "is-77d0"), Dep("conflicts-with", "is-c41e")), s.deps)
        assertEquals("2026-12-13T12:00:00Z", s.leaseUntil)
        assertEquals(listOf("agent:claude", "alice"), s.assignees)
        val nc = ItemFormat.parse(testdata("golden/noncanonical.md")).summary("items/y.md", false)
        assertEquals(listOf(Dep("blocks", "is-a1b2")), nc.deps, "Backlog-style blocks shorthand")
    }

    @Test
    fun acceptanceParsing() {
        val ac = ItemFormat.parse(testdata("golden/full.md")).acceptance()
        assertEquals(listOf(AcItem(1, true, "Email and password fields"), AcItem(2, false, "Error on wrong password")), ac)
    }

    @Test
    fun scalarsThatWouldChangeMeaningAreQuoted() {
        val doc = ItemDoc(emptyMap(), emptyList())
        for (t in listOf("yes", "123", "null", "a: b", "#x", "- x", " pad", "tab\there", "line\nbreak", "", "x #y")) {
            doc.setStr("title", t)
            doc.setStr("id", "is-1")
            val back = ItemFormat.parse(ItemFormat.write(doc))
            assertEquals(t.ifEmpty { null }, back.str("title"), "title '$t' did not survive")
        }
    }

    @Test
    fun crlfAndBomAreNormalized() {
        val text = "﻿---\r\nid: is-1\r\ntitle: T\r\n---\r\nbody\r\n"
        assertEquals("---\nid: is-1\ntitle: T\n---\nbody\n", roundTrip(text))
    }

    @Test
    fun malformedFilesAreRejectedWithACode() {
        assertEquals("FRONTMATTER_MISSING", assertFailsWith<IssunoException> { ItemFormat.parse("no frontmatter") }.code)
        assertEquals("FRONTMATTER_UNCLOSED", assertFailsWith<IssunoException> { ItemFormat.parse("---\nid: x\n") }.code)
        assertEquals("YAML_INVALID", assertFailsWith<IssunoException> { ItemFormat.parse("---\nid: [unclosed\n---\n") }.code)
        assertEquals("YAML_INVALID", assertFailsWith<IssunoException> { ItemFormat.parse("---\na: &x 1\nb: *x\n---\n") }.code, "aliases are forbidden")
        assertEquals("FILE_TOO_LARGE", assertFailsWith<IssunoException> { ItemFormat.parse("---\n" + "x".repeat(ItemFormat.MAX_FILE_BYTES)) }.code)
    }

    @Test
    fun configRoundTripAndValidation() {
        val c = Config(1, "demo", "is", IdMode.HASH, 0, "backlog", Config.DEFAULT_STATUSES)
        assertEquals(c, ConfigFormat.parse(ConfigFormat.write(c)))
        val bad = ConfigFormat.write(c).replace("category: done", "category: finished")
        assertEquals("CONFIG_INVALID", assertFailsWith<IssunoException> { ConfigFormat.parse(bad) }.code)
    }

    @Test
    fun inlineClosingMarkerInsideSectionTextIsKept() {
        val doc = ItemDoc(emptyMap(), emptyList())
        doc.setSection("description", "hello <!-- /issuno:description --> world")
        val text = ItemFormat.write(doc)
        val back = ItemFormat.parse(text)
        assertEquals("hello <!-- /issuno:description --> world", back.section("description"))
        back.setSection("description", back.section("description") + "\nmore")
        val again = ItemFormat.parse(ItemFormat.write(back))
        assertEquals("hello <!-- /issuno:description --> world\nmore", again.section("description"))
        assertEquals(
            ItemFormat.write(back),
            ItemFormat.write(again),
            "a later edit must not move text out of the section",
        )
    }

    @Test
    fun sectionTextWithAClosingMarkerLineIsRejected() {
        val doc = ItemDoc(emptyMap(), emptyList())
        val e = assertFailsWith<IssunoException> {
            doc.setSection("notes", "a\n<!-- /issuno:notes -->\nb")
        }
        assertEquals("SECTION_MARKER", e.code)
        doc.setSection("notes", "a\n  <!-- /issuno:notes -->\nb")
        val notes = ItemFormat.parse(ItemFormat.write(doc)).section("notes")
        assertEquals("a\n  <!-- /issuno:notes -->\nb", notes, "an indented marker is text")
    }

    @Test
    fun deeplyNestedFlowYamlIsRejectedInsteadOfCrashing() {
        fun nested(n: Int): String =
            "---\nid: is-1\ntitle: T\nx: " + "{a: ".repeat(n) + "1" + "}".repeat(n) + "\n---\n"
        val over = assertFailsWith<IssunoException> { ItemFormat.parse(nested(101)) }
        assertEquals("YAML_TOO_DEEP", over.code)
        val deep = assertFailsWith<IssunoException> { ItemFormat.parse(nested(20000)) }
        assertEquals("YAML_TOO_DEEP", deep.code)
        val seq = assertFailsWith<IssunoException> {
            ItemFormat.parse("---\nx: " + "[".repeat(20000) + "\n---\n")
        }
        assertEquals("YAML_TOO_DEEP", seq.code)
        ItemFormat.parse(nested(100))
        val brackets = "[".repeat(300)
        val literal = "---\nid: is-1\nx-a: \"$brackets\"\nx-b: |\n  $brackets\n\n  $brackets\n" +
            "x-c:\n  - |\n    $brackets\n# $brackets\n---\n"
        val parsed = ItemFormat.parse(literal).str("id")
        assertEquals(
            "is-1",
            parsed,
            "brackets in quoted text, block scalars and comments do not count",
        )
    }
}
