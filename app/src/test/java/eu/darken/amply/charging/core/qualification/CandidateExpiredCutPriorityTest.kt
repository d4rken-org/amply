package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.NEAR_FULL_PERCENT
import eu.darken.amply.charging.core.qualification.QualificationProtocol.OVERSHOOT_ALLOWANCE
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CandidateExpiredCutPriorityTest {

    private val phaseStart = 10 * 60_000L
    private val deadline = phaseStart + CANDIDATE_CUT_BUDGET_MILLIS
    private val anchoredAt = phaseStart + 80 * 60_000L
    private val startCounter = 3_160_000
    private val onTimeDelta = 56_000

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

    private fun sample(now: Long, percent: Int, counter: Int) = QualificationSample(
        nowMillis = now,
        plugged = true,
        percent = percent,
        chargeCounter = counter,
        configured = null,
        sessionActive = false,
    )

    /** The last on-time sample: still charging just above the hold bar, so no hold was confirmed. */
    private fun expiredWithoutHold(): QualificationProgress {
        val onTimeSample = sample(deadline - 1_000L, 79, startCounter + onTimeDelta)
        val rate = QualificationRunEngine.ratePerHour(cut, onTimeSample)!!
        (rate > BASELINE / QualificationProtocol.CUT_RATE_DROP_FACTOR) shouldBe true
        val onTime = QualificationRunEngine.evaluate(cut, onTimeSample)
        onTime.terminal shouldBe null
        onTime.progress.phase shouldBe RunPhase.CUT_1
        return onTime.progress
    }

    @Test
    fun `a late sample above the band with a rising counter after an expired cut is NO_CUT, not CAP_MISMATCH`() {
        val progress = expiredWithoutHold()
        val level = 80 + OVERSHOOT_ALLOWANCE + 1

        val late = QualificationRunEngine.evaluate(
            progress,
            sample(deadline + 10 * 60_000L, level, startCounter + onTimeDelta + 400_000),
        )

        late.command shouldBe null
        late.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
    }

    @Test
    fun `a late near-full sample after an expired cut is NO_CUT, not NEAR_FULL`() {
        val progress = expiredWithoutHold()

        val late = QualificationRunEngine.evaluate(
            progress,
            sample(deadline + 10 * 60_000L, NEAR_FULL_PERCENT, startCounter + onTimeDelta + 400_000),
        )

        late.command shouldBe null
        late.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
    }

    private companion object {
        const val BASELINE = 1_500_000L
    }
}
