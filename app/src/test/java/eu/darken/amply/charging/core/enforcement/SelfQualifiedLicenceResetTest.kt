package eu.darken.amply.charging.core.enforcement

import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SelfQualifiedLicenceResetTest {

    @Test
    fun `a self-qualified verified mapping resets on an unlicensed read-back even with the opt-in`() {
        enforcementTickAction(
            mappingVerified = true,
            selfQualified = true,
            verificationStarted = true,
            licensedPolicies = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted),
            configured = ChargeObservation.Verified(ChargePolicy.FixedLimit(70), BackendKind.SHIZUKU),
        ) shouldBe EnforcementTickAction.RESET
    }
}
