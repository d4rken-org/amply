package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.WRITE_SETTLE_MILLIS
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UnplugDriftPriorityTest {

    private val unrecognized = ChargeObservation.Unknown("unmapped native value".toCaString(), unrecognizedValue = true)

    @Test
    fun `an unplug that coincides with an unrecognized native value is configuration drift`() {
        val sim = candidateSim(startPercent = 60)
        val enforcing = { if (sim.progress.commanded is ChargePolicy.FixedLimit && sim.percent >= 80) 0L else mA(1_500) }
        sim.drive(forMillis = 3 * 60 * 60_000L, stopWhen = { it.progress.phase == RunPhase.RESUME }, current = enforcing)
        sim.progress.phase shouldBe RunPhase.RESUME
        // Let the resume's write settle so drift is judged.
        sim.drive(forMillis = WRITE_SETTLE_MILLIS + TICK, stopWhen = { it.now > it.progress.windowEligibleAt }) { mA(1_500) }
        (sim.now > sim.progress.windowEligibleAt) shouldBe true
        sim.last.terminal shouldBe null

        sim.now += TICK
        val outcome = sim.tick(sim.sample(plugged = false, configured = unrecognized))

        outcome.terminal shouldBe RunTerminal.Aborted(AbortReason.CONFIGURATION_DRIFT)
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
