package issuno.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalForeignApi::class)
object Platform {
    fun env(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }

    /** Logical "now" for timestamps; `ISSUNO_NOW` (RFC 3339) fixes it for tests (SPEC 4.22). */
    fun now(): Instant {
        val fixed = env("ISSUNO_NOW") ?: return truncate(Clock.System.now())
        return Graph.parseTime(fixed) ?: invalid("ENV_INVALID", "ISSUNO_NOW '$fixed' is not an RFC 3339 timestamp")
    }

    /** Real wall clock, for comparing with file modification times. */
    fun wallMillis(): Long = Clock.System.now().toEpochMilliseconds()

    private fun truncate(i: Instant) = Instant.fromEpochSeconds(i.epochSeconds)

    /** Actor of a change (SPEC 4.18): `ISSUNO_ACTOR`, then `git config user.name`, then the OS user. */
    fun actor(): String = env("ISSUNO_ACTOR")
        ?: run("git config user.name")?.trim()?.takeIf { it.isNotEmpty() }
        ?: env("USER") ?: env("USERNAME") ?: "unknown"

    /** Runs a fixed command line with no user input in it and returns stdout, or null on failure. */
    private fun run(cmd: String): String? = commandOutput("$cmd ${if (isWindows) "2>NUL" else "2>/dev/null"}")

    val isWindows: Boolean = kotlin.native.Platform.osFamily == kotlin.native.OsFamily.WINDOWS
}

/** stdout of a shell command line, or null when it cannot run or exits non-zero. */
internal expect fun commandOutput(cmd: String): String?

/** Atomically create an empty lock file; return false only when it is already held. */
internal expect fun tryCreateLock(fs: okio.FileSystem, path: okio.Path): Boolean

/** Atomically publish a fully written temporary file. */
internal expect fun atomicReplace(fs: okio.FileSystem, source: okio.Path, target: okio.Path)

/** Non-system file systems are used by tests and wrappers; preserve their abstraction. */
internal fun tryCreateWrappedLock(fs: okio.FileSystem, path: okio.Path): Boolean = try {
    fs.sink(path, mustCreate = true).close()
    true
} catch (e: okio.IOException) {
    if (runCatching { fs.exists(path) }.getOrDefault(false)) false else throw e
}

fun Instant.rfc3339(): String = Instant.fromEpochSeconds(epochSeconds).toString()
