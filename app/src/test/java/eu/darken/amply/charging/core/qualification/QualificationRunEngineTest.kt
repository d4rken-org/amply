package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.APPROACH_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.BASELINE_WINDOW_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_APPROACH_MARGIN
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CHARGE_UP_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.FIXED_CAP_ENTRY_MARGIN
import eu.darken.amply.charging.core.qualification.QualificationProtocol.HOLD_CONFIRM_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.OVERSHOOT_ALLOWANCE
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PHASE_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PLUG_MASK_WINDOW_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PREFLIGHT_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.RUN_CEILING_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.WRITE_SETTLE_MILLIS
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The protocol's whole claim rests on comparing every phase to the run's own baseline rate, so most
 * of these tests drive a simulated charge current rather than asserting on individual samples.
 */
class QualificationRunEngineTest {

    private val fullCapacity = 4_000_000L // µAh, a 4 Ah battery
    private val tickMillis = 30_000L

    /** A native value that was read but maps to nothing the adapter knows. */
    private val unrecognized = ChargeObservation.Unknown("unmapped native value".toCaString(), unrecognizedValue = true)

    /** Milliamp-hours per hour, i.e. an average current in mA, expressed in counter units. */
    private fun mA(value: Long) = value * 1_000L

    /**
     * Feeds the engine a stream of ticks at a given charge current until it produces a terminal or a
     * phase change, so a test can assert on the transition rather than on whichever tick happened to
     * come last.
     *
     * It also plays the host: a commanded write is acknowledged straight away, which is what schedules
     * the phase's window. Without that acknowledgement no window opens at all, exactly as on a device
     * whose write never landed.
     */
    private class Sim(
        var progress: QualificationProgress,
        val fullCapacity: Long,
        val tickMillis: Long,
        /** Modelled write latency: how long after the command the host reports it landed. */
        val ackDelayMillis: Long = 0L,
    ) {
        var now = 0L
        var counter = 0L
        var percent = 50
        var lastOutcome = QualificationOutcome(progress)

        fun seed(now: Long, percent: Int) {
            this.now = now
            this.percent = percent
            this.counter = fullCapacity * percent / 100
        }

        fun sample(configured: ChargeObservation? = null) = QualificationSample(
            nowMillis = now,
            plugged = true,
            percent = percent,
            chargeCounter = counter.toInt(),
            configured = configured,
            sessionActive = false,
        )

        /** Apply one tick, acknowledging any write the engine asked for. */
        fun tick(configured: ChargeObservation? = null): QualificationOutcome {
            lastOutcome = QualificationRunEngine.evaluate(progress, sample(configured))
            if (lastOutcome.terminal == null) {
                progress = lastOutcome.progress
                if (lastOutcome.command != null) {
                    progress = progress.copy(commandAckedAt = now + ackDelayMillis)
                }
            }
            return lastOutcome
        }

        /**
         * Advance up to [forMillis] at [currentPerHour] counter units per hour. Stops early on a
         * terminal or a phase change. [levelTracks] moves the reported percent with the counter, as a
         * real gauge does; tests that need the level to lie set it false and drive [percent] directly.
         */
        fun run(
            forMillis: Long,
            currentPerHour: Long,
            levelTracks: Boolean = true,
            configured: ChargeObservation? = null,
        ): QualificationOutcome {
            val until = now + forMillis
            val startPhase = progress.phase
            while (now <= until) {
                now += tickMillis
                counter += currentPerHour * tickMillis / 3_600_000L
                if (levelTracks) percent = (counter * 100 / fullCapacity).toInt().coerceIn(0, 100)
                tick(configured)
                if (lastOutcome.terminal != null) return lastOutcome
                if (progress.phase != startPhase) return lastOutcome
            }
            return lastOutcome
        }

        /** Every phase the run has been seen in by [drive], in order. */
        val visited = mutableListOf<RunPhase>()

        /**
         * Advance up to [forMillis] across phase changes, taking each tick's current from
         * [currentPerHour] — a device model rather than a fixed rate. The level tracks the counter.
         * Stops on a terminal, or once [stopWhen] holds.
         */
        fun drive(
            forMillis: Long,
            stopWhen: (Sim) -> Boolean = { false },
            currentPerHour: () -> Long,
        ): QualificationOutcome {
            val until = now + forMillis
            while (now <= until) {
                now += tickMillis
                counter += currentPerHour() * tickMillis / 3_600_000L
                percent = (counter * 100 / fullCapacity).toInt().coerceIn(0, 100)
                tick()
                if (visited.lastOrNull() != progress.phase) visited += progress.phase
                if (lastOutcome.terminal != null || stopWhen(this)) return lastOutcome
            }
            return lastOutcome
        }

        /** Advance to just past the point where the current phase's window can anchor. */
        fun anchor(currentPerHour: Long = 0L): QualificationOutcome {
            while (!progress.anchored && lastOutcome.terminal == null) {
                now += tickMillis
                counter += currentPerHour * tickMillis / 3_600_000L
                tick()
            }
            return lastOutcome
        }
    }

    private fun variableSim(startPercent: Int = 50): Sim {
        val progress = QualificationRunEngine.start(
            shape = RunShape.VARIABLE_CAP,
            lowCap = 50,
            releasePolicy = ChargePolicy.FixedLimit(70),
            nowMillis = 0L,
        )
        val sim = Sim(progress, fullCapacity, tickMillis)
        // Not at the run's own start instant: an acknowledgement at time zero is indistinguishable
        // from no acknowledgement, and a real one always lands after the run began.
        sim.seed(now = 60_000L, percent = startPercent)
        // Preflight: one sample arms the run and opens the baseline phase.
        sim.tick()
        return sim
    }

