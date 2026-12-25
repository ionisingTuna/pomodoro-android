package dev.mannion.pomodoro

import org.junit.Assert.*
import org.junit.Test

class TimerTest {
    @Test fun startsWithFocusAndRoundsDisplayUp() {
        val t = Timer().start(10)
        assertEquals(1_500_010L, t.deadlineMs)
        assertEquals("25:00", timerText(t.remaining(10)))
        assertEquals("00:01", timerText(t.remaining(1_500_009)))
        assertSame(t, t.complete(1_500_009))
        assertSame(t, t.start(999))
    }

    @Test fun pauseResumeAndResetPreserveExpectedTime() {
        val paused = Timer().start(100).pause(30_100)
        assertFalse(paused.running)
        assertEquals(1L, paused.start(1_000_000).remaining(2_469_999))
        assertEquals(1_500_000L, paused.reset().remaining(99))
        assertEquals(0, paused.reset().total)
    }

    @Test fun fourFocusSessionsEarnLongBreakAndRestartCycle() {
        var t = Timer()
        repeat(4) { index ->
            t = t.start(100).complete(1_500_100)
            assertEquals(index + 1, t.total)
            assertEquals(index + 1, t.cycle)
            assertEquals(if (index == 3) Phase.LONG_BREAK else Phase.SHORT_BREAK, t.phase)
            assertFalse(t.running)
            t = t.start(0).complete(t.pausedMs)
            assertEquals(Phase.FOCUS, t.phase)
            assertEquals(index + 1, t.total)
        }
        assertEquals(0, t.cycle)
    }

    @Test fun elapsedDeadlineOnlyCompletesOnceRegardlessOfDelay() {
        val t = Timer().start(5).complete(99_999_999)
        assertEquals(Phase.SHORT_BREAK, t.phase)
        assertEquals(1, t.total)
        assertSame(t, t.complete(Long.MAX_VALUE))
        assertSame(t, t.pause(0).complete(Long.MAX_VALUE))
    }

    @Test fun appliesCustomDurationsOnlyWhenNotRunning() {
        val custom = Durations(2, 3, 4)
        val running = Timer().start(0)
        assertSame(running, running.configure(custom))
        val t = running.pause(10).configure(custom)
        assertEquals(120_000L, t.pausedMs)
        assertEquals(180_000L, t.start(0).complete(120_000).pausedMs)
        assertEquals(240_000L, custom.millis(Phase.LONG_BREAK))
    }

    @Test fun pauseAtDeadlineCompletesInsteadOfSavingZero() {
        val t = Timer().start(100).pause(1_500_100)
        assertEquals(Phase.SHORT_BREAK, t.phase)
        assertEquals(300_000L, t.pausedMs)
    }
}
