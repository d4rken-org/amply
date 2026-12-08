package eu.darken.amply.charging.core.adapter

import android.content.Context
import android.content.Intent
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.enforcement.EnforcementEvidence
import eu.darken.amply.charging.core.enforcement.EnforcementEvidenceState
import eu.darken.amply.charging.core.enforcement.EnforcementStatus
import eu.darken.amply.charging.core.enforcement.EnforcementVerdict
import eu.darken.amply.charging.core.enforcement.EnforcementVerdictEngine
import eu.darken.amply.charging.core.qualification.QualificationEvidence
import eu.darken.amply.charging.core.qualification.QualificationEvidenceState
import eu.darken.amply.charging.core.qualification.QualificationOutcomeRecord
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * Candidate adapters ([ChargingAdapter.mappingVerified] false) against the enforcement gate, with
 * fakes: the registry's constructor takes concrete adapter classes only.
 */
class CandidateAdapterSelectionTest {

    private class FakeAdapter(
        override val id: String,
        override val mappingVerified: Boolean = true,
        override val enforcementEvidenceRequired: Boolean = true,
        override val supportedPolicies: List<ChargePolicy> = listOf(
            ChargePolicy.FixedLimit(80),
            ChargePolicy.Unrestricted,
        ),
        private val matches: Boolean = true,
        private val controlEnabled: Boolean = true,
    ) : ChargingAdapter {
        override val displayName = id.toCaString()
        override fun probe(device: DeviceInfo) = AdapterSupport(
            matched = matches,
            controlEnabled = matches && controlEnabled,
            detail = 0,
        )

        override suspend fun read(backend: AccessBackend): ChargeObservation =
            ChargeObservation.Unknown("".toCaString())

        override suspend fun apply(policy: ChargePolicy, backend: AccessBackend) = true
        override fun nativeSettingsIntent(context: Context) = Intent()
    }

    private val device = DeviceInfo(manufacturer = "samsung", model = "SM-TEST", sdk = 36, fingerprint = "test")

    private val candidate = FakeAdapter(id = "candidate", mappingVerified = false)
    private val verified = FakeAdapter(id = "verified")

    private fun resolve(
        adapter: ChargingAdapter,
        evidence: EnforcementEvidenceState = EnforcementEvidenceState.Absent,
        qualification: QualificationEvidenceState = QualificationEvidenceState.Absent,
        verificationStarted: Boolean = false,
    ) = resolveEnforcement(adapter, device, adapter.probe(device), evidence, qualification, verificationStarted)

    private fun pass(
        adapterId: String = "candidate",
        exercised: List<ChargePolicy> = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted),
    ) = QualificationEvidenceState.Present(
        QualificationEvidence(
            adapterId = adapterId,
            buildIdentity = "build-a",
            protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
            outcome = QualificationOutcomeRecord.PASSED,
            capPercent = 80,
            exercisedPolicies = exercised.map { it.stableId },
        ),
    )

    private fun refuted(adapterId: String = "candidate") = EnforcementEvidenceState.Present(
        EnforcementEvidence(
            adapterId = adapterId,
            buildIdentity = "build-a",
            algorithmVersion = EnforcementVerdictEngine.ALGORITHM_VERSION,
            verdict = EnforcementVerdict.REFUTED,
        ),
    )

    @Test
    fun `a candidate ignores the unconfirmed-build opt-in and stays a candidate`() {
        val support = resolve(candidate, verificationStarted = true)

        support.enforcement shouldBe EnforcementStatus.CANDIDATE
        support.controlEnabled shouldBe false
        support.detail shouldBe R.string.adapter_detail_enforcement_candidate
    }

    @Test
    fun `a candidate without evidence or opt-in stays a candidate`() {
        val support = resolve(candidate)

        support.enforcement shouldBe EnforcementStatus.CANDIDATE
        support.controlEnabled shouldBe false
    }

    @Test
    fun `a pass on a candidate self-qualifies it for exactly the exercised policies`() {
        val support = resolve(candidate, qualification = pass(), verificationStarted = true)

        support.enforcement shouldBe EnforcementStatus.SELF_QUALIFIED
        support.controlEnabled shouldBe true
        support.licensedPolicies shouldBe listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)
    }

    @Test
    fun `a refutation beats a pass on a candidate`() {
        val support = resolve(
            candidate,
            evidence = refuted(),
            qualification = pass(),
            verificationStarted = true,
        )

        support.enforcement shouldBe EnforcementStatus.REFUTED
        support.controlEnabled shouldBe false
    }

    @Test
    fun `a verified-mapping adapter still takes the opt-in as unverified control`() {
        val support = resolve(verified, verificationStarted = true)

        support.enforcement shouldBe EnforcementStatus.UNVERIFIED
        support.controlEnabled shouldBe true
    }
}
