package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class CandidateBaselineOvershootTest {

    @Test
    fun `a candidate baseline that ends inside the cap's band does not command the first cut`() {
        val sim = candidateSim(startPercent = 79)
        // The control charges (the counter climbs) but the level reads 81, inside 77..83.
        sim.percent = 81

        val outcome = sim.drive(
            forMillis = 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 },
            levelTracks = false,
        ) { mA(1_500) }

        sim.visited shouldNotContain RunPhase.CUT_1
        outcome.command shouldBe null
        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
    }

    @Test
    fun `a mode that stops wherever it is enabled does not pass from a baseline ending in the band`() {
        val sim = candidateSim(startPercent = 80)
        // Stops charging at whatever level the cap is enabled, so the "hold" says nothing about 80.
        val stopsWherever = { if (sim.progress.commanded is ChargePolicy.FixedLimit) 0L else mA(300) }

        val outcome = sim.drive(forMillis = 5 * 60 * 60_000L, current = stopsWherever)

        outcome.terminal shouldNotBe RunTerminal.Passed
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
