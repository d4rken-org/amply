package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class CandidateCutPhaseRecordTest {

    /**
     * The runner's own fold, minus its I/O: evaluate the persisted record, merge the advance back in
     * with the closing sample's readings, and acknowledge a commanded write at once (markApplied).
     */
    @Test
    fun `a candidate first cut's phase record keeps the level it was commanded at`() {
        val capacity = 4_000_000L
        var record = QualificationRunRecord(
            baseline = ChargePolicy.FixedLimit(80),
            runId = "run-1",
            runToken = "token-1",
            adapterId = "candidate",
            buildIdentity = "build-a",
            protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
            shape = RunShape.FIXED_CAP,
            candidate = true,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            runStartedAtWallMillis = 0L,
            phaseStartedAtWallMillis = 0L,
        )
        var now = 60_000L
        var counter = capacity * 65 / 100
        var percent = 65
        var cut1CommandedAt: Int? = null

        while (now < 4 * 60 * 60_000L && record.phase != RunPhase.RESUME) {
            val sample = QualificationSample(now, true, percent, counter.toInt(), null, sessionActive = false)
            val progress = record.toProgress()
            val outcome = QualificationRunEngine.evaluate(progress, sample)
            outcome.terminal shouldBe null
            val rate = QualificationRunEngine.ratePerHour(progress, sample) ?: 0L
            record = record.merge(outcome.progress, rate, sample.percent, sample.chargeCounter)
            if (outcome.command != null) {
                if (outcome.progress.phase == RunPhase.CUT_1) cut1CommandedAt = percent
                record = record.copy(commandAckedAtWallMillis = now)
            }
            // The hardware holds at 80 whenever a cap is commanded; otherwise 1.5 A on a 4 Ah cell.
            val current = if (record.commanded == ChargePolicy.FixedLimit(80).stableId && percent >= 80) 0L else 1_500_000L
            now += 30_000L
            counter += current * 30_000L / 3_600_000L
            percent = (counter * 100 / capacity).toInt()
        }

        record.phase shouldBe RunPhase.RESUME
        cut1CommandedAt shouldNotBe null
        (cut1CommandedAt!! < 77) shouldBe true
        val cut1 = record.phaseLog.single { it.phase == RunPhase.CUT_1 }
        cut1.entryPercent shouldBe cut1CommandedAt
        cut1.exitPercent shouldBe 80
        val baseline = record.phaseLog.single { it.phase == RunPhase.BASELINE }
        cut1.entryCounter shouldNotBe null
        cut1.entryCounter shouldBe baseline.exitCounter
    }
}
