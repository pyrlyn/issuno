package issuno.core

/** Process exit codes shared by the CLI, MCP and REST (SPEC 4.19). */
enum class Exit(val code: Int) {
    OK(0),
    ERROR(1),
    NOTHING(2),
    INVALID(3),
    NOT_FOUND(4),
    CONFLICT(5),
    PRECONDITION(6),
    REMOTE(7),
    DENIED(8),
    USAGE(64),
}

/**
 * A classified failure. [code] is the stable machine string (for example `ITEM_NOT_FOUND`),
 * [message] says what failed and on which id or path, [hint] says what to try next.
 */
class IssunoException(
    val exit: Exit,
    val code: String,
    override val message: String,
    val hint: String? = null,
    val details: Map<String, String> = emptyMap(),
) : RuntimeException(message)

internal fun invalid(code: String, message: String, hint: String? = null): Nothing =
    throw IssunoException(Exit.INVALID, code, message, hint)

internal fun notFound(code: String, message: String, hint: String? = null): Nothing =
    throw IssunoException(Exit.NOT_FOUND, code, message, hint)

internal fun conflict(code: String, message: String, hint: String? = null, details: Map<String, String> = emptyMap()): Nothing =
    throw IssunoException(Exit.CONFLICT, code, message, hint, details)

internal fun precondition(code: String, message: String, hint: String? = null): Nothing =
    throw IssunoException(Exit.PRECONDITION, code, message, hint)
