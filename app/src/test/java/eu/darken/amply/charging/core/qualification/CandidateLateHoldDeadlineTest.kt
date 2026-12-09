package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class CandidateLateHoldDeadlineTest {

    private val phaseStart = 10 * 60_000L
    private val deadline = phaseStart + CANDIDATE_CUT_BUDGET_MILLIS
    private val anchoredAt = phaseStart + 80 * 60_000L
    private val startCounter = 3_160_000

    /** Candidate CUT_1 anchored in band at 79, early enough that its hold window fits the budget. */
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
        windowAnchoredAt = anchoredAt,
        windowStartPercent = 79,
        windowStartCounter = startCounter,
        lastSignalValue = startCounter.toLong(),
        lastCandidatePercent = 79,
        signal = FlowSignal.COUNTER,
        baselineRatePerHour = BASELINE,
        impliedFullCapacity = 4_000_000L,
        candidate = true,
    )

    private fun sample(now: Long, counter: Int) = QualificationSample(
        nowMillis = now,
        plugged = true,
        percent = 79,
        chargeCounter = counter,
        configured = null,
        sessionActive = false,
    )

    @Test
    fun `a hold that only averages below the threshold after the cut deadline is NO_CUT, never RESUME`() {
        // Last on-time sample, one second before the deadline: just above the hold threshold.
        val onTimeAt = deadline - 1_000L
        val delta = 56_000 // ~22 min since the anchor -> ~152 800/h; threshold is BASELINE / 10 = 150 000/h
        val onTimeSample = sample(onTimeAt, startCounter + delta)
        val onTimeRate = QualificationRunEngine.ratePerHour(cut, onTimeSample)!!
        (onTimeRate > BASELINE / QualificationProtocol.CUT_RATE_DROP_FACTOR) shouldBe true
        val onTime = QualificationRunEngine.evaluate(cut, onTimeSample)
        onTime.terminal shouldBe null
        onTime.progress.phase shouldBe RunPhase.CUT_1

        // Doze-late sample ten minutes past the deadline, flat: the cumulative average now reads as a hold.
        val late = QualificationRunEngine.evaluate(
            onTime.progress,
            sample(deadline + 10 * 60_000L, startCounter + delta),
        )

        late.progress.phase shouldNotBe RunPhase.RESUME
        late.command shouldBe null
        late.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
    }

    private companion object {
        const val BASELINE = 1_500_000L
    }
}
