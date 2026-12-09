package eu.darken.amply.fullcharge.core

import eu.darken.amply.charging.core.ApplyResult
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PersistentPolicyRecoveryTest {

    private val owedRestore = RecoveryRecord(
        target = ChargePolicy.FixedLimit(80),
        workId = "session-1",
        origin = RecoveryOrigin.SESSION_RESTORE,
    )

    private fun result(success: Boolean, refusedBeforeWrite: Boolean = false) = ApplyResult(
        success = success,
        observation = ChargeObservation.Unknown("test".toCaString()),
        message = "test",
        refusedBeforeWrite = refusedBeforeWrite,
    )

    @Test
    fun `a landed write clears the slot`() {
        persistentRecoveryAfterWrite(owedRestore, result(success = true)) shouldBe PersistentRecoveryStep.Clear
        persistentRecoveryAfterWrite(null, result(success = true)) shouldBe PersistentRecoveryStep.Clear
    }

    @Test
    fun `a write that failed after it was attempted keeps its own target owed`() {
        persistentRecoveryAfterWrite(owedRestore, result(success = false)) shouldBe PersistentRecoveryStep.Keep
        persistentRecoveryAfterWrite(null, result(success = false)) shouldBe PersistentRecoveryStep.Keep
    }

    @Test
    fun `a write refused before any mutation hands back the restore it would have superseded`() {
        persistentRecoveryAfterWrite(owedRestore, result(success = false, refusedBeforeWrite = true)) shouldBe
            PersistentRecoveryStep.Restore(owedRestore)
    }

    @Test
    fun `a write refused before any mutation with nothing owed before empties the slot`() {
        persistentRecoveryAfterWrite(null, result(success = false, refusedBeforeWrite = true)) shouldBe
            PersistentRecoveryStep.Restore(null)
    }
}
