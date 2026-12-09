package eu.darken.amply.charging.core.enforcement

import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The recorder's pure gates: the keep-alive gate behind `EnforcementWatcher.isEnabled()`, which decides
 * whether a foreground service and its persistent notification are held up, so every "no" there
 * matters; and the per-tick evaluate / reset / ignore decision.
 */
class EnforcementRecorderTest {

    private fun observe(
        evidence: EnforcementEvidenceState = EnforcementEvidenceState.Absent,
        isSystemUser: Boolean = true,
        adapterRequiresEvidence: Boolean = true,
        mappingVerified: Boolean = true,
        selfQualified: Boolean = false,
        verificationStarted: Boolean = true,
        persistentPolicy: ChargePolicy? = ChargePolicy.FixedLimit(80),
    ) = shouldObserveEnforcement(
        evidence = evidence,
        isSystemUser = isSystemUser,
        adapterRequiresEvidence = adapterRequiresEvidence,
        mappingVerified = mappingVerified,
        selfQualified = selfQualified,
        verificationStarted = verificationStarted,
        persistentPolicy = persistentPolicy,
    )

    private fun evidence(verdict: EnforcementVerdict) = EnforcementEvidenceState.Present(
        EnforcementEvidence(
            adapterId = "lineageos-chargingcontrol-v1",
            buildIdentity = "build-a",
            algorithmVersion = EnforcementVerdictEngine.ALGORITHM_VERSION,
            verdict = verdict,
            capPercent = 80,
            observedPercent = 80,
            observedAtWallMillis = 1_000L,
        ),
    )

    @Test
    fun `an accepted build with a configured cap observes`() {
        // Nothing stored yet: the refutation watch is exactly what there is left to observe.
        observe() shouldBe true
    }

    @Test
    fun `no cap configured does not hold the service up`() {
        // The state at boot before the user has ever applied a limit through Amply.
        observe(persistentPolicy = null) shouldBe false
        observe(persistentPolicy = ChargePolicy.Unrestricted) shouldBe false
        observe(persistentPolicy = ChargePolicy.Adaptive) shouldBe false
        // A "100% limit" caps nothing, so there is nothing to observe holding.
        observe(persistentPolicy = ChargePolicy.FixedLimit(100)) shouldBe false
    }

    @Test
    fun `a secondary user never observes`() {
        observe(isSystemUser = false) shouldBe false
    }

    @Test
    fun `a refuted or corrupt record ends observation`() {
        // Terminal: the answer for this build is in, and an undecodable record may be that answer.
        observe(evidence = evidence(EnforcementVerdict.REFUTED)) shouldBe false
        observe(evidence = EnforcementEvidenceState.Corrupt) shouldBe false
    }

    @Test
    fun `nothing is observed before the user accepts the build`() {
        observe(verificationStarted = false) shouldBe false
    }

    @Test
    fun `adapters that need no evidence never observe`() {
        observe(adapterRequiresEvidence = false) shouldBe false
    }

    @Test
    fun `a self-qualified candidate observes without the opt-in`() {
        // A refutation must still be able to outrank the pass, and the opt-in is never set on a candidate.
        observe(mappingVerified = false, selfQualified = true, verificationStarted = false) shouldBe true
    }

    @Test
    fun `a candidate without a pass never observes, opted in or not`() {
        observe(mappingVerified = false, selfQualified = false, verificationStarted = false) shouldBe false
        observe(mappingVerified = false, selfQualified = false, verificationStarted = true) shouldBe false
    }

    /**
     * The licensed cap can be set natively, which Amply's persistent journal never sees, so a
     * self-qualified build is watched whatever that journal says; the tick rule keeps it to the licence.
     */
    @Test
    fun `a self-qualified candidate is watched whatever the journal says, but needs the system user and no refutation`() {
        fun candidate(
            persistentPolicy: ChargePolicy? = ChargePolicy.FixedLimit(80),
            isSystemUser: Boolean = true,
            evidence: EnforcementEvidenceState = EnforcementEvidenceState.Absent,
        ) = observe(
            evidence = evidence,
            isSystemUser = isSystemUser,
            mappingVerified = false,
            selfQualified = true,
            verificationStarted = false,
            persistentPolicy = persistentPolicy,
        )
        candidate(persistentPolicy = ChargePolicy.Unrestricted) shouldBe true
        candidate(persistentPolicy = null) shouldBe true
        candidate(isSystemUser = false) shouldBe false
        candidate(evidence = evidence(EnforcementVerdict.REFUTED)) shouldBe false
        candidate(evidence = EnforcementEvidenceState.Corrupt) shouldBe false
        observe(
            mappingVerified = false,
            selfQualified = true,
            verificationStarted = false,
            adapterRequiresEvidence = false,
        ) shouldBe false
    }

