package io.github.matheusghenriques.thedoor.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UrgeProtocolTest {

    private var t = 0L
    private val protocol = UrgeProtocol { t }
    private val target = "com.example.social"

    @Test
    fun `start session begins in Pause stamped with the injected clock`() {
        t = 5_000
        val session = protocol.startSession(id = 7L, targetPackage = target, totalSeconds = 180)

        assertEquals(7L, session.id)
        assertEquals(target, session.targetPackage)
        assertEquals(180, session.totalSeconds)
        assertEquals(UrgePhase.Pause, session.phase)
        assertEquals(5_000L, session.sessionStartedAt)
        assertEquals(5_000L, session.phaseStartedAt)
        assertEquals(0, session.extensionsUsed)
    }

    @Test
    fun `every session carries its target package`() {
        val session = protocol.startSession(
            id = 1L, targetPackage = "com.example.social", totalSeconds = 180
        )
        assertEquals("com.example.social", session.targetPackage)
    }

    @Test
    fun `all four phases are reachable through advance`() {
        var session = protocol.startSession(1L, target, totalSeconds = 180)
        val visited = mutableListOf(session.phase)

        while (session.phase != UrgePhase.Choice) {
            session = protocol.advance(session)
            visited += session.phase
        }

        assertEquals(UrgePhase.entries.toList(), visited)
        assertEquals(UrgePhase.Choice, session.phase)
    }

    @Test
    fun `phase order is Pause Notice Reflect Choice`() {
        assertEquals(
            listOf(UrgePhase.Pause, UrgePhase.Notice, UrgePhase.Reflect, UrgePhase.Choice),
            UrgeProtocol.phaseOrder.toList()
        )
    }

    @Test
    fun `advancing from Choice is a no-op`() {
        var session = protocol.startSession(1L, target, totalSeconds = 180)
        while (session.phase != UrgePhase.Choice) session = protocol.advance(session)
        val finished = session

        t = 999_000
        val after = protocol.advance(finished)

        assertSame(finished, after)
    }

    @Test
    fun `advance is allowed before the deadline because timers are guides`() {
        t = 1_000
        var session = protocol.startSession(1L, target, totalSeconds = 180)
        // 1s into a 45s phase: advancing is still available, the timer never gates.
        t = 2_000
        session = protocol.advance(session)

        assertEquals(UrgePhase.Notice, session.phase)
        assertEquals(2_000L, session.phaseStartedAt)
        assertEquals(1_000L, session.sessionStartedAt)
    }

    @Test
    fun `advance is allowed long after the deadline`() {
        t = 0
        var session = protocol.startSession(1L, target, totalSeconds = 60)
        t = protocol.phaseDeadlineMs(session) + 600_000
        session = protocol.advance(session)
        assertEquals(UrgePhase.Notice, session.phase)
    }

    @Test
    fun `each phase change restamps the phase start`() {
        t = 0
        var session = protocol.startSession(1L, target, totalSeconds = 120)

        t = 10_000
        session = protocol.advance(session)
        assertEquals(10_000L, session.phaseStartedAt)

        t = 70_000
        session = protocol.advance(session)
        assertEquals(70_000L, session.phaseStartedAt)
        assertEquals(UrgePhase.Reflect, session.phase)
    }

    @Test
    fun `phase duration is the total split four ways`() {
        val three = protocol.startSession(1L, target, totalSeconds = 180)
        assertEquals(45_000L, protocol.phaseDurationMs(three))

        val five = protocol.startSession(2L, target, totalSeconds = 300)
        assertEquals(75_000L, protocol.phaseDurationMs(five))

        val one = protocol.startSession(3L, target, totalSeconds = 60)
        assertEquals(15_000L, protocol.phaseDurationMs(one))
    }

    @Test
    fun `phase duration is clamped at zero for a non-positive total`() {
        val zero = protocol.startSession(1L, target, totalSeconds = 0)
        assertEquals(0L, protocol.phaseDurationMs(zero))

        val negative = protocol.startSession(2L, target, totalSeconds = -50)
        assertEquals(0L, protocol.phaseDurationMs(negative))
    }

    @Test
    fun `extend adds thirty seconds and counts the extension`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)
        val extended = protocol.extend(session)

        assertEquals(1, extended.extensionsUsed)
        // Identity is untouched: same session, same phase, same app.
        assertEquals(session.id, extended.id)
        assertEquals(session.targetPackage, extended.targetPackage)
        assertEquals(session.totalSeconds, extended.totalSeconds)
        assertEquals(session.phase, extended.phase)
        // 45s phase + one 30s extension.
        assertEquals(
            session.phaseStartedAt + 45_000L + UrgeProtocol.EXTENSION_MS,
            protocol.phaseDeadlineMs(extended)
        )
        t = 15_000
        assertEquals(60_000L, protocol.remainingPhaseMs(extended))
    }

    @Test
    fun `extensions accumulate on the current phase deadline`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)
        val extended = protocol.extend(protocol.extend(session))

        assertEquals(2, extended.extensionsUsed)
        assertEquals(
            session.phaseStartedAt + 45_000L + 2 * UrgeProtocol.EXTENSION_MS,
            protocol.phaseDeadlineMs(extended)
        )
    }

    @Test
    fun `extending a lapsed phase restarts the countdown from now`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)

        t = 90_000
        assertEquals(0L, protocol.remainingPhaseMs(session))

        val extended = protocol.extend(session)
        assertEquals(1, extended.extensionsUsed)
        assertEquals(30_000L, protocol.remainingPhaseMs(extended))
        assertEquals(120_000L, protocol.phaseDeadlineMs(extended))
    }

    @Test
    fun `phase deadline respects the phase extensions`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)
        // 45s phase + one 30s extension.
        assertEquals(75_000L, protocol.phaseDeadlineMs(protocol.extend(session)))
    }

    @Test
    fun `extend is a no-op once the session reaches the absolute maximum`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 300)
        t = UrgeProtocol.ABSOLUTE_MAX_MS - 1_000
        val late = protocol.extend(session)
        assertEquals(1, late.extensionsUsed)

        // At (and past) the cap: nothing more is granted.
        t = UrgeProtocol.ABSOLUTE_MAX_MS
        assertSame(late, protocol.extend(late))
        t = UrgeProtocol.ABSOLUTE_MAX_MS + 60_000
        assertSame(late, protocol.extend(late))
    }

    @Test
    fun `phase deadline never crosses the absolute session maximum`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 300)

        // Late in the session the extension is still granted, but the reported
        // deadline is capped: no phase may outlive the session wall-clock.
        t = UrgeProtocol.ABSOLUTE_MAX_MS - 10_000
        val extended = protocol.extend(session)
        assertEquals(
            UrgeProtocol.ABSOLUTE_MAX_MS,
            protocol.phaseDeadlineMs(extended)
        )
        assertEquals(10_000L, protocol.remainingPhaseMs(extended))
    }

    @Test
    fun `remaining phase time counts down and floors at zero`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)

        t = 15_000
        assertEquals(30_000L, protocol.remainingPhaseMs(session))

        t = 45_000
        assertEquals(0L, protocol.remainingPhaseMs(session))

        t = 60_000
        assertEquals(0L, protocol.remainingPhaseMs(session))
    }

    @Test
    fun `the choice phase is timed like every other phase`() {
        var session = protocol.startSession(1L, target, totalSeconds = 60)
        while (session.phase != UrgePhase.Choice) session = protocol.advance(session)

        // 1 minute split four ways = 15 s per phase, Choice included: the
        // session is only fully served once its last timer also runs out.
        t = 14_000
        assertEquals(1_000L, protocol.remainingPhaseMs(session))
        t = 15_000
        assertEquals(0L, protocol.remainingPhaseMs(session))
    }

    @Test
    fun `extensions are visible to the remaining time`() {
        t = 0
        val session = protocol.startSession(1L, target, totalSeconds = 180)
        val extended = protocol.extend(session)

        t = 45_000
        assertEquals(30_000L, protocol.remainingPhaseMs(extended))
    }

    @Test
    fun `advance resets the extension counter per phase`() {
        t = 0
        var session = protocol.startSession(1L, target, totalSeconds = 180)
        session = protocol.extend(session)
        assertEquals(1, session.extensionsUsed)

        t = 1_000
        session = protocol.advance(session)
        // Phase changed, so the extensions granted to the previous phase no
        // longer stretch the new one.
        assertEquals(0, session.extensionsUsed)
        assertEquals(
            session.phaseStartedAt + 45_000L,
            protocol.phaseDeadlineMs(session)
        )
    }

    @Test
    fun `constants match the product spec`() {
        assertEquals(30_000L, UrgeProtocol.EXTENSION_MS)
        assertEquals(8L * 60 * 1000, UrgeProtocol.ABSOLUTE_MAX_MS)
        assertEquals(4L, UrgeProtocol.PHASE_COUNT)
        assertEquals(60, UrgeProtocol.DEFAULT_TOTAL_SECONDS)
        assertEquals(30, UrgeProtocol.MIN_TOTAL_SECONDS)
        assertEquals(300, UrgeProtocol.MAX_TOTAL_SECONDS)
    }

    @Test
    fun `sessions are value objects`() {
        t = 0
        val a = protocol.startSession(1L, target, totalSeconds = 180)
        val b = protocol.startSession(1L, target, totalSeconds = 180)
        assertTrue(a == b)
        assertTrue(a != protocol.extend(a))
    }
}