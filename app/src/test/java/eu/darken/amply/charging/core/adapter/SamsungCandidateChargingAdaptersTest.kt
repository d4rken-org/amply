package eu.darken.amply.charging.core.adapter

import eu.darken.amply.R
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.SettingProbe
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.SettingMutation
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.charging.core.access.SettingRead
import eu.darken.amply.charging.core.access.shizuku.SettingWritePolicy
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class SamsungCandidateChargingAdaptersTest {
    private val oneUi9 = SamsungOneUi9CandidateAdapter()
    private val oneUi67 = SamsungOneUi67CandidateAdapter()
    private val candidates = listOf(oneUi9, oneUi67)

    private val protect = SamsungChargingAdapter.KEY_PROTECT_BATTERY
    private val threshold = SamsungChargingAdapter.KEY_THRESHOLD

    private fun samsung(
        oneUi: Int?,
        hasKey: Boolean = true,
        systemUser: Boolean = true,
        manufacturer: String = "samsung",
    ) = DeviceInfo(
        manufacturer = manufacturer,
        model = "SM-X210",
        sdk = 36,
        fingerprint = "test",
        oneUiVersion = oneUi,
        protectBatteryProbe = if (hasKey) SettingProbe.PRESENT else SettingProbe.ABSENT,
        isSystemUser = systemUser,
    )

    private fun rows(protectValue: String?, thresholdValue: String?): MutableMap<String, String> = buildMap {
        protectValue?.let { put(protect, it) }
        thresholdValue?.let { put(threshold, it) }
    }.toMutableMap()

    // --- probe ---

    @Test
    fun `one ui 9 matches only the one ui 9 candidate`() {
        listOf(90000, 90100, 99999).forEach { oneUi ->
            oneUi9.probe(samsung(oneUi)).matched shouldBe true
            oneUi67.probe(samsung(oneUi)).matched shouldBe false
        }
    }

    @Test
    fun `one ui 6 and 7 match only the one ui 6-7 candidate`() {
        listOf(60000, 60100, 70000, 79999).forEach { oneUi ->
            oneUi67.probe(samsung(oneUi)).matched shouldBe true
            oneUi9.probe(samsung(oneUi)).matched shouldBe false
        }
    }

    @Test
    fun `live and out-of-range one ui versions match no candidate`() {
        listOf(30000, 40100, 50100, 80000, 89999, 100000, null).forEach { oneUi ->
            candidates.forEach { it.probe(samsung(oneUi)).matched shouldBe false }
        }
        SamsungModernChargingAdapter().probe(samsung(80000)).matched shouldBe true
        SamsungLegacyChargingAdapter().probe(samsung(50100)).matched shouldBe true
    }

    @Test
    fun `non samsung manufacturers never match`() {
        oneUi9.probe(samsung(90000, manufacturer = "Google")).matched shouldBe false
        oneUi67.probe(samsung(60100, manufacturer = "Google")).matched shouldBe false
    }

    @Test
    fun `a matched candidate allows control as probed and always wants a contribution`() {
        oneUi9.probe(samsung(90000)).let {
            it.controlEnabled shouldBe true
            it.contributionWanted shouldBe true
        }
        oneUi67.probe(samsung(60100)).let {
            it.controlEnabled shouldBe true
            it.contributionWanted shouldBe true
        }
    }

    @Test
    fun `secondary user or missing key is matched but has no control`() {
        candidates.forEach { adapter ->
            val oneUi = adapter.supportedOneUiRange.first
            adapter.probe(samsung(oneUi, systemUser = false)).let {
                it.matched shouldBe true
                it.controlEnabled shouldBe false
                it.detail shouldBe R.string.adapter_detail_secondary_user
            }
            adapter.probe(samsung(oneUi, hasKey = false)).let {
                it.matched shouldBe true
                it.controlEnabled shouldBe false
                it.detail shouldBe R.string.adapter_detail_samsung_no_key
                it.contributionWanted shouldBe true
            }
        }
    }

    @Test
    fun `candidate capabilities`() {
        oneUi9.id shouldBe "samsung-oneui9-candidate-v1"
        oneUi67.id shouldBe "samsung-oneui67-candidate-v1"
        oneUi9.candidateBaselineHint shouldBe R.string.adapter_candidate_hint_samsung_oneui9
        oneUi67.candidateBaselineHint shouldBe R.string.adapter_candidate_hint_samsung_oneui67
        candidates.forEach {
            it.supportedPolicies shouldContainExactly listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)
            it.sessionOverridePolicy shouldBe ChargePolicy.Unrestricted
            it.defaultProtectivePolicy shouldBe ChargePolicy.FixedLimit(80)
            it.mappingVerified shouldBe false
            it.enforcementEvidenceRequired shouldBe true
            it.reconnectGestureSupport shouldBe ReconnectSupport.NONE
            it.verification shouldBe VerificationStrategy.SYNC_READBACK
        }
    }

    @Test
    fun `live samsung adapters are not candidates`() {
        listOf(SamsungModernChargingAdapter(), SamsungLegacyChargingAdapter()).forEach {
            it.mappingVerified shouldBe true
            it.enforcementEvidenceRequired shouldBe false
            it.candidateBaselineHint shouldBe null
        }
    }

    // --- decode ---

    @Test
    fun `one ui 9 decodes exactly the rows it writes`() = runTest {
        oneUi9.read(FakeBackend(rows("1", "80"))) shouldBe
            ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)
        oneUi9.read(FakeBackend(rows("0", "80"))) shouldBe
            ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.DIRECT_WSS)
    }

    @Test
    fun `one ui 9 refuses every other row`() = runTest {
        val refused = listOf(
            rows("1", null),
            rows("0", null),
            rows("1", "85"),
            rows("0", "95"),
            rows("1", "080"),
            rows("1", ""),
            rows("2", "80"),
            rows("3", "80"),
            rows("4", "80"),
            rows("5", "80"),
            rows("", "80"),
            rows(null, "80"),
            rows(null, null),
        )
        refused.forEach { values ->
            oneUi9.read(FakeBackend(values)).shouldBeInstanceOf<ChargeObservation.Unknown>()
                .unrecognizedValue shouldBe true
        }
    }

    @Test
    fun `one ui 6-7 decodes exactly the rows it writes`() = runTest {
        oneUi67.read(FakeBackend(rows("1", null))) shouldBe
            ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)
        oneUi67.read(FakeBackend(rows("1", "80"))) shouldBe
            ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)
        oneUi67.read(FakeBackend(rows("0", null))) shouldBe
            ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.DIRECT_WSS)
        oneUi67.read(FakeBackend(rows("0", "80"))) shouldBe
            ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.DIRECT_WSS)
    }

    @Test
    fun `one ui 6-7 refuses every other row`() = runTest {
        val refused = listOf(
            rows("1", "85"),
            rows("0", "90"),
            rows("1", ""),
            rows("1", "080"),
            rows("2", null),
            rows("3", null),
            rows("4", "80"),
            rows("", null),
            rows(null, null),
            rows(null, "80"),
        )
        refused.forEach { values ->
            oneUi67.read(FakeBackend(values)).shouldBeInstanceOf<ChargeObservation.Unknown>()
                .unrecognizedValue shouldBe true
        }
    }

    @Test
    fun `unreadable keys decode as unknown with the read error`() = runTest {
        candidates.forEach { adapter ->
            val protectBlocked = FakeBackend(rows("1", "80"), unreadable = setOf(protect))
            adapter.read(protectBlocked).shouldBeInstanceOf<ChargeObservation.Unknown>().let {
                it.reason shouldBeSameInstanceAs protectBlocked.error
                it.unrecognizedValue shouldBe false
            }

            val thresholdBlocked = FakeBackend(rows("1", "80"), unreadable = setOf(threshold))
            adapter.read(thresholdBlocked).shouldBeInstanceOf<ChargeObservation.Unknown>().let {
                it.reason shouldBeSameInstanceAs thresholdBlocked.error
                it.unrecognizedValue shouldBe false
            }
        }
    }

    // --- encode ---

    @Test
    fun `one ui 9 fixed limit writes threshold before mode`() = runTest {
        val backend = FakeBackend()

        oneUi9.apply(ChargePolicy.FixedLimit(80), backend) shouldBe true

        backend.writes shouldContainExactly listOf(
            SettingMutation(SettingNamespace.GLOBAL, threshold, "80"),
            SettingMutation(SettingNamespace.GLOBAL, protect, "1"),
        )
    }

    @Test
    fun `one ui 9 unrestricted writes only the mode key`() = runTest {
        val backend = FakeBackend(rows("1", "80"))

        oneUi9.apply(ChargePolicy.Unrestricted, backend) shouldBe true

        backend.writes shouldContainExactly listOf(SettingMutation(SettingNamespace.GLOBAL, protect, "0"))
    }

    @Test
    fun `one ui 6-7 writes only the mode key`() = runTest {
        val limitBackend = FakeBackend()
        oneUi67.apply(ChargePolicy.FixedLimit(80), limitBackend) shouldBe true
        limitBackend.writes shouldContainExactly listOf(SettingMutation(SettingNamespace.GLOBAL, protect, "1"))

        val offBackend = FakeBackend()
        oneUi67.apply(ChargePolicy.Unrestricted, offBackend) shouldBe true
        offBackend.writes shouldContainExactly listOf(SettingMutation(SettingNamespace.GLOBAL, protect, "0"))
    }

    @Test
    fun `unsupported policies write nothing`() = runTest {
        candidates.forEach { adapter ->
            val backend = FakeBackend()
            listOf(
                ChargePolicy.FixedLimit(85),
                ChargePolicy.FixedLimit(70),
                ChargePolicy.PauseAtFull,
                ChargePolicy.Adaptive,
            ).forEach { adapter.apply(it, backend) shouldBe false }
            backend.writes shouldBe emptyList()
        }
    }

    @Test
    fun `apply fails when the read back does not decode to the policy`() = runTest {
        oneUi9.apply(ChargePolicy.FixedLimit(80), FakeBackend(dropWrites = true)) shouldBe false
    }

    /**
     * A threshold the write leaves alone and the decode refuses would make the read-back fail only
     * after `protect_battery` changed, so nothing is written at all.
     */
    @Test
    fun `a threshold the write leaves undecodable refuses before any write`() = runTest {
        val refused = listOf(
            Triple(oneUi67, ChargePolicy.FixedLimit(80), rows("0", "85")),
            Triple(oneUi67, ChargePolicy.Unrestricted, rows("1", "85")),
            Triple(oneUi67, ChargePolicy.Unrestricted, rows("1", "")),
            Triple(oneUi9, ChargePolicy.Unrestricted, rows("1", "95")),
            Triple(oneUi9, ChargePolicy.Unrestricted, rows("1", null)),
        )
        refused.forEach { (adapter, policy, original) ->
            val backend = FakeBackend(original.toMutableMap())

            adapter.apply(policy, backend) shouldBe false

            backend.writes shouldBe emptyList()
            backend.values shouldBe original
        }
        val unreadable = FakeBackend(rows("1", "80"), unreadable = setOf(threshold))
        oneUi67.apply(ChargePolicy.Unrestricted, unreadable) shouldBe false
        unreadable.writes shouldBe emptyList()
    }

    @Test
    fun `one ui 9's limit write sets the threshold itself, so any prior threshold is fine`() = runTest {
        listOf(rows("0", null), rows("0", "95")).forEach { original ->
            oneUi9.apply(ChargePolicy.FixedLimit(80), FakeBackend(original)) shouldBe true
        }
    }

    @Test
    fun `re-applying every decodable state leaves the raw rows byte-identical`() = runTest {
        val decodable = mapOf(
            oneUi9 to listOf(rows("1", "80"), rows("0", "80")),
            oneUi67 to listOf(rows("1", null), rows("1", "80"), rows("0", null), rows("0", "80")),
        )
        decodable.forEach { (adapter, states) ->
            states.forEach { original ->
                val backend = FakeBackend(original.toMutableMap())
                val observed = adapter.read(backend).shouldBeInstanceOf<ChargeObservation.Verified>()

                adapter.apply(observed.policy, backend) shouldBe true

                backend.values shouldBe original
            }
        }
    }

    @Test
    fun `every mutation a candidate can emit is inside the privileged write domains`() = runTest {
        val policies = listOf(
            ChargePolicy.Unrestricted,
            ChargePolicy.Adaptive,
            ChargePolicy.PauseAtFull,
        ) + (50..100).map { ChargePolicy.FixedLimit(it) }
        // Seeded with a threshold both generations decode, so every supported write gets past its
        // pre-write check and actually emits its mutations.
        candidates.forEach { adapter ->
            adapter.supportedPolicies.forEach { policy ->
                val backend = FakeBackend(rows(null, "80"))
                adapter.apply(policy, backend)
                adapter.reapply(policy, backend)
                backend.writes.isNotEmpty() shouldBe true
            }
            policies.forEach { policy ->
                val backend = FakeBackend(rows(null, "80"))
                adapter.apply(policy, backend)
                adapter.reapply(policy, backend)
                backend.writes.forEach { mutation ->
                    // Throws IllegalArgumentException (failing the test) if out of domain.
                    SettingWritePolicy.validate(mutation.namespace.commandName, mutation.key, mutation.value)
                }
            }
        }
    }

    private class FakeBackend(
        val values: MutableMap<String, String> = mutableMapOf(),
        private val unreadable: Set<String> = emptySet(),
        private val dropWrites: Boolean = false,
    ) : AccessBackend {
        override val kind = BackendKind.DIRECT_WSS
        val writes = mutableListOf<SettingMutation>()
        val error = "blocked".toCaString()

        override suspend fun status() = BackendStatus(true, true, "test".toCaString())
        override suspend fun read(namespace: SettingNamespace, key: String) =
            if (key in unreadable) SettingRead(false, null, error) else SettingRead(true, values[key], null)

        override suspend fun write(mutation: SettingMutation): Boolean {
            writes += mutation
            if (!dropWrites) values[mutation.key] = mutation.value
            return true
        }
    }
}
