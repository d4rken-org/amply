package eu.darken.amply.charging.core.qualification

import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol.APPROACH_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.BASELINE_WINDOW_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_APPROACH_MARGIN
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CHARGE_UP_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CUT_RATE_DROP_FACTOR
import eu.darken.amply.charging.core.qualification.QualificationProtocol.FIXED_CAP_ENTRY_MARGIN
import eu.darken.amply.charging.core.qualification.QualificationProtocol.HOLD_CONFIRM_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.MIN_BASELINE_RATE_CAPACITY_FRACTION_PER_HOUR_DENOMINATOR
import eu.darken.amply.charging.core.qualification.QualificationProtocol.MIN_BASELINE_UPDATES
import eu.darken.amply.charging.core.qualification.QualificationProtocol.MIN_MEASURE_WINDOW_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.MIN_PLAUSIBLE_FULL_MICROAMP_HOURS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.NEAR_FULL_PERCENT
import eu.darken.amply.charging.core.qualification.QualificationProtocol.OVERSHOOT_ALLOWANCE
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PHASE_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PLUG_MASK_WINDOW_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.PREFLIGHT_BUDGET_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.RESUME_RATE_RECOVERY_DIVISOR
import eu.darken.amply.charging.core.qualification.QualificationProtocol.RUN_CEILING_MILLIS
import eu.darken.amply.charging.core.qualification.QualificationProtocol.WRITE_SETTLE_MILLIS

/**
 * One evaluation tick. Everything the protocol depends on, and nothing Android-specific.
 *
 * [configured] is the adapter's configured-state readback, only meaningful on a `SYNC_READBACK`
 * adapter; it exists to catch the user changing the setting natively mid-run. Null disables that
 * check rather than failing the run.
 *
 * [nowMillis], [percent] and [chargeCounter] must describe the **same instant** — the host takes one
 * battery snapshot and timestamps it at that read. A tick whose level was captured minutes ago but
 * whose counter is read fresh at processing time produces a rate over the wrong window, which is
 * exactly the kind of arithmetic this engine has to be able to trust.
 */
data class QualificationSample(
    val nowMillis: Long,
    val plugged: Boolean,
    /** Battery level in percent, or -1 when unknown. An unknown level moves no state. */
    val percent: Int,
    /** Raw charge counter as the platform reported it; may be milli-scaled on a broken ROM. */
    val chargeCounter: Int?,
    val configured: ChargeObservation?,
    val sessionActive: Boolean,
    val writeFailed: Boolean = false,
    val cancelled: Boolean = false,
)

/**
 * Rolling run state, threaded by the caller and persisted between ticks.
 *
 * The measurement window is deliberately split into a **scheduled** opening ([windowEligibleAt]) and
 * the sample that actually **anchored** it ([windowAnchoredAt] and its readings). Nothing is measured
 * from the scheduled time: the readings that go with it do not exist yet, so dividing accumulation
 * since the phase started by the window's length credits the settle period's charging to the window
 * and can refute a working device that gained a point while its cap was engaging. Equally nothing is
 * measured from the phase's start — that is the same error from the other side.
 *
 * Once anchored the window is never re-anchored mid-phase, with one bounded exception: a rate is only
 * meaningful over a known span, and re-anchoring on activity would reintroduce the "long enough
 * without a big enough jump" logic that made a slow charge look like a stopped one.
 *
 * The exception is a candidate's first cut. It delays its anchor until the level has climbed near the
 * cap (see [QualificationRunEngine]'s `anchorOrWait`), then re-anchors on every valid level *rise*
 * inside the cap's band (77..82 for an 80 cap: [QualificationProtocol.OVERSHOOT_ALLOWANCE] below it
 * up to, but excluding, as far above it), so the hold is judged over the window since the last rise
 * rather than over the approach itself. A rise is measured against [lastCandidatePercent], not the
 * anchor: 79 → 78 → 79 rises on its last step even though it ends where it began. That cannot turn a slow
 * charge into a hold: on [FlowSignal.COUNTER] the level is not what is measured, and the counter keeps
 * showing charge going in across a flat level; on [FlowSignal.LEVEL] the baseline already needed
 * [QualificationProtocol.MIN_BASELINE_UPDATES] level changes inside ten minutes, so twelve minutes
 * without a rise spans several of the device's own reporting intervals. A drop never re-anchors, and
 * the phase stays bounded by [QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS] from its write.
 *
 * On [FlowSignal.COUNTER] a candidate window anchored on a sample without a counter is *pending*: it
 * measures nothing, and opens again on the next in-band sample that carries one.
 */
