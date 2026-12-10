package eu.darken.amply.main.ui.dashboard

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.rules.core.ChargeRule
import eu.darken.amply.rules.core.RuleCondition
import eu.darken.amply.rules.core.RulePhase
import eu.darken.amply.rules.core.RuleRuntimeState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * On a build where rules never fire, the card must not lead into an editor whose rules would be
 * saved and then silently ignored.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConditionsCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun string(res: Int): String = context.getString(res)

    private var opens = 0

    private val car = ChargeRule(
        id = "car",
        label = "Car",
        condition = RuleCondition.BluetoothDevice("AA:BB:CC:DD:EE:FF", "Car audio"),
        policyId = ChargePolicy.Unrestricted.stableId,
    )

    private fun render(state: ConditionsState, unavailable: Boolean) {
        compose.setContent {
            ConditionsCard(
                state = state,
                showProBadge = true,
                onOpen = { opens++ },
                unavailable = unavailable,
            )
        }
    }

    @Test
    fun `an unavailable card explains itself and opens nothing`() {
        render(ConditionsState(), unavailable = true)

        compose.onNodeWithText(string(R.string.dashboard_conditions_unavailable_body)).assertExists()
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_empty_action)).assertCountEquals(0)
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)

        compose.onNodeWithText(string(R.string.dashboard_conditions_unavailable_body)).performClick()
        compose.onNodeWithText(string(R.string.dashboard_conditions_title)).performClick()
        compose.runOnIdle { opens shouldBe 0 }
    }

    @Test
    fun `an unavailable card still lists existing rules without marking one active`() {
        render(
            ConditionsState(
                rules = listOf(car),
                runtime = RuleRuntimeState(phase = RulePhase.ACTIVE, activeRuleId = "car"),
            ),
            unavailable = true,
        )

        compose.onNodeWithText("Car").assertExists()
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_active)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.dashboard_conditions_waiting)).assertCountEquals(0)

        compose.onNodeWithText("Car").performClick()
        compose.runOnIdle { opens shouldBe 0 }
    }

    @Test
    fun `the normal card marks the same active rule`() {
        // Positive control for the test above: the same fixture does mark the rule outside the
        // unavailable card, so the absence there is the card's doing, not the fixture's.
        render(
            ConditionsState(
                rules = listOf(car),
                runtime = RuleRuntimeState(phase = RulePhase.ACTIVE, activeRuleId = "car"),
            ),
            unavailable = false,
        )

        compose.onNodeWithText("Car", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(string(R.string.dashboard_conditions_active), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `the normal card opens the rules screen`() {
        render(ConditionsState(), unavailable = false)

        compose.onAllNodesWithText(string(R.string.dashboard_conditions_unavailable_body)).assertCountEquals(0)
        compose.onNodeWithText(string(R.string.dashboard_conditions_empty_body)).performClick()
        compose.runOnIdle { opens shouldBe 1 }
    }
}
