package eu.darken.amply.charging.core.enforcement

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.darken.amply.battery.core.BatteryReader
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingPreferences
import eu.darken.amply.charging.core.ChargingRepository
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.adapter.AdapterRegistry
import eu.darken.amply.charging.core.adapter.AdapterSelection
import eu.darken.amply.charging.core.qualification.QualificationEvidenceStore
import eu.darken.amply.charging.core.qualification.QualificationRunStore
import eu.darken.amply.common.debug.logging.Logging
import eu.darken.amply.common.debug.logging.log
import eu.darken.amply.common.debug.logging.logTag
import eu.darken.amply.main.core.SurfaceUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One battery evaluation as handed over by [EnforcementWatcher]: raw fields only, so the watcher can
 * enqueue it without touching the disk, a Binder, or DataStore on the charge-session service's
 * dispatch lock.
 */
data class RawEnforcementTick(
    val plugged: Boolean,
    val percent: Int,
    val sessionActive: Boolean,
    /** Only read for the level fallback below; the verdict needs nothing else from the broadcast. */
    val batteryIntent: Intent?,
    val wallMillis: Long,
    /**
     * Whether a guided qualification run was in flight **when this tick was captured**, not when it
     * is processed.
     *
     * The distinction is load-bearing. This recorder drains its own queue independently, so a tick
     * taken during a run can be handled after that run finished and restored the protective policy.
     * Read at processing time it would present as "no run, cap configured, level climbing" — the
     * exact shape of a refutation, which is terminal — from charging the run itself commanded.
     */
    val runActive: Boolean = false,
)

/**
 * Serialized, off-service-thread runner for [EnforcementVerdictEngine].
 *
 * Mirrors `ChargeStatsRecorder`: [offer] only enqueues, and every read the verdict needs — the
 * configured-policy read-back, the durable evidence, the policy generation, the live battery
 * properties — happens on this recorder's own IO coroutine. That is what keeps a slow read here from
 * delaying the safety-critical charge-policy restore.
 *
 * A reached verdict is persisted once (the engine keeps re-reaching it while the condition holds),
 * and a *stored* verdict immediately refreshes [ChargingRepository] and re-pushes the widget and
 * tile: the tier it changes decides whether those surfaces may offer control at all.
 */
