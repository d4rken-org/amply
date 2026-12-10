package eu.darken.amply.rules.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.rules.core.ChargeRule
import eu.darken.amply.rules.core.RuleCondition
import eu.darken.amply.rules.core.RuleRuntimeState
import io.kotest.matchers.ints.shouldBeGreaterThan
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * On a build where rules never run, the screen explains itself and offers no way to add a rule or
 * switch one on, while a rule that is already on can still be switched off. Before the adapter
 * resolves it offers neither the notice nor those affordances.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "+h2400dp")
class ChargeRulesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun string(res: Int): String = context.getString(res)

    private fun rule(id: String, label: String, enabled: Boolean) = ChargeRule(
        id = id,
        enabled = enabled,
        label = label,
        condition = RuleCondition.BluetoothDevice("AA:BB:CC:DD:EE:FF", "Car audio"),
        policyId = ChargePolicy.FixedLimit(80).stableId,
    )

    private fun state(
        rules: List<ChargeRule>,
        candidateMapping: Boolean,
        adapterResolved: Boolean = true,
    ) = chargeRulesUiState(
        rules = rules,
        runtime = RuleRuntimeState(),
        bluetoothPermissionMissing = false,
        showProBadge = false,
        device = RuleDeviceFacts(
            adapterResolved = adapterResolved,
            candidateMapping = candidateMapping,
            supportedPolicies = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted),
        ),
    )

    private fun render(state: ChargeRulesUiState) {
        compose.setContent {
            ChargeRulesScreen(
                state = state,
                onBack = {},
                onAdd = {},
                onEdit = {},
                onDelete = {},
                onEnabledChange = { _, _ -> },
                onMove = { _, _ -> },
                onFixBluetoothPermission = {},
            )
        }
    }

    /** Row switches in list order; on/off is asserted alongside so the index can't point at the wrong row. */
    private fun switches() = compose.onAllNodes(isToggleable())

    @Test
    fun `unavailable rules show the notice and no add affordance`() {
        render(state(rules = emptyList(), candidateMapping = true))

        compose.onNodeWithText(string(R.string.rules_unavailable_body)).assertExists()
        compose.onAllNodesWithText(string(R.string.rules_add_action)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.rules_empty_body)).assertCountEquals(0)
    }

    @Test
    fun `available rules offer add and show no notice`() {
        render(state(rules = emptyList(), candidateMapping = false))

        compose.onAllNodesWithText(string(R.string.rules_add_action)).fetchSemanticsNodes().size shouldBeGreaterThan 0
        compose.onAllNodesWithText(string(R.string.rules_unavailable_body)).assertCountEquals(0)
    }

    @Test
    fun `unavailable rules can be switched off but not on`() {
        render(
            state(
                rules = listOf(rule("on", "Car", enabled = true), rule("off", "Desk", enabled = false)),
                candidateMapping = true,
            ),
        )

        compose.onAllNodesWithText(string(R.string.rules_add_action)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.rules_policy_unavailable)).assertCountEquals(0)
        switches().assertCountEquals(2)
        switches()[0].assertIsOn().assertIsEnabled()
        switches()[1].assertIsOff().assertIsNotEnabled()
        // Cleanup stays available on every row.
        compose.onAllNodes(hasContentDescription(string(R.string.rules_action_delete))).assertCountEquals(2)
    }

    @Test
    fun `an unresolved adapter shows no notice, no add affordance and no way to switch on`() {
        render(
            state(
                rules = listOf(rule("on", "Car", enabled = true), rule("off", "Desk", enabled = false)),
                candidateMapping = false,
                adapterResolved = false,
            ),
        )

        compose.onAllNodesWithText(string(R.string.rules_unavailable_body)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.rules_add_action)).assertCountEquals(0)
        switches().assertCountEquals(2)
        switches()[0].assertIsOn().assertIsEnabled()
        switches()[1].assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun `an unresolved adapter with no rules shows neither the empty card nor the notice`() {
        render(state(rules = emptyList(), candidateMapping = false, adapterResolved = false))

        compose.onAllNodesWithText(string(R.string.rules_add_action)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.rules_empty_body)).assertCountEquals(0)
        compose.onAllNodesWithText(string(R.string.rules_unavailable_body)).assertCountEquals(0)
    }

    @Test
    fun `available rules can be switched on`() {
        render(state(rules = listOf(rule("off", "Desk", enabled = false)), candidateMapping = false))

        switches().assertCountEquals(1)
        switches()[0].assertIsOff().assertIsEnabled()
    }
}
