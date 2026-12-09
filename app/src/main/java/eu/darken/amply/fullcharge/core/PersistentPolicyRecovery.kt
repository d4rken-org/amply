package eu.darken.amply.fullcharge.core

import eu.darken.amply.charging.core.ApplyResult

/** What happens to the recovery slot after an explicit persistent-policy write. */
internal sealed interface PersistentRecoveryStep {
    /** The write landed: nothing is owed any more. */
    data object Clear : PersistentRecoveryStep

    /** The write was attempted and failed, possibly part-way: the registered target stays owed. */
    data object Keep : PersistentRecoveryStep

    /**
     * The write was refused before anything was touched, so the registered target owes nothing: put
     * back what the slot held before it, or empty it when it held nothing.
     */
    data class Restore(val previous: RecoveryRecord?) : PersistentRecoveryStep
}

/**
 * The recovery-slot step after `setPersistentPolicy`'s write, given the record the slot held before
 * the write registered its own target ([previousTarget]).
 *
 * A refusal before any mutation must not leave the new target behind: it would supersede an owed
 * restore (a session's, a qualification run's) with a write that never happened, and boot recovery
 * would then retry the refused choice instead of repaying what was owed.
 */
internal fun persistentRecoveryAfterWrite(
    previousTarget: RecoveryRecord?,
    result: ApplyResult,
): PersistentRecoveryStep = when {
    result.success -> PersistentRecoveryStep.Clear
    result.refusedBeforeWrite -> PersistentRecoveryStep.Restore(previousTarget)
    else -> PersistentRecoveryStep.Keep
}
