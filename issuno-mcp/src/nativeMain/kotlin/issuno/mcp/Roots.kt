package issuno.mcp

import issuno.core.Exit
import issuno.core.IssunoException
import issuno.core.Platform
import issuno.core.Workspace
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath

/**
 * Finds the project a call works on and keeps every call inside the approved roots (SPEC 4.7, 4.26.5).
 *
 * Order: the call's `projectRoot`, then the client's `roots`, then the start directory ([startDir]: the
 * `--root` flag, else `ISSUNO_ROOT`, else the current directory), searching upwards for `.issuno/`.
 * Approved roots are the client's roots when it sends any, otherwise the project found from [startDir]
 * (or [startDir] itself). Client roots that cannot be used never fall back to the start directory: that
 * would run the call in a project the client did not name. The search upwards stops being valid once it
 * leaves the approved root: a project found above it is refused, so a client cannot reach files outside
 * what it was given.
 */
class Roots(private val fs: FileSystem, private val startDir: Path) {
    private val fallback: Path by lazy { canonical(startDir)?.let { Workspace.discover(fs, it) ?: it } ?: startDir }

    /** The project root for a call; [clientRoots] are the client's root URIs, or null when it has none. */
    fun resolve(projectRoot: String?, clientRoots: List<String>?): Path {
        val client = clientRoots?.takeIf { it.isNotEmpty() }
            ?.map { uri -> uri to parse(uri, null)?.takeIf { it.isAbsolute }?.let(::canonical) }
        val approved = client?.mapNotNull { it.second } ?: listOf(fallback)
        if (client != null && approved.isEmpty()) throw unusable(client.map { it.first })
        val start = when {
            projectRoot != null -> parse(projectRoot, approved.first())
                ?: throw Args.usage("ARGUMENT_INVALID", "projectRoot '$projectRoot' is not a path or file:// URI")
            client != null -> client.first().let { (uri, path) -> path ?: throw unusable(listOf(uri)) }
            else -> startDir
        }
        val dir = canonical(start)
            ?: throw IssunoException(Exit.PRECONDITION, "PROJECT_ROOT_MISSING", "project root $start does not exist", "pass an existing directory as projectRoot")
        val owner = approved.firstOrNull { inside(dir, it) } ?: throw outside(dir, approved)
        val found = Workspace.discover(fs, dir)
            ?: throw IssunoException(Exit.PRECONDITION, "NOT_INITIALIZED", "no .issuno/ found in $dir or its parents", "run `issuno init` in the project")
        if (!inside(found, owner)) throw outside(found, approved)
        return found
    }

    private fun outside(dir: Path, approved: List<Path>) = McpPolicy.denied(
        "ROOT_NOT_APPROVED", "$dir is outside the approved root(s) ${approved.joinToString()}",
        "pass a projectRoot inside an approved root, or add the project to the client's roots",
    )

    private fun unusable(uris: List<String>) = McpPolicy.denied(
        "ROOT_NOT_APPROVED", "the client's root(s) ${uris.joinToString()} cannot be used: not an existing directory given as a file:// URI",
        "correct the client's roots, or pass a projectRoot inside a root that exists",
    )

    private fun canonical(p: Path): Path? = try { fs.canonicalize(p) } catch (e: IOException) { null }

    companion object {
        /** A local path or `file://` URI; relative paths resolve against [base]. Null if it is neither. */
        fun parse(text: String, base: Path?): Path? {
            val t = text.trim()
            if (t.isEmpty()) return null
            val isUri = t.startsWith("file:", ignoreCase = true)
            val raw = if (isUri) {
                var rest = t.substring(5)
                if (rest.startsWith("//")) {
                    rest = rest.substring(2)
                    val slash = rest.indexOf('/')
                    val host = if (slash < 0) rest else rest.substring(0, slash)
                    if (host.isNotEmpty() && !host.equals("localhost", ignoreCase = true)) return null
                    rest = if (slash < 0) "/" else rest.substring(slash)
                }
                val decoded = percentDecode(rest) ?: return null
                // file:///C:/x on Windows is the path C:/x.
                if (Regex("^/[A-Za-z]:").containsMatchIn(decoded)) decoded.substring(1) else decoded
            } else if (Regex("^[A-Za-z][A-Za-z0-9+.-]+://").containsMatchIn(t)) return null else t
            // okio takes a drive letter for a root only before a backslash; "C:/x" would be a relative path.
            val drive = (isUri || Platform.isWindows) && Regex("^[A-Za-z]:/").containsMatchIn(raw)
            val p = (if (drive) raw.replace('/', '\\') else raw).toPath()
            return if (p.isAbsolute || base == null) p else base / p
        }

        fun inside(child: Path, root: Path): Boolean {
            fun norm(s: String) = if (Platform.isWindows) s.lowercase() else s
            if (norm(child.root?.toString() ?: "") != norm(root.root?.toString() ?: "")) return false
            val c = child.segments
            val r = root.segments
            return c.size >= r.size && r.indices.all { norm(c[it]) == norm(r[it]) }
        }

        private fun percentDecode(s: String): String? {
            if ('%' !in s) return s
            // Work on UTF-8 bytes: '%' and hex digits are ASCII, so escapes never split a character.
            val src = s.encodeToByteArray()
            val out = ArrayList<Byte>(src.size)
            var i = 0
            while (i < src.size) {
                if (src[i] == '%'.code.toByte()) {
                    if (i + 2 >= src.size) return null
                    // Exactly two hex digits (RFC 3986 pct-encoded); toIntOrNull alone would also take "+f" or "-1".
                    val hi = hexValue(src[i + 1]) ?: return null
                    val lo = hexValue(src[i + 2]) ?: return null
                    out += (hi * 16 + lo).toByte()
                    i += 3
                } else out += src[i++]
            }
            return out.toByteArray().decodeToString()
        }

        private fun hexValue(b: Byte): Int? = when (val c = (b.toInt() and 0xFF).toChar()) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> null
        }
    }
}
