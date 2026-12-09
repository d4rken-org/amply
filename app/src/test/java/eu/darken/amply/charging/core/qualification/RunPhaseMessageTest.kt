package eu.darken.amply.charging.core.qualification

import eu.darken.amply.R
import eu.darken.amply.charging.core.qualification.QualificationProtocol.CANDIDATE_APPROACH_MARGIN
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class RunPhaseMessageTest {

    @Test
    fun `every phase has a sentence for both kinds of run`() {
        listOf(false, true).forEach { candidate ->
            RunPhase.entries.forEach { phase ->
                phase.message(cap = 80, candidate = candidate).res shouldNotBe 0
            }
        }
    }

    @Test
    fun `a candidate run words the charge-up, the first cut and the resume differently`() {
        listOf(RunPhase.CHARGE_UP, RunPhase.CUT_1, RunPhase.RESUME).forEach { phase ->
            phase.message(cap = 80, candidate = true).res shouldNotBe
                phase.message(cap = 80, candidate = false).res
        }
        RunPhase.CHARGE_UP.message(cap = 80, candidate = true).res shouldBe
            R.string.qualification_phase_charge_up_candidate
        RunPhase.CUT_1.message(cap = 80, candidate = true).res shouldBe R.string.qualification_phase_cut_1_candidate
        RunPhase.RESUME.message(cap = 80, candidate = true).res shouldBe
            R.string.qualification_phase_resume_candidate
    }

    @Test
    fun `the remaining phases read the same on a candidate run`() {
        listOf(RunPhase.PREFLIGHT, RunPhase.BASELINE, RunPhase.CUT_2).forEach { phase ->
            phase.message(cap = 80, candidate = true) shouldBe phase.message(cap = 80, candidate = false)
        }
    }

    /** The candidate charge-up stops well under the cap, so it names that level, not the cap. */
    @Test
    fun `a candidate charge-up is formatted with the start level`() {
        RunPhase.CHARGE_UP.message(cap = 80, candidate = true).percent shouldBe 80 - CANDIDATE_APPROACH_MARGIN
        RunPhase.CHARGE_UP.message(cap = 80, candidate = false).percent shouldBe 80
    }

    @Test
    fun `every other phase is formatted with the cap`() {
        listOf(false, true).forEach { candidate ->
            RunPhase.entries.filter { it != RunPhase.CHARGE_UP }.forEach { phase ->
                phase.message(cap = 80, candidate = candidate).percent shouldBe 80
            }
        }
    }
}
