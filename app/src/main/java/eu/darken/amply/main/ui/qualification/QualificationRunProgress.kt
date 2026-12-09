package eu.darken.amply.main.ui.qualification

import androidx.annotation.StringRes
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.charging.core.qualification.RunPhase
import eu.darken.amply.charging.core.qualification.RunShape

/**
 * Where the current phase sits in the run: "step [index] of [total]", plus a short name for it,
 * formatted with [namePercent] when that is set.
 *
 * A run takes half an hour to an hour and a half, so the one thing the screen has to answer is how
 * far along it is. A progress bar alone can't: it fills once per phase and starts over, which reads
 * as no progress at all.
 */
data class RunStepUi(
    val index: Int,
    val total: Int,
    @get:StringRes val nameRes: Int,
    val namePercent: Int? = null,
)

/**
 * The phases a run of this shape actually walks, in order.
 *
 * [RunPhase.PREFLIGHT] is deliberately not one of them: nothing has been written yet, so counting it
 * would promise a step the run may never take. [RunPhase.CHARGE_UP] only exists on a fixed-cap run,
 * which is why the total differs by shape rather than being a constant.
 */
private fun runPhases(shape: RunShape): List<RunPhase> = when (shape) {
    RunShape.VARIABLE_CAP -> listOf(RunPhase.BASELINE, RunPhase.CUT_1, RunPhase.RESUME, RunPhase.CUT_2)
    RunShape.FIXED_CAP -> listOf(
        RunPhase.CHARGE_UP,
        RunPhase.BASELINE,
        RunPhase.CUT_1,
        RunPhase.RESUME,
        RunPhase.CUT_2,
    )
}

/**
 * The step caption for [phase] in a run of [shape], or null when the phase is not a step of that run
 * — [RunPhase.PREFLIGHT] in both shapes, and [RunPhase.CHARGE_UP] in a variable-cap run, which never
 * charges up.
 *
 * Pure, and unit-tested for both shapes, because getting the total wrong is the kind of error that
 * only shows up on a device an hour into a run.
 */
internal fun runStep(phase: RunPhase, shape: RunShape, candidate: Boolean, cap: Int): RunStepUi? {
    val phases = runPhases(shape)
    val index = phases.indexOf(phase)
    if (index < 0) return null
    if (candidate && phase == RunPhase.CHARGE_UP) {
        return RunStepUi(
            index = index + 1,
            total = phases.size,
            nameRes = R.string.qualification_phase_step_charge_up_candidate,
            namePercent = QualificationProtocol.candidateStartPercent(cap),
        )
    }
    val nameRes = phase.stepNameRes() ?: return null
    return RunStepUi(index = index + 1, total = phases.size, nameRes = nameRes)
}

/** What the running step's progress bar is scaled to: the engine's own time limit for [phase]. */
internal fun phaseBudgetMillis(phase: RunPhase, candidate: Boolean): Long = when (phase) {
    RunPhase.PREFLIGHT -> QualificationProtocol.PREFLIGHT_BUDGET_MILLIS
    // Charging up to the cap is bounded by the charger rather than by the protocol, and is much the
    // longest phase, so its progress bar is scaled to its own budget.
    RunPhase.CHARGE_UP -> QualificationProtocol.CHARGE_UP_BUDGET_MILLIS
    // The baseline's bounded window IS its budget — it never reaches the general phase budget — so
    // scaling the bar to the latter would fill it to about 40% and then jump, in the one phase the
    // user is explicitly asked to wait through.
    RunPhase.BASELINE -> QualificationProtocol.BASELINE_WINDOW_MILLIS
    // A candidate's first cut also waits for the battery to climb into the cap, so on the general
    // budget the bar would sit full for most of that wait.
    RunPhase.CUT_1 -> if (candidate) {
        QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
    } else {
        QualificationProtocol.PHASE_BUDGET_MILLIS
    }
    RunPhase.RESUME, RunPhase.CUT_2 -> QualificationProtocol.PHASE_BUDGET_MILLIS
}

/**
 * A few words naming what the run is doing, for the step caption. Deliberately separate from
 * [RunPhase.message], which is the full explanatory sentence the paragraph and the notification
 * render.
 */
@StringRes
private fun RunPhase.stepNameRes(): Int? = when (this) {
    RunPhase.PREFLIGHT -> null
    RunPhase.CHARGE_UP -> R.string.qualification_phase_step_charge_up
    RunPhase.BASELINE -> R.string.qualification_phase_step_baseline
    RunPhase.CUT_1 -> R.string.qualification_phase_step_cut_1
    RunPhase.RESUME -> R.string.qualification_phase_step_resume
    RunPhase.CUT_2 -> R.string.qualification_phase_step_cut_2
}

/**
 * The sentence the running step renders, and the one argument it takes ([percent], null when the
 * string has no placeholder).
 */
data class RunMessageUi(
    @get:StringRes val messageRes: Int,
    val percent: Int?,
)

/**
 * What the running step says right now.
 *
 * The phase sentences are written in the perfect tense ("the limit is set", "the limit is back"), but
 * the phase is persisted *before* its write is dispatched and long before the adapter acknowledges it.
 * Between the two, rendering the phase sentence asserts a change that has not happened — and on a slow
 * or failing write that is the whole time the user is looking at the screen.
 *
 * So an unacknowledged phase gets a pending sentence instead, picked by what was commanded rather than
 * by which phase commanded it: every phase is either setting a limit or taking one off, and a pending
 * variant per phase would be five more strings saying the same two things. Once the write is
 * acknowledged the phase's own sentence takes over unchanged.
 *
 * [RunPhase.PREFLIGHT] commands nothing, so it keeps its sentence throughout.
 */
internal fun runMessage(run: RunProgressUi): RunMessageUi {
    val commanded = run.commanded
    if (run.commandAcked || commanded == null) {
        val message = run.phase.message(cap = run.lowCap, candidate = run.candidate)
        return RunMessageUi(message.res, message.percent)
    }
    return when (commanded) {
        is ChargePolicy.FixedLimit -> RunMessageUi(R.string.qualification_running_applying_limit, commanded.percent)
        else -> RunMessageUi(R.string.qualification_running_removing_limit, null)
    }
}
