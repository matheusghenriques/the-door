package io.github.matheusghenriques.thedoor.recovery

/**
 * One tick of an in-app re-pause timer.
 *
 * @param accumulatedMs in-app time accumulated so far (only foreground time counts)
 * @param lastTickAt clock stamp of the previous tick, whatever the app state was
 * @param due true when the accumulated in-app time reached the configured window
 */
data class ReAskTick(
    val accumulatedMs: Long,
    val lastTickAt: Long,
    val due: Boolean
)

/**
 * Advances a re-pause timer by one poll.
 *
 * The timer measures CONTINUOUS IN-APP USE: it only accumulates while the app is
 * in the foreground (and no session is on screen — the caller passes
 * `isForeground = false` while the pause activity covers the app). Stepping out
 * of the app PAUSES the accumulation, it never burns the window down, and
 * stepping back in resumes it from where it stopped.
 *
 * Pure and clock-injected: the whole in-app re-pause semantics are JVM-testable
 * without the service.
 */
internal fun tickReAskTimer(
    accumulatedMs: Long,
    lastTickAt: Long,
    now: Long,
    isForeground: Boolean,
    dueAfterMs: Long
): ReAskTick {
    if (!isForeground) {
        // Away from the app (or the pause itself is on screen): the clock stops.
        return ReAskTick(accumulatedMs = accumulatedMs, lastTickAt = now, due = false)
    }
    val total = accumulatedMs + (now - lastTickAt).coerceAtLeast(0L)
    return ReAskTick(
        accumulatedMs = total,
        lastTickAt = now,
        due = total >= dueAfterMs
    )
}