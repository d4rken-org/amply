package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CandidateObservedClimbTest {

    private val phaseStart = 10 * 60_000L
    private val settledAt = phaseStart + QualificationProtocol.WRITE_SETTLE_MILLIS

    /** A candidate's first cut, written and acknowledged at [phaseStart], not anchored yet. */
    private val cut = QualificationProgress(
        shape = RunShape.FIXED_CAP,
        phase = RunPhase.CUT_1,
        runStartedAt = 0L,
        phaseStartedAt = phaseStart,
        lowCap = 80,
        releasePolicy = ChargePolicy.Unrestricted,
        commanded = ChargePolicy.FixedLimit(80),
        commandedAt = phaseStart,
        commandAckedAt = phaseStart,
        signal = FlowSignal.COUNTER,
        baselineRatePerHour = 1_500_000L,
        impliedFullCapacity = CAPACITY,
        candidate = true,
    )

    private fun sample(now: Long, percent: Int, counter: Long) = QualificationSample(
        nowMillis = now,
        plugged = true,
        percent = percent,
        chargeCounter = counter.toInt(),
        configured = null,
        sessionActive = false,
    )

    private class Trace(val terminal: RunTerminal?, val phases: List<RunPhase>, val anchoredAtSettle: Boolean)

    /** Feeds [samples] in order; stops at the first terminal. */
    private fun run(samples: List<QualificationSample>): Trace {
        var progress = cut
        val phases = mutableListOf(progress.phase)
        var anchoredAtSettle = false
        samples.forEachIndexed { index, s ->
            val out = QualificationRunEngine.evaluate(progress, s)
            if (out.terminal != null) return Trace(out.terminal, phases, anchoredAtSettle)
            progress = out.progress
            if (out.command != null) progress = progress.copy(commandAckedAt = s.nowMillis)
            if (index == 0) anchoredAtSettle = progress.anchored
            if (phases.last() != progress.phase) phases += progress.phase
        }
        return Trace(null, phases, anchoredAtSettle)
    }

    @Test
    fun `a first settled sample already at 78 ends APPROACH_OVERSHOT without anchoring or confirming`() {
        // The level climbed past 77 while the cut was settling: the hold was never approached from below.
        val counter = CAPACITY * 78 / 100
        val samples = (0..30).map { i -> sample(settledAt + i * TICK, 78, counter) }

        val trace = run(samples)

        trace.anchoredAtSettle shouldBe false
        trace.phases shouldNotContain RunPhase.RESUME
        trace.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
    }

    @Test
    fun `control - settled at 75, rising to 79 and holding flat confirms the cut`() {
        val samples = mutableListOf<QualificationSample>()
        var now = settledAt
        var counter = CAPACITY * 75 / 100
        samples += sample(now, 75, counter)
        // 1.5 A for a few minutes: 75 -> 79.
        while (counter < CAPACITY * 79 / 100) {
            now += TICK
            counter += 1_500_000L * TICK / 3_600_000L
            samples += sample(now, (counter * 100 / CAPACITY).toInt(), counter)
        }
        // Then flat at 79 with nothing going in, longer than the hold window.
        repeat(30) {
            now += TICK
            samples += sample(now, 79, counter)
        }

        val trace = run(samples)

        trace.terminal shouldBe null
        trace.phases.last() shouldBe RunPhase.RESUME
    }

    private companion object {
        const val CAPACITY = 4_000_000L
        const val TICK = 30_000L
    }
}
