package eu.darken.amply.charging.core.adapter

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.enforcement.EnforcementEvidenceState
import eu.darken.amply.charging.core.enforcement.EnforcementStatus
import eu.darken.amply.charging.core.enforcement.EnforcementVerdict
import eu.darken.amply.charging.core.qualification.QualificationEvidenceState
import eu.darken.amply.charging.core.qualification.QualificationOutcomeRecord
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton

data class AdapterSelection(
    val adapter: ChargingAdapter?,
    val support: AdapterSupport,
)

@Singleton
class AdapterRegistry @Inject constructor(
    @ApplicationContext private val context: Context,
    lineage: LineageChargingAdapter,
    lineageLab: LineageLabAdapter,
    grapheneOs: GrapheneOsChargingAdapter,
    pixel: PixelChargingAdapter,
    samsungModern: SamsungModernChargingAdapter,
    samsungLegacy: SamsungLegacyChargingAdapter,
    samsungOneUi9Candidate: SamsungOneUi9CandidateAdapter,
    samsungOneUi67Candidate: SamsungOneUi67CandidateAdapter,
    samsungLab: SamsungLabAdapter,
    xiaomi: XiaomiChargingAdapter,
    xiaomiHyperOs3: XiaomiHyperOs3ChargingAdapter,
    xiaomiLab: XiaomiLabAdapter,
    onePlus: OnePlusChargingAdapter,
    oplusColorOs16Candidate: OplusColorOs16CandidateAdapter,
    onePlusLab: OnePlusLabAdapter,
    nothing: NothingChargingAdapter,
    lenovo: LenovoChargingAdapter,
    @CandidateAdaptersEnabled private val candidatesEnabled: Boolean,
) {
    // Custom-ROM adapters come FIRST: a custom ROM changes charging control regardless of the OEM
    // hardware underneath, so a LineageOS build on Samsung/Xiaomi/OnePlus/Pixel must be handled by the
    // Lineage live/lab pair — never swallowed by a manufacturer-based OEM adapter. lineageLab sits
    // right after the live adapter and before all OEM adapters, catching a derivative that reports the
    // Lineage feature without shipping the settings provider. GrapheneOS is the same class and must
    // precede `pixel` specifically: it ships only on Pixels, and the Pixel probe matches any
    // Google/Pixel* device, which would swallow it as a matched-but-diagnostics-only stock Pixel.
    // Stock devices match neither ROM identity, so all three skip and OEM matching proceeds.
    // Live adapters otherwise match only their verified scopes; same-OEM misses fall to the lab adapters.
    // Candidate adapters sit between an OEM's live adapters and its lab adapter, so a skipped candidate
    // leaves the device to the lab adapter exactly as before.
    private val adapters = listOf(
        lineage, lineageLab, grapheneOs,
        pixel, samsungModern, samsungLegacy, samsungOneUi9Candidate, samsungOneUi67Candidate, samsungLab,
        xiaomi, xiaomiHyperOs3, xiaomiLab, onePlus, oplusColorOs16Candidate, onePlusLab,
        nothing, lenovo,
    )

    /**
     * Select the adapter for [device] and resolve what its enforcement evidence permits.
     *
     * [evidenceState] has **no default on purpose**: with one, "the caller forgot", "the store hasn't
     * been read yet" and "genuinely nothing stored" would all collapse into the control-enabled
     * branch. Callers that only need adapter *capabilities* (settings URIs, the native-settings
     * intent, the reconnect-gesture flag) pass [EnforcementEvidenceState.Loading], which resolves
     * fail-closed and can never enable control.
     *
     * [verificationStarted] is whether the user accepted control on this unconfirmed build (the
     * `enforcement.verification_started_for` opt-in, kept under its original key); it only ever
     * *withholds* less, so it defaults to the conservative false.
     *
     * Candidate adapters match only where this build offers them ([CandidateAdaptersEnabled]).
     */
    fun select(
        device: DeviceInfo = DeviceInfo.current(context),
        evidenceState: EnforcementEvidenceState,
        qualification: QualificationEvidenceState,
        verificationStarted: Boolean = false,
    ): AdapterSelection {
        val (adapter, support) = matchAdapter(adapters, device, candidatesEnabled, owedRestore = false)
            ?: return noAdapterSelection()
        return AdapterSelection(
            adapter = adapter,
            support = resolveEnforcement(adapter, device, support, evidenceState, qualification, verificationStarted),
        )
    }

    /**
     * The matched adapter with its OWN probe result — every capability gate the adapter enforces
     * (system user, provider/key presence, ROM version) but not the enforcement evidence tier — and
     * candidates matched **whatever the build flag says**.
     *
     * Only for repaying a restore the user is already owed, and for the lookups that restore depends
     * on (its read-back, a running session's observed settings). A build without candidates must
     * still be able to put back the protective policy a candidate session or run took away before
     * the app was updated. Never usable for a fresh write: that is what [select] decides.
     */
    fun selectForRestore(device: DeviceInfo = DeviceInfo.current(context)): AdapterSelection =
        probedSelection(device, owedRestore = true)

    /**
     * Like [selectForRestore], but candidates only where this build offers them: a qualification run's
     * own writes are new control, never an owed restore.
     */
    fun selectForQualificationRun(device: DeviceInfo = DeviceInfo.current(context)): AdapterSelection =
        probedSelection(device, owedRestore = false)

    private fun probedSelection(device: DeviceInfo, owedRestore: Boolean): AdapterSelection {
        val (adapter, support) = matchAdapter(adapters, device, candidatesEnabled, owedRestore)
            ?: return noAdapterSelection()
        return AdapterSelection(adapter = adapter, support = support)
    }

    private fun noAdapterSelection() = AdapterSelection(
        adapter = null,
        support = AdapterSupport(
            matched = false,
            controlEnabled = false,
            detail = R.string.adapter_detail_none,
            contributionWanted = true,
        ),
    )
}