    @Test
    fun `an opt-in without a pass still needs a configured cap in the journal`() {
        observe(mappingVerified = true, selfQualified = false, persistentPolicy = ChargePolicy.Unrestricted) shouldBe
            false
    }

    @Test
    fun `a self-qualified verified mapping observes without the opt-in`() {
        // LineageOS: a pass grants control without the opt-in, and a refutation must still outrank it.
        observe(mappingVerified = true, selfQualified = true, verificationStarted = false) shouldBe true
    }

    @Test
    fun `a verified mapping without a pass still needs the opt-in`() {
        observe(mappingVerified = true, selfQualified = false, verificationStarted = false) shouldBe false
        observe(mappingVerified = true, selfQualified = false, verificationStarted = true) shouldBe true
        observe(mappingVerified = true, selfQualified = true, verificationStarted = true) shouldBe true
    }

    private val licensed = listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)

    private fun verified(policy: ChargePolicy) = ChargeObservation.Verified(policy, BackendKind.SHIZUKU)

    private val unrecognized = ChargeObservation.Unknown("".toCaString(), unrecognizedValue = true)

    private fun candidateAction(configured: ChargeObservation?) = enforcementTickAction(
        mappingVerified = false,
        selfQualified = true,
        verificationStarted = false,
        licensedPolicies = licensed,
        configured = configured,
    )

    @Test
    fun `a self-qualified candidate evaluates only a verified licensed read-back`() {
        candidateAction(verified(ChargePolicy.FixedLimit(80))) shouldBe EnforcementTickAction.EVALUATE
        candidateAction(verified(ChargePolicy.Unrestricted)) shouldBe EnforcementTickAction.EVALUATE
    }

    @Test
    fun `anything else on a self-qualified candidate resets`() {
        candidateAction(verified(ChargePolicy.FixedLimit(70))) shouldBe EnforcementTickAction.RESET
        candidateAction(verified(ChargePolicy.Adaptive)) shouldBe EnforcementTickAction.RESET
        candidateAction(unrecognized) shouldBe EnforcementTickAction.RESET
        candidateAction(ChargeObservation.LastRequested(ChargePolicy.FixedLimit(80))) shouldBe
            EnforcementTickAction.RESET
        candidateAction(null) shouldBe EnforcementTickAction.RESET
    }

    @Test
    fun `a self-qualified candidate without a licence resets`() {
        enforcementTickAction(
            mappingVerified = false,
            selfQualified = true,
            verificationStarted = false,
            licensedPolicies = null,
            configured = verified(ChargePolicy.FixedLimit(80)),
        ) shouldBe EnforcementTickAction.RESET
    }

    @Test
    fun `a candidate without a pass is ignored`() {
        enforcementTickAction(
            mappingVerified = false,
            selfQualified = false,
            verificationStarted = true,
            licensedPolicies = null,
            configured = verified(ChargePolicy.FixedLimit(80)),
        ) shouldBe EnforcementTickAction.IGNORE
    }

    @Test
    fun `a verified mapping evaluates on the opt-in alone whatever the read-back, as before`() {
        listOf(verified(ChargePolicy.FixedLimit(70)), unrecognized, null).forEach { configured ->
            enforcementTickAction(
                mappingVerified = true,
                selfQualified = false,
                verificationStarted = true,
                licensedPolicies = licensed,
                configured = configured,
            ) shouldBe EnforcementTickAction.EVALUATE
        }
    }

    /** A pass at 80 says nothing about a native 70, so the licence wins over an earlier opt-in. */
    @Test
    fun `a self-qualified verified mapping stays within its licence even with the opt-in`() {
        listOf(verified(ChargePolicy.FixedLimit(70)), unrecognized, null).forEach { configured ->
            enforcementTickAction(
                mappingVerified = true,
                selfQualified = true,
                verificationStarted = true,
                licensedPolicies = licensed,
                configured = configured,
            ) shouldBe EnforcementTickAction.RESET
        }
        enforcementTickAction(
            mappingVerified = true,
            selfQualified = true,
            verificationStarted = true,
            licensedPolicies = licensed,
            configured = verified(ChargePolicy.FixedLimit(80)),
        ) shouldBe EnforcementTickAction.EVALUATE
    }

    @Test
    fun `a verified mapping without the opt-in or a pass is ignored`() {
        enforcementTickAction(
            mappingVerified = true,
            selfQualified = false,
            verificationStarted = false,
            licensedPolicies = licensed,
            configured = verified(ChargePolicy.FixedLimit(80)),
        ) shouldBe EnforcementTickAction.IGNORE
    }

    private fun selfQualifiedVerifiedAction(configured: ChargeObservation?) = enforcementTickAction(
        mappingVerified = true,
        selfQualified = true,
        verificationStarted = false,
        licensedPolicies = licensed,
        configured = configured,
    )

    @Test
    fun `a self-qualified verified mapping without the opt-in evaluates only a verified licensed read-back`() {
        selfQualifiedVerifiedAction(verified(ChargePolicy.FixedLimit(80))) shouldBe EnforcementTickAction.EVALUATE
        selfQualifiedVerifiedAction(verified(ChargePolicy.Unrestricted)) shouldBe EnforcementTickAction.EVALUATE
        selfQualifiedVerifiedAction(verified(ChargePolicy.FixedLimit(70))) shouldBe EnforcementTickAction.RESET
        selfQualifiedVerifiedAction(unrecognized) shouldBe EnforcementTickAction.RESET
        selfQualifiedVerifiedAction(null) shouldBe EnforcementTickAction.RESET
    }

    private fun tick(percent: Int, configured: ChargeObservation?, index: Int) = EnforcementSample(
        adapterId = "candidate",
        buildIdentity = "build-a",
        configured = configured,
        sessionActive = false,
        plugged = true,
        percent = percent,
        // A native change is not Amply's write: the generation and the plug session stay the same.
        policyGeneration = 1L,
        plugSessionId = 1L,
        wallMillis = 1_000L + index * 30_000L,
    )

    /** The recorder's per-tick step for a self-qualified candidate, minus its I/O. First verdict or null. */
    private fun runCandidate(
        ticks: List<Pair<Int, ChargeObservation?>>,
        action: (ChargeObservation?) -> EnforcementTickAction = this::candidateAction,
    ): EnforcementVerdict? {
        var progress: EnforcementProgress? = null
        var first: EnforcementVerdict? = null
        ticks.forEachIndexed { index, (percent, configured) ->
            val outcome = advanceEnforcement(action(configured), progress, tick(percent, configured, index))
            progress = outcome.progress
            if (first == null) first = outcome.verdict
        }
        return first
    }

    private val excursion: List<Pair<Int, ChargeObservation?>> = buildList {
        add(79 to verified(ChargePolicy.FixedLimit(80)))
        // The user switched the OEM setting to a mode the pass never exercised; the battery charges on.
        (80..85).forEach { add(it to unrecognized) }
        // Back to 80% at 85, and it holds there.
        repeat(10) { add(85 to verified(ChargePolicy.FixedLimit(80))) }
    }

    @Test
    fun `a climb during an unrecognized native mode does not refute after the return to 80`() {
        runCandidate(excursion) shouldBe null
    }

    @Test
    fun `skipping the excursion instead of resetting would refute it`() {
        // Pins why the gate resets: carrying the 79% progress across the gap reads 79 to 85 as a climb.
        val skipping = { configured: ChargeObservation? ->
            val action = candidateAction(configured)
            if (action == EnforcementTickAction.RESET) EnforcementTickAction.IGNORE else action
        }
        runCandidate(excursion, skipping) shouldBe EnforcementVerdict.REFUTED
    }

    @Test
    fun `a genuine climb past a licensed 80 refutes a self-qualified candidate`() {
        val climb = (79..83).map { it to verified(ChargePolicy.FixedLimit(80)) }
        runCandidate(climb) shouldBe EnforcementVerdict.REFUTED
        runCandidate(climb.dropLast(1)) shouldBe null
    }
}
