package eu.darken.amply.diagnostics.core

import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.LineageChargeReadout
import eu.darken.amply.charging.core.access.LineageChargeReader
import eu.darken.amply.charging.core.access.NamespaceSnapshot
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.charging.core.access.LineageHealthSummary
import eu.darken.amply.charging.core.access.SettingsSnapshotSource
import eu.darken.amply.charging.core.adapter.AdapterRegistry
import eu.darken.amply.charging.core.adapter.GrapheneOsChargingAdapter
import eu.darken.amply.charging.core.adapter.LenovoChargingAdapter
import eu.darken.amply.charging.core.adapter.LineageChargingAdapter
import eu.darken.amply.charging.core.adapter.LineageLabAdapter
import eu.darken.amply.charging.core.adapter.NothingChargingAdapter
import eu.darken.amply.charging.core.adapter.OnePlusChargingAdapter
import eu.darken.amply.charging.core.adapter.OnePlusLabAdapter
import eu.darken.amply.charging.core.adapter.OplusColorOs16CandidateAdapter
import eu.darken.amply.charging.core.adapter.PixelChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungLabAdapter
import eu.darken.amply.charging.core.adapter.SamsungLegacyChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungModernChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungOneUi67CandidateAdapter
import eu.darken.amply.charging.core.adapter.SamsungOneUi9CandidateAdapter
import eu.darken.amply.charging.core.adapter.XiaomiChargingAdapter
import eu.darken.amply.charging.core.adapter.XiaomiHyperOs3ChargingAdapter
import eu.darken.amply.charging.core.adapter.XiaomiLabAdapter
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DefaultContributionRepositoryTest {

    private class RecordingSource(private val values: Map<String, String> = mapOf("some_key" to "1")) :
        SettingsSnapshotSource {
        val requested = mutableListOf<SettingNamespace>()
        override suspend fun status() = BackendStatus(available = true, granted = true, detail = "test".toCaString())
        override suspend fun snapshot(namespace: SettingNamespace): NamespaceSnapshot {
            requested += namespace
            return NamespaceSnapshot.Success(values)
        }

        override suspend fun lineageHealth(): LineageHealthSummary? = null
    }

    private val stubReader = object : LineageChargeReader {
        override suspend fun readChargeControl() = LineageChargeReadout.Unreadable("unused".toCaString())
    }

    private val registry = AdapterRegistry(
        context = ApplicationProvider.getApplicationContext(),
        lineage = LineageChargingAdapter(stubReader),
        lineageLab = LineageLabAdapter(),
        grapheneOs = GrapheneOsChargingAdapter(),
        pixel = PixelChargingAdapter(),
        samsungModern = SamsungModernChargingAdapter(),
        samsungLegacy = SamsungLegacyChargingAdapter(),
        samsungOneUi9Candidate = SamsungOneUi9CandidateAdapter(),
        samsungOneUi67Candidate = SamsungOneUi67CandidateAdapter(),
        samsungLab = SamsungLabAdapter(),
        xiaomi = XiaomiChargingAdapter(),
        xiaomiHyperOs3 = XiaomiHyperOs3ChargingAdapter(),
        xiaomiLab = XiaomiLabAdapter(),
        onePlus = OnePlusChargingAdapter(),
        oplusColorOs16Candidate = OplusColorOs16CandidateAdapter(),
        onePlusLab = OnePlusLabAdapter(),
        nothing = NothingChargingAdapter(),
        lenovo = LenovoChargingAdapter(),
        candidatesEnabled = false,
    )

    @Test
    fun `capture requests exactly the three AOSP namespaces, never the lineage provider`() = runTest {
        val source = RecordingSource()
        val repo = DefaultContributionRepository(ApplicationProvider.getApplicationContext(), source, registry)

        val result = repo.captureSnapshot()

        result.shouldBeInstanceOf<CaptureResult.Success>()
        source.requested shouldContainExactly listOf(
            SettingNamespace.SECURE,
            SettingNamespace.GLOBAL,
            SettingNamespace.SYSTEM,
        )
        source.requested shouldNotContain SettingNamespace.LINEAGE_SYSTEM
    }

    @Test
    fun `a capture that reads nothing at all fails instead of passing as an empty snapshot`() = runTest {
        // A backend only reports Failure when the call threw; empty/unparsable output parses to an empty map. Three
        // empty namespaces would otherwise diff to "nothing changed" and look like a valid unsupported-ROM finding.
        val source = RecordingSource(values = emptyMap())
        val repo = DefaultContributionRepository(ApplicationProvider.getApplicationContext(), source, registry)

        repo.captureSnapshot().shouldBeInstanceOf<CaptureResult.Failure>()
    }
}
