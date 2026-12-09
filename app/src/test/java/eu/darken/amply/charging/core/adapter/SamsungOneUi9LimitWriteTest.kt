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

    /** Threshold reads fail until the first write (a transient Shizuku hiccup); writes and every later read work. */
    private class ThresholdUnreadableUntilFirstWrite(val values: MutableMap<String, String>) : AccessBackend {
        override val kind = BackendKind.DIRECT_WSS
        val writes = mutableListOf<SettingMutation>()
        var thresholdReadsBeforeFirstWrite = 0
            private set

        override suspend fun status() = BackendStatus(true, true, "test".toCaString())

        override suspend fun read(namespace: SettingNamespace, key: String): SettingRead {
            if (key == SamsungChargingAdapter.KEY_THRESHOLD && writes.isEmpty()) {
                thresholdReadsBeforeFirstWrite++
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
    fun `the 80 percent write sets the threshold itself, so it needs no threshold read before writing`() =
        runTest {
            // Off with the threshold row absent: the restore target is FixedLimit(80).
            val backend = ThresholdUnreadableUntilFirstWrite(mutableMapOf(protect to "0"))

            SamsungOneUi9CandidateAdapter().apply(ChargePolicy.FixedLimit(80), backend) shouldBe true

            backend.thresholdReadsBeforeFirstWrite shouldBe 0
            backend.values[threshold] shouldBe "80"
            backend.values[protect] shouldBe "1"
        }
}
