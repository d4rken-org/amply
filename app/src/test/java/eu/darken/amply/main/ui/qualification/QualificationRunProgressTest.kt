package eu.darken.amply.main.ui.qualification

import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.charging.core.qualification.RunPhase
import eu.darken.amply.charging.core.qualification.RunShape
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class QualificationRunProgressTest {

    @Test
    fun `a variable-cap run is four steps`() {
        runStep(RunPhase.BASELINE, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 1, total = 4, nameRes = R.string.qualification_phase_step_baseline)
        runStep(RunPhase.CUT_1, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 2, total = 4, nameRes = R.string.qualification_phase_step_cut_1)
        runStep(RunPhase.RESUME, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 3, total = 4, nameRes = R.string.qualification_phase_step_resume)
        runStep(RunPhase.CUT_2, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 4, total = 4, nameRes = R.string.qualification_phase_step_cut_2)
    }

    /** The charge-up shifts every later step by one, which is the whole reason the total is derived. */
    @Test
    fun `a fixed-cap run is five steps, led by the charge-up`() {
        runStep(RunPhase.CHARGE_UP, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 1, total = 5, nameRes = R.string.qualification_phase_step_charge_up)
        runStep(RunPhase.BASELINE, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 2, total = 5, nameRes = R.string.qualification_phase_step_baseline)
        runStep(RunPhase.CUT_1, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 3, total = 5, nameRes = R.string.qualification_phase_step_cut_1)
        runStep(RunPhase.RESUME, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 4, total = 5, nameRes = R.string.qualification_phase_step_resume)
        runStep(RunPhase.CUT_2, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe
            RunStepUi(index = 5, total = 5, nameRes = R.string.qualification_phase_step_cut_2)
    }

    /**
     * Preflight is not a step in either shape: nothing has been written yet, so counting it would
     * promise the user a step the run may never take.
     */
    @Test
    fun `preflight is not a step`() {
        runStep(RunPhase.PREFLIGHT, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe null
        runStep(RunPhase.PREFLIGHT, RunShape.FIXED_CAP, candidate = false, cap = 80) shouldBe null
    }

    /** A variable-cap run never charges up, so the phase has no position there. */
    @Test
    fun `charge-up is not a step of a variable-cap run`() {
        runStep(RunPhase.CHARGE_UP, RunShape.VARIABLE_CAP, candidate = false, cap = 80) shouldBe null
    }

    /** A candidate charges up to well under its cap, and the caption says to which level. */
    @Test
    fun `a candidate's charge-up step names its start level`() {
        runStep(RunPhase.CHARGE_UP, RunShape.FIXED_CAP, candidate = true, cap = 80) shouldBe
            RunStepUi(
                index = 1,
                total = 5,
                nameRes = R.string.qualification_phase_step_charge_up_candidate,
                namePercent = 80 - QualificationProtocol.CANDIDATE_APPROACH_MARGIN,
            )
    }

    @Test
    fun `a candidate's other steps keep their captions`() {
        listOf(RunPhase.BASELINE, RunPhase.CUT_1, RunPhase.RESUME, RunPhase.CUT_2).forEach { phase ->
            runStep(phase, RunShape.FIXED_CAP, candidate = true, cap = 80) shouldBe
                runStep(phase, RunShape.FIXED_CAP, candidate = false, cap = 80)
        }
    }

    /** Every phase is accounted for in both shapes — either a step, or explicitly not one. */
    @Test
    fun `every phase resolves in both shapes`() {
        RunShape.entries.forEach { shape ->
            RunPhase.entries.forEach { phase ->
                val step = runStep(phase, shape, candidate = false, cap = 80)
                when {
                    phase == RunPhase.PREFLIGHT -> step shouldBe null
                    phase == RunPhase.CHARGE_UP && shape == RunShape.VARIABLE_CAP -> step shouldBe null
                    else -> (step != null && step.index in 1..step.total) shouldBe true
                }
            }
        }
    }

    /** A candidate's first cut also waits for the climb into the cap, so its bar has the longer budget. */
    @Test
    fun `a candidate's first cut is scaled to the candidate cut budget`() {
        phaseBudgetMillis(RunPhase.CUT_1, candidate = true) shouldBe 102 * 60_000L
        phaseBudgetMillis(RunPhase.CUT_1, candidate = true) shouldBe
            QualificationProtocol.CANDIDATE_CUT_BUDGET_MILLIS
    }

    @Test
    fun `every other cut and resume is scaled to the phase budget`() {
        phaseBudgetMillis(RunPhase.CUT_1, candidate = false) shouldBe QualificationProtocol.PHASE_BUDGET_MILLIS
        phaseBudgetMillis(RunPhase.CUT_2, candidate = true) shouldBe QualificationProtocol.PHASE_BUDGET_MILLIS
        phaseBudgetMillis(RunPhase.CUT_2, candidate = false) shouldBe QualificationProtocol.PHASE_BUDGET_MILLIS
        phaseBudgetMillis(RunPhase.RESUME, candidate = true) shouldBe QualificationProtocol.PHASE_BUDGET_MILLIS
    }

    /** Only the first cut differs: the phases with budgets of their own keep them on a candidate too. */
    @Test
    fun `the phases with their own budgets ignore the candidate flag`() {
        listOf(true, false).forEach { candidate ->
            phaseBudgetMillis(RunPhase.PREFLIGHT, candidate) shouldBe QualificationProtocol.PREFLIGHT_BUDGET_MILLIS
            phaseBudgetMillis(RunPhase.CHARGE_UP, candidate) shouldBe QualificationProtocol.CHARGE_UP_BUDGET_MILLIS
            phaseBudgetMillis(RunPhase.BASELINE, candidate) shouldBe QualificationProtocol.BASELINE_WINDOW_MILLIS
        }
    }

    private fun progress(
        phase: RunPhase = RunPhase.CUT_1,
        commanded: ChargePolicy? = ChargePolicy.FixedLimit(70),
        commandAcked: Boolean = false,
        candidate: Boolean = false,
        lowCap: Int = 70,
    ) = RunProgressUi(
        phase = phase,
        shape = if (candidate) RunShape.FIXED_CAP else RunShape.VARIABLE_CAP,
        lowCap = lowCap,
        candidate = candidate,
        elapsedMillis = 0,
        phaseElapsedMillis = 0,
        phaseBudgetMillis = 1,
        percent = 80,
        charging = true,
        commanded = commanded,
        commandAcked = commandAcked,
    )

    /**
     * The phase is recorded before its write is dispatched, so until the write is acknowledged the
     * screen may not render the phase sentence, which says the limit *is* set.
     */
    @Test
    fun `an unacknowledged limit write says it is being set`() {
        runMessage(progress(commanded = ChargePolicy.FixedLimit(70))) shouldBe
            RunMessageUi(R.string.qualification_running_applying_limit, 70)
    }

    /** The pending sentence follows what was commanded, not which phase commanded it. */
    @Test
    fun `an unacknowledged release says the limit is being removed`() {
        runMessage(progress(phase = RunPhase.RESUME, commanded = ChargePolicy.Unrestricted)) shouldBe
            RunMessageUi(R.string.qualification_running_removing_limit, null)
    }

    /** A raised cap is still a limit being set, which is why the argument comes from the command. */
    @Test
    fun `an unacknowledged raise names the commanded cap, not the run's low cap`() {
        runMessage(progress(phase = RunPhase.RESUME, commanded = ChargePolicy.FixedLimit(90))) shouldBe
            RunMessageUi(R.string.qualification_running_applying_limit, 90)
    }

    /** Once the write has landed the phase's own sentence is what the user gets, unchanged. */
    @Test
    fun `an acknowledged write falls through to the phase message`() {
        runMessage(progress(commandAcked = true)) shouldBe
            RunMessageUi(R.string.qualification_phase_cut_1, 70)
    }

    /** Preflight commands nothing, so there is no write to be pending on. */
    @Test
    fun `a phase that commanded nothing keeps its phase message`() {
        runMessage(progress(phase = RunPhase.PREFLIGHT, commanded = null)) shouldBe
            RunMessageUi(R.string.qualification_phase_preflight, 70)
    }

    /** The screen renders the same candidate sentence the notification does, via the same function. */
    @Test
    fun `an acknowledged candidate cut renders the candidate sentence`() {
        runMessage(
            progress(candidate = true, lowCap = 80, commanded = ChargePolicy.FixedLimit(80), commandAcked = true),
        ) shouldBe RunMessageUi(R.string.qualification_phase_cut_1_candidate, 80)
    }

    @Test
    fun `an acknowledged candidate charge-up names the start level`() {
        runMessage(
            progress(
                phase = RunPhase.CHARGE_UP,
                candidate = true,
                lowCap = 80,
                commanded = ChargePolicy.Unrestricted,
                commandAcked = true,
            ),
        ) shouldBe RunMessageUi(
            R.string.qualification_phase_charge_up_candidate,
            80 - QualificationProtocol.CANDIDATE_APPROACH_MARGIN,
        )
    }
}
