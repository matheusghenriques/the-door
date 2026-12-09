package io.github.matheusghenriques.thedoor.recovery

/**
 * The four steps of a "Pause & Choose" session, in order: [Pause], [Notice],
 * [Reflect], [Choice].
 *
 * [Choice] is terminal — the user either continues into the target app or goes
 * home — and the session ends either way.
 */
enum class UrgePhase { Pause, Notice, Reflect, Choice }

/**
 * How a session ended.
 *
 * Outcomes are DATA only: no outcome ever changes app blocking, limits,
 * schedules or any other protection. There is no punishment path.
 */
enum class UrgeOutcome {
    /** The user chose to continue into the target app. */
    Continue,

    /** The user chose to go to Home instead of entering the app. */
    GoHome,

    /** The session died without a normal ending (back press, swipe away, crash). */
    Aborted
}

/**
 * One "Pause & Choose" session.
 *
 * @param id Session identifier, assigned by the launcher (see
 *   [UrgeSessionCoordinator.beginLaunch]) and stable for the whole session.
 * @param targetPackage The app the user was about to open. Always present:
 *   sessions exist only for designated apps, never for The Door itself.
 @param totalSeconds Session length in SECONDS supplied by the user
 *   ([MIN_TOTAL_SECONDS]..[MAX_TOTAL_SECONDS]); split across the four phases.
 * @param phase Current phase, always one of [UrgeProtocol.phaseOrder].
 * @param sessionStartedAt [clock][UrgeProtocol]-stamped start of the session;
 *   the absolute session cap is measured from here.
 * @param phaseStartedAt [clock][UrgeProtocol]-stamped start of [phase];
 *   reset by every phase change ([UrgeProtocol.advance]) and shifted by
 *   [UrgeProtocol.extend] when it extends a phase whose timer has lapsed.
 * @param extensionsUsed How many [30 s][UrgeProtocol.EXTENSION_MS] extensions
 *   the user added to the CURRENT phase; reset when the phase changes, so an
 *   extension never stretches a phase the user already left.
 */
data class UrgeSession(
    val id: Long,
    val targetPackage: String,
    val totalSeconds: Int,
    val phase: UrgePhase,
    val sessionStartedAt: Long,
    val phaseStartedAt: Long,
    val extensionsUsed: Int = 0
)

/**
 * Pure session state machine for "Pause & Choose" (Pausa e escolha).
 *
 * All timing goes through [now], so the whole lifecycle is unit-testable on the
 * JVM. Nothing here touches Android, persistence or blocking: a failed or
 * abandoned session never releases access to the target app.
 *
 * The state machine itself stays permissive: [advance] and [extend] exist so
 * the lifecycle is fully expressible and testable. What gates the user is the
 * session UI, which only exposes [advance] once the phase timer has run out —
 * this class never decides what the screen allows.
 * - The only hard limit here is [ABSOLUTE_MAX_MS] of session wall-clock,
 *   measured from [UrgeSession.sessionStartedAt], which merely stops further
 *   extensions.
 *
 * The state machine is immutable: every operation returns a (possibly
 * unchanged) copy, so callers can hand the session around safely.
 */
class UrgeProtocol(private val now: () -> Long) {

    /** Starts a session in [UrgePhase.Pause], stamped with the injected clock. */
    fun startSession(id: Long, targetPackage: String, totalSeconds: Int): UrgeSession {
        val t = now()
        return UrgeSession(
            id = id,
            targetPackage = targetPackage,
            totalSeconds = totalSeconds,
            phase = UrgePhase.Pause,
            sessionStartedAt = t,
            phaseStartedAt = t,
            extensionsUsed = 0
        )
    }

    /**
     * Length of each phase: the total split four ways, clamped to zero.
     * Pure: reads no clock state.
     */
    fun phaseDurationMs(session: UrgeSession): Long {
        val seconds = session.totalSeconds.coerceAtLeast(0).toLong()
        return ((seconds * SECOND_MS) / PHASE_COUNT).coerceAtLeast(0L)
    }

    /**
     * When the current phase ends, counting [UrgeSession.extensionsUsed]
     * extensions of [EXTENSION_MS] each.
     *
     * Never reports a deadline past [session cap][ABSOLUTE_MAX_MS]: the cap is a
     * hard wall on session length, the phase deadline is a guide inside it.
     * Pure: reads no clock state.
     */
    fun phaseDeadlineMs(session: UrgeSession): Long {
        val cap = session.sessionStartedAt + ABSOLUTE_MAX_MS
        val deadline = session.phaseStartedAt +
                phaseDurationMs(session) +
                session.extensionsUsed * EXTENSION_MS
        return if (deadline > cap) cap else deadline
    }

    /**
     * Time left in the current phase, floored at zero. Every phase — Choice
     * included — is timed: the session UI gates its buttons on this value, so
     * the pause is always fully served before any choice is offered.
     */
    fun remainingPhaseMs(session: UrgeSession): Long =
        (phaseDeadlineMs(session) - now()).coerceAtLeast(0L)

    /**
     * Moves to the next phase, restamping [UrgeSession.phaseStartedAt] and
     * clearing the extensions granted to the phase being left.
     *
     * Always allowed — the timer is a guide, never a gate: the user may advance
     * long before the phase deadline. [UrgePhase.Choice] is terminal, so
     * advancing from it returns the session unchanged.
     */
    fun advance(session: UrgeSession): UrgeSession {
        if (session.phase == UrgePhase.Choice) return session
        val next = phaseOrder.getOrNull(phaseOrder.indexOf(session.phase) + 1) ?: return session
        return session.copy(phase = next, phaseStartedAt = now(), extensionsUsed = 0)
    }

    /**
     * Adds [EXTENSION_MS] to the current phase and counts the extension.
     *
     * A phase timer is a guide, never a gate: a lapsed phase simply keeps
     * running, so an extension is added to whatever time is left — to the phase
     * deadline while it is still ahead, to `now()` once it has lapsed, which is
     * what makes the "+30s" control always hand the user 30 more seconds.
     *
     * A no-op once the session reaches [ABSOLUTE_MAX_MS] (age measured from
     * [UrgeSession.sessionStartedAt]): the absolute cap is enforced here so no
     * amount of extending can stretch a session past it. See also
     * [phaseDeadlineMs], which never reports a deadline past the cap.
     */
    fun extend(session: UrgeSession): UrgeSession {
        val t = now()
        if (t - session.sessionStartedAt >= ABSOLUTE_MAX_MS) return session
        val extensions = session.extensionsUsed + 1
        val newDeadline = maxOf(phaseDeadlineMs(session), t) + EXTENSION_MS
        val phaseStartedAt = newDeadline - phaseDurationMs(session) - extensions * EXTENSION_MS
        return session.copy(phaseStartedAt = phaseStartedAt, extensionsUsed = extensions)
    }

    companion object {
        /** One minute in milliseconds. */
        const val SECOND_MS = 1_000L

        /** Extra time granted to the current phase by [extend]. */
        const val EXTENSION_MS = 30_000L

        /** Hard wall-clock cap for a whole session (8 minutes). */
        const val ABSOLUTE_MAX_MS = 8L * 60 * 1000

        /** Session length the caller offers by default. */
        const val DEFAULT_TOTAL_SECONDS = 60

        /** Session length range offered to the user. */
        const val MIN_TOTAL_SECONDS = 30
        const val MAX_TOTAL_SECONDS = 300

        /** Number of phases the session is split across. */
        const val PHASE_COUNT = 4L

        /** Canonical phase order: Pause, Notice, Reflect, Choice. */
        val phaseOrder = UrgePhase.entries
    }
}