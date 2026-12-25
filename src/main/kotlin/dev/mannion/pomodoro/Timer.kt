package dev.mannion.pomodoro

internal enum class Phase(val title: String) {
    FOCUS("Focus"), SHORT_BREAK("Short break"), LONG_BREAK("Long break")
}

internal data class Durations(val focus: Int = 25, val short: Int = 5, val long: Int = 15) {
    init { require(listOf(focus, short, long).all { it in 1..120 }) }

    fun millis(phase: Phase): Long = 60_000L * when (phase) {
        Phase.FOCUS -> focus
        Phase.SHORT_BREAK -> short
        Phase.LONG_BREAK -> long
    }
}

internal data class Timer(
    val phase: Phase = Phase.FOCUS,
    val total: Int = 0,
    val cycle: Int = 0,
    val durations: Durations = Durations(),
    val pausedMs: Long = durations.millis(phase),
    val deadlineMs: Long? = null,
) {
    val running get() = deadlineMs != null
    fun remaining(now: Long): Long = deadlineMs?.let { (it - now).coerceAtLeast(0) } ?: pausedMs
    fun start(now: Long) = if (running) this else copy(deadlineMs = now + pausedMs)
    fun pause(now: Long): Timer = when {
        !running -> this
        remaining(now) == 0L -> complete(now)
        else -> copy(pausedMs = remaining(now), deadlineMs = null)
    }
    fun reset() = copy(pausedMs = durations.millis(phase), deadlineMs = null)
    fun configure(next: Durations) = if (running) this else copy(durations = next).reset()

    // Phases wait for a manual start. Leaving the timer unattended never earns focus sessions.
    fun complete(now: Long): Timer {
        if (!running || remaining(now) != 0L) return this
        val nextCycle = when (phase) {
            Phase.FOCUS -> cycle + 1
            Phase.LONG_BREAK -> 0
            Phase.SHORT_BREAK -> cycle
        }
        val nextPhase = when {
            phase != Phase.FOCUS -> Phase.FOCUS
            nextCycle == 4 -> Phase.LONG_BREAK
            else -> Phase.SHORT_BREAK
        }
        return copy(
            phase = nextPhase,
            total = if (phase == Phase.FOCUS) total + 1 else total,
            cycle = nextCycle,
            pausedMs = durations.millis(nextPhase),
            deadlineMs = null,
        )
    }
}

internal fun secondsLeft(ms: Long): Long = (ms + 999) / 1_000
internal fun timerText(ms: Long): String {
    val seconds = secondsLeft(ms)
    return "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
}
