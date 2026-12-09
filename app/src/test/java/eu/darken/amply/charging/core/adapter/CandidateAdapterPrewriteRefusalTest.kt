package eu.darken.amply.charging.core.adapter

import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.SettingMutation
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.charging.core.access.SettingRead
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class CandidateAdapterPrewriteRefusalTest {

    @Test
    fun `oplus coloros 16 candidate writes nothing for unrestricted when the level is not 80`() = runTest {
        val original = mapOf(
            OplusColorOs16CandidateAdapter.KEY_REGULAR to "1",
            OplusColorOs16CandidateAdapter.KEY_SMART to "0",
            OplusColorOs16CandidateAdapter.KEY_LEVEL to "90",
        )
        val backend = FakeBackend(original.toMutableMap(), BackendKind.SHIZUKU)

        OplusColorOs16CandidateAdapter().apply(ChargePolicy.Unrestricted, backend) shouldBe false

        backend.writes shouldBe emptyList()
        backend.values shouldBe original
    }

    @Test
    fun `samsung one ui 9 candidate writes nothing for unrestricted when the threshold is not 80`() = runTest {
        val original = mapOf(
            SamsungChargingAdapter.KEY_PROTECT_BATTERY to "1",
            SamsungChargingAdapter.KEY_THRESHOLD to "95",
        )
        val backend = FakeBackend(original.toMutableMap(), BackendKind.DIRECT_WSS)

        SamsungOneUi9CandidateAdapter().apply(ChargePolicy.Unrestricted, backend) shouldBe false

        backend.writes shouldBe emptyList()
        backend.values shouldBe original
    }

    private class FakeBackend(
        val values: MutableMap<String, String>,
        override val kind: BackendKind,
    ) : AccessBackend {
        val writes = mutableListOf<SettingMutation>()

        override suspend fun status() = BackendStatus(true, true, "test".toCaString())
        override suspend fun read(namespace: SettingNamespace, key: String) = SettingRead(true, values[key], null)

        override suspend fun write(mutation: SettingMutation): Boolean {
            writes += mutation
            values[mutation.key] = mutation.value
            return true
        }
    }
}