@Singleton
class EnforcementRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: AdapterRegistry,
    private val evidenceStore: EnforcementEvidenceStore,
    private val preferences: ChargingPreferences,
    private val buildIdentity: BuildIdentitySource,
    private val repository: ChargingRepository,
    private val batteryReader: BatteryReader,
    private val runStore: QualificationRunStore,
    private val qualificationStore: QualificationEvidenceStore,
    @EnforcementDispatcher dispatcher: CoroutineDispatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val ticks = Channel<RawEnforcementTick>(Channel.UNLIMITED)

    // Mutated only by the single consumer coroutine below — no locking needed.
    private var progress: EnforcementProgress? = null
    private var previousPlugged: Boolean? = null
    private var plugSessionId: Long = 0L

    /**
     * How many offered ticks have been fully processed, failed ones included. Test-only: lets a test
     * wait for one tick to finish before it changes what the next one will read.
     */
    internal val processedTicks = MutableStateFlow(0L)

    init {
        scope.launch {
            for (tick in ticks) {
                try {
                    onTick(tick)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log(TAG, Logging.Priority.WARN) { "Enforcement tick failed: ${e.message}" }
                }
                processedTicks.value += 1
            }
        }
    }

    /** Enqueue a raw tick. Returns immediately; the caller (a monitor watcher) never awaits I/O. */
    fun offer(tick: RawEnforcementTick) {
        ticks.trySend(tick)
    }

    /**
     * Whether this observation needs the monitor service alive. Deliberately narrower than "the
     * adapter wants evidence": holding the foreground service up at boot with no cap configured, on a
     * secondary user, or after a terminal refutation would be a persistent notification bought for
     * nothing.
     *
     * The configured-policy condition uses Amply's own last *persistent* write rather than a provider
     * read: this runs under a query budget on the service-start path, and the authoritative read-back
     * still gates every individual tick in [onTick].
     */
    suspend fun shouldObserve(): Boolean {
        val evidence = evidenceStore.currentState()
        val device = DeviceInfo.current(context)
        val selection = registry.select(device, evidence, qualificationStore.currentState())
        return shouldObserveEnforcement(
            evidence = evidence,
            isSystemUser = device.isSystemUser,
            adapterRequiresEvidence = selection.adapter?.enforcementEvidenceRequired == true,
            mappingVerified = selection.adapter?.mappingVerified != false,
            selfQualified = selection.isSelfQualified(),
            verificationStarted = preferences.verificationStartedForNow() == buildIdentity.current(),
            persistentPolicy = preferences.lastPersistentPolicyNow(),
        )
    }

    private suspend fun onTick(tick: RawEnforcementTick) {
        if (tick.plugged && previousPlugged == false) plugSessionId++
        previousPlugged = tick.plugged

        val evidence = evidenceStore.currentState()
        val existing = (evidence as? EnforcementEvidenceState.Present)?.evidence
        // A refutation is terminal and a corrupt record is treated as one: nothing left to observe.
        if (evidence is EnforcementEvidenceState.Corrupt) return
        if (existing?.verdict == EnforcementVerdict.REFUTED) return

        // Every return below is a tick nothing observes, and it drops the climb in progress: a climb
        // carried across an unobserved gap would join a level from before it to one after it, which
        // no observed tick ever showed rising.
        val device = DeviceInfo.current(context)
        val selection = registry.select(device, evidence, qualificationStore.currentState())
        val adapter = selection.adapter ?: run {
            progress = null
            return
        }
        if (!adapter.enforcementEvidenceRequired || !device.isSystemUser) {
            progress = null
            return
        }
        val selfQualified = selection.isSelfQualified()
        val verificationStarted = preferences.verificationStartedForNow() == buildIdentity.current()
        // Checked before the read-back so a tick nothing observes costs no provider read.
        if (!enforcementObservationEnabled(adapter.mappingVerified, selfQualified, verificationStarted)) {
            progress = null
            return
        }

        val sample = EnforcementSample(
            adapterId = adapter.id,
            buildIdentity = buildIdentity.current(),
            // The authoritative *configured* state. Null on adapters that cannot be read back
            // synchronously, which the engine then declines to evaluate.
            configured = repository.syncReadback(),
            sessionActive = tick.sessionActive,
            runActive = tick.runActive,
            plugged = tick.plugged,
            // The level is the whole observation, so a tick without one falls back to the broadcast
            // this tick was taken from rather than dropping the sample.
            percent = tick.percent.takeIf { it >= 0 }
                ?: tick.batteryIntent?.let { batteryReader.read(it).levelPercent }
                ?: -1,
            policyGeneration = preferences.lastRequestedAtNow(),
            plugSessionId = plugSessionId,
            wallMillis = tick.wallMillis,
        )
        val action = enforcementTickAction(
            mappingVerified = adapter.mappingVerified,
            selfQualified = selfQualified,
            verificationStarted = verificationStarted,
            licensedPolicies = selection.support.licensedPolicies,
            configured = sample.configured,
        )
        val outcome = advanceEnforcement(action, progress, sample)
        progress = outcome.progress
        val verdict = outcome.verdict ?: return
        // The engine keeps reaching the same verdict while the condition holds; only a change is news.
        if (existing != null && existing.verdict == verdict && existing.adapterId == adapter.id) return
        persist(verdict, adapter.id, outcome.progress?.epoch?.capPercent ?: 0, sample)
    }

    private suspend fun persist(
        verdict: EnforcementVerdict,
        adapterId: String,
        capPercent: Int,
        sample: EnforcementSample,
    ) {
        val evidence = EnforcementEvidence(
            adapterId = adapterId,
            buildIdentity = sample.buildIdentity,
            algorithmVersion = EnforcementVerdictEngine.ALGORITHM_VERSION,
            verdict = verdict,
            capPercent = capPercent,
            observedPercent = sample.percent,
            observedAtWallMillis = sample.wallMillis,
        )
        if (!evidenceStore.record(evidence)) return
        log(TAG, Logging.Priority.INFO) { "Enforcement $verdict at ${sample.percent}% (cap $capPercent%)" }
        // The verdict decides whether control may be offered at all, so the surfaces must not keep
        // rendering the previous tier until something else happens to refresh them.
        repository.refresh()
        try {
            SurfaceUpdater.updateNow(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(TAG, Logging.Priority.WARN) { "Surface push failed: ${e.message}" }
        }
    }

    private companion object {
        val TAG = logTag("Charging", "Enforcement", "Recorder")
    }
}