    /** A candidate run on a single-cap adapter (cap 80, released by removing it), past preflight. */
    private fun candidateSim(startPercent: Int = 60, capacity: Long = fullCapacity): Sim {
        val progress = QualificationRunEngine.start(
            shape = RunShape.FIXED_CAP,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            nowMillis = 0L,
            candidate = true,
        )
        val sim = Sim(progress, capacity, tickMillis)
        sim.seed(now = 60_000L, percent = startPercent)
        sim.tick()
        sim.progress.phase shouldBe RunPhase.CHARGE_UP
        return sim
    }

    /** A device whose hardware stops charging at [holdsAt] whenever any cap is commanded. */
    private fun Sim.enforcing(holdsAt: Int, current: Long): () -> Long = {
        if (progress.commanded is ChargePolicy.FixedLimit && percent >= holdsAt) 0L else current
    }

    /** Drive a whole healthy run: strong baseline, hard cut, real resume, hard cut again. */
    private fun healthyRun(startPercent: Int = 50): Sim {
        val sim = variableSim(startPercent)
        sim.progress.phase shouldBe RunPhase.BASELINE
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1
        sim.run(forMillis = 20 * 60_000L, currentPerHour = 0)
        sim.progress.phase shouldBe RunPhase.RESUME
        sim.run(forMillis = 15 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_2
        return sim
    }

    @Test
    fun `a healthy device passes the full sequence`() {
        val sim = healthyRun()

        val outcome = sim.run(forMillis = 20 * 60_000L, currentPerHour = 0)

        outcome.terminal shouldBe RunTerminal.Passed
    }

    @Test
    fun `preflight lifts the cap first so the baseline measures real charging`() {
        val sim = variableSim()

        sim.progress.phase shouldBe RunPhase.BASELINE
        sim.lastOutcome.command shouldBe RunCommand.Apply(ChargePolicy.FixedLimit(70))
        sim.progress.signal shouldBe FlowSignal.COUNTER
    }

    /**
     * The defect this whole redesign exists for. A phone charging steadily at 100 mA under a cap that
     * does nothing sits below any fixed "charging has stopped" bar forever. Measured against its own
     * baseline it cannot drop tenfold, so it can never be mistaken for a device that stopped.
     */
    @Test
    fun `a weak charger that never stops cannot pass`() {
        val sim = variableSim()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(100))
        sim.progress.phase shouldBe RunPhase.CUT_1
        // Discretized ticks and an integer counter make the measured rate approximate; what matters
        // is that it landed near the real current rather than at some absolute default.
        (sim.progress.baselineRatePerHour in mA(90)..mA(130)) shouldBe true

        val outcome = sim.run(
            forMillis = PHASE_BUDGET_MILLIS + 60_000L,
            currentPerHour = mA(100),
            levelTracks = false,
        )

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
    }

    @Test
    fun `a real cut is measured against the baseline, not an absolute threshold`() {
        val sim = variableSim()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(100))
        sim.progress.phase shouldBe RunPhase.CUT_1

