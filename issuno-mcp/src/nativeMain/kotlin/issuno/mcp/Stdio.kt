package issuno.mcp

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.DirectLoggerFactory
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import issuno.core.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import platform.posix.fflush
import platform.posix.fprintf
import platform.posix.fputs
import platform.posix.stderr
import platform.posix.stdout

/**
 * `issuno mcp --transport stdio`: serves until stdin ends. stdout carries only protocol messages
 * (SPEC 4.20); diagnostics, including the SDK's own logging, go to stderr.
 */
fun serveStdio(mcp: IssunoMcp) {
    runBlocking {
        val transport = LineTransport(
            readLine = { readlnOrNull() },
            writeLine = { line -> fputs(line + "\n", stdout); fflush(stdout) },
            readDispatcher = Dispatchers.IO,
            observe = mcp::observe,
            prepare = mcp::admitRoots,
            reject = ::logError,
        )
        mcp.serve(transport)
    }
}

/**
 * kotlin-logging, which the SDK uses, writes to stdout on native: a startup line when the first logger is
 * created, warnings about its own configuration, and every message below ERROR. Any of them would corrupt
 * the protocol. This must run before any SDK class creates a logger ([IssunoMcp] calls it first): it
 * silences the startup line, selects the direct factory on every OS (macOS defaults to os_log, which
 * ignores the settings below) and routes messages to stderr at WARN, or at the level in `ISSUNO_LOG`
 * (error, warn, info, debug, trace). Idempotent.
 */
fun quietSdkLogging() {
    KotlinLoggingConfiguration.logStartupMessage = false
    KotlinLoggingConfiguration.loggerFactory = DirectLoggerFactory
    KotlinLoggingConfiguration.direct.logLevel = when (Platform.env("ISSUNO_LOG")?.lowercase()) {
        "error" -> Level.ERROR
        "info" -> Level.INFO
        "debug" -> Level.DEBUG
        "trace" -> Level.TRACE
        else -> Level.WARN
    }
    KotlinLoggingConfiguration.direct.appender = object : Appender {
        override fun log(loggingEvent: KLoggingEvent) {
            val cause = loggingEvent.cause?.let { ": ${it.message}" } ?: ""
            logError("${loggingEvent.level.name.lowercase()}: ${loggingEvent.loggerName}: ${loggingEvent.message}$cause")
        }
    }
}

private fun logError(line: String) {
    fprintf(stderr, "%s\n", "issuno mcp: $line")
}