data class QualificationProgress(
    val shape: RunShape,
    val phase: RunPhase,
    val runStartedAt: Long,
    val phaseStartedAt: Long,
    val lowCap: Int,
    val releasePolicy: ChargePolicy,
    val commanded: ChargePolicy? = null,
    /** When the engine *emitted* the phase's command, which is before the write completed. */
    val commandedAt: Long = 0L,
    /** When the host confirmed that command's write landed. Zero while it is unacknowledged. */
    val commandAckedAt: Long = 0L,
    /** The sample that opened the measurement window, and the readings taken from it. */
    val windowAnchoredAt: Long = 0L,
    val windowStartPercent: Int = -1,
    val windowStartCounter: Int? = null,
    /** How often the [signal] was observed *changing* since the window anchored. */
    val windowSignalChanges: Int = 0,
    /** The last [signal] reading seen, so the next one can be told apart from a repeat. */
    val lastSignalValue: Long? = null,
    val signal: FlowSignal = FlowSignal.NONE,
    /**
     * The control: accumulation per hour measured in [RunPhase.BASELINE], in whichever unit [signal]
     * selected. Zero until measured, and a run cannot leave the baseline phase without it.
     */
    val baselineRatePerHour: Long = 0L,
    /** The battery's implied full capacity at baseline, used to bound what counts as a usable rate. */
    val impliedFullCapacity: Long = 0L,
    val candidate: Boolean = false,
    val observedHoldPercent: Int? = null,
    /** A candidate's first cut only: the last valid level seen, so a rise is told from a repeat. */
    val lastCandidatePercent: Int = -1,
    /**
     * A candidate's first cut only: a settled valid sample below the cap's band was seen, so the climb
     * into the band was observed rather than assumed.
     */
    val candidateBelowBandSeen: Boolean = false,
    /**
     * The policy the run owes the user back. Before the first write the configured state must still
     * read as this; null skips that comparison.
     */
    val baseline: ChargePolicy? = null,
) {
    /**
     * When this phase's window becomes eligible to open: the acknowledged write plus the settle time.
     * Zero while the write is unacknowledged, which is what keeps a phase from being judged — or even
     * anchored — on charging that happened under the previous configuration.
     */
    val windowEligibleAt: Long get() = if (commandAckedAt > 0L) commandAckedAt + WRITE_SETTLE_MILLIS else 0L

    val anchored: Boolean get() = windowAnchoredAt > 0L
}

data class QualificationOutcome(
    val progress: QualificationProgress,
    val command: RunCommand? = null,
    val terminal: RunTerminal? = null,
)

/**
 * Drives the baseline → cut → resume → cut challenge. Pure and JVM-testable: no clock, no Android;
 * the caller threads [QualificationProgress] and executes the emitted [RunCommand].
 *
 * **Everything is judged against the run's own baseline rate, never an absolute threshold.** That is
 * the difference between this and a plausible-looking measurement that quietly passes bad devices: a
 * phone charging steadily at 100 mA under a cap that does nothing sits below any fixed "stopped" bar
 * forever, but it cannot drop tenfold below *its own* 100 mA.
 *
 * **A phase timeout is never a refutation.** [RunTerminal.Refuted] needs an observed climb past the
 * cap that is corroborated by the measured rate, taken from a window that opened after the write was
 * acknowledged and settled. A cold room, a weak charger, or a device that never reaches the cap all
 * end [RunTerminal.Inconclusive], because a run that could not measure must never permanently disable
 * control on a working device.
 *
 * **Nor may a run refute a mapping it guessed**: on a candidate adapter the same observation ends
 * [InconclusiveReason.CAP_MISMATCH] — see [cut].
 */
object QualificationRunEngine {

    fun start(
        shape: RunShape,
        lowCap: Int,
        releasePolicy: ChargePolicy,
        nowMillis: Long,
        candidate: Boolean = false,
        baseline: ChargePolicy? = null,
    ): QualificationProgress = QualificationProgress(
        shape = shape,
        phase = RunPhase.PREFLIGHT,
        runStartedAt = nowMillis,
        phaseStartedAt = nowMillis,
        lowCap = lowCap,
        releasePolicy = releasePolicy,
        candidate = candidate,
        baseline = baseline,
    )

