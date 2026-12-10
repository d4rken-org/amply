package eu.darken.amply.rules.ui

import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.rules.core.ChargeRule
import eu.darken.amply.rules.core.RuleCondition
import eu.darken.amply.rules.core.RuleRuntimeState
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ChargeRulesUiStateTest {

    private val supported = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)

    private fun rule(id: String, policyId: String) = ChargeRule(
        id = id,
        condition = RuleCondition.BluetoothDevice("AA:BB:CC:DD:EE:FF", "Car audio"),
        policyId = policyId,
    )

    private fun build(rules: List<ChargeRule>, device: RuleDeviceFacts) = chargeRulesUiState(
        rules = rules,
        runtime = RuleRuntimeState(),
        bluetoothPermissionMissing = false,
        showProBadge = false,
        device = device,
    )

    @Test
    fun `a candidate mapping makes rules unavailable without blaming the policies`() {
        val state = build(
            rules = listOf(
                rule("cap", ChargePolicy.FixedLimit(80).stableId),
                rule("full", ChargePolicy.Unrestricted.stableId),
            ),
            device = RuleDeviceFacts(candidateMapping = true, supportedPolicies = supported),
        )

        state.rulesUnavailable shouldBe true
        state.rows.map { it.unsupportedPolicy } shouldBe listOf(false, false)
    }

    @Test
    fun `a verified mapping keeps rules available`() {
        val state = build(
            rules = listOf(rule("cap", ChargePolicy.FixedLimit(80).stableId)),
            device = RuleDeviceFacts(candidateMapping = false, supportedPolicies = supported),
        )

        state.rulesUnavailable shouldBe false
        state.rows.single().unsupportedPolicy shouldBe false
    }

    @Test
    fun `a policy the adapter does not offer is flagged`() {
        val state = build(
            rules = listOf(rule("adaptive", ChargePolicy.Adaptive.stableId)),
            device = RuleDeviceFacts(candidateMapping = false, supportedPolicies = supported),
        )

        state.rows.single().unsupportedPolicy shouldBe true
    }

    @Test
    fun `a policy this build cannot decode is flagged`() {
        val state = build(
            rules = listOf(rule("unknown", "not-a-policy")),
            device = RuleDeviceFacts(candidateMapping = false, supportedPolicies = supported),
        )

        state.rows.single().policy shouldBe null
        state.rows.single().unsupportedPolicy shouldBe true
    }

    @Test
    fun `an empty policy list flags nothing because the adapter has not answered yet`() {
        val state = build(
            rules = listOf(rule("adaptive", ChargePolicy.Adaptive.stableId)),
            device = RuleDeviceFacts(candidateMapping = false, supportedPolicies = emptyList()),
        )

        state.rows.single().unsupportedPolicy shouldBe false
    }
}
