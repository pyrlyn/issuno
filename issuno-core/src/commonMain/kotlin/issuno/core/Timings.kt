package issuno.core

import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Wall time per phase for `--timings` (SPEC 4.20), which also feeds the budgets in 4.15. Phases that run
 * more than once add up. Disabled instances cost one branch per phase.
 */
class Timings(val enabled: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private val phases = LinkedHashMap<String, Duration>()

    inline fun <T> phase(name: String, block: () -> T): T {
        if (!enabled) return block()
        val mark = TimeSource.Monotonic.markNow()
        try {
            return block()
        } finally {
            add(name, mark.elapsedNow())
        }
    }

    fun add(name: String, d: Duration) {
        phases[name] = (phases[name] ?: Duration.ZERO) + d
    }

    /** One line: each phase, then `other` (time outside every phase, such as argument parsing) and the total. */
    fun report(): String {
        val total = start.elapsedNow()
        val other = total - phases.values.fold(Duration.ZERO) { a, b -> a + b }
        fun ms(d: Duration) = (d.inWholeMicroseconds / 100).let { "${it / 10}.${it % 10} ms" }
        return "timings: " + (phases.map { (k, v) -> "$k ${ms(v)}" } + "other ${ms(other)}" + "total ${ms(total)}").joinToString(", ")
    }

    companion object {
        val OFF = Timings(false)
    }
}
