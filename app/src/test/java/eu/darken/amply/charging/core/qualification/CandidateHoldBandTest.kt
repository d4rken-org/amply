package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CandidateHoldBandTest {

    /** Climbs to 82 and anchors there, then the level reaches [holdAt] and stays flat with no charge going in. */
    private fun holdAt(holdAt: Int): Sim {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = {
                it.progress.phase == RunPhase.CUT_1 && it.progress.anchored && it.progress.windowStartPercent == 82
            },
        ) { mA(1_500) }
        sim.progress.windowStartPercent shouldBe 82
        sim.percent = holdAt
        sim.drive(
            forMillis = QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS,
            stopWhen = { it.progress.phase != RunPhase.CUT_1 },
            levelTracks = false,
        ) { 0L }
        return sim
    }

    @Test
    fun `a candidate first cut that reaches 83 and holds flat is a mapping mismatch, not a pass`() {
        val sim = holdAt(83)

        sim.visited shouldNotContain RunPhase.RESUME
        sim.last.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH)
    }

    @Test
    fun `a candidate first cut that holds flat at 82 still confirms (control)`() {
        val sim = holdAt(82)

        sim.progress.phase shouldBe RunPhase.RESUME
    }

    /** Minimal host for the engine: ticks every 30 s and acknowledges every command at once. */
    private class Sim(var progress: QualificationProgress, val capacity: Long) {
        var now = 0L
        var counter = 0L
        var percent = 0
        var last = QualificationOutcome(progress)
        val visited = mutableListOf<RunPhase>()

        fun seed(now: Long, percent: Int) {
            this.now = now
            this.percent = percent
            counter = capacity * percent / 100
        }

        fun sample(
            percent: Int = this.percent,
            chargeCounter: Int? = counter.toInt(),
            plugged: Boolean = true,
            configured: ChargeObservation? = null,
        ) = QualificationSample(now, plugged, percent, chargeCounter, configured, sessionActive = false)

        fun tick(sample: QualificationSample = sample()): QualificationOutcome {
            last = QualificationRunEngine.evaluate(progress, sample)
            if (last.terminal == null) {
                progress = last.progress
                if (last.command != null) progress = progress.copy(commandAckedAt = now)
            }
            if (visited.lastOrNull() != progress.phase) visited += progress.phase
            return last
        }

        fun step(currentPerHour: Long, levelTracks: Boolean = true): QualificationOutcome {
            now += TICK
            counter += currentPerHour * TICK / 3_600_000L
            if (levelTracks) percent = (counter * 100 / capacity).toInt().coerceIn(0, 100)
            return tick()
        }

        fun drive(
            forMillis: Long,
            stopWhen: (Sim) -> Boolean = { false },
            levelTracks: Boolean = true,
            current: () -> Long,
        ): QualificationOutcome {
            val until = now + forMillis
            while (now <= until) {
                step(current(), levelTracks)
                if (last.terminal != null || stopWhen(this)) break
            }
            return last
        }
    }

    private fun candidateSim(startPercent: Int, capacity: Long = 4_000_000L): Sim {
        val progress = QualificationRunEngine.start(
            shape = RunShape.FIXED_CAP,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            nowMillis = 0L,
            candidate = true,
        )
        val sim = Sim(progress, capacity)
        sim.seed(now = 60_000L, percent = startPercent)
        sim.tick()
        sim.progress.phase shouldBe RunPhase.CHARGE_UP
        return sim
    }

    private fun mA(value: Long) = value * 1_000L

    private companion object {
        const val TICK = 30_000L
    }
}
