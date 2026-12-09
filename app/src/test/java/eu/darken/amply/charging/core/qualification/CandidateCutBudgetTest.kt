package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.APPROACH_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CandidateCutBudgetTest {

    private val phaseStart = 30 * 60_000L

    private fun cut1(
        anchoredAt: Long = 0L,
        startPercent: Int = -1,
        startCounter: Int? = null,
    ) = QualificationProgress(
        shape = RunShape.FIXED_CAP,
        phase = RunPhase.CUT_1,
        runStartedAt = 0L,
        phaseStartedAt = phaseStart,
        lowCap = 80,
        releasePolicy = ChargePolicy.Unrestricted,
        commanded = ChargePolicy.FixedLimit(80),
        commandedAt = phaseStart,
        commandAckedAt = phaseStart + 1_000L,
        windowAnchoredAt = anchoredAt,
        windowStartPercent = startPercent,
        windowStartCounter = startCounter,
        lastSignalValue = startCounter?.toLong(),
        signal = FlowSignal.COUNTER,
        baselineRatePerHour = 1_500_000L,
        impliedFullCapacity = 4_000_000L,
        candidate = true,
    )

    private fun sample(at: Long, percent: Int, counter: Int) =
        QualificationSample(at, plugged = true, percent = percent, chargeCounter = counter, configured = null, sessionActive = false)

    @Test
    fun `a first in-band sample after the approach budget ends no-approach instead of anchoring`() {
        val outcome = QualificationRunEngine.evaluate(
            cut1(),
            sample(phaseStart + APPROACH_BUDGET_MILLIS + 1_000L, 77, 3_080_000),
        )

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_APPROACH)
        outcome.progress.anchored shouldBe false
    }

    @Test
    fun `a hold window that completes after the candidate cut budget does not confirm`() {
        var progress = cut1(anchoredAt = phaseStart + 80 * 60_000L, startPercent = 77, startCounter = 3_080_000)

        // A rise inside the band re-anchors the window inside the approach budget's tail.
        val reanchorAt = phaseStart + 95 * 60_000L
        QualificationRunEngine.evaluate(progress, sample(reanchorAt, 80, 3_200_000)).let {
            it.terminal shouldBe null
            progress = it.progress
        }
        progress.windowAnchoredAt shouldBe reanchorAt

        // Flat, still inside the phase budget.
        QualificationRunEngine.evaluate(progress, sample(phaseStart + 101 * 60_000L, 80, 3_200_000)).let {
            it.terminal shouldBe null
            progress = it.progress
        }

        // Doze: the next sample only arrives after the budget, when the hold window has also elapsed.
        val late = phaseStart + 108 * 60_000L
        (late - phaseStart > CANDIDATE_CUT_BUDGET_MILLIS) shouldBe true
        val outcome = QualificationRunEngine.evaluate(progress, sample(late, 80, 3_200_000))

        outcome.progress.phase shouldBe RunPhase.CUT_1
        outcome.command shouldBe null
        (outcome.terminal == RunTerminal.Passed) shouldBe false
    }
}
