package eu.darken.amply.charging.core.adapter

import eu.darken.amply.R
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.access.BackendStatus
import eu.darken.amply.charging.core.access.SettingMutation
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.charging.core.access.SettingRead
import eu.darken.amply.charging.core.access.shizuku.SettingWritePolicy
import eu.darken.amply.common.ca.toCaString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class OplusColorOs16CandidateAdapterTest {
    private val adapter = OplusColorOs16CandidateAdapter()

    private val regular = OplusColorOs16CandidateAdapter.KEY_REGULAR
    private val smart = OplusColorOs16CandidateAdapter.KEY_SMART
    private val level = OplusColorOs16CandidateAdapter.KEY_LEVEL

    private fun oplus(
        oplusRom: Int?,
        systemUser: Boolean = true,
        manufacturer: String = "realme",
    ) = DeviceInfo(
        manufacturer = manufacturer,
        model = "RMX5000",
        sdk = 36,
        fingerprint = "test",
        oplusRomVersion = oplusRom,
        isSystemUser = systemUser,
    )

    private fun rows(regularValue: String?, smartValue: String?, levelValue: String?): MutableMap<String, String> =
        buildMap {
            regularValue?.let { put(regular, it) }
            smartValue?.let { put(smart, it) }
            levelValue?.let { put(level, it) }
        }.toMutableMap()

    // --- probe ---

    @Test
    fun `ColorOS 16 matches the candidate across the oplus family`() {
        listOf("OnePlus", "OPPO", "realme").forEach { manufacturer ->
            adapter.probe(oplus(16, manufacturer = manufacturer)).let {
                it.matched shouldBe true
                it.controlEnabled shouldBe true
                it.contributionWanted shouldBe true
                it.detail shouldBe R.string.adapter_detail_oplus_ready
            }
        }
    }

    @Test
    fun `ColorOS 15 matches the live adapter and not the candidate`() {
        adapter.probe(oplus(15)).matched shouldBe false
        OnePlusChargingAdapter().probe(oplus(15)).matched shouldBe true
        OnePlusChargingAdapter().probe(oplus(16)).matched shouldBe false
    }

    @Test
    fun `other rom versions fall to the oneplus lab adapter`() {
        listOf(14, 17, null).forEach { rom ->
            adapter.probe(oplus(rom)).let {
                it.matched shouldBe false
                it.contributionWanted shouldBe false
                it.detail shouldBe R.string.adapter_detail_requires_oplus
            }
            OnePlusChargingAdapter().probe(oplus(rom)).matched shouldBe false
            OnePlusLabAdapter().probe(oplus(rom)).matched shouldBe true
        }
    }

    @Test
    fun `secondary user is matched but has no control`() {
        adapter.probe(oplus(16, systemUser = false)).let {
            it.matched shouldBe true
            it.controlEnabled shouldBe false
            it.detail shouldBe R.string.adapter_detail_secondary_user
        }
    }

    @Test
    fun `candidate capabilities`() {
        adapter.id shouldBe "oplus-coloros16-candidate-v1"
        adapter.candidateBaselineHint shouldBe R.string.adapter_candidate_hint_oplus_coloros16
        adapter.supportedPolicies shouldContainExactly listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted)
        adapter.sessionOverridePolicy shouldBe ChargePolicy.Unrestricted
        adapter.defaultProtectivePolicy shouldBe ChargePolicy.FixedLimit(80)
        adapter.mappingVerified shouldBe false
        adapter.enforcementEvidenceRequired shouldBe true
        adapter.verification shouldBe VerificationStrategy.SYNC_READBACK
        adapter.preferShizukuForWrites shouldBe true
        adapter.reconnectGestureSupport shouldBe ReconnectSupport.NONE
    }

    @Test
    fun `the live oplus adapter is not a candidate`() {
        OnePlusChargingAdapter().let {
            it.mappingVerified shouldBe true
            it.enforcementEvidenceRequired shouldBe false
            it.candidateBaselineHint shouldBe null
        }
    }

    // --- decode ---

    @Test
    fun `decodes only with the level at exactly 80`() = runTest {
        val limited = listOf(rows("1", "0", "80"), rows("1", null, "80"))
        limited.forEach {
            adapter.read(FakeBackend(it)) shouldBe
                ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.SHIZUKU)
        }
        val unrestricted = listOf(
            rows("0", "0", "80"),
            rows(null, "0", "80"),
            rows("0", null, "80"),
            rows(null, null, "80"),
        )
        unrestricted.forEach {
            adapter.read(FakeBackend(it)) shouldBe
                ChargeObservation.Verified(ChargePolicy.Unrestricted, BackendKind.SHIZUKU)
        }
    }

    @Test
    fun `refuses every other row`() = runTest {
        val refused = listOf(
            // Level absent or not exactly 80.
            rows("1", "0", null),
            rows("0", "0", null),
            rows("1", "0", "85"),
            rows("0", "0", "100"),
            rows("1", "0", "82"),
            rows("1", "0", "080"),
            rows("1", "0", ""),
            // Smart charging on, alone or with the limit.
            rows("0", "1", "80"),
            rows(null, "1", "80"),
            rows("1", "1", "80"),
            // Unknown switch values.
            rows("2", "0", "80"),
            rows("1", "2", "80"),
            rows("", "0", "80"),
            rows("0", "", "80"),
        )
        refused.forEach { values ->
            adapter.read(FakeBackend(values)).shouldBeInstanceOf<ChargeObservation.Unknown>()
                .unrecognizedValue shouldBe true
        }
    }

    @Test
    fun `unreadable keys decode as unknown with the read error`() = runTest {
        listOf(regular, smart, level).forEach { key ->
            val backend = FakeBackend(rows("1", "0", "80"), unreadable = setOf(key))
            adapter.read(backend).shouldBeInstanceOf<ChargeObservation.Unknown>().let {
                it.reason shouldBeSameInstanceAs backend.error
                it.unrecognizedValue shouldBe false
            }
        }
    }

    // --- encode ---

    @Test
    fun `fixed limit writes smart off before regular on`() = runTest {
        val backend = FakeBackend(rows("0", "0", "80"))

        adapter.apply(ChargePolicy.FixedLimit(80), backend) shouldBe true

        backend.writes shouldContainExactly listOf(
            SettingMutation(SettingNamespace.SYSTEM, smart, "0"),
            SettingMutation(SettingNamespace.SYSTEM, regular, "1"),
        )
    }

    @Test
    fun `unrestricted writes regular off before smart off`() = runTest {
        val backend = FakeBackend(rows("1", "0", "80"))

        adapter.apply(ChargePolicy.Unrestricted, backend) shouldBe true

        backend.writes shouldContainExactly listOf(
            SettingMutation(SettingNamespace.SYSTEM, regular, "0"),
            SettingMutation(SettingNamespace.SYSTEM, smart, "0"),
        )
    }

    /** Unrestricted too: it decodes only at level 80 as well, and the level is never written. */
    @Test
    fun `nothing is written unless the level is exactly 80`() = runTest {
        listOf(ChargePolicy.FixedLimit(80), ChargePolicy.Unrestricted).forEach { policy ->
            listOf(
                rows("0", "0", "85"),
                rows("1", "0", "90"),
                rows("0", "0", null),
                rows("0", "0", "080"),
            ).forEach { original ->
                val backend = FakeBackend(original.toMutableMap())

                adapter.apply(policy, backend) shouldBe false

                backend.writes shouldBe emptyList()
                backend.values shouldBe original
            }
            val blocked = FakeBackend(rows("0", "0", "80"), unreadable = setOf(level))
            adapter.apply(policy, blocked) shouldBe false
            blocked.writes shouldBe emptyList()
        }
    }

    @Test
    fun `unsupported policies write nothing`() = runTest {
        val backend = FakeBackend(rows("0", "0", "80"))
        listOf(
            ChargePolicy.FixedLimit(85),
            ChargePolicy.FixedLimit(70),
            ChargePolicy.PauseAtFull,
            ChargePolicy.Adaptive,
        ).forEach { adapter.apply(it, backend) shouldBe false }
        backend.writes shouldBe emptyList()
    }

    @Test
    fun `apply fails when the read back does not decode to the policy`() = runTest {
        adapter.apply(ChargePolicy.FixedLimit(80), FakeBackend(rows("0", "0", "80"), dropWrites = true)) shouldBe false
        adapter.apply(ChargePolicy.Unrestricted, FakeBackend(rows("1", "0", "80"), dropWrites = true)) shouldBe false
    }

    @Test
    fun `re-applying a decodable state with every switch row present is byte-identical`() = runTest {
        listOf(rows("1", "0", "80"), rows("0", "0", "80")).forEach { original ->
            val backend = FakeBackend(original.toMutableMap())
            val observed = adapter.read(backend).shouldBeInstanceOf<ChargeObservation.Verified>()

            adapter.apply(observed.policy, backend) shouldBe true

            backend.values shouldBe original
        }
    }

    @Test
    fun `re-applying a decodable state with an absent switch row only creates off rows`() = runTest {
        val absentSwitch = listOf(
            rows("1", null, "80"),
            rows(null, "0", "80"),
            rows("0", null, "80"),
            rows(null, null, "80"),
        )
        absentSwitch.forEach { original ->
            val backend = FakeBackend(original.toMutableMap())
            val observed = adapter.read(backend).shouldBeInstanceOf<ChargeObservation.Verified>()

            adapter.apply(observed.policy, backend) shouldBe true

            adapter.read(backend) shouldBe observed
            backend.values[level] shouldBe original[level]
            (backend.values.keys + original.keys).forEach { key ->
                if (backend.values[key] != original[key]) {
                    (key == regular || key == smart) shouldBe true
                    original[key] shouldBe null
                    backend.values[key] shouldBe "0"
                }
            }
        }
    }

    @Test
    fun `every mutation the candidate can emit is inside the privileged write domains`() = runTest {
        val policies = listOf(
            ChargePolicy.Unrestricted,
            ChargePolicy.Adaptive,
            ChargePolicy.PauseAtFull,
        ) + (50..100).map { ChargePolicy.FixedLimit(it) }
        adapter.supportedPolicies.forEach { policy ->
            val backend = FakeBackend(rows("0", "0", "80"))
            adapter.apply(policy, backend)
            adapter.reapply(policy, backend)
            backend.writes.isNotEmpty() shouldBe true
        }
        val starts = listOf(rows("0", "0", "80"), rows("1", "0", "85"), rows(null, null, null), rows("1", "1", "100"))
        starts.forEach { start ->
            policies.forEach { policy ->
                val backend = FakeBackend(start.toMutableMap())
                adapter.apply(policy, backend)
                adapter.reapply(policy, backend)
                backend.writes.forEach { mutation ->
                    mutation.key shouldNotBe level
                    (mutation.key in setOf(regular, smart)) shouldBe true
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
        override val kind = BackendKind.SHIZUKU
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
