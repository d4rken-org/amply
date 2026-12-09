package eu.darken.amply.main.ui.qualification

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.shizuku.ManagerBackend
import eu.darken.amply.charging.core.qualification.IneligibleReason
import eu.darken.amply.charging.core.qualification.RunEligibility
import eu.darken.amply.charging.core.qualification.RunPhase
import eu.darken.amply.charging.core.qualification.RunShape
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** The guided-check screen's candidate copy and the pre-check's ways out of a block. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QualificationScreenCandidateTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun string(res: Int, vararg args: Any): String =
        if (args.isEmpty()) context.getString(res) else context.getString(res, *args)

    private fun render(
        state: QualificationUiState,
        onOpenShizuku: () -> Unit = {},
        onAllowShizuku: () -> Unit = {},
    ) {
        compose.setContent {
            QualificationScreen(
                state = state,
                onExit = {},
                onRefresh = {},
                onOpenShizuku = onOpenShizuku,
                onAllowShizuku = onAllowShizuku,
                onStart = {},
                onCancel = {},
                onNext = {},
                onBack = {},
                onDismissResult = {},
                onOpenIssue = {},
                onCopyReport = {},
                onEmail = {},
            )
        }
    }

    private fun blocked(
        reason: IneligibleReason,
        candidate: Boolean = true,
        candidateBaselineHint: Int? = null,
        maxStartPercent: Int? = null,
        shizuku: BackendStatus? = null,
    ) = QualificationUiState(
        step = QualificationStep.PRECHECK,
        eligibility = RunEligibility.Ineligible(reason, maxStartPercent = maxStartPercent),
        candidate = candidate,
        candidateBaselineHint = candidateBaselineHint,
        shizuku = shizuku,
    )

    /** Lazy items below the viewport aren't composed, so scroll to one before asserting on it. */
    private fun shown(text: String) = compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))

    private fun click(text: String) {
        shown(text)
        compose.onNodeWithText(text).performClick()
    }

    @Test
    fun `a candidate intro describes the candidate run`() {
        render(QualificationUiState(step = QualificationStep.INTRO, candidate = true))

        shown(string(R.string.qualification_intro_candidate_title))
        shown(string(R.string.qualification_intro_candidate_what_happens))
        shown(string(R.string.qualification_intro_restore))
        compose.onNodeWithText(string(R.string.qualification_intro_what_happens)).assertDoesNotExist()
    }

    @Test
    fun `a verified-mapping intro keeps its copy`() {
        render(QualificationUiState(step = QualificationStep.INTRO, candidate = false))

        shown(string(R.string.qualification_intro_title))
        shown(string(R.string.qualification_intro_what_happens))
        compose.onNodeWithText(string(R.string.qualification_intro_candidate_what_happens)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.qualification_continue)).assertIsEnabled()
    }

    @Test
    fun `an unresolved intro commits to neither copy and cannot continue`() {
        render(QualificationUiState(step = QualificationStep.INTRO))

        shown(string(R.string.qualification_intro_resolving))
        compose.onNodeWithText(string(R.string.qualification_intro_what_happens)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.qualification_intro_candidate_what_happens)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.qualification_continue)).assertIsNotEnabled()
    }

    @Test
    fun `an unreadable candidate baseline names the setting to choose`() {
        render(
            blocked(
                IneligibleReason.BASELINE_UNREADABLE,
                candidateBaselineHint = R.string.adapter_candidate_hint_samsung_oneui9,
            ),
        )

        shown(string(R.string.qualification_blocked_baseline_unreadable))
        shown(string(R.string.adapter_candidate_hint_samsung_oneui9))
    }

    @Test
    fun `an unreadable baseline without a hint shows only the block`() {
        render(blocked(IneligibleReason.BASELINE_UNREADABLE, candidate = false))

        shown(string(R.string.qualification_blocked_baseline_unreadable))
        compose.onNodeWithText(string(R.string.adapter_candidate_hint_samsung_oneui9)).assertDoesNotExist()
    }

    @Test
    fun `a candidate started too high names the level to drop to`() {
        render(blocked(IneligibleReason.ABOVE_APPROACH_START, maxStartPercent = 65))

        val text = string(R.string.qualification_blocked_above_approach_start, 65)
        text.contains("65%") shouldBe true
        shown(text)
    }

    @Test
    fun `a running candidate's first cut shows the candidate sentence`() {
        render(
            QualificationUiState(
                step = QualificationStep.RUNNING,
                candidate = true,
                run = RunProgressUi(
                    phase = RunPhase.CUT_1,
                    shape = RunShape.FIXED_CAP,
                    lowCap = 80,
                    candidate = true,
                    elapsedMillis = 52 * 60_000L,
                    phaseElapsedMillis = 38 * 60_000L,
                    phaseBudgetMillis = phaseBudgetMillis(RunPhase.CUT_1, candidate = true),
                    percent = 74,
                    charging = true,
                    commanded = ChargePolicy.FixedLimit(80),
                    commandAcked = true,
                ),
            ),
        )

        shown(string(R.string.qualification_phase_cut_1_candidate, 80))
        compose.onNodeWithText(string(R.string.qualification_phase_cut_1, 80)).assertDoesNotExist()
    }

    /** Every phase sentence formats with the one argument [RunPhase.message] supplies, on both kinds of run. */
    @Test
    fun `every phase sentence formats its percentage`() {
        listOf(false, true).forEach { candidate ->
            RunPhase.entries.forEach { phase ->
                val message = phase.message(cap = 80, candidate = candidate)
                string(message.res, message.percent).contains("${message.percent}%") shouldBe true
            }
        }
    }

    @Test
    fun `missing access offers to allow Amply in the manager`() {
        var allowed = false
        render(
            blocked(
                IneligibleReason.ACCESS_NOT_READY,
                shizuku = BackendStatus(
                    available = true,
                    granted = false,
                    detail = "Porter permission not granted".toCaString(),
                    manager = ManagerBackend.PORTER,
                ),
            ),
            onAllowShizuku = { allowed = true },
        )

        shown(string(R.string.qualification_blocked_access))
        click(string(R.string.qualification_access_allow_action, "Porter"))
        allowed shouldBe true
    }

    @Test
    fun `missing access with a stopped manager offers to open it`() {
        var opened = false
        render(
            blocked(
                IneligibleReason.ACCESS_NOT_READY,
                shizuku = BackendStatus(
                    available = false,
                    granted = false,
                    installed = true,
                    detail = "Shizuku is not running".toCaString(),
                    manager = ManagerBackend.SHIZUKU,
                ),
            ),
            onOpenShizuku = { opened = true },
        )

        click(string(R.string.qualification_access_open_action, "Shizuku"))
        opened shouldBe true
    }

    @Test
    fun `missing access with no manager installed offers the setup guide`() {
        var opened = false
        render(
            blocked(
                IneligibleReason.ACCESS_NOT_READY,
                shizuku = BackendStatus(
                    available = false,
                    granted = false,
                    installed = false,
                    detail = "Neither Shizuku nor Porter is installed".toCaString(),
                ),
            ),
            onOpenShizuku = { opened = true },
        )

        shown(string(R.string.qualification_access_not_installed_body))
        click(string(R.string.qualification_access_setup_action))
        opened shouldBe true
    }
}
