package eu.darken.amply.rules.core

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.battery.core.BatteryReader
import eu.darken.amply.battery.core.nonSamsungBatteryUnitCalibration
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingPreferences
import eu.darken.amply.charging.core.ChargingRepository
import eu.darken.amply.charging.core.SettleScheduler
import eu.darken.amply.charging.core.access.AccessResolver
import eu.darken.amply.charging.core.access.DirectSettingsBackend
import eu.darken.amply.charging.core.access.LineageSettingsClient
import eu.darken.amply.charging.core.access.ShizukuSettingsBackend
import eu.darken.amply.charging.core.access.shizuku.FakePorterGateway
import eu.darken.amply.charging.core.access.shizuku.ShizukuController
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
import eu.darken.amply.charging.core.adapter.SamsungChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungLabAdapter
import eu.darken.amply.charging.core.adapter.SamsungLegacyChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungModernChargingAdapter
import eu.darken.amply.charging.core.adapter.SamsungOneUi67CandidateAdapter
import eu.darken.amply.charging.core.adapter.SamsungOneUi9CandidateAdapter
import eu.darken.amply.charging.core.adapter.XiaomiChargingAdapter
import eu.darken.amply.charging.core.adapter.XiaomiHyperOs3ChargingAdapter
import eu.darken.amply.charging.core.adapter.XiaomiLabAdapter
import eu.darken.amply.charging.core.enforcement.BuildIdentitySource
import eu.darken.amply.charging.core.enforcement.EnforcementEvidenceStore
import eu.darken.amply.charging.core.qualification.FlowSignal
import eu.darken.amply.charging.core.qualification.QualificationEvidence
import eu.darken.amply.charging.core.qualification.QualificationEvidenceStore
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.charging.core.qualification.QualificationRunStore
import eu.darken.amply.common.AppDataStore
import eu.darken.amply.common.serialization.SerializationModule
import eu.darken.amply.fullcharge.core.FullChargeStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowSystemProperties
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Settings.Global backed by a plain map, so the test can read what a rule wrote. */
@Implements(Settings.Global::class)
class RuleGatewayCandidateGlobalShadow {
    companion object {
        val values = ConcurrentHashMap<String, String>()

        @JvmStatic
        @Implementation
        fun getString(cr: ContentResolver, name: String): String? = values[name]

        @JvmStatic
        @Implementation
        fun getStringForUser(cr: ContentResolver, name: String, userHandle: Int): String? = values[name]

        @JvmStatic
        @Implementation
        fun putString(cr: ContentResolver, name: String, value: String?): Boolean {
            if (value == null) values.remove(name) else values[name] = value
            return true
        }
    }
}

/**
 * A candidate's policies are a guess until a guided run licenses them, so the rules layer sees them
 * only once control is enabled — and then exactly the licensed set (`RedF7Test` covers the refusal).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [RuleGatewayCandidateGlobalShadow::class])
class ChargingRuleGatewayCandidateTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buildIdentity = object : BuildIdentitySource {
        override fun current() = "test-build"
    }
    private val rows = RuleGatewayCandidateGlobalShadow.values

    private lateinit var qualificationStore: QualificationEvidenceStore
    private lateinit var rulesStore: ChargeRulesStore
    private lateinit var repository: ChargingRepository
    private lateinit var gateway: ChargingRuleGateway
    private lateinit var applier: RuleApplier

    @Before
    fun setup() {
        rows.clear()
        // Calibration decides Samsung-ness at construction; built first so it never touches its store.
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        rows[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "0"
        rows[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)

        val appDataStore = AppDataStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val json = SerializationModule.json()
        val preferences = ChargingPreferences(appDataStore, json)
        qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
        val runStore = QualificationRunStore(appDataStore, json)
        val shizukuController = ShizukuController(context, FakePorterGateway())
        repository = ChargingRepository(
            context = context,
            registry = AdapterRegistry(
                context = context,
                lineage = LineageChargingAdapter(LineageSettingsClient(context)),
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
                candidatesEnabled = true,
            ),
            accessResolver = AccessResolver(
                direct = DirectSettingsBackend(context),
                shizuku = ShizukuSettingsBackend(shizukuController),
            ),
            preferences = preferences,
            shizukuController = shizukuController,
            settleScheduler = object : SettleScheduler {
                override fun schedule(requestedAtMillis: Long) = Unit
            },
            batteryReader = batteryReader,
            evidenceStore = EnforcementEvidenceStore(appDataStore, buildIdentity, json),
            qualificationStore = qualificationStore,
            runStore = runStore,
            fullChargeStore = FullChargeStore(appDataStore, json),
            buildIdentity = buildIdentity,
        )
        rulesStore = ChargeRulesStore(appDataStore, json)
        gateway = ChargingRuleGateway(repository)
        applier = RuleApplier(
            store = rulesStore,
            gateway = gateway,
            preferences = preferences,
            upgradeRepo = FakeUpgradeRepo(pro = true),
            bluetooth = FakeBluetoothSource(),
            bootCountProvider = bootCount(7),
            qualificationRunStore = runStore,
        )
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

    private suspend fun pass() {
        qualificationStore.record(
            QualificationEvidence(
                adapterId = "samsung-oneui9-candidate-v1",
                buildIdentity = buildIdentity.current(),
                protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
                signal = FlowSignal.COUNTER,
                capPercent = 80,
                observedHoldPercent = 80,
                candidatePromotion = true,
                exercisedPolicies = listOf(ChargePolicy.FixedLimit(80).stableId, ChargePolicy.Unrestricted.stableId),
            ),
        ) shouldBe true
    }

    @Test
    fun `a candidate offers rules nothing before its state resolves or without a pass`() = runTest {
        // Unresolved: the cached adapter is a candidate, and nothing says control is on yet.
        gateway.supportedPolicyIds() shouldBe emptySet()

        repository.refresh()

        gateway.supportedPolicyIds() shouldBe emptySet()
    }

    @Test
    fun `after a pass the rule on the licensed 80 activates`() = runTest {
        pass()
        repository.refresh()
        gateway.supportedPolicyIds() shouldBe setOf(
            ChargePolicy.FixedLimit(80).stableId,
            ChargePolicy.Unrestricted.stableId,
        )
        applier.addRule(
            ChargeRule(
                id = "ac",
                label = "ac",
                condition = RuleCondition.ChargerType(setOf(PlugKind.AC)),
                policyId = ChargePolicy.FixedLimit(80).stableId,
            ),
        )

        applier.evaluate(plugged = true, plugKind = PlugKind.AC, sessionActive = false)

        rulesStore.runtimeNow().phase shouldBe RulePhase.ACTIVE
        rulesStore.runtimeNow().baselinePolicyId shouldBe ChargePolicy.Unrestricted.stableId
        rows[SamsungChargingAdapter.KEY_PROTECT_BATTERY] shouldBe "1"
    }
}