    fun evaluate(previous: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        abortReasonFor(previous, sample)?.let { reason ->
            // The one abort that may be about our own write rather than about the user's cable. The
            // reason itself is unchanged; only how the terminal is worded differs.
            val terminal = if (reason == AbortReason.UNPLUGGED && plugSignalLostAtCut(previous, sample)) {
                RunTerminal.Inconclusive(InconclusiveReason.PLUG_SIGNAL_LOST_AT_CUT)
            } else {
                RunTerminal.Aborted(reason)
            }
            return QualificationOutcome(previous, terminal = terminal)
        }
        // Ordered after the aborts on purpose: cancellation and a failed write are facts about the
        // record rather than about this observation, and a backwards clock jump must not be able to
        // wedge a run that the user is trying to stop.
        if (isStale(previous, sample)) return QualificationOutcome(previous)
        if (previous.phase == RunPhase.PREFLIGHT) return preflight(previous, sample)
        if (!previous.anchored) return anchorOrWait(previous, sample)

        val tracked = trackSignalChange(previous, sample)
        return when (tracked.phase) {
            RunPhase.CHARGE_UP -> chargeUp(tracked, sample)
            RunPhase.BASELINE -> baseline(tracked, sample)
            RunPhase.CUT_1, RunPhase.CUT_2 -> cut(tracked, sample)
            RunPhase.RESUME -> resume(tracked, sample)
            // Handled above; a phase with no write has no window to anchor.
            RunPhase.PREFLIGHT -> QualificationOutcome(tracked)
        }
    }

    /**
     * Drift comes first: it is the one abort that does not restore, because the native choice it read
     * is newer than the run's baseline. An unplug or a cancel on the same sample must not turn that
     * into a restore over the choice the sample just read.
     */
    private fun abortReasonFor(progress: QualificationProgress, sample: QualificationSample): AbortReason? = when {
        driftedAway(progress, sample) -> AbortReason.CONFIGURATION_DRIFT
        sample.cancelled -> AbortReason.USER_CANCELLED
        sample.writeFailed -> AbortReason.WRITE_FAILED
        sample.sessionActive -> AbortReason.SESSION_STARTED
        !sample.plugged -> AbortReason.UNPLUGGED
        sample.nowMillis - progress.runStartedAt >= RUN_CEILING_MILLIS -> AbortReason.RUN_CEILING
        else -> null
    }

    /**
     * The plug signal disappeared close enough behind a cut's acknowledged write that our own cut is
     * as plausible an explanation as the cable. See [PLUG_MASK_WINDOW_MILLIS]: this changes the
     * wording of a run that ends with no verdict either way, and nothing else. Outside a cut phase,
     * outside the window, or with no acknowledged write, the ordinary unplug abort stands.
     *
     * The window is bounded on *both* sides. A backwards wall-clock correction (NTP, a time change, a
     * user edit) can stamp a sample before our own cut was acknowledged, and a negative elapsed would
     * otherwise land inside the window and make the run state something untrue about a moment it never
     * observed. Backwards clocks are a real case in this codebase, not a hypothetical — see the replug
     * grace window in `fullcharge/core`.
     */
    private fun plugSignalLostAtCut(progress: QualificationProgress, sample: QualificationSample): Boolean {
        if (progress.phase != RunPhase.CUT_1 && progress.phase != RunPhase.CUT_2) return false
        if (progress.commandAckedAt <= 0L) return false
        val elapsed = sample.nowMillis - progress.commandAckedAt
        return elapsed >= 0L && elapsed <= PLUG_MASK_WINDOW_MILLIS
    }

    /**
     * An observation that predates the run, or the acknowledgement of the phase's own write, describes
     * a configuration this phase is not measuring. It moves no state at all: arming a run from a tick
     * older than the run itself would anchor the whole measurement to something nobody commanded.
     */
    private fun isStale(progress: QualificationProgress, sample: QualificationSample): Boolean =
        sample.nowMillis < progress.runStartedAt ||
            (progress.commandAckedAt > 0L && sample.nowMillis < progress.commandAckedAt)

