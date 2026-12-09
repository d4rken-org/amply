package eu.darken.amply.charging.core.qualification

import android.Manifest
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import java.util.concurrent.CopyOnWriteArrayList
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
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
import eu.darken.amply.charging.core.access.shizuku.FakeLink
import eu.darken.amply.charging.core.access.shizuku.FakePorterGateway
import eu.darken.amply.charging.core.access.shizuku.IChargingControlService
import eu.darken.amply.charging.core.access.shizuku.ManagerBackend
import eu.darken.amply.charging.core.access.shizuku.PrivilegedManager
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
import eu.darken.amply.common.AppDataStore
import eu.darken.amply.common.serialization.SerializationModule
import eu.darken.amply.fullcharge.core.FullChargeStore
import eu.darken.amply.fullcharge.core.ProcessIdentity
import eu.darken.amply.fullcharge.core.WorkProvenance
import eu.darken.amply.rules.core.ChargeRulesStore
import eu.darken.amply.rules.core.FakeBluetoothSource
import eu.darken.amply.rules.core.FakeChargeGateway
import eu.darken.amply.rules.core.FakeUpgradeRepo
import eu.darken.amply.rules.core.RuleApplier
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Settings.Global backed by a plain map. */
@Implements(Settings.Global::class)
class RunStartPersistenceGlobalShadow {
    companion object {
        val values = ConcurrentHashMap<String, String>()

        @JvmStatic
        @Implementation
        fun getString(cr: ContentResolver, name: String): String? {
            return values[name]
        }

        @JvmStatic
        @Implementation
        fun getStringForUser(cr: ContentResolver, name: String, userHandle: Int): String? = getString(cr, name)

        @JvmStatic
        @Implementation
        fun putString(cr: ContentResolver, name: String, value: String?): Boolean {
            if (value == null) values.remove(name) else values[name] = value
            return true
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [RunStartPersistenceGlobalShadow::class])
class RunStartPersistenceOrderTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buildIdentity = object : BuildIdentitySource {
        override fun current() = "test-build"
    }

    /** Records, per `updateData` call, which preference keys it changed. */
    private class RecordingStore(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        val writes = CopyOnWriteArrayList<Set<String>>()
        override val data: Flow<Preferences> = delegate.data

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            var changed: Set<String> = emptySet()
            val result = delegate.updateData { before ->
                val after = transform(before)
                val b = before.asMap()
                val a = after.asMap()
                changed = (b.keys + a.keys).filter { b[it] != a[it] }.map { it.name }.toSet()
                after
            }
            if (changed.isNotEmpty()) writes += changed
            return result
        }
    }

    private lateinit var recording: RecordingStore
    private lateinit var runStore: QualificationRunStore
    private lateinit var fullChargeStore: FullChargeStore
    private lateinit var runner: QualificationRunner
    private val processIdentity = ProcessIdentity()

    @Before
    fun setup() {
        RunStartPersistenceGlobalShadow.values.clear()
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        RunStartPersistenceGlobalShadow.values[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        RunStartPersistenceGlobalShadow.values[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC)
                putExtra(BatteryManager.EXTRA_LEVEL, 60)
                putExtra(BatteryManager.EXTRA_SCALE, 100)
                putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            },
        )

        recording = RecordingStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val appDataStore = AppDataStore(recording)
        val json = SerializationModule.json()
        val preferences = ChargingPreferences(appDataStore, json)
        fullChargeStore = FullChargeStore(appDataStore, json)
        val qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
        val enforcementStore = EnforcementEvidenceStore(appDataStore, buildIdentity, json)
        runStore = QualificationRunStore(appDataStore, json)
        val shizukuController = ShizukuController(context, FakePorterGateway())
        val repository = ChargingRepository(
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
            evidenceStore = enforcementStore,
            qualificationStore = qualificationStore,
            runStore = runStore,
            fullChargeStore = fullChargeStore,
            buildIdentity = buildIdentity,
        )
        runner = QualificationRunner(
            context = context,
            repository = repository,
            runStore = runStore,
            evidenceStore = qualificationStore,
            enforcementStore = enforcementStore,
            fullChargeStore = fullChargeStore,
            buildIdentity = buildIdentity,
            batteryReader = batteryReader,
            ruleApplier = RuleApplier(
                store = ChargeRulesStore(appDataStore, json),
                gateway = FakeChargeGateway(),
                preferences = preferences,
                upgradeRepo = FakeUpgradeRepo(),
                bluetooth = FakeBluetoothSource(),
                bootCountProvider = { 1 },
                qualificationRunStore = runStore,
            ),
            processIdentity = processIdentity,
            bootCountProvider = { 1 },
            dispatcher = StandardTestDispatcher(TestCoroutineScheduler()),
        )
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

    @Test
    fun `run start persists the run record before, or together with, the recovery target`() {
        val adapter = SamsungOneUi9CandidateAdapter()
        runBlocking {
            // The tail (service nudge, surface push) is not what this asserts; the two writes come first.
            runCatching {
                runner.start(
                    RunEligibility.Eligible(
                        adapter = adapter,
                        plan = RunPlan(RunShape.FIXED_CAP, lowCap = 80, releasePolicy = ChargePolicy.Unrestricted),
                        isCandidate = true,
                    ),
                )
            }
            // Precondition: start got as far as both writes.
            (fullChargeStore.pendingRecoveryTarget() != null) shouldBe true
            (runStore.currentRun() != null) shouldBe true
        }

        val writes = recording.writes.toList()
        val recordAt = writes.indexOfFirst { RUN_KEY in it }
        val targetAt = writes.indexOfFirst { RECOVERY_KEY in it }
        println("I2 write order: $writes")
        (recordAt >= 0 && targetAt >= 0) shouldBe true
        // A death between the two writes must never leave a recovery target with no run record: boot
        // recovery would repay it as an ordinary owed restore although no run write was ever issued.
        (recordAt <= targetAt) shouldBe true
    }

    private companion object {
        const val RUN_KEY = "qualification.run.v1"
        const val RECOVERY_KEY = "recovery.v2"
    }
}
