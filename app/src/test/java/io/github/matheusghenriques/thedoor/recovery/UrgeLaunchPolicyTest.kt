package io.github.matheusghenriques.thedoor.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrgeLaunchPolicyTest {

    private var t = 0L
    private val policy = UrgeLaunchPolicy { t }

    private val target = "com.example.social"
    private val other = "com.example.news"

    /** One configured pause length (1..5 min), the unit the cooldown is set in. */
    private val oneMinute = 60_000L

    @Test
    fun `auto launch is allowed on a clean policy`() {
        t = 0
        assertTrue(policy.canAutoLaunch(target, oneMinute))
        assertTrue(policy.canAutoLaunch(other, 5 * oneMinute))
    }

    @Test
    fun `episode dedup blocks repeated launches for the same target`() {
        t = 0
        policy.onLaunchRequested(target)

        assertFalse(policy.canAutoLaunch(target, oneMinute))
        // A different target is a different episode: untouched.
        assertTrue(policy.canAutoLaunch(other, oneMinute))
    }

    @Test
    fun `episode dedup expires`() {
        t = 0
        policy.onLaunchRequested(target)
        t = UrgeLaunchPolicy.EPISODE_DEDUP_MS - 1
        assertFalse(policy.canAutoLaunch(target, oneMinute))
        t = UrgeLaunchPolicy.EPISODE_DEDUP_MS
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }

    @Test
    fun `acknowledged launch starts the cooldown for that target only`() {
        t = 0
        policy.onLaunchAcknowledged(target, oneMinute)

        assertFalse(policy.canAutoLaunch(target, oneMinute))
        assertTrue(policy.canAutoLaunch(other, oneMinute))
    }

    @Test
    fun `cooldown length comes from the call, not from a fixed constant`() {
        t = 1_000
        // A 1-minute pause keeps the target quiet for one minute.
        policy.onLaunchAcknowledged(target, 1 * oneMinute)
        t = 1_000 + 1 * oneMinute - 1
        assertFalse(policy.canAutoLaunch(target, 1 * oneMinute))
        t = 1_000 + 1 * oneMinute
        assertTrue(policy.canAutoLaunch(target, 1 * oneMinute))
    }

    @Test
    fun `a longer configured pause means a longer cooldown`() {
        t = 1_000
        policy.onLaunchAcknowledged(target, 5 * oneMinute)
        t = 1_000 + 1 * oneMinute
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
        t = 1_000 + 4 * oneMinute
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
        t = 1_000 + 5 * oneMinute - 1
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
        t = 1_000 + 5 * oneMinute
        assertTrue(policy.canAutoLaunch(target, 5 * oneMinute))
    }

    @Test
    fun `canAutoLaunch reads the recorded deadline whatever length it asks about`() {
        t = 0
        policy.onLaunchAcknowledged(target, 3 * oneMinute)
        // A shorter configured length must not unblock a target still inside
        // the window it was actually recorded with.
        t = 2 * oneMinute
        assertFalse(policy.canAutoLaunch(target, oneMinute))
        t = 3 * oneMinute
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }

    @Test
    fun `unacknowledged launches never start a cooldown`() {
        t = 0
        policy.onLaunchRequested(target)
        t = UrgeLaunchPolicy.EPISODE_DEDUP_MS + 1
        // Dedup has expired and nothing was ever acknowledged: free to launch.
        assertTrue(policy.canAutoLaunch(target, 5 * oneMinute))
    }

    @Test
    fun `failure backoff blocks retries for a minute`() {
        t = 0
        policy.onLaunchFailed(target)
        assertFalse(policy.canAutoLaunch(target, oneMinute))
        t = UrgeLaunchPolicy.FAILURE_BACKOFF_MS - 1
        assertFalse(policy.canAutoLaunch(target, oneMinute))
        t = UrgeLaunchPolicy.FAILURE_BACKOFF_MS
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }

    @Test
    fun `all three windows can block the same target at once`() {
        t = 0
        policy.onLaunchRequested(target)
        policy.onLaunchFailed(target)
        policy.onLaunchAcknowledged(target, 5 * oneMinute)

        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))

        t = UrgeLaunchPolicy.FAILURE_BACKOFF_MS
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))

        t = 5 * oneMinute
        assertTrue(policy.canAutoLaunch(target, 5 * oneMinute))
    }

    @Test
    fun `a later launch request refreshes the dedup window`() {
        t = 0
        policy.onLaunchRequested(target)
        t = 10_000
        policy.onLaunchRequested(target)
        t = 30_000
        assertFalse(policy.canAutoLaunch(target, oneMinute))
        t = 40_000
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }

    @Test
    fun `reset clears every window`() {
        t = 0
        policy.onLaunchRequested(target)
        policy.onLaunchAcknowledged(target, 5 * oneMinute)
        policy.onLaunchFailed(other)
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
        assertFalse(policy.canAutoLaunch(other, oneMinute))

        policy.reset()
        assertTrue(policy.canAutoLaunch(target, 5 * oneMinute))
        assertTrue(policy.canAutoLaunch(other, oneMinute))
    }

    @Test
    fun `window constants match the spec`() {
        assertEquals(30_000L, UrgeLaunchPolicy.EPISODE_DEDUP_MS)
        assertEquals(60_000L, UrgeLaunchPolicy.FAILURE_BACKOFF_MS)
        assertEquals(30_000L, UrgeLaunchPolicy.GRACE_MS)
    }

    // ------------------------------------------------------- post-session grace

    @Test
    fun `armed grace is open until it expires`() {
        t = 0
        policy.armGrace(target)
        assertTrue(policy.isGraceOpen(target))
        t = UrgeLaunchPolicy.GRACE_MS - 1
        assertTrue(policy.isGraceOpen(target))
        t = UrgeLaunchPolicy.GRACE_MS
        assertFalse(policy.isGraceOpen(target))
    }

    @Test
    fun `grace is per target`() {
        t = 0
        policy.armGrace(target)
        assertTrue(policy.isGraceOpen(target))
        assertFalse(policy.isGraceOpen(other))
    }

    @Test
    fun `grace is independent of cooldown and dedup`() {
        t = 0
        // A launch that was acknowledged with a long cooldown still reports its
        // grace separately: the re-pause path reads the grace, the entry path
        // the cooldown, and neither hides the other.
        policy.onLaunchAcknowledged(target, 5 * oneMinute)
        assertFalse(policy.isGraceOpen(target))

        policy.armGrace(target, 10_000L)
        assertTrue(policy.isGraceOpen(target))
        t = 10_000L
        // Grace expired while the cooldown is still open: both windows coexist.
        assertFalse(policy.isGraceOpen(target))
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
    }

    @Test
    fun `resetTarget clears the grace`() {
        t = 0
        policy.armGrace(target)
        policy.resetTarget(target)
        assertFalse(policy.isGraceOpen(target))
    }

    @Test
    fun `reset clears every grace`() {
        t = 0
        policy.armGrace(target)
        policy.armGrace(other)
        policy.reset()
        assertFalse(policy.isGraceOpen(target))
        assertFalse(policy.isGraceOpen(other))
    }

    // ------------------------------------------------- window refresh on return

    @Test
    fun `isQuietAfterSession is true inside the cooldown or grace`() {
        t = 0
        policy.onLaunchAcknowledged(target, 5 * oneMinute)
        assertTrue(policy.isQuietAfterSession(target))
        t = 5 * oneMinute
        assertFalse(policy.isQuietAfterSession(target))
        // A grace alone (no cooldown) also counts as "quiet after a session".
        policy.resetTarget(target)
        policy.armGrace(target)
        assertTrue(policy.isQuietAfterSession(target))
    }

    @Test
    fun `isQuietAfterSession is false during a failure backoff`() {
        t = 0
        policy.onLaunchFailed(target)
        assertFalse(policy.isQuietAfterSession(target))
    }

    @Test
    fun `isQuietAfterSession is false on a clean target`() {
        assertFalse(policy.isQuietAfterSession(target))
    }

    // ------------------------------------------------------- re-arming (no bypass)

    @Test
    fun `resetTarget clears every window for that target only`() {
        t = 0
        policy.onLaunchRequested(target)
        policy.onLaunchAcknowledged(target, 5 * oneMinute)
        policy.onLaunchFailed(other)
        assertFalse(policy.canAutoLaunch(target, 5 * oneMinute))
        assertFalse(policy.canAutoLaunch(other, oneMinute))

        policy.resetTarget(target)

        // The target that ended without a continue is fully armed again: the
        // very next open must be able to start a new session.
        assertTrue(policy.canAutoLaunch(target, 5 * oneMinute))
        // An unrelated target keeps its windows.
        assertFalse(policy.canAutoLaunch(other, oneMinute))
    }

    @Test
    fun `resetTarget also clears the episode dedup`() {
        t = 0
        policy.onLaunchRequested(target)
        assertFalse(policy.canAutoLaunch(target, oneMinute))

        policy.resetTarget(target)

        // Without clearing the dedup, a fresh open right after a walked-away
        // session would silently slip through.
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }

    @Test
    fun `resetTarget on a clean target is a harmless no-op`() {
        policy.resetTarget(other)
        assertTrue(policy.canAutoLaunch(target, oneMinute))
    }
}