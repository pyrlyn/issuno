package issuno.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.PrintMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.findOrSetObject
import com.github.ajalt.clikt.core.parse
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import issuno.core.Exit
import issuno.core.IssunoException
import issuno.core.JsonOut
import issuno.core.Platform
import issuno.core.Sqlite
import issuno.core.Timings
import issuno.core.Workspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.system.exitProcess
import kotlin.time.Instant

/** Shared per-invocation state: output mode and the workspace, opened lazily. */
class State(
    val fs: FileSystem,
    val cwd: Path,
    private val clock: () -> Instant = Platform::now,
    private val actor: () -> String = Platform::actor,
) {
    var json = false
    var plain = false
    var quiet = false
    var root: String? = null
    var timings: Timings = Timings.OFF
    private var ws: Workspace? = null

    fun startDir(): Path = root?.let { r -> if (r.toPath().isAbsolute) r.toPath() else cwd / r } ?: cwd

    fun workspace(): Workspace = ws ?: run {
        val found = Workspace.discover(fs, startDir())
            ?: throw IssunoException(Exit.PRECONDITION, "NOT_INITIALIZED", "no .issuno/ found in ${startDir()} or its parents", "run `issuno init`")
        open(found).also { ws = it }
    }

    fun open(root: Path): Workspace = Workspace(fs, root, clock = clock, actorProvider = actor, timings = timings)

    fun close() { ws?.close() }
}

class Issuno(private val state: State) : CliktCommand(name = "issuno") {
    private val json by option("--json", help = "Machine output with a stable schema (docs/cli.md)").flag()
    private val plain by option("--plain", help = "Plain linear text: no padding, color or borders").flag()
    private val quiet by option("--quiet", "-q", help = "Print nothing on success").flag()
    private val root by option("--root", help = "Project directory (default: search upwards from the current one)")
    private val timings by option("--timings", help = "Print where time went (scan, index, query, render, output) to stderr").flag()

    init {
        versionOption(BuildInfo.VERSION, names = setOf("--version", "-V")) {
            "issuno $it (${kotlin.native.Platform.osFamily.name.lowercase()}-${kotlin.native.Platform.cpuArchitecture.name.lowercase()}, sqlite ${Sqlite.version})"
        }
    }

    override fun help(context: Context) = "Tasks, dependencies and readiness for people and agents, stored as Markdown in .issuno/."

    override fun run() {
        state.json = json
        state.plain = plain
        state.quiet = quiet
        state.root = root
        if (timings) state.timings = Timings(true)
        currentContext.findOrSetObject { state }
    }
}

fun buildCli(state: State): CliktCommand = Issuno(state).subcommands(
    InitCmd(), NewCmd(), EditCmd(), ShowCmd(), ListCmd(), MoveCmd(), CloseCmd(), ReopenCmd(),
    AcCmd().subcommands(AcAddCmd(), AcMarkCmd("check"), AcMarkCmd("uncheck"), AcMarkCmd("rm")),
    CommentCmd(), NoteCmd(),
    SubCmd().subcommands(SubAddCmd()),
    DepCmd().subcommands(DepAddCmd(), DepRmCmd(), DepTreeCmd()),
    ReadyCmd(), BlockedCmd(), NextCmd(), ValidateCmd(), SearchCmd(), GraphCmd(),
    TagCmd().subcommands(TagListCmd()),
    ReindexCmd(), McpCmd(),
    AgentsCmd().subcommands(AgentsInstallCmd()),
)

/** Runs the CLI and returns the exit code; output goes to the given sinks (tests capture them). */
fun runCli(rawArgs: List<String>, state: State, out: (String) -> Unit, err: (String) -> Unit): Int {
    val args = hoistGlobalFlags(rawArgs)
    val jsonMode = "--json" in args.takeWhile { it != "--" }
    val cli = buildCli(state)
    Output.sinks = out to err
    return try {
        cli.parse(args)
        0
    } catch (e: ProgramResult) {
        e.statusCode
    } catch (e: PrintHelpMessage) {
        out(e.context?.command?.getFormattedHelp() ?: cli.getFormattedHelp() ?: "")
        if (e.error) Exit.USAGE.code else 0
    } catch (e: PrintMessage) {
        out(e.message ?: "")
        e.statusCode
    } catch (e: UsageError) {
        val text = cli.getFormattedHelp(e) ?: (e.message ?: "invalid command line")
        if (jsonMode) out(JsonOut.encode(usage(text.lines().last { it.isNotBlank() }.removePrefix("Error: ")))) else err(text)
        Exit.USAGE.code
    } catch (e: CliktError) {
        err("error: ${e.message}")
        if (e.statusCode == 0) 0 else Exit.USAGE.code
    } catch (e: IssunoException) {
        if (jsonMode) out(JsonOut.encode(JsonOut.error(e)))
        else {
            err("error: ${e.message}")
            e.hint?.let { err("hint: $it") }
        }
        e.exit.code
    } catch (e: Throwable) {
        val wrapped = IssunoException(Exit.ERROR, "INTERNAL", e.message ?: e::class.simpleName ?: "internal error", "please report this with `issuno --version`")
        if (jsonMode) out(JsonOut.encode(JsonOut.error(wrapped))) else err("error: internal: ${wrapped.message}")
        Exit.ERROR.code
    } finally {
        state.close()
        if (state.timings.enabled) err(state.timings.report())
    }
}

/**
 * Global flags may appear anywhere before `--` (agents tend to append `--json`); they are moved in front of
 * the subcommand so the root command parses them.
 */
internal fun hoistGlobalFlags(args: List<String>): List<String> {
    val globals = mutableListOf<String>()
    val rest = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        when {
            a == "--" -> { rest += args.subList(i, args.size); break }
            a in setOf("--json", "--plain", "--quiet", "-q", "--timings") -> globals += a
            a == "--root" && i + 1 < args.size -> { globals += a; globals += args[i + 1]; i++ }
            a.startsWith("--root=") -> globals += a
            else -> rest += a
        }
        i++
    }
    return globals + rest
}

private fun usage(msg: String): JsonObject = buildJsonObject {
    put("schema", "issuno.error/1")
    putJsonObject("error") {
        put("code", "USAGE")
        put("exit", Exit.USAGE.code)
        put("message", msg)
    }
}

fun main(args: Array<String>) {
    val cwd = FileSystem.SYSTEM.canonicalize(".".toPath())
    val code = runCli(args.toList(), State(FileSystem.SYSTEM, cwd), { println(it) }, { platform.posix.fprintf(platform.posix.stderr, "%s\n", it) })
    exitProcess(code)
}

/** Base for subcommands: access to state and output helpers. */
abstract class Cmd(name: String, private val helpText: String) : CliktCommand(name = name) {
    protected val state by requireObject<State>()
    override fun help(context: Context) = helpText
    protected val ws: Workspace get() = state.workspace()

    internal fun emit(doc: JsonObject, human: () -> String) {
        when {
            state.json -> {
                val text = state.timings.phase("render") { JsonOut.encode(doc) }
                state.timings.phase("output") { Output.out(text) }
            }
            state.quiet -> {}
            else -> state.timings.phase("render") { human() }.takeIf { it.isNotEmpty() }?.let { text ->
                state.timings.phase("output") { Output.out(text.trimEnd('\n')) }
            }
        }
    }

    protected fun exit(code: Exit): Nothing = throw ProgramResult(code.code)
}

object Output {
    var sinks: Pair<(String) -> Unit, (String) -> Unit> = ({ s: String -> println(s) } to { s: String -> println(s) })
    fun out(s: String) = sinks.first(s)
    fun err(s: String) = sinks.second(s)
}