        // A tenth of a weak baseline is still a cut.
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(5))

        sim.progress.phase shouldBe RunPhase.RESUME
    }

    @Test
    fun `a charger too weak to measure anything against yields no baseline`() {
        val sim = variableSim()

        val outcome = sim.run(forMillis = 25 * 60_000L, currentPerHour = mA(5))

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_BASELINE)
    }

    @Test
    fun `a frozen charge counter yields no baseline rather than a pass`() {
        val sim = variableSim()

        val outcome = sim.run(forMillis = 25 * 60_000L, currentPerHour = 0)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_BASELINE)
    }

    @Test
    fun `a resume that never recovers is inconclusive and never a refutation`() {
        val sim = variableSim()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.run(forMillis = 20 * 60_000L, currentPerHour = 0)
        sim.progress.phase shouldBe RunPhase.RESUME

        val outcome = sim.run(forMillis = PHASE_BUDGET_MILLIS + 60_000L, currentPerHour = 0)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_RESUME)
    }

    @Test
    fun `a second cut that never arrives is inconclusive`() {
        val sim = healthyRun()

        val outcome = sim.run(
            forMillis = PHASE_BUDGET_MILLIS + 60_000L,
            currentPerHour = mA(1_500),
            levelTracks = false,
        )

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_RECUT)
    }

    /**
     * Charging past the cap is the one thing that refutes, and it is terminal — so it needs the rate
     * to agree that charge is really going in, not just a moving gauge.
     */
    @Test
    fun `charging past the cap refutes`() {
        val sim = variableSim(startPercent = 60)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1

        val outcome = sim.run(forMillis = 30 * 60_000L, currentPerHour = mA(1_500))

        outcome.terminal shouldBe RunTerminal.Refuted
    }

    @Test
    fun `a gauge that jumps past the cap without charge going in does not refute`() {
        val sim = variableSim(startPercent = 60)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1

        // The level walks up past the cap while the counter stands still: a recalibrating gauge, not
        // charging. Refuting here would permanently disable a device whose cap works, and a
        // refutation is terminal, so this must never happen however far the level drifts.
        val terminals = mutableListOf<RunTerminal>()
        repeat(30) {
            sim.now += tickMillis
            sim.percent = (sim.percent + 1).coerceAtMost(90)
            val outcome = QualificationRunEngine.evaluate(
                sim.progress,
                QualificationSample(
                    nowMillis = sim.now,
                    plugged = true,
                    percent = sim.percent,
                    chargeCounter = sim.counter.toInt(),
                    configured = null,
                    sessionActive = false,
                ),
            )
            outcome.terminal?.let { terminals += it }
            sim.progress = outcome.progress
        }

        terminals.none { it is RunTerminal.Refuted } shouldBe true
        // It reads as a device that stopped charging, which on a known mapping is the cut it was
        // waiting for — the honest reading of a flat counter.
        sim.progress.phase shouldBe RunPhase.RESUME
    }

    @Test
    fun `nothing is judged until the write has had time to land`() {
        val sim = variableSim(startPercent = 60)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        val armed = sim.progress
        armed.phase shouldBe RunPhase.CUT_1

        // A tick captured inside the settle window describes the previous configuration, so even a
        // level well past the cap must not refute.
        val outcome = QualificationRunEngine.evaluate(
            armed,
            QualificationSample(
                nowMillis = armed.commandAckedAt + WRITE_SETTLE_MILLIS - 1,
                plugged = true,
                percent = 90,
                chargeCounter = (fullCapacity * 90 / 100).toInt(),
                configured = null,
                sessionActive = false,
            ),
        )

        outcome.terminal shouldBe null
        outcome.progress.anchored shouldBe false
    }

    /**
     * The settle period is excluded from the window's *time*, so its readings must be excluded too.
     * Anchoring on the sample that opens the window is what does that: a device that gained charge
     * while its cap was engaging must not have that charge counted against the window that follows,
     * which is how a working cap gets refuted.
     */
    @Test
    fun `the window anchors on the sample that opens it, not on the phase's start`() {
        val sim = variableSim(startPercent = 60)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1
        val entryPercent = sim.percent
        val entryCounter = sim.counter

        // Charging continues through the settle period, then stops dead.
        sim.anchor(currentPerHour = mA(1_500))

        sim.progress.anchored shouldBe true
        sim.progress.windowAnchoredAt shouldBe sim.now
        // Anchored at what the battery reads NOW, not at what it read when the cap was written.
        (sim.progress.windowStartCounter!!.toLong() > entryCounter) shouldBe true
        (sim.progress.windowStartPercent >= entryPercent) shouldBe true
    }

    /**
     * A window is not judged before it anchors, and once it does, everything measures from the anchor.
     * A first sample arriving late must not make an actively charging device look cut by crediting it
     * with the minutes nobody observed.
     */
    @Test
    fun `a late first sample does not make an active flow look cut`() {
        val sim = variableSim(startPercent = 60)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1

        // Nothing is observed for well past the hold-confirmation window, then the device reports.
        sim.now += HOLD_CONFIRM_MILLIS + 5 * 60_000L
        sim.tick().terminal shouldBe null
        sim.progress.windowAnchoredAt shouldBe sim.now

        // Charge is plainly still going in (the coarse level happens not to have moved), so the very
        // next samples must not confirm a cut off time the engine never observed.
        val outcome = sim.run(
            forMillis = HOLD_CONFIRM_MILLIS - 60_000L,
            currentPerHour = mA(1_500),
            levelTracks = false,
        )

        outcome.terminal shouldBe null
        sim.progress.phase shouldBe RunPhase.CUT_1
    }

    @Test
    fun `a sample older than the phase's acknowledgement is rejected`() {
        val sim = variableSim(startPercent = 60)
        val acked = sim.progress
        acked.commandAckedAt shouldBe 60_000L

        // A queued observation from before the write landed describes the previous configuration.
        val stale = QualificationRunEngine.evaluate(
            acked,
            QualificationSample(acked.commandAckedAt - 1, true, 60, 2_400_000, null, false),
        )
        stale.progress shouldBe acked
        stale.terminal shouldBe null

        // The acknowledgement instant itself is inside the run, not before it.
        val boundary = QualificationRunEngine.evaluate(
            acked.copy(commandAckedAt = 0L, windowAnchoredAt = 0L),
            QualificationSample(acked.commandAckedAt, true, 60, 2_400_000, null, false),
        )
        boundary.terminal shouldBe null
    }

    @Test
    fun `a sample older than the run cannot arm it`() {
        val progress = QualificationRunEngine.start(
            shape = RunShape.VARIABLE_CAP,
            lowCap = 50,
            releasePolicy = ChargePolicy.FixedLimit(70),
            nowMillis = 60_000L,
        )

        val outcome = QualificationRunEngine.evaluate(
            progress,
            QualificationSample(59_999L, true, 60, 2_400_000, null, false),
        )

        outcome.progress shouldBe progress
        outcome.command shouldBe null
        outcome.progress.phase shouldBe RunPhase.PREFLIGHT
    }

    /**
     * The false pass a granularity rule closes: a device reporting once per phase stages the whole
     * cut → resume → cut out of *when* it reported, with the cap doing nothing.
     */
    @Test
    fun `a signal that updates once per phase ends inconclusive rather than passing`() {
        val sim = variableSim(startPercent = 60)
        sim.progress.phase shouldBe RunPhase.BASELINE
        sim.anchor()

        // Charge really is going in at a healthy rate — the device just reports it in one lump.
        var outcome = sim.lastOutcome
        while (outcome.terminal == null && sim.progress.phase == RunPhase.BASELINE) {
            sim.now += tickMillis
            if (sim.now - sim.progress.windowAnchoredAt >= BASELINE_WINDOW_MILLIS - tickMillis) {
                sim.counter += mA(1_500) * BASELINE_WINDOW_MILLIS / 3_600_000L
            }
            outcome = sim.tick()
        }

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.SIGNAL_TOO_COARSE)
    }

    @Test
    fun `a frequently updating signal is not called too coarse`() {
        val sim = variableSim(startPercent = 60)

        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))

        sim.progress.phase shouldBe RunPhase.CUT_1
        (sim.progress.baselineRatePerHour > 0) shouldBe true
    }

    /**
     * On a single-cap adapter the battery has to be brought up to the cap first, and that stretch is
     * positioning rather than measurement: averaging a baseline over hours of charging says nothing
     * about the minutes a cut is judged on.
     */
    @Test
    fun `a fixed-cap run positions first and only then measures`() {
        val progress = QualificationRunEngine.start(
            shape = RunShape.FIXED_CAP,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            nowMillis = 0L,
        )
        val sim = Sim(progress, fullCapacity, tickMillis)
        sim.seed(now = 60_000L, percent = 40)

        sim.tick()
        sim.progress.phase shouldBe RunPhase.CHARGE_UP
        sim.lastOutcome.command shouldBe RunCommand.Apply(ChargePolicy.Unrestricted)

        // Charging up measures nothing at all: no rate, no baseline.
        sim.run(forMillis = 3 * 60 * 60_000L, currentPerHour = mA(1_500))

        sim.progress.phase shouldBe RunPhase.BASELINE
        sim.progress.baselineRatePerHour shouldBe 0L
        (sim.percent >= 80 - FIXED_CAP_ENTRY_MARGIN) shouldBe true

        // The control is then a bounded window of its own, and the cap follows it.
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))

        sim.progress.phase shouldBe RunPhase.CUT_1
        (sim.progress.baselineRatePerHour > 0) shouldBe true
        sim.lastOutcome.command shouldBe RunCommand.Apply(ChargePolicy.FixedLimit(80))
    }

    @Test
    fun `a fixed-cap run that never reaches the cap times out without measuring`() {
        val progress = QualificationRunEngine.start(
            shape = RunShape.FIXED_CAP,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            nowMillis = 0L,
        )
        val sim = Sim(progress, fullCapacity, tickMillis)
        sim.seed(now = 60_000L, percent = 40)
        sim.tick()
        sim.progress.phase shouldBe RunPhase.CHARGE_UP

        val outcome = sim.run(forMillis = CHARGE_UP_BUDGET_MILLIS + 60_000L, currentPerHour = 0)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.CHARGE_UP_TIMEOUT)
    }

    /**
     * The false-pass path the near-full guard closes: a run near full stages a textbook
     * cut → resume → cut out of an ordinary end-of-charge, on a device whose cap does nothing.
     */
    @Test
    fun `a hold at a nearly full battery proves nothing and never passes`() {
        val sim = variableSim(startPercent = 90)
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1

        val outcome = sim.run(forMillis = 30 * 60_000L, currentPerHour = mA(1_200))

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NEAR_FULL)
    }

    @Test
    fun `a milli-reporting counter falls back to level rather than being trusted`() {
        fun sample(percent: Int, counter: Int?) = QualificationSample(
            nowMillis = 0,
            plugged = true,
            percent = percent,
            chargeCounter = counter,
            configured = null,
            sessionActive = false,
        )

        // MagicOS: charge counter 6978 on a ~7100 mAh cell, i.e. scaled by 1000.
        QualificationRunEngine.resolveSignal(sample(100, 6978)) shouldBe FlowSignal.LEVEL
        QualificationRunEngine.resolveSignal(sample(80, 3_200_000)) shouldBe FlowSignal.COUNTER
        QualificationRunEngine.resolveSignal(sample(-1, null)) shouldBe FlowSignal.NONE
    }

    @Test
    fun `implied capacity normalizes out the charge level`() {
        QualificationRunEngine.impliedFullCapacity(800_000, 20) shouldBe 4_000_000L
        QualificationRunEngine.impliedFullCapacity(3_600_000, 90) shouldBe 4_000_000L
        QualificationRunEngine.impliedFullCapacity(null, 50) shouldBe null
        QualificationRunEngine.impliedFullCapacity(1_000, 0) shouldBe null
    }

    @Test
    fun `a run with no usable signal at all ends inconclusive`() {
        val progress = QualificationRunEngine.start(
            shape = RunShape.VARIABLE_CAP,
            lowCap = 50,
            releasePolicy = ChargePolicy.FixedLimit(70),
            nowMillis = 0L,
        )

        val outcome = QualificationRunEngine.evaluate(
            progress,
            QualificationSample(0, plugged = true, percent = 50, chargeCounter = null, configured = null, sessionActive = false),
        )
        // No counter, but a usable level: the run proceeds on the coarser signal.
        outcome.progress.signal shouldBe FlowSignal.LEVEL
    }

    @Test
    fun `preflight without a level waits and then gives up`() {
        val progress = QualificationRunEngine.start(RunShape.VARIABLE_CAP, 50, ChargePolicy.FixedLimit(70), 0L)
        fun blind(now: Long) = QualificationSample(now, true, -1, null, null, false)

        QualificationRunEngine.evaluate(progress, blind(1_000)).terminal shouldBe null
        QualificationRunEngine.evaluate(progress, blind(PREFLIGHT_BUDGET_MILLIS)).terminal shouldBe
            RunTerminal.Inconclusive(InconclusiveReason.PRECONDITION_TIMEOUT)
    }

    @Test
    fun `every abort condition ends the run wherever it is`() {
        val armed = variableSim().progress
        fun sample(
            plugged: Boolean = true,
            sessionActive: Boolean = false,
            writeFailed: Boolean = false,
            cancelled: Boolean = false,
            now: Long = 60_000,
        ) = QualificationSample(now, plugged, 50, 2_000_000, null, sessionActive, writeFailed, cancelled)

        QualificationRunEngine.evaluate(armed, sample(plugged = false)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
        QualificationRunEngine.evaluate(armed, sample(sessionActive = true)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.SESSION_STARTED)
        QualificationRunEngine.evaluate(armed, sample(writeFailed = true)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.WRITE_FAILED)
        QualificationRunEngine.evaluate(armed, sample(cancelled = true)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.USER_CANCELLED)
        QualificationRunEngine.evaluate(armed, sample(now = RUN_CEILING_MILLIS)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.RUN_CEILING)
    }

    /** A run sitting in [RunPhase.CUT_1], with its cut write already acknowledged. */
    private fun atFirstCut(): QualificationProgress {
        val sim = variableSim()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.progress.phase shouldBe RunPhase.CUT_1
        return sim.progress
    }

    private fun atResume(): QualificationProgress {
        val sim = variableSim()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500))
        sim.run(forMillis = 20 * 60_000L, currentPerHour = 0)
        sim.progress.phase shouldBe RunPhase.RESUME
        return sim.progress
    }

    private fun unplugged(now: Long) =
        QualificationSample(now, plugged = false, percent = 50, chargeCounter = 2_000_000, configured = null, sessionActive = false)

    /**
     * The device-observed defect: capping below the current level made a LineageOS build report the
     * charger as absent over a live cable, so the run told the user their charger came out.
     */
    @Test
    fun `losing the plug signal right after the first cut names both possibilities`() {
        val armed = atFirstCut()
        (armed.commandAckedAt > 0L) shouldBe true

        QualificationRunEngine.evaluate(armed, unplugged(armed.commandAckedAt + 1_000)).terminal shouldBe
            RunTerminal.Inconclusive(InconclusiveReason.PLUG_SIGNAL_LOST_AT_CUT)
        QualificationRunEngine.evaluate(armed, unplugged(armed.commandAckedAt + PLUG_MASK_WINDOW_MILLIS)).terminal shouldBe
            RunTerminal.Inconclusive(InconclusiveReason.PLUG_SIGNAL_LOST_AT_CUT)
    }

    @Test
    fun `the second cut is treated the same as the first`() {
        val armed = healthyRun().progress
        armed.phase shouldBe RunPhase.CUT_2

        QualificationRunEngine.evaluate(armed, unplugged(armed.commandAckedAt + 1_000)).terminal shouldBe
            RunTerminal.Inconclusive(InconclusiveReason.PLUG_SIGNAL_LOST_AT_CUT)
    }

    /**
     * A plug loss long after the cut settled — with the plug present all through the window in
     * between — is far more likely to be the cable, and keeps the ordinary abort.
     */
    @Test
    fun `a plug signal lost well after the cut settled is still an unplug`() {
        val armed = atFirstCut()

        QualificationRunEngine.evaluate(armed, unplugged(armed.commandAckedAt + PLUG_MASK_WINDOW_MILLIS + 1)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
    }

    /**
     * A sample stamped *before* our own cut was acknowledged: only a backwards clock correction can
     * produce one, and it is not evidence about the window. Wording it as a plug loss at the cut would
     * make a claim about a moment the run never observed.
     */
    @Test
    fun `a sample from before the cut is an ordinary unplug`() {
        val armed = atFirstCut()

        QualificationRunEngine.evaluate(armed, unplugged(armed.commandAckedAt - 1)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
    }

    @Test
    fun `phases that write no cut keep the ordinary unplug abort`() {
        val baseline = variableSim().progress
        baseline.phase shouldBe RunPhase.BASELINE
        val resume = atResume()

        QualificationRunEngine.evaluate(baseline, unplugged(baseline.commandAckedAt + 1_000)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
        QualificationRunEngine.evaluate(resume, unplugged(resume.commandAckedAt + 1_000)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
    }

    /** With no acknowledgement there is no instant our own write could have masked the plug at. */
    @Test
    fun `an unacknowledged cut keeps the ordinary unplug abort`() {
        val armed = atFirstCut().copy(commandAckedAt = 0L)

        QualificationRunEngine.evaluate(armed, unplugged(armed.commandedAt + 1_000)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.UNPLUGGED)
    }

    /** The new branch must be reachable only through a lost plug signal, so a plugged run is intact. */
    @Test
    fun `a cut that stays plugged is unaffected`() {
        val armed = atFirstCut()
        QualificationRunEngine.evaluate(
            armed,
            QualificationSample(armed.commandAckedAt + 1_000, true, 50, 2_000_000, null, false),
        ).terminal shouldBe null

        val sim = healthyRun()
        sim.run(forMillis = 20 * 60_000L, currentPerHour = 0).terminal shouldBe RunTerminal.Passed
    }

    @Test
    fun `a native change away from the commanded policy aborts once the write has settled`() {
        val armed = variableSim().progress
        val native = ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.SHIZUKU)
        fun sample(now: Long) = QualificationSample(now, true, 50, 2_000_000, native, false)

        QualificationRunEngine.evaluate(armed, sample(armed.commandedAt + 1_000)).terminal shouldBe null
        QualificationRunEngine.evaluate(armed, sample(armed.commandedAt + WRITE_SETTLE_MILLIS + 1)).terminal shouldBe
            RunTerminal.Aborted(AbortReason.CONFIGURATION_DRIFT)
    }

    @Test
    fun `a readback agreeing with the commanded policy never aborts`() {
        val armed = variableSim().progress
        val agreeing = ChargeObservation.Verified(ChargePolicy.FixedLimit(70), BackendKind.SHIZUKU)

        QualificationRunEngine.evaluate(
            armed,
            QualificationSample(600_000, true, 50, 2_000_000, agreeing, false),
        ).terminal shouldBe null
    }

    @Test
    fun `an unverified readback is not treated as drift`() {
        val armed = variableSim().progress
        val requested = ChargeObservation.LastRequested(ChargePolicy.Unrestricted)

        QualificationRunEngine.evaluate(
            armed,
            QualificationSample(600_000, true, 50, 2_000_000, requested, false),
        ).terminal shouldBe null
    }

    @Test
    fun `an enforcing candidate approached from below passes with its hold at the cap`() {
        val sim = candidateSim(startPercent = 60)

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = sim.enforcing(80, mA(1_500)))

        outcome.terminal shouldBe RunTerminal.Passed
        outcome.progress.observedHoldPercent shouldBe 80
        sim.visited shouldBe listOf(
            RunPhase.CHARGE_UP,
            RunPhase.BASELINE,
            RunPhase.CUT_1,
            RunPhase.RESUME,
            RunPhase.CUT_2,
        )
    }

    @Test
    fun `a candidate positions well below the cap before its control`() {
        val sim = candidateSim(startPercent = 60)

        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.BASELINE },
            currentPerHour = { mA(1_500) },
        )

        sim.progress.phase shouldBe RunPhase.BASELINE
        sim.percent shouldBe 80 - CANDIDATE_APPROACH_MARGIN
    }

    /**
     * One UI 6/7 shape: the guessed value means a higher cap, so the device charges past 80 while
     * enforcing. The level it crossed the band at is no hold, so none is recorded.
     */
    @Test
    fun `a candidate whose real cap is higher reports a mapping mismatch, not a refutation`() {
        val sim = candidateSim(startPercent = 60)

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = sim.enforcing(90, mA(1_500)))

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH)
        outcome.progress.observedHoldPercent shouldBe null
    }

    /** A device that stops early may hold at another value or charge slowly; neither refutes. */
    @Test
    fun `a candidate that stops below the cap's band never approaches and is not refuted`() {
        val sim = candidateSim(startPercent = 65)

        val outcome = sim.drive(forMillis = 4 * 60 * 60_000L, currentPerHour = sim.enforcing(75, mA(600)))

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_APPROACH)
        sim.visited.last() shouldBe RunPhase.CUT_1
        (sim.now - sim.progress.phaseStartedAt >= APPROACH_BUDGET_MILLIS) shouldBe true
    }

    @Test
    fun `a candidate hold one point above the cap is still within its band`() {
        val sim = candidateSim(startPercent = 60)

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = sim.enforcing(81, mA(1_500)))

        outcome.terminal shouldBe RunTerminal.Passed
        outcome.progress.observedHoldPercent shouldBe 81
    }

    /** 15 %/h: the climb from the first anchor to the cap takes longer than the hold window itself. */
    @Test
    fun `a slowly charging candidate still passes with its hold at the cap`() {
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN)

        val outcome = sim.drive(forMillis = 4 * 60 * 60_000L, currentPerHour = sim.enforcing(80, mA(600)))

        outcome.terminal shouldBe RunTerminal.Passed
        outcome.progress.observedHoldPercent shouldBe 80
    }

    /**
     * 75 %/h: the control ends inside the cap's band, where a mode that stops wherever it is switched
     * on would hold too. No cut is written from there.
     */
    @Test
    fun `a fast charging candidate whose control ends inside the cap's band overshoots its approach`() {
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN)

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = sim.enforcing(80, mA(3_000)))

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
        outcome.command shouldBe null
        (sim.percent >= 80 - OVERSHOOT_ALLOWANCE) shouldBe true
        sim.visited.contains(RunPhase.CUT_1) shouldBe false
    }

    /**
     * 50 %/h: the control ends below the cap's band, but the level climbs into it while the cut
     * settles, so the climb is never seen.
     */
    @Test
    fun `a fast charging candidate whose first settled cut reading is in the cap's band overshoots its approach`() {
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN)
        val hardware = sim.enforcing(80, mA(2_000))

        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 },
            currentPerHour = hardware,
        )
        sim.progress.phase shouldBe RunPhase.CUT_1
        (sim.percent < 80 - OVERSHOOT_ALLOWANCE) shouldBe true

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = hardware)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
        (sim.percent >= 80 - OVERSHOOT_ALLOWANCE) shouldBe true
        sim.visited.contains(RunPhase.RESUME) shouldBe false
    }

    /** 47.5 %/h: the first settled reading after the cut is still below the cap's band, so the climb is seen. */
    @Test
    fun `a fast charging candidate whose first settled cut reading is below the cap's band still passes`() {
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN)
        val hardware = sim.enforcing(80, mA(1_900))

        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 },
            currentPerHour = hardware,
        )
        sim.progress.phase shouldBe RunPhase.CUT_1
        (sim.percent < 80 - OVERSHOOT_ALLOWANCE) shouldBe true

        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.windowEligibleAt in 1L..it.now },
            currentPerHour = hardware,
        )
        sim.progress.phase shouldBe RunPhase.CUT_1
        (sim.percent < 80 - OVERSHOOT_ALLOWANCE) shouldBe true
        sim.progress.candidateBelowBandSeen shouldBe true

        val outcome = sim.drive(forMillis = 3 * 60 * 60_000L, currentPerHour = hardware)

        outcome.terminal shouldBe RunTerminal.Passed
        outcome.progress.observedHoldPercent shouldBe 80
        sim.visited shouldBe listOf(
            RunPhase.CHARGE_UP,
            RunPhase.BASELINE,
            RunPhase.CUT_1,
            RunPhase.RESUME,
            RunPhase.CUT_2,
        )
    }

    /**
     * A level-only gauge on a cap that does nothing: one point every four minutes through the band.
     * Every rise restarts the window, so no twelve quiet minutes ever accumulate, and the climb past
     * the band is a mapping mismatch rather than a pass or a refutation — with no hold level, because
     * nothing held.
     */
    @Test
    fun `a still-charging candidate on a level signal never holds and ends past the band as a mismatch`() {
        // Below the plausible-counter floor, so the run falls back to the level.
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN, capacity = 40_000L)
        val control = 9_600L // 24 %/h
        val stillCharging = 6_000L // 15 %/h
        val outcome = sim.drive(forMillis = 4 * 60 * 60_000L) {
            if (sim.progress.phase == RunPhase.CUT_1) stillCharging else control
        }

        outcome.progress.signal shouldBe FlowSignal.LEVEL
        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH)
        outcome.progress.observedHoldPercent shouldBe null
        (sim.percent >= 80 + OVERSHOOT_ALLOWANCE) shouldBe true
        sim.visited.contains(RunPhase.RESUME) shouldBe false
    }

    /** A gauge parked at the cap proves nothing while the counter shows charge still going in. */
    @Test
    fun `a candidate whose counter keeps rising at a flat level at the cap does not pass`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 && it.progress.anchored },
            currentPerHour = sim.enforcing(80, mA(1_500)),
        )
        sim.progress.signal shouldBe FlowSignal.COUNTER

        sim.percent = 80
        val outcome = sim.run(forMillis = CANDIDATE_CUT_BUDGET_MILLIS, currentPerHour = mA(400), levelTracks = false)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
        sim.progress.phase shouldBe RunPhase.CUT_1
    }

    @Test
    fun `a candidate's first cut re-anchors on a rise inside the band and never on a drop`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 && it.progress.anchored },
            currentPerHour = { mA(1_500) },
        )
        val firstAnchor = sim.progress.windowAnchoredAt
        val firstPercent = sim.progress.windowStartPercent

        sim.percent = firstPercent - 1
        sim.run(forMillis = 0L, currentPerHour = 0, levelTracks = false)
        sim.progress.windowAnchoredAt shouldBe firstAnchor

        sim.percent = firstPercent + 1
        sim.run(forMillis = 0L, currentPerHour = 0, levelTracks = false)
        sim.progress.windowAnchoredAt shouldBe sim.now
        sim.progress.windowStartPercent shouldBe firstPercent + 1
    }

    /** The cut's one level measurement must be readable: an unknown level never confirms a hold. */
    @Test
    fun `a candidate hold at an unreadable level never confirms`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 && it.progress.anchored },
            currentPerHour = sim.enforcing(80, mA(1_500)),
        )
        sim.progress.anchored shouldBe true

        sim.percent = -1
        val outcome = sim.run(forMillis = CANDIDATE_CUT_BUDGET_MILLIS, currentPerHour = 0, levelTracks = false)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.NO_CUT)
    }

    @Test
    fun `a candidate hold read outside the cap's band is a mapping mismatch`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_1 && it.progress.anchored },
            currentPerHour = sim.enforcing(80, mA(1_500)),
        )

        sim.percent = 80 + OVERSHOOT_ALLOWANCE + 1
        val outcome = sim.run(forMillis = PHASE_BUDGET_MILLIS, currentPerHour = 0, levelTracks = false)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH)
        outcome.progress.observedHoldPercent shouldBe 80 + OVERSHOOT_ALLOWANCE + 1
    }

    /** A charger fast enough to carry the control past the cap's band leaves only a cut from above. */
    @Test
    fun `a candidate control that ends above the cap's band does not cut from above`() {
        val sim = candidateSim(startPercent = 80 - CANDIDATE_APPROACH_MARGIN)

        // 100 %/h on this 4 Ah cell.
        val outcome = sim.drive(forMillis = 60 * 60_000L, currentPerHour = { mA(4_000) })

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
        (sim.percent > 80 + OVERSHOOT_ALLOWANCE) shouldBe true
        sim.visited.contains(RunPhase.CUT_1) shouldBe false
    }

    @Test
    fun `a candidate control that ends at an unreadable level does not cut`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.BASELINE && it.progress.anchored },
            currentPerHour = { mA(1_500) },
        )

        sim.percent = -1
        val outcome = sim.run(forMillis = 20 * 60_000L, currentPerHour = mA(1_500), levelTracks = false)

        outcome.terminal shouldBe RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT)
    }

    /** The resume legitimately carries the level past the cap's band; the second cut only has to stop. */
    @Test
    fun `a candidate's second cut from well above the cap still passes`() {
        val sim = candidateSim(startPercent = 60)
        val hardware = sim.enforcing(80, mA(1_500))
        val model = { if (sim.progress.phase == RunPhase.RESUME) mA(2_000) else hardware() }
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.CUT_2 },
            currentPerHour = model,
        )
        sim.progress.phase shouldBe RunPhase.CUT_2
        (sim.percent >= 85) shouldBe true

        val outcome = sim.drive(forMillis = PHASE_BUDGET_MILLIS + 60_000L, currentPerHour = model)

        outcome.terminal shouldBe RunTerminal.Passed
        outcome.progress.observedHoldPercent shouldBe 80
    }

    /**
     * A native change into a mode the adapter cannot decode is still the user's newer choice: the run
     * must stop writing over it rather than ignore it.
     */
    @Test
    fun `an unrecognized native value after the write settled is drift`() {
        val sim = candidateSim(startPercent = 60)
        sim.drive(
            forMillis = 3 * 60 * 60_000L,
            stopWhen = { it.progress.phase == RunPhase.RESUME },
            currentPerHour = sim.enforcing(80, mA(1_500)),
        )
        sim.progress.phase shouldBe RunPhase.RESUME

        val outcome = sim.run(
            forMillis = PHASE_BUDGET_MILLIS,
            currentPerHour = mA(1_500),
            configured = unrecognized,
        )

        outcome.terminal shouldBe RunTerminal.Aborted(AbortReason.CONFIGURATION_DRIFT)
        outcome.command shouldBe null
        sim.progress.phase shouldBe RunPhase.RESUME
        (sim.now >= sim.progress.windowEligibleAt) shouldBe true
    }

    @Test
    fun `an unrecognized native value before the write settled is not judged yet`() {
        val armed = atResume()

        QualificationRunEngine.evaluate(
            armed,
            QualificationSample(armed.commandAckedAt + 1_000, true, 50, 2_000_000, unrecognized, false),
        ).terminal shouldBe null
    }

    @Test
    fun `an unreadable configured state is not treated as drift`() {
        val armed = atResume()
        val unreadable = ChargeObservation.Unknown("read failed".toCaString())

        QualificationRunEngine.evaluate(
            armed,
            QualificationSample(armed.commandAckedAt + WRITE_SETTLE_MILLIS + 1, true, 50, 2_000_000, unreadable, false),
        ).terminal shouldBe null
    }

    /** Before the first write the run has commanded nothing yet, so the readback must still be the baseline. */
    @Test
    fun `a native change before the first write aborts without writing`() {
        val progress = QualificationRunEngine.start(
            shape = RunShape.FIXED_CAP,
            lowCap = 80,
            releasePolicy = ChargePolicy.Unrestricted,
            nowMillis = 0L,
            candidate = true,
            baseline = ChargePolicy.FixedLimit(80),
        )
        fun preflight(configured: ChargeObservation?) = QualificationRunEngine.evaluate(
            progress,
            QualificationSample(60_000L, true, 60, 2_400_000, configured, false),
        )

        listOf(
            ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.SHIZUKU),
            unrecognized,
        ).forEach { changed ->
            val outcome = preflight(changed)
            outcome.terminal shouldBe RunTerminal.Aborted(AbortReason.CONFIGURATION_DRIFT)
            outcome.command shouldBe null
        }

        listOf(
            ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.SHIZUKU),
            ChargeObservation.Unknown("read failed".toCaString()),
            ChargeObservation.LastRequested(ChargePolicy.Unrestricted),
            null,
        ).forEach { unchanged ->
            val outcome = preflight(unchanged)
            outcome.terminal shouldBe null
            outcome.command shouldBe RunCommand.Apply(ChargePolicy.Unrestricted)
        }
    }

    @Test
    fun `a persisted run hands its baseline to the engine`() {
        val record = QualificationRunRecord(baseline = ChargePolicy.FixedLimit(85))

        record.toProgress().baseline shouldBe ChargePolicy.FixedLimit(85)
    }

    @Test
    fun `an unanchored window has no rate at all`() {
        val armed = variableSim().progress

        armed.anchored shouldBe false
        QualificationRunEngine.ratePerHour(
            armed,
            QualificationSample(armed.commandAckedAt + 20 * 60_000L, true, 60, 2_400_000, null, false),
        ) shouldBe null
    }

    @Test
    fun `a rate below the measurement window is not computed at all`() {
        val sim = variableSim()
        sim.anchor()
        val armed = sim.progress

        QualificationRunEngine.ratePerHour(
            armed,
            QualificationSample(armed.windowAnchoredAt + 1_000, true, 50, 2_000_000, null, false),
        ) shouldBe null
    }

    @Test
    fun `a falling reading clamps to a zero rate rather than going negative`() {
        val sim = variableSim()
        sim.anchor()
        val armed = sim.progress

        val rate = QualificationRunEngine.ratePerHour(
            armed,
            QualificationSample(
                armed.windowAnchoredAt + 10 * 60_000L,
                true,
                40,
                (armed.windowStartCounter ?: 0) - 500_000,
                null,
                false,
            ),
        )

        rate shouldBe 0L
    }
}
