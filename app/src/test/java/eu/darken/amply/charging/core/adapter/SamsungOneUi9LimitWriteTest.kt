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

class SamsungOneUi9LimitWriteTest {

    private val protect = SamsungChargingAdapter.KEY_PROTECT_BATTERY
    private val threshold = SamsungChargingAdapter.KEY_THRESHOLD

    /** The first threshold read fails (a transient Shizuku hiccup); writes and every later read work. */
    private class FirstThresholdReadFails(val values: MutableMap<String, String>) : AccessBackend {
        override val kind = BackendKind.DIRECT_WSS
        val writes = mutableListOf<SettingMutation>()
        private var thresholdReads = 0

        override suspend fun status() = BackendStatus(true, true, "test".toCaString())

        override suspend fun read(namespace: SettingNamespace, key: String): SettingRead {
            if (key == SamsungChargingAdapter.KEY_THRESHOLD && thresholdReads++ == 0) {
                return SettingRead(false, null, "unreadable".toCaString())
            }
            return SettingRead(true, values[key], null)
        }

        override suspend fun write(mutation: SettingMutation): Boolean {
            writes += mutation
            values[mutation.key] = mutation.value
            return true
        }
    }

    @Test
    fun `the 80 percent write sets the threshold itself, so an unreadable first threshold read does not refuse it`() =
        runTest {
            // Off with the threshold row absent: the restore target is FixedLimit(80).
            val backend = FirstThresholdReadFails(mutableMapOf(protect to "0"))

            SamsungOneUi9CandidateAdapter().apply(ChargePolicy.FixedLimit(80), backend) shouldBe true

            backend.values[threshold] shouldBe "80"
            backend.values[protect] shouldBe "1"
        }
}
