package io.github.matheusghenriques.thedoor.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-app re-pause timer. Contract: only foreground time counts, away time
 * pauses the clock, and "due" happens exactly at the configured window.
 */
class ReAskTimerTest {

    private val window = 5 * 60 * 1_000L // 5 min

    @Test
    fun accumulatesOnlyWhileForeground() {
        val t1 = tickReAskTimer(
            accumulatedMs = 0L, lastTickAt = 0L, now = 60_000L,
            isForeground = true, dueAfterMs = window
        )
        assertEquals(60_000L, t1.accumulatedMs)
        assertFalse(t1.due)
    }

    @Test
    fun awayTimePausesTheClock() {
        val t1 = tickReAskTimer(
            accumulatedMs = 30_000L, lastTickAt = 0L, now = 600_000L,
            isForeground = false, dueAfterMs = window
        )
        // 10 minutes away: nothing accumulated, and the clock did not burn down.
        assertEquals(30_000L, t1.accumulatedMs)
        assertFalse(t1.due)
        assertEquals(600_000L, t1.lastTickAt)
    }

    @Test
    fun steppingBackInResumesFromWhereItStopped() {
        var acc = 0L
        var last = 0L
        // 2 minutes in the app.
        tickReAskTimer(acc, last, 120_000L, true, window).also {
            acc = it.accumulatedMs; last = it.lastTickAt
        }
        // Away for 30 minutes (three polls of 10 min): nothing accumulates.
        repeat(3) { i ->
            tickReAskTimer(acc, last, 120_000L + 600_000L * (i + 1), false, window).also {
                acc = it.accumulatedMs; last = it.lastTickAt
            }
        }
        // Back in the app for 3 more minutes -> 5 min of in-app time in total.
        val back = tickReAskTimer(acc, last, 120_000L + 1_800_000L + 180_000L, true, window)
        assertEquals(window, back.accumulatedMs)
        assertTrue(back.due)
    }

    @Test
    fun dueHappensExactlyAtTheWindow() {
        val justBefore = tickReAskTimer(
            accumulatedMs = window - 2_000L, lastTickAt = 0L, now = 1_000L,
            isForeground = true, dueAfterMs = window
        )
        assertFalse(justBefore.due)

        val exactly = tickReAskTimer(
            accumulatedMs = window - 1_000L, lastTickAt = 0L, now = 1_000L,
            isForeground = true, dueAfterMs = window
        )
        assertTrue(exactly.due)
    }

    @Test
    fun aSessionOnScreenPausesTheTimer() {
        // The service reports isForeground = false while the pause activity
        // covers the app: time inside the pause is not app usage.
        val tick = tickReAskTimer(
            accumulatedMs = 240_000L, lastTickAt = 0L, now = 240_000L,
            isForeground = false, dueAfterMs = window
        )
        assertEquals(240_000L, tick.accumulatedMs)
        assertFalse(tick.due)
    }

    @Test
    fun repeatedForegroundTicksAccumulate() {
        var acc = 0L
        var last = 0L
        repeat(10) { i ->
            val tick = tickReAskTimer(acc, last, (i + 1) * 30_000L, true, window)
            acc = tick.accumulatedMs
            last = tick.lastTickAt
        }
        assertEquals(300_000L, acc)
        // One more second in-app crosses the 5 min window exactly.
        assertTrue(tickReAskTimer(acc, last, 300_000L + 2_000L, true, window).due)
    }

    @Test
    fun clockNeverGoesBackwards() {
        // A stale tick (now < lastTickAt) must not produce negative time.
        val tick = tickReAskTimer(
            accumulatedMs = 10_000L, lastTickAt = 90_000L, now = 90_000L,
            isForeground = true, dueAfterMs = window
        )
        assertEquals(10_000L, tick.accumulatedMs)
    }
}