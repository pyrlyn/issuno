package issuno.core

import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random

object Ids {
    /** Lowercase ASCII ids (SPEC 4.18): `prefix-hash`, `prefix-n`, and subtasks `parent.n`. */
    private val idRe = Regex("^[a-z][a-z0-9]{0,9}-[a-z0-9]{1,16}(\\.[0-9]{1,6})*$")
    private const val MIN_LEN = 3
    private const val MAX_LEN = 8

    fun valid(id: String): Boolean = idRe.matches(id)

    /**
     * Adaptive hash id: the shortest base36 length (3-8) at which a new id collides with an existing one
     * with probability under 1/1000; on an actual collision retry with fresh salt, then grow the length.
     */
    fun hashId(prefix: String, title: String, time: String, client: String, existing: Set<String>, random: Random = Random.Default): String {
        var len = MIN_LEN
        while (len < MAX_LEN && existing.size.toDouble() / pow36(len) >= 0.001) len++
        while (true) {
            repeat(8) {
                val salt = random.nextLong().toString(16)
                val digest = "$title\u0000$time\u0000$client\u0000$salt".encodeUtf8().sha256()
                var v = 0UL
                for (i in 0 until 8) v = (v shl 8) or (digest[i].toUByte().toULong())
                val id = "$prefix-" + v.toString(36).padStart(MAX_LEN, '0').takeLast(len)
                if (id !in existing) return id
            }
            if (len == MAX_LEN) conflict("ID_EXHAUSTED", "could not issue a unique id after repeated collisions")
            len++
        }
    }

    fun counterId(prefix: String, existing: Set<String>, zeroPad: Int): String {
        val n = existing.mapNotNull { id ->
            id.takeIf { it.startsWith("$prefix-") && !it.contains('.') }?.substringAfter('-')?.toIntOrNull()
        }.maxOrNull() ?: 0
        return "$prefix-" + (n + 1).toString().padStart(zeroPad, '0')
    }

    fun subtaskId(parent: String, existing: Set<String>): String {
        val n = existing.mapNotNull { id ->
            id.takeIf { it.startsWith("$parent.") }?.removePrefix("$parent.")?.takeIf { s -> s.all(Char::isDigit) && s.isNotEmpty() }?.toIntOrNull()
        }.maxOrNull() ?: 0
        return "$parent.${n + 1}"
    }

    private fun pow36(n: Int): Double {
        var r = 1.0
        repeat(n) { r *= 36 }
        return r
    }

    /** `<id> - <Title>.md`, portable across macOS, Linux and Windows file systems (SPEC 4.15). */
    fun fileName(id: String, title: String): String {
        val clean = buildString {
            for (c in title) append(if (c < ' ' || c in "<>:\"/\\|?*\u007f") ' ' else c)
        }.replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ')
        val capped = clean.codePointsTake(64).trimEnd('.', ' ')
        return if (capped.isEmpty()) "$id.md" else "$id - $capped.md"
    }

    private fun String.codePointsTake(n: Int): String {
        var count = 0
        var i = 0
        while (i < length && count < n) {
            i += if (this[i].isHighSurrogate() && i + 1 < length) 2 else 1
            count++
        }
        return substring(0, i)
    }
}
