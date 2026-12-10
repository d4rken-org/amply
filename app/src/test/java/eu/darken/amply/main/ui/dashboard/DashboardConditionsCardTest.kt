package eu.darken.amply.main.ui.dashboard

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingState
import eu.darken.amply.charging.core.enforcement.EnforcementStatus
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The dashboard's wiring of the conditions card: which variant a resolved adapter gets, and no card
 * at all before the adapter resolves. The tall qualifier composes the whole list, so an absent text
 * means an absent card rather than one scrolled out of composition.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+h2400dp")
class DashboardConditionsCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun string(res: Int): String = context.getString(res)

    private fun resolved(candidateMapping: Boolean) = ChargingState(
        adapterId = if (candidateMapping) "samsung-oneui9-candidate-v1" else "pixel",
        adapterResolved = true,
        candidateMapping = candidateMapping,
        controlEnabled = true,
        enforcement = if (candidateMapping) EnforcementStatus.SELF_QUALIFIED else null,
        syncVerification = true,
        observation = ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.SHIZUKU),
    )

    private fun render(charging: ChargingState) {
        compose.setContent {
            DashboardScreenUnderTest(state = DashboardUiState(onboardingComplete = true, charging = charging))
        }
    }

    private fun conditionsIndex(): Int = compose.onNode(hasScrollAction()).fetchSemanticsNode()
        .config[SemanticsProperties.IndexForKey](CONDITIONS_KEY)

    private fun scrollToConditions() {
        compose.onNode(hasScrollAction()).performScrollToKey(CONDITIONS_KEY)
    }

    @Test
    fun `a resolved candidate build gets the unavailable card`() {
        render(resolved(candidateMapping = true))

        conditionsIndex() shouldBeGreaterThanOrEqual 0
        scrollToConditions()
        compose.onNodeWithText(string(R.string.dashboard_conditions_unavailable_body)).assertExists()
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_empty_body)).assertCountEquals(0)
        compose.onAllNodes(hasText(string(R.string.dashboard_conditions_title)) and hasClickAction())
            .assertCountEquals(0)
    }

    @Test
    fun `a resolved verified mapping gets the normal card`() {
        render(resolved(candidateMapping = false))

        conditionsIndex() shouldBeGreaterThanOrEqual 0
        scrollToConditions()
        compose.onNode(hasText(string(R.string.dashboard_conditions_empty_body)) and hasClickAction())
            .assertExists()
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_unavailable_body)).assertCountEquals(0)
    }

    @Test
    fun `no conditions card renders before the adapter resolves`() {
        // The cold-start state: candidateMapping still reads false, so a card here would be the
        // clickable one even on a candidate build.
        render(ChargingState())

        conditionsIndex() shouldBe -1
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_empty_body)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_unavailable_body)).assertCountEquals(0)
    }

    private companion object {
        const val CONDITIONS_KEY = "dashboard.conditions"
    }
}