    /**
     * The configured state disagrees with what the run commanded, i.e. the user changed it natively.
     * Consulted only once the phase's write has been acknowledged *and* settled. Keying it on the
     * acknowledgement rather than on [QualificationProgress.commandedAt] matters: a readback taken
     * while the write is still in flight legitimately still reports the previous phase's policy, and
     * aborting there ends the run on `CONFIGURATION_DRIFT`, which deliberately does not restore.
     *
     * Before the first write there is nothing in flight, so the readback is compared to the
     * [QualificationProgress.baseline] the run captured instead.
     */
    private fun driftedAway(progress: QualificationProgress, sample: QualificationSample): Boolean {
        if (progress.phase == RunPhase.PREFLIGHT) return disagrees(sample.configured, progress.baseline)
        val commanded = progress.commanded ?: return false
        val eligible = progress.windowEligibleAt
        if (eligible <= 0L || sample.nowMillis < eligible) return false
        return disagrees(sample.configured, commanded)
    }

    /**
     * A verified other policy, or a value that was read but maps to nothing the adapter knows: a
     * native mode the run cannot have written. A merely last-requested or unreadable state proves
     * nothing, because a read error is not evidence that the user changed anything.
     */
    private fun disagrees(configured: ChargeObservation?, expected: ChargePolicy?): Boolean = when (configured) {
        is ChargeObservation.Verified -> expected != null && configured.policy != expected
        is ChargeObservation.Unknown -> configured.unrecognizedValue
        else -> false
    }

