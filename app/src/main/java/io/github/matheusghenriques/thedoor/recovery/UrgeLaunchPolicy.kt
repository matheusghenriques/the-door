package io.github.matheusghenriques.thedoor.recovery

/**
 * Pure, clock-injected launch policy for "Pause & Choose".
 *
 * Decides when the accessibility service may start the protocol ACTIVITY
 * automatically when a designated app comes to the foreground. Nothing here
 * blocks an app: at worst the protocol simply does not auto-start and the
 * ordinary flow (redirect/home) is preserved.
 *
 * Four independent, per-target windows:
 * - **Cooldown**: started ONLY when a launch was actually seen by the user
 *   ([onLaunchAcknowledged]), for the length the caller passes (the service
 *   passes the session length the user configured, so a designated app stays
 *   quiet for as long as one pause afterwards). A launch that never became
 *   visible must not start it.
 * - **Episode dedup** ([EPISODE_DEDUP_MS]): started by [onLaunchRequested], so a
 *   burst of window events for the same app does not start several sessions.
 * - **Failure backoff** ([FAILURE_BACKOFF_MS]): started by [onLaunchFailed]
 *   (startActivity threw or the acknowledgement timed out), so a broken launch
 *   is retried at most once per minute instead of spinning.
 * - **Grace** ([GRACE_MS]): armed ONLY when a session ends with the user having
 *   continued into the app. It is the tolerance for "I already sat through the
 *   pause and I am inside the app": stepping out and back (notifications,
 *   another app for a moment) must not start a new session immediately. The
 *   in-app re-pause honours it too — a re-pause that becomes due inside the
 *   grace waits for the grace to expire instead of firing.
 *
 * All state is in-memory and per-process: a service restart clears every window,
 * which only ever means "the protocol may start again" — never a bypass of it.
 *
 * Thread-safe: the service and the UI can both call it. No Android types.
 */
class UrgeLaunchPolicy(private val now: () -> Long) {

    private val lock = Any()

    /** target -> episode-dedup deadline (last launch attempt + [EPISODE_DEDUP_MS]). */
    private val requestedUntil = HashMap<String, Long>()

    /** target -> cooldown deadline (last acknowledged launch + [COOLDOWN_MS]). */
    private val acknowledgedUntil = HashMap<String, Long>()

    /** target -> failure-backoff deadline (last failed launch + [FAILURE_BACKOFF_MS]). */
    private val failedUntil = HashMap<String, Long>()

    /** target -> grace deadline (session continued into the app + [GRACE_MS]). */
    private val graceUntil = HashMap<String, Long>()

    /**
     * Whether the protocol may auto-launch for [target] right now, given the
     * [cooldownMs] a session of the configured length imposes (the service
     * passes one session length in milliseconds, so a designated app only
     * pauses again once that has fully elapsed).
     *
     * The caller has already established that the event is a window-state
     * change, the package is a designated behavioral target and it is not our
     * own. False while any window of cooldown, episode dedup or failure backoff
     * is still open for that target; true otherwise.
     */
    fun canAutoLaunch(target: String, cooldownMs: Long): Boolean = synchronized(lock) {
        val t = now()
        !isOpen(requestedUntil[target], t) &&
                !isOpen(acknowledgedUntil[target], t) &&
                !isOpen(failedUntil[target], t)
    }

    /** Marks a launch attempt for [target], arming the episode-dedup window. */
    fun onLaunchRequested(target: String) = synchronized(lock) {
        requestedUntil[target] = now() + EPISODE_DEDUP_MS
    }

    /**
     * Marks that a launch for [target] became visible to the user: starts the
     * [cooldownMs] window. Called on the session activity's real visibility
     * (onResume), never on `startActivity()` returning.
     */
    fun onLaunchAcknowledged(target: String, cooldownMs: Long) = synchronized(lock) {
        acknowledgedUntil[target] = now() + cooldownMs
    }

    /** Marks a failed or unacknowledged launch for [target]: retry backoff. */
    fun onLaunchFailed(target: String) = synchronized(lock) {
        failedUntil[target] = now() + FAILURE_BACKOFF_MS
    }

    /**
     * Arms the post-session grace for [target] (the user continued into the
     * app). [graceMs] defaults to [GRACE_MS] and is a parameter only so the
     * minimum tolerance can be tuned without touching the constant.
     */
    fun armGrace(target: String, graceMs: Long = GRACE_MS) = synchronized(lock) {
        graceUntil[target] = now() + graceMs
    }

    /**
     * True while [target] is inside its post-session grace. Checked by the
     * in-app re-pause path, which deliberately does not consult the cooldown
     * (its own minimum window would otherwise collide with it) — the grace is
     * what keeps it from firing right after the user just sat through a pause.
     */
    fun isGraceOpen(target: String): Boolean = synchronized(lock) {
        isOpen(graceUntil[target], now())
    }

    /**
     * True while [target] is quiet because of a COMPLETED session (cooldown or
     * grace), as opposed to a failure backoff. The service uses it to tell "the
     * user is back inside the app during the tolerance window — refresh it" from
     * "a launch just failed — leave it alone".
     */
    fun isQuietAfterSession(target: String): Boolean = synchronized(lock) {
        val t = now()
        isOpen(acknowledgedUntil[target], t) || isOpen(graceUntil[target], t)
    }

    /** Clears every window for every target (service/config restart). */
    fun reset() = synchronized(lock) {
        requestedUntil.clear()
        acknowledgedUntil.clear()
        failedUntil.clear()
        graceUntil.clear()
    }

    /**
     * Clears every window for ONE target: the session ended without the user
     * continuing into the app, so the app is not "on cooldown" — the very next
     * open must be able to start a new session. Dedup is cleared too, or a
     * fresh open right after would silently slip through. Only a completed
     * session earns a grace, so it is cleared here as well.
     */
    fun resetTarget(target: String) = synchronized(lock) {
        requestedUntil.remove(target)
        acknowledgedUntil.remove(target)
        failedUntil.remove(target)
        graceUntil.remove(target)
    }

    private fun isOpen(deadline: Long?, t: Long): Boolean = deadline != null && t < deadline

    companion object {
        /** How long repeated opens of the same target are treated as one episode. */
        const val EPISODE_DEDUP_MS = 30_000L

        /** How long to wait before retrying a launch that failed to appear. */
        const val FAILURE_BACKOFF_MS = 60_000L

        /**
         * Tolerance after a COMPLETED session: stepping out and back into the
         * app (notifications, a moment elsewhere) must not start a new session
         * right away, whatever the configured pause length is.
         */
        const val GRACE_MS = 30_000L
    }
}