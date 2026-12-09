package io.github.matheusghenriques.thedoor.recovery

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class UrgeSessionCoordinatorTest {

    private var t = 0L
    private val target = "com.example.social"

    @Before
    fun setUp() {
        t = 0
        UrgeSessionCoordinator.resetForTest()
        UrgeSessionCoordinator.clock = { t }
    }

    @After
    fun tearDown() {
        UrgeSessionCoordinator.resetForTest()
        UrgeSessionCoordinator.clock = { System.currentTimeMillis() }
    }

    // ---------------------------------------------------------------- beginLaunch

    @Test
    fun `beginLaunch returns unique non-null ids`() {
        val first = UrgeSessionCoordinator.beginLaunch(target)
        assertNotNull(first)
        assertTrue(UrgeSessionCoordinator.failLaunch(first!!))

        val second = UrgeSessionCoordinator.beginLaunch(target)
        assertNotNull(second)
        assertTrue(UrgeSessionCoordinator.failLaunch(second!!))

        assertFalse(first == second)
    }

    @Test
    fun `beginLaunch is refused while a launch is pending`() {
        val pending = UrgeSessionCoordinator.beginLaunch(target)
        assertNotNull(pending)
        assertNull(UrgeSessionCoordinator.beginLaunch(target))
        assertEquals(pending, UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `beginLaunch is refused while a session is active`() {
        val launchId = launchAndAcknowledge(target)
        assertNotNull(UrgeSessionCoordinator.activeSession.value)
        assertNull(UrgeSessionCoordinator.beginLaunch(target))
        assertEquals(launchId, UrgeSessionCoordinator.activeSession.value?.id)
    }

    @Test
    fun `an acknowledged launch carries its target`() {
        val launchId = UrgeSessionCoordinator.beginLaunch("com.example.social")
        assertNotNull(launchId)
        assertTrue(UrgeSessionCoordinator.acknowledge(launchId!!))
        assertEquals(
            "com.example.social",
            UrgeSessionCoordinator.activeSession.value?.targetPackage
        )
    }

    // ---------------------------------------------------------------- acknowledge

    @Test
    fun `acknowledge turns the pending launch into the active session`() {
        t = 1_000
        val launchId = UrgeSessionCoordinator.beginLaunch(target)
        assertNotNull(launchId)

        t = 1_500
        assertTrue(UrgeSessionCoordinator.acknowledge(launchId!!, totalSeconds = 180))

        val session = UrgeSessionCoordinator.activeSession.value
        assertNotNull(session)
        assertEquals(launchId, session?.id)
        assertEquals(target, session?.targetPackage)
        assertEquals(UrgePhase.Pause, session?.phase)
        assertEquals(1_500L, session?.sessionStartedAt)
        assertEquals(1_500L, session?.phaseStartedAt)
        assertEquals(180, session?.totalSeconds)
        assertTrue(UrgeSessionCoordinator.isSessionActive)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `acknowledge carries the requested session length`() {
        val launchId = UrgeSessionCoordinator.beginLaunch(target)!!
        assertTrue(UrgeSessionCoordinator.acknowledge(launchId, totalSeconds = 300))
        assertEquals(300, UrgeSessionCoordinator.activeSession.value?.totalSeconds)
    }

    @Test
    fun `acknowledge with a wrong launch id changes nothing`() {
        val launchId = UrgeSessionCoordinator.beginLaunch(target)!!
        assertFalse(UrgeSessionCoordinator.acknowledge(launchId + 99))
        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertEquals(launchId, UrgeSessionCoordinator.pendingLaunch.value)
        assertFalse(UrgeSessionCoordinator.isSessionActive)
    }

    @Test
    fun `acknowledge with no pending launch fails`() {
        assertFalse(UrgeSessionCoordinator.acknowledge(1L))
        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `acknowledge is refused while another session is active`() {
        val launchId = launchAndAcknowledge(target)
        // The same id cannot open a second session.
        assertFalse(UrgeSessionCoordinator.acknowledge(launchId))
        assertEquals(launchId, UrgeSessionCoordinator.activeSession.value?.id)
    }

    @Test
    fun `a stale launch id is ignored after the session ended`() {
        val launchId = launchAndAcknowledge(target)
        assertTrue(UrgeSessionCoordinator.abandonSession(launchId))
        assertFalse(UrgeSessionCoordinator.acknowledge(launchId))
        assertNull(UrgeSessionCoordinator.activeSession.value)
    }

    // ---------------------------------------------------------------- failLaunch

    @Test
    fun `failLaunch clears the pending launch and creates no session`() {
        val launchId = UrgeSessionCoordinator.beginLaunch(target)!!
        assertTrue(UrgeSessionCoordinator.failLaunch(launchId))

        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertFalse(UrgeSessionCoordinator.isSessionActive)

        // The target can be launched again afterwards.
        assertNotNull(UrgeSessionCoordinator.beginLaunch(target))
    }

    @Test
    fun `failLaunch with a stale id leaves the pending launch alone`() {
        val launchId = UrgeSessionCoordinator.beginLaunch(target)!!
        assertFalse(UrgeSessionCoordinator.failLaunch(launchId + 7))
        assertEquals(launchId, UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `failLaunch after acknowledgement is ignored`() {
        val launchId = launchAndAcknowledge(target)
        assertFalse(UrgeSessionCoordinator.failLaunch(launchId))
        assertEquals(launchId, UrgeSessionCoordinator.activeSession.value?.id)
    }

    // ---------------------------------------------------------------- finish / abandon

    @Test
    fun `finishSession with the matching id ends the session`() {
        val launchId = launchAndAcknowledge(target)
        assertTrue(UrgeSessionCoordinator.finishSession(launchId, UrgeOutcome.Continue))

        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
        assertFalse(UrgeSessionCoordinator.isSessionActive)
        assertNotNull(UrgeSessionCoordinator.beginLaunch(target))
    }

    @Test
    fun `finishSession with a stale id is ignored`() {
        val launchId = launchAndAcknowledge(target)
        assertFalse(UrgeSessionCoordinator.finishSession(launchId + 1, UrgeOutcome.GoHome))
        assertFalse(UrgeSessionCoordinator.finishSession(0L, UrgeOutcome.Aborted))

        assertEquals(launchId, UrgeSessionCoordinator.activeSession.value?.id)
        assertTrue(UrgeSessionCoordinator.isSessionActive)
    }

    @Test
    fun `abandonSession only matches the active session id`() {
        val launchId = launchAndAcknowledge(target)
        assertFalse(UrgeSessionCoordinator.abandonSession(launchId + 3))
        assertEquals(launchId, UrgeSessionCoordinator.activeSession.value?.id)

        assertTrue(UrgeSessionCoordinator.abandonSession(launchId))
        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `an abandoned session leaves no in-flight state`() {
        val launchId = launchAndAcknowledge(target)
        assertTrue(UrgeSessionCoordinator.abandonSession(launchId))

        assertFalse(UrgeSessionCoordinator.isSessionActive)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
        // A later stale event for the dead session is a no-op.
        assertFalse(UrgeSessionCoordinator.abandonSession(launchId))
        assertFalse(UrgeSessionCoordinator.finishSession(launchId, UrgeOutcome.Aborted))
        // The target is launchable again.
        assertNotNull(UrgeSessionCoordinator.beginLaunch(target))
    }

    @Test
    fun `a completed session leaves no in-flight state`() {
        val launchId = launchAndAcknowledge(target)
        assertTrue(UrgeSessionCoordinator.finishSession(launchId, UrgeOutcome.GoHome))

        assertFalse(UrgeSessionCoordinator.isSessionActive)
        assertNull(UrgeSessionCoordinator.activeSession.value)
        assertNull(UrgeSessionCoordinator.pendingLaunch.value)
    }

    @Test
    fun `finishSession is ignored when no session is running`() {
        assertFalse(UrgeSessionCoordinator.finishSession(1L, UrgeOutcome.Continue))
        assertFalse(UrgeSessionCoordinator.abandonSession(1L))
    }

    @Test
    fun `launch ids are unique across the whole process`() {
        val seen = HashSet<Long>()
        repeat(5) {
            val id = UrgeSessionCoordinator.beginLaunch(target)
            assertNotNull(id)
            assertTrue(seen.add(id!!))
            if (it % 2 == 0) {
                assertTrue(UrgeSessionCoordinator.acknowledge(id))
                assertTrue(UrgeSessionCoordinator.finishSession(id, UrgeOutcome.Continue))
            } else {
                assertTrue(UrgeSessionCoordinator.failLaunch(id))
            }
        }
        assertEquals(5, seen.size)
    }

    // ------------------------------------------------------- outcome reporting

    @Test
    fun `finishSession reports the outcome with its target`() {
        val launchId = launchAndAcknowledge(target)
        val reported = CapturingCollector()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { UrgeSessionCoordinator.sessionEnded.collect(reported) }
        runBlocking { yield() } // collector subscribed
        assertTrue(UrgeSessionCoordinator.finishSession(launchId, UrgeOutcome.GoHome))
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }

        assertEquals(1, reported.items.size)
        val end = reported.items.first()
        assertEquals(launchId, end.id)
        assertEquals(target, end.targetPackage)
        assertEquals(UrgeOutcome.GoHome, end.outcome)
    }

    @Test
    fun `abandonSession reports Aborted with its target`() {
        val launchId = launchAndAcknowledge(target)
        val reported = CapturingCollector()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { UrgeSessionCoordinator.sessionEnded.collect(reported) }
        runBlocking { yield() }
        assertTrue(UrgeSessionCoordinator.abandonSession(launchId))
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }

        assertEquals(1, reported.items.size)
        assertEquals(UrgeOutcome.Aborted, reported.items.first().outcome)
        assertEquals(target, reported.items.first().targetPackage)
    }

    @Test
    fun `stale endings report nothing`() {
        val launchId = launchAndAcknowledge(target)
        val reported = CapturingCollector()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { UrgeSessionCoordinator.sessionEnded.collect(reported) }
        runBlocking { yield() }
        assertFalse(UrgeSessionCoordinator.finishSession(launchId + 1, UrgeOutcome.Continue))
        assertFalse(UrgeSessionCoordinator.abandonSession(0L))
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }

        assertTrue(reported.items.isEmpty())
        assertTrue(UrgeSessionCoordinator.isSessionActive)
    }

    /** Minimal test collector for [UrgeSessionCoordinator.sessionEnded]. */
    private class CapturingCollector : FlowCollector<SessionEnd> {
        val items = mutableListOf<SessionEnd>()
        override suspend fun emit(value: SessionEnd) {
            items.add(value)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun launchAndAcknowledge(target: String): Long {
        val launchId = UrgeSessionCoordinator.beginLaunch(target)
        assertNotNull(launchId)
        assertTrue(UrgeSessionCoordinator.acknowledge(launchId!!))
        return launchId
    }
}