/**
 * Whether this build may select candidate adapters ([ChargingAdapter.mappingVerified] false) for new
 * control: `BuildConfig.ENABLE_QUALIFICATION_RUN`, since a candidate can only earn control through a
 * guided run.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CandidateAdaptersEnabled

/**
 * The first adapter in [adapters] whose probe matches [device], with that probe's result. Unless
 * [candidatesEnabled] or [owedRestore], a candidate is skipped as if it had not matched, so the
 * same-OEM lab adapter behind it takes the device exactly as it would without the candidate.
 */
internal fun matchAdapter(
    adapters: List<ChargingAdapter>,
    device: DeviceInfo,
    candidatesEnabled: Boolean,
    owedRestore: Boolean,
): Pair<ChargingAdapter, AdapterSupport>? {
    val includeCandidates = candidatesEnabled || owedRestore
    return adapters.firstNotNullOfOrNull { adapter ->
        if (!includeCandidates && !adapter.mappingVerified) return@firstNotNullOfOrNull null
        adapter.probe(device).takeIf { it.matched }?.let { adapter to it }
    }
}

/**
 * Apply the enforcement gate to a matched adapter's [support]. The order is the contract:
 *
 *  1. a refutation — or an undecodable record, which may be one — disables control and asks for a
 *     contribution, whatever else is true;
 *  2. a maintainer-qualified device leaves control exactly as the probe decided. That is the only
 *     route to CONFIRMED: physical qualification, never observation (see [EnforcementVerdictEngine]).
 *     This step MUST precede step 5, or "no stored evidence" would override the maintainer fast path
 *     and turn every qualified device into a candidate;
 *  3. a guided qualification run that passed on THIS adapter and THIS build, **and licenses at least
 *     one policy**, enables control as SELF_QUALIFIED. It sits below the maintainer fast path (a
 *     ledger row is the stronger claim and should win the label) and above the opt-in (a device that
 *     proved itself must not be described as merely unverified). It sits below the refutation for the
 *     reason refutations are terminal: a device seen charging past its cap loses control however it
 *     earned it. A pass whose exercised policies no longer resolve licenses nothing, and a tier that
 *     licenses nothing is not a pass — it falls through rather than widening to the whole adapter;
 *  4. a user who accepted the unconfirmed build gets control as probed, but the surfaces must not
 *     claim the cap holds. Only on an adapter whose value mapping is verified
 *     ([ChargingAdapter.mappingVerified]): on a candidate adapter the opt-in would accept a guessed
 *     mapping, so it is ignored there and only step 3 can enable control;
 *  5. otherwise the device is a candidate: control off until the user accepts it unconfirmed, or,
 *     on a candidate adapter, until a guided run passes.
 *
 * Both evidence states fall through to step 5 while [EnforcementEvidenceState.Loading] /
 * [QualificationEvidenceState.Loading] — fail-closed.
 *
 * A probe that already refused control (secondary user, missing provider) short-circuits before any
 * of it: enforcement stays **null**, so the surfaces show the specific probe reason and no opt-in
 * action. Control is unreachable there anyway — the recorder refuses to observe off the system user
 * and `canApply` never becomes true — so offering the opt-in would be an offer that changes nothing,
 * on a card claiming controls are available.
 */