    /**
     * Open the phase's measurement window on *this* sample, or keep waiting.
     *
     * The anchor carries the readings as well as the time, so every rate divides charge that went in
     * *during* the window by the length of that window. Nothing else may happen on the anchoring tick:
     * no phase completes, refutes or times out before it, because there is nothing yet to measure.
     *
     * The one exception is a candidate's first cut, which also waits for a readable level no more than
     * [OVERSHOOT_ALLOWANCE] below the cap: its hold has to be approached from below to say anything
     * about the commanded value. That wait is bounded by [APPROACH_BUDGET_MILLIS] and ends
     * [InconclusiveReason.NO_APPROACH], never a refutation — including for a first in-band sample that
     * arrives at or after the deadline, which is too late to anchor on.
     *
     * The approach has to be *seen*: a settled valid sample below the band must come first. A first
     * settled level already at or above the band's floor climbed there while the cut was settling, and
     * ends [InconclusiveReason.APPROACH_OVERSHOT] — 75 → 77 anchors, a first settled 78 does not.
     */
    private fun anchorOrWait(
        progress: QualificationProgress,
        sample: QualificationSample,
    ): QualificationOutcome {
        if (progress.awaitsApproach && sample.nowMillis - progress.phaseStartedAt >= APPROACH_BUDGET_MILLIS) {
            return QualificationOutcome(
                progress,
                terminal = RunTerminal.Inconclusive(InconclusiveReason.NO_APPROACH),
            )
        }
        val eligible = progress.windowEligibleAt
        val settled = eligible > 0L && sample.nowMillis >= eligible
        if (!settled) return QualificationOutcome(progress)
        if (progress.awaitsApproach) {
            if (sample.percent !in 0..100) return QualificationOutcome(progress)
            if (!reachedApproach(progress, sample)) {
                return QualificationOutcome(progress.copy(candidateBelowBandSeen = true))
            }
            if (!progress.candidateBelowBandSeen) {
                return QualificationOutcome(
                    progress,
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT),
                )
            }
        }
        return QualificationOutcome(anchoredOn(progress, sample))
    }

    private fun anchoredOn(progress: QualificationProgress, sample: QualificationSample): QualificationProgress =
        progress.copy(
            windowAnchoredAt = sample.nowMillis,
            windowStartPercent = sample.percent,
            windowStartCounter = sample.chargeCounter,
            windowSignalChanges = 0,
            lastSignalValue = signalValue(progress.signal, sample),
            lastCandidatePercent = if (progress.awaitsApproach) sample.percent else progress.lastCandidatePercent,
        )

    private val QualificationProgress.awaitsApproach: Boolean
        get() = candidate && phase == RunPhase.CUT_1

    private fun reachedApproach(progress: QualificationProgress, sample: QualificationSample): Boolean =
        sample.percent in 0..100 && sample.percent >= progress.lowCap - OVERSHOOT_ALLOWANCE

    /**
     * The band a candidate's first hold must land in: the cap minus [OVERSHOOT_ALLOWANCE] up to, but
     * excluding, the cap plus it — 77..82 for an 80 cap. The upper bound is exclusive because the
     * passive engine refutes at the cap plus [OVERSHOOT_ALLOWANCE], and a pass must never license a
     * level that observation would then refute.
     */
    private fun inCandidateBand(progress: QualificationProgress, percent: Int): Boolean =
        percent in 0..100 &&
            percent >= progress.lowCap - OVERSHOOT_ALLOWANCE &&
            percent < progress.lowCap + OVERSHOOT_ALLOWANCE

    /**
     * A candidate's first cut, still climbing through the cap's band: a valid in-band level above the
     * last one seen. From the cap plus [OVERSHOOT_ALLOWANCE] up a rise is the climb rule's to judge,
     * so it is never re-anchored away.
     */
    private fun roseInBand(progress: QualificationProgress, sample: QualificationSample): Boolean {
        if (!progress.awaitsApproach || !inCandidateBand(progress, sample.percent)) return false
        val last = progress.lastCandidatePercent.takeIf { it in 0..100 }
            ?: progress.windowStartPercent.takeIf { it in 0..100 }
            ?: return false
        return sample.percent > last
    }

    /**
     * A pending candidate window (see [QualificationProgress]) opens on an in-band sample that has a
     * counter. The phase's absolute budget keeps running from the write regardless.
     */
    private fun opensPendingWindow(progress: QualificationProgress, sample: QualificationSample): Boolean =
        progress.awaitsApproach &&
            progress.anchored &&
            progress.signal == FlowSignal.COUNTER &&
            progress.windowStartCounter == null &&
            sample.chargeCounter != null &&
            inCandidateBand(progress, sample.percent)

    /** Count how often the device actually reports a *different* reading inside the current window. */
    private fun trackSignalChange(
        progress: QualificationProgress,
        sample: QualificationSample,
    ): QualificationProgress {
        val value = signalValue(progress.signal, sample) ?: return progress
        val last = progress.lastSignalValue ?: return progress.copy(lastSignalValue = value)
        if (value == last) return progress
        return progress.copy(
            lastSignalValue = value,
            windowSignalChanges = progress.windowSignalChanges + 1,
        )
    }

    private fun signalValue(signal: FlowSignal, sample: QualificationSample): Long? = when (signal) {
        FlowSignal.COUNTER -> sample.chargeCounter?.toLong()
        FlowSignal.LEVEL -> sample.percent.takeIf { it in 0..100 }?.toLong()
        FlowSignal.NONE -> null
    }

    private fun preflight(progress: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        if (sample.percent !in 0..100) {
            return if (sample.nowMillis - progress.phaseStartedAt >= PREFLIGHT_BUDGET_MILLIS) {
                QualificationOutcome(
                    progress,
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.PRECONDITION_TIMEOUT),
                )
            } else {
                QualificationOutcome(progress)
            }
        }
        val signal = resolveSignal(sample)
        if (signal == FlowSignal.NONE) {
            return QualificationOutcome(progress, terminal = RunTerminal.Inconclusive(InconclusiveReason.NO_SIGNAL))
        }
        val capacity = impliedFullCapacity(sample.chargeCounter, sample.percent) ?: 0L
        val armed = progress.copy(signal = signal, impliedFullCapacity = capacity)
        // The cap comes off first: the control has to measure this charger against this battery, and
        // it cannot do that through whatever limit the user already had configured. A fixed-cap run
        // has to get the battery up to its one cap before anything is observable, and that positioning
        // is a phase of its own — folding it into the control would average the baseline rate over a
        // window up to twenty-four times longer than the control is meant to be.
        val next = if (progress.shape == RunShape.FIXED_CAP) RunPhase.CHARGE_UP else RunPhase.BASELINE
        return enterPhase(armed, sample, next, progress.releasePolicy)
    }

    /**
     * Positioning only: charge up to just under the cap, or [CANDIDATE_APPROACH_MARGIN] under it on a
     * candidate, whose control has to finish below the cap. Deliberately measures nothing — no rate, no
     * update count — because this window is bounded by a charger and a battery rather than by the
     * protocol, and anything averaged over it says nothing about the minutes the verdict rests on.
     */
    private fun chargeUp(progress: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        val margin = if (progress.candidate) CANDIDATE_APPROACH_MARGIN else FIXED_CAP_ENTRY_MARGIN
        val nearCap = sample.percent in 0..100 && sample.percent >= progress.lowCap - margin
        if (nearCap) return enterPhase(progress, sample, RunPhase.BASELINE, progress.releasePolicy)
        if (sample.nowMillis - progress.windowAnchoredAt >= CHARGE_UP_BUDGET_MILLIS) {
            return QualificationOutcome(
                progress,
                terminal = RunTerminal.Inconclusive(InconclusiveReason.CHARGE_UP_TIMEOUT),
            )
        }
        return QualificationOutcome(progress)
    }

    /**
     * Measure the control over a bounded window: how fast charge goes in with the cap lifted, and how
     * often this device is willing to say so.
     *
     * The window **is** the budget here, unlike every other measured phase: at
     * [BASELINE_WINDOW_MILLIS] the measurement is either usable or it is not, so a device that never
     * produces a control ends [InconclusiveReason.NO_BASELINE] (or
     * [InconclusiveReason.SIGNAL_TOO_COARSE]) at ten minutes. There is no separate
     * [PHASE_BUDGET_MILLIS] escape to reach.
     */
    private fun baseline(progress: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        val elapsed = sample.nowMillis - progress.windowAnchoredAt
        if (elapsed >= BASELINE_WINDOW_MILLIS) {
            // A candidate's cut has to be written below the cap's band, or its hold shows only that
            // charging stops, not where. Checked before the rate: an unreadable closing level would
            // otherwise end as a missing control, a diagnosis about the charger nothing measured.
            if (progress.candidate &&
                (sample.percent !in 0..100 || sample.percent >= progress.lowCap - OVERSHOOT_ALLOWANCE)
            ) {
                return QualificationOutcome(
                    progress,
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.APPROACH_OVERSHOT),
                )
            }
            val rate = ratePerHour(progress, sample)
            if (rate == null || rate < minimumBaselineRate(progress)) {
                return QualificationOutcome(
                    progress,
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.NO_BASELINE),
                )
            }
            // A rate alone is not enough. Averaged over ten minutes a single update looks identical
            // whether the device reports every thirty seconds or once per phase, and only the first
            // makes a quiet cut window mean anything.
            if (progress.windowSignalChanges < MIN_BASELINE_UPDATES) {
                return QualificationOutcome(
                    progress,
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.SIGNAL_TOO_COARSE),
                )
            }
            val measured = progress.copy(baselineRatePerHour = rate)
            return enterPhase(measured, sample, RunPhase.CUT_1, ChargePolicy.FixedLimit(progress.lowCap))
        }
        return QualificationOutcome(progress)
    }

    private fun cut(progress: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        // An expired candidate first cut ends before anything reads this sample: every on-time sample
        // was judged when it arrived and none confirmed a hold, so a late one (Doze) can neither
        // confirm one nor turn the timeout into a near-full or cap-mismatch verdict. A sample exactly
        // at the deadline is still on time.
        if (progress.awaitsApproach && sample.nowMillis > progress.phaseStartedAt + CANDIDATE_CUT_BUDGET_MILLIS) {
            return QualificationOutcome(progress, terminal = RunTerminal.Inconclusive(InconclusiveReason.NO_CUT))
        }
        // Near full first: up here a stopped battery is not evidence of a cap, and neither is a
        // moving one evidence against it. Ordering matters — checking the climb first would refute a
        // run whose battery simply topped off.
        if (sample.percent >= NEAR_FULL_PERCENT) {
            return QualificationOutcome(
                progress.copy(observedHoldPercent = sample.percent),
                terminal = RunTerminal.Inconclusive(InconclusiveReason.NEAR_FULL),
            )
        }
        if (climbedPastCap(progress, sample)) {
            // A refutation claims something about the hardware, so it is only available where the
            // value mapping is known. On a candidate adapter the commanded value is an assumption: a
            // One UI 6/7 phone whose `protect_battery` means "cap at 85" charges past a commanded 80
            // while enforcing perfectly, and refuting there would disable a device that works.
            //
            // The level it crossed at is no hold, so a candidate keeps only a hold it already
            // confirmed, if any.
            return if (progress.candidate) {
                QualificationOutcome(progress, terminal = RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH))
            } else {
                QualificationOutcome(
                    progress.copy(observedHoldPercent = sample.percent),
                    terminal = RunTerminal.Refuted,
                )
            }
        }

        // A rise inside the band restarts the window, so the hold is judged since the last rise rather
        // than across the approach. A re-anchored window has no elapsed time, so no hold confirms here.
        val restarted = if (roseInBand(progress, sample) || opensPendingWindow(progress, sample)) {
            anchoredOn(progress, sample)
        } else {
            progress
        }
        val window = if (restarted.awaitsApproach && sample.percent in 0..100) {
            restarted.copy(lastCandidatePercent = sample.percent)
        } else {
            restarted
        }
        val elapsed = sample.nowMillis - window.windowAnchoredAt
        // A candidate's first hold counts only if its whole window fits the phase's absolute budget,
        // and only over a window ending by the deadline. Every on-time sample was already judged when
        // it arrived, so the last one before the deadline is the window's end: a sample arriving late
        // (Doze) must not confirm a hold whose average only dropped below the bar after the budget ran
        // out. A sample exactly at the deadline is still on time.
        val deadline = window.phaseStartedAt + CANDIDATE_CUT_BUDGET_MILLIS
        val withinBudget = !window.awaitsApproach ||
            (window.windowAnchoredAt + HOLD_CONFIRM_MILLIS <= deadline && sample.nowMillis <= deadline)
        if (elapsed >= HOLD_CONFIRM_MILLIS && withinBudget) {
            val rate = ratePerHour(window, sample)
            val held = rate != null && rate <= window.baselineRatePerHour / CUT_RATE_DROP_FACTOR
            // A candidate's first hold is the run's one measurement of *where* the device stops, so it
            // counts only at a readable level, and that level must be inside the cap's band. The second
            // cut comes from above after the resume and only has to stop.
            val judgesLevel = window.awaitsApproach
            if (held && judgesLevel && sample.percent in 0..100 && !inCandidateBand(window, sample.percent)) {
                return QualificationOutcome(
                    window.copy(observedHoldPercent = sample.percent),
                    terminal = RunTerminal.Inconclusive(InconclusiveReason.CAP_MISMATCH),
                )
            }
            if (held && (!judgesLevel || sample.percent in 0..100)) {
                val recorded = window.copy(
                    observedHoldPercent = window.observedHoldPercent
                        ?: sample.percent.takeIf { it in 0..100 },
                )
                return if (window.phase == RunPhase.CUT_1) {
                    enterPhase(recorded, sample, RunPhase.RESUME, window.releasePolicy)
                } else {
                    QualificationOutcome(recorded, terminal = RunTerminal.Passed)
                }
            }
        }
        val timedOut = if (window.awaitsApproach) {
            sample.nowMillis >= deadline
        } else {
            elapsed >= PHASE_BUDGET_MILLIS
        }
        if (timedOut) {
            val reason = if (window.phase == RunPhase.CUT_1) {
                InconclusiveReason.NO_CUT
            } else {
                InconclusiveReason.NO_RECUT
            }
            return QualificationOutcome(window, terminal = RunTerminal.Inconclusive(reason))
        }
        return QualificationOutcome(window)
    }

    private fun resume(progress: QualificationProgress, sample: QualificationSample): QualificationOutcome {
        val elapsed = sample.nowMillis - progress.windowAnchoredAt
        if (elapsed >= MIN_MEASURE_WINDOW_MILLIS) {
            val rate = ratePerHour(progress, sample)
            if (rate != null && rate >= progress.baselineRatePerHour / RESUME_RATE_RECOVERY_DIVISOR) {
                return enterPhase(progress, sample, RunPhase.CUT_2, ChargePolicy.FixedLimit(progress.lowCap))
            }
        }
        if (elapsed >= PHASE_BUDGET_MILLIS) {
            return QualificationOutcome(progress, terminal = RunTerminal.Inconclusive(InconclusiveReason.NO_RESUME))
        }
        return QualificationOutcome(progress)
    }

    /**
     * A rise that carries the level past the commanded cap, corroborated by the rate.
     *
     * Three guards, each closing a way a good device could be permanently disabled: the rise is keyed
     * on the level the window *anchored* at rather than an absolute level, because a variable-cap run
     * deliberately begins above its cap and is expected to stop where it stands; the measured rate
     * must agree that charge is actually going in, so a gauge recalibration cannot refute on its own;
     * and nothing counts before the window anchors, which is [WRITE_SETTLE_MILLIS] after the write was
     * acknowledged, because everything before that describes the previous configuration.
     */
    private fun climbedPastCap(progress: QualificationProgress, sample: QualificationSample): Boolean {
        if (!progress.anchored) return false
        if (sample.percent !in 0..100 || progress.windowStartPercent !in 0..100) return false
        val climbed = sample.percent > progress.windowStartPercent &&
            sample.percent >= progress.lowCap + OVERSHOOT_ALLOWANCE
        if (!climbed) return false
        val rate = ratePerHour(progress, sample) ?: return false
        return rate > progress.baselineRatePerHour / CUT_RATE_DROP_FACTOR
    }

    private fun enterPhase(
        progress: QualificationProgress,
        sample: QualificationSample,
        phase: RunPhase,
        policy: ChargePolicy,
    ): QualificationOutcome {
        val next = progress.copy(
            phase = phase,
            phaseStartedAt = sample.nowMillis,
            commanded = policy,
            commandedAt = sample.nowMillis,
            // Everything about the new phase's window is unknown until the host acknowledges this
            // write: when it may open, and — because the readings must come from the sample that
            // opens it — what it opened at.
            commandAckedAt = 0L,
            windowAnchoredAt = 0L,
            windowStartPercent = -1,
            windowStartCounter = null,
            windowSignalChanges = 0,
            lastSignalValue = null,
            lastCandidatePercent = -1,
            candidateBelowBandSeen = false,
        )
        return QualificationOutcome(next, command = RunCommand.Apply(policy))
    }

    /**
     * Accumulation since the window anchored, per hour, in [FlowSignal] units. Null when the window
     * has not anchored yet, is too short to divide by, or the readings needed are missing.
     *
     * A falling reading clamps to zero rather than going negative: discharging is not evidence of
     * charging, and a negative rate would sail under every "is it charging" bar as if it were a hold —
     * which it is, but the caller should not have to reason about signs to get that right.
     */
    internal fun ratePerHour(progress: QualificationProgress, sample: QualificationSample): Long? {
        if (!progress.anchored) return null
        val elapsed = sample.nowMillis - progress.windowAnchoredAt
        if (elapsed < MIN_MEASURE_WINDOW_MILLIS) return null
        val delta = when (progress.signal) {
            FlowSignal.COUNTER -> {
                val start = progress.windowStartCounter ?: return null
                val now = sample.chargeCounter ?: return null
                now.toLong() - start.toLong()
            }

            FlowSignal.LEVEL -> {
                if (sample.percent !in 0..100 || progress.windowStartPercent !in 0..100) return null
                // Scaled so integer division against the drop factor keeps meaningful resolution:
                // a single percent point would otherwise round to nothing.
                (sample.percent.toLong() - progress.windowStartPercent.toLong()) * LEVEL_RATE_SCALE
            }

            FlowSignal.NONE -> return null
        }
        return (delta.coerceAtLeast(0) * MILLIS_PER_HOUR / elapsed)
    }

    /**
     * The slowest control the run will work from. Expressed against the battery's implied full
     * capacity so it holds for any cell size and survives a ROM that reports milli-units where
     * Android documents micro-units — both sides of the ratio scale together.
     */
    internal fun minimumBaselineRate(progress: QualificationProgress): Long = when (progress.signal) {
        FlowSignal.COUNTER ->
            progress.impliedFullCapacity / MIN_BASELINE_RATE_CAPACITY_FRACTION_PER_HOUR_DENOMINATOR

        // One percent per hour, in the same scaled units ratePerHour produces.
        FlowSignal.LEVEL -> LEVEL_RATE_SCALE
        FlowSignal.NONE -> Long.MAX_VALUE
    }

    /**
     * Which measurement this device can be trusted on. The counter wins when its implied full
     * capacity is plausible, because a ROM can report a synthetic level while the counter still
     * tracks real charge.
     */
    internal fun resolveSignal(sample: QualificationSample): FlowSignal {
        val impliedFull = impliedFullCapacity(sample.chargeCounter, sample.percent)
        return when {
            impliedFull != null && impliedFull >= MIN_PLAUSIBLE_FULL_MICROAMP_HOURS -> FlowSignal.COUNTER
            sample.percent in 0..100 -> FlowSignal.LEVEL
            else -> FlowSignal.NONE
        }
    }

    /**
     * The battery's full capacity implied by a counter reading at a known level. Normalizes out the
     * charge level, which is what separates a correctly-reporting device from a milli-reporting one
     * by an order of magnitude at any state of charge.
     */
    internal fun impliedFullCapacity(counter: Int?, percent: Int): Long? {
        if (counter == null || counter <= 0 || percent !in 1..100) return null
        return counter.toLong() * 100 / percent
    }

    internal const val MILLIS_PER_HOUR = 3_600_000L

    /** Percent points are scaled before rate arithmetic so integer division keeps resolution. */
    internal const val LEVEL_RATE_SCALE = 1_000L
}
