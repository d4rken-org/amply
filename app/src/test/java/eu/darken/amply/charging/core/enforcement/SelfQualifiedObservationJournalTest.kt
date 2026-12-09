package eu.darken.amply.charging.core.enforcement

import eu.darken.amply.charging.core.ChargePolicy
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SelfQualifiedObservationJournalTest {

    @Test
    fun `a self-qualified candidate keeps observing when the persistent journal is Unrestricted`() {
        shouldObserveEnforcement(
            evidence = EnforcementEvidenceState.Absent,
            isSystemUser = true,
            adapterRequiresEvidence = true,
            mappingVerified = false,
            selfQualified = true,
            verificationStarted = false,
            persistentPolicy = ChargePolicy.Unrestricted,
        ) shouldBe true
    }
}