internal fun resolveEnforcement(
    adapter: ChargingAdapter,
    device: DeviceInfo,
    support: AdapterSupport,
    evidenceState: EnforcementEvidenceState,
    qualification: QualificationEvidenceState,
    verificationStarted: Boolean,
): AdapterSupport {
    if (!adapter.enforcementEvidenceRequired) return support
    // The probe already said no for a reason the user cannot opt their way out of; keep that reason
    // and leave enforcement unset rather than offering an opt-in that cannot change anything.
    if (!support.controlEnabled) return support
    val evidence = (evidenceState as? EnforcementEvidenceState.Present)
        ?.evidence
        ?.takeIf { it.adapterId == adapter.id }
    // Resolved before the tier, because an empty licence disqualifies the tier itself: a pass that
    // licenses no policy at all is not a pass, and granting it would hand back the adapter's whole
    // policy list — the exact opposite of what the pass claims.
    val licensed = qualification.licensedPolicies(adapter)
    return when {
        evidence?.verdict == EnforcementVerdict.REFUTED || evidenceState is EnforcementEvidenceState.Corrupt ->
            support.copy(
                controlEnabled = false,
                detail = R.string.adapter_detail_enforcement_refuted,
                // A device that accepts the setting and charges past it anyway is exactly the report
                // the maintainer wants, even though the adapter itself is fully mapped.
                contributionWanted = true,
                enforcement = EnforcementStatus.REFUTED,
            )
        adapter.maintainerQualified(device) -> support.copy(enforcement = EnforcementStatus.CONFIRMED)
        qualification.passedFor(adapter.id) && !licensed.isNullOrEmpty() -> support.copy(
            enforcement = EnforcementStatus.SELF_QUALIFIED,
            // A run exercises two policies and proves nothing about the rest, so the pass licenses
            // exactly those. Without this the tier would quietly unlock every value the adapter
            // knows, including ones whose OEM meaning is still an assumption.
            licensedPolicies = licensed,
        )
        verificationStarted && adapter.mappingVerified -> support.copy(enforcement = EnforcementStatus.UNVERIFIED)
        else -> support.copy(
            controlEnabled = false,
            detail = R.string.adapter_detail_enforcement_candidate,
            enforcement = EnforcementStatus.CANDIDATE,
        )
    }
}

/**
 * Whether a guided run passed for [adapterId]. The build scope is already applied by
 * `QualificationEvidenceStore` on read — a record from another ROM build or protocol version never
 * reaches here as `Present` — so this only has to match the adapter, which stops a pass earned on one
 * adapter from licensing a different one on the same device.
 */
private fun QualificationEvidenceState.passedFor(adapterId: String): Boolean {
    val evidence = (this as? QualificationEvidenceState.Present)?.evidence ?: return false
    return evidence.outcome == QualificationOutcomeRecord.PASSED && evidence.adapterId == adapterId
}

/**
 * The policies a pass licenses: those the run actually wrote and observed, intersected with what the
 * adapter still supports. The intersection matters across an app update — a stored policy the adapter
 * no longer offers must not come back through this door.
 *
 * Null means **no evidence at all**, which downstream reads as "no restriction". An empty list means
 * there was evidence and none of it resolved to a usable policy — a stable-id format that changed
 * without a protocol-version bump, or an intersection that came out empty. Those two must not share a
 * value: returning null for the second would turn a licence naming nothing into a licence for
 * everything the adapter can write, which is how a pass on two policies becomes a pass on all of
 * them. The caller drops the tier on an empty list rather than widening it.
 */
private fun QualificationEvidenceState.licensedPolicies(adapter: ChargingAdapter): List<ChargePolicy>? {
    val evidence = (this as? QualificationEvidenceState.Present)?.evidence ?: return null
    val exercised = evidence.exercisedPolicies.mapNotNull { ChargePolicy.fromStableId(it) }.toSet()
    return adapter.supportedPolicies.filter { it in exercised }
}
