package io.github.matheusghenriques.thedoor.recovery

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-scoped bridge between the two owners of a "Pause & Choose" session:
 * the accessibility service (which starts it) and `UrgeProtocolActivity` (which
 * runs it).
 *
 * Launch lifecycle:
 * ```
 * beginLaunch -> pendingLaunch = id          (in flight, not yet visible)
 *   acknowledge(id) -> activeSession = session, pendingLaunch = null
 *   failLaunch(id)  -> pendingLaunch = null, no session (fallback runs)
 * ```
 * Every event carries the id it belongs to, so a stale event (an activity that
 * was replaced, a timeout that fired after a real acknowledgement) can never
 * touch the wrong session. Only the matching id is ever acted on.
 *
 * Thread-safe: the service thread and the activity main thread may call any
 * combination of these at any time.
 */
/**
 * How an in-flight session ended, as observed by the launcher (the service).
 * The OUTCOME matters, not just the fact: only [UrgeOutcome.Continue] releases
 * the app for a while; any other ending must leave the target fully armed.
 */
data class SessionEnd(
    val id: Long,
    val targetPackage: String,
    val outcome: UrgeOutcome
)

object UrgeSessionCoordinator {

    private val lock = Any()
    private val idGenerator = AtomicLong(0)

    /** Target of the launch currently awaiting acknowledgement (single pending launch). */
    private var pendingTarget: String = ""

    private val _activeSession = MutableStateFlow<UrgeSession?>(null)
    private val _pendingLaunch = MutableStateFlow<Long?>(null)
    private val _sessionEnded = MutableSharedFlow<SessionEnd>(extraBufferCapacity = 8)

    /** The acknowledged session currently on screen, or null. */
    val activeSession: StateFlow<UrgeSession?> = _activeSession.asStateFlow()

    /** Launch id awaiting acknowledgement (between [beginLaunch] and its end), or null. */
    val pendingLaunch: StateFlow<Long?> = _pendingLaunch.asStateFlow()

    /**
     * Every session end, for the launcher: it must arm the target again on
     * anything but a [UrgeOutcome.Continue] (leaving, back press, giving up),
     * so a session that ends without releasing the app cannot be bypassed.
     */
    val sessionEnded: SharedFlow<SessionEnd> = _sessionEnded.asSharedFlow()

    /** True while a session is running; the caller's own "don't stack sessions" check. */
    val isSessionActive: Boolean get() = synchronized(lock) { _activeSession.value != null }

    /**
     * Clock used for the session timestamps this coordinator writes into
     * [UrgeSession.sessionStartedAt] and [UrgeSession.phaseStartedAt].
     *
     * Deterministic injection point for unit tests. The session UI must derive
     * every "time left" value from this same clock — for example by building its
     * `UrgeProtocol` with `{ UrgeSessionCoordinator.clock() }` — so the phase
     * deadlines it renders line up with the timestamps stored here.
     *
     * Wall-clock is the production default because it is available on both the
     * device and the JVM; session timestamps only feed user-facing guides
     * (countdowns, the absolute session cap) and never a protection decision.
     */
    var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * Creates a pending launch and returns its unique id, or null when a session
     * is already active or another launch is still awaiting acknowledgement
     * (one session at a time, always).
     */
    fun beginLaunch(targetPackage: String): Long? = synchronized(lock) {
        if (_activeSession.value != null || _pendingLaunch.value != null) return null
        val id = idGenerator.incrementAndGet()
        pendingTarget = targetPackage
        _pendingLaunch.value = id
        id
    }

    /**
     * The activity became visible: turns the pending launch into the active
     * session. True when this [launchId] was the pending one and no session was
     * running; false for any other (stale, wrong, already used) id, in which
     * case nothing changes and the caller should fall back.
     */
    fun acknowledge(launchId: Long, totalSeconds: Int = UrgeProtocol.DEFAULT_TOTAL_SECONDS): Boolean =
        synchronized(lock) {
            if (_pendingLaunch.value != launchId || _activeSession.value != null) return false
            val session = UrgeProtocol(clock).startSession(
                id = launchId,
                targetPackage = pendingTarget,
                totalSeconds = totalSeconds
            )
            _activeSession.value = session
            _pendingLaunch.value = null
            pendingTarget = ""
            true
        }

    /**
     * `startActivity()` threw or the acknowledgement deadline expired: clears the
     * pending launch and creates no session. True when [launchId] was the
     * pending one; a stale id is ignored and the pending launch is left alone.
     */
    fun failLaunch(launchId: Long): Boolean = synchronized(lock) {
        if (_pendingLaunch.value != launchId) return false
        _pendingLaunch.value = null
        pendingTarget = ""
        true
    }

    /**
     * The session ended normally (the user made a choice). Only acts on the
     * ACTIVE session and only when its id matches [sessionId]; a stale id is
     * ignored and returns false, leaving the running session untouched.
     *
     * The outcome is emitted on [sessionEnded] so the launcher can arm the
     * target again unless the user actually continued into the app.
     */
    fun finishSession(sessionId: Long, outcome: UrgeOutcome): Boolean = synchronized(lock) {
        val active = _activeSession.value ?: return false
        if (active.id != sessionId) return false
        clearInFlight()
        _sessionEnded.tryEmit(SessionEnd(sessionId, active.targetPackage, outcome))
        true
    }

    /**
     * The activity was destroyed without a normal ending (back press, swipe
     * away, screen-off, crash): the session is abandoned and access is NOT
     * released. The abandon is emitted on [sessionEnded] like any other ending.
     * True only when [sessionId] matched the active session.
     */
    fun abandonSession(sessionId: Long): Boolean = synchronized(lock) {
        val active = _activeSession.value ?: return false
        if (active.id != sessionId) return false
        clearInFlight()
        _sessionEnded.tryEmit(SessionEnd(sessionId, active.targetPackage, UrgeOutcome.Aborted))
        true
    }

    /** Clears every bit of in-flight state. */
    private fun clearInFlight() {
        _activeSession.value = null
        _pendingLaunch.value = null
        pendingTarget = ""
    }

    /**
     * Clears all state. Test-only: the coordinator outlives a single test, so
     * unit tests need a deterministic starting point between cases.
     */
    internal fun resetForTest() = synchronized(lock) {
        clearInFlight()
    }
}