/**
 * Whether enforcement observation currently needs the monitor service alive. Pure so the conditions
 * are JVM-testable: this is what keeps a foreground service (and its persistent notification) from
 * being held up at boot with no cap configured, on a secondary user, or after a terminal refutation.
 *
 * [persistentPolicy] is Amply's own last persistent write, the cheap durable stand-in for "a cap is
 * configured" on an opt-in — the authoritative read-back still gates each individual tick. A
 * self-qualified build is watched regardless: its licensed cap can be set natively, which that journal
 * never sees, and an unwatched pass could never be withdrawn by a refutation at all.
 */
internal fun shouldObserveEnforcement(
    evidence: EnforcementEvidenceState,
    isSystemUser: Boolean,
    adapterRequiresEvidence: Boolean,
    mappingVerified: Boolean,
    selfQualified: Boolean,
    verificationStarted: Boolean,
    persistentPolicy: ChargePolicy?,
): Boolean {
    if (evidence is EnforcementEvidenceState.Corrupt) return false
    if ((evidence as? EnforcementEvidenceState.Present)?.evidence?.verdict == EnforcementVerdict.REFUTED) return false
    if (!adapterRequiresEvidence || !isSystemUser) return false
    if (selfQualified) return true
    if (!enforcementObservationEnabled(mappingVerified, selfQualified, verificationStarted)) return false
    return persistentPolicy is ChargePolicy.FixedLimit && persistentPolicy.percent < 100
}

/**
 * Whether this adapter's cap is watched for a refutation. A guided-run pass always enables it, so a
 * refutation can still outrank the pass. On a verified mapping the user's opt-in for this build enables
 * it as well. On a candidate the opt-in is ignored as the gate ignores it: without a pass the written
 * value is a guess, and charging past a guessed cap says the guess is wrong, not that the hardware
 * ignores it.
 */
internal fun enforcementObservationEnabled(
    mappingVerified: Boolean,
    selfQualified: Boolean,
    verificationStarted: Boolean,
): Boolean = selfQualified || (mappingVerified && verificationStarted)

internal fun AdapterSelection.isSelfQualified(): Boolean = support.enforcement == EnforcementStatus.SELF_QUALIFIED

internal enum class EnforcementTickAction {
    EVALUATE,

    /** Drop the climb in progress: the next evaluated tick opens a fresh one. */
    RESET,

    /** Nothing observes this tick; progress is left as it is. */
    IGNORE,
}

/**
 * What one tick may do to the observation progress.
 *
 * A self-qualified build — candidate or verified mapping, with or without an earlier opt-in — is
 * watched within its licence: only a [ChargeObservation.Verified] read-back of a policy the pass
 * licensed is evaluated, and anything else resets rather than skips. A pass at 80 says nothing about
 * a cap it never exercised, so a climb under a native 70 must not withdraw it. A verified mapping the
 * user only opted into evaluates every observed tick. Skipping instead of resetting would keep the
 * climb across the gap:
 *
 * ```
 * licensed 80% at 79 → native mode the pass never exercised, level climbs to 85 → licensed 80% at 85
 * skip:  79 … 85 reads as a climb through the cap → REFUTED, terminal
 * reset: the climb restarts at 85, flat → nothing
 * ```
 */
internal fun enforcementTickAction(
    mappingVerified: Boolean,
    selfQualified: Boolean,
    verificationStarted: Boolean,
    licensedPolicies: List<ChargePolicy>?,
    configured: ChargeObservation?,
): EnforcementTickAction = when {
    !enforcementObservationEnabled(mappingVerified, selfQualified, verificationStarted) -> EnforcementTickAction.IGNORE
    selfQualified -> if (configured is ChargeObservation.Verified && configured.policy in licensedPolicies.orEmpty()) {
        EnforcementTickAction.EVALUATE
    } else {
        EnforcementTickAction.RESET
    }
    mappingVerified && verificationStarted -> EnforcementTickAction.EVALUATE
    else -> EnforcementTickAction.RESET
}

internal fun advanceEnforcement(
    action: EnforcementTickAction,
    progress: EnforcementProgress?,
    sample: EnforcementSample,
): EnforcementOutcome = when (action) {
    EnforcementTickAction.EVALUATE -> EnforcementVerdictEngine.evaluate(progress, sample)
    EnforcementTickAction.RESET -> EnforcementOutcome(progress = null, verdict = null)
    EnforcementTickAction.IGNORE -> EnforcementOutcome(progress = progress, verdict = null)
}
