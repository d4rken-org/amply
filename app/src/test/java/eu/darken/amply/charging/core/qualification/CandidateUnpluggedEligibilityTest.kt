package eu.darken.amply.charging.core.qualification

import android.content.Context
import android.content.Intent
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.adapter.AdapterSupport
import eu.darken.amply.charging.core.adapter.ChargingAdapter
import eu.darken.amply.charging.core.enforcement.EnforcementEvidenceState
import eu.darken.amply.charging.core.enforcement.EnforcementStatus
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class CandidateUnpluggedEligibilityTest {

    private class CandidateAdapter : ChargingAdapter {
        override val id = "candidate"
        override val supportedPolicies = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)
        override val enforcementEvidenceRequired = true
        override val policyLatchesAtPlug = false
        override val mappingVerified = false
        override val displayName = "Candidate".toCaString()
        override fun probe(device: DeviceInfo) = AdapterSupport(true, true, 0)
        override suspend fun read(backend: AccessBackend): ChargeObservation =
            ChargeObservation.Unknown("".toCaString())

        override suspend fun apply(policy: ChargePolicy, backend: AccessBackend) = true
        override fun nativeSettingsIntent(context: Context) = Intent()
    }

    @Test
    fun `an unplugged candidate above its approach start is told the level, not to plug in`() {
        val result = qualificationEligibility(
            adapter = CandidateAdapter(),
            support = AdapterSupport(
                matched = true,
                controlEnabled = true,
                detail = 0,
                enforcement = EnforcementStatus.CANDIDATE,
            ),
            evidence = EnforcementEvidenceState.Absent,
            plugged = false,
            percent = 72,
            accessReady = true,
            sessionActive = false,
            pendingRecovery = false,
            ruleOwnsPolicy = false,
            baselineReadable = true,
        )

        result.shouldBeInstanceOf<RunEligibility.Ineligible>()
        result.reason shouldBe IneligibleReason.ABOVE_APPROACH_START
    }
}
