package eu.darken.amply.charging.core

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.battery.core.BatteryReader
import eu.darken.amply.battery.core.nonSamsungBatteryUnitCalibration
import eu.darken.amply.charging.core.qualification.QualificationRunRecord
import eu.darken.amply.charging.core.qualification.RunPhase
import eu.darken.amply.charging.core.qualification.RunShape
import eu.darken.amply.fullcharge.core.FullChargeStore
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
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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

/** Settings.Global backed by a plain map that records every put. */
@Implements(Settings.Global::class)
class FlagOffCandidateReadbackGlobalShadow {
    companion object {
        val values = ConcurrentHashMap<String, String>()
        val puts = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String?>>()

        @JvmStatic
        @Implementation
        fun getString(cr: ContentResolver, name: String): String? = values[name]

        @JvmStatic
        @Implementation
        fun getStringForUser(cr: ContentResolver, name: String, userHandle: Int): String? = values[name]

        @JvmStatic
        @Implementation
        fun putString(cr: ContentResolver, name: String, value: String?): Boolean {
            puts += name to value
            if (value == null) values.remove(name) else values[name] = value
            return true
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [FlagOffCandidateReadbackGlobalShadow::class])
class FlagOffCandidateReadbackTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buildIdentity = object : BuildIdentitySource {
        override fun current() = "test-build"
    }

    private lateinit var preferences: ChargingPreferences
    private lateinit var fullChargeStore: FullChargeStore
    private lateinit var qualificationStore: QualificationEvidenceStore
    private lateinit var runStore: QualificationRunStore
    private lateinit var repository: ChargingRepository

    @Before
    fun setup() {
        FlagOffCandidateReadbackGlobalShadow.values.clear()
        FlagOffCandidateReadbackGlobalShadow.puts.clear()
        // Calibration decides Samsung-ness at construction; built first so it never touches its store.
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        FlagOffCandidateReadbackGlobalShadow.values[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        FlagOffCandidateReadbackGlobalShadow.values[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)

        val appDataStore = AppDataStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val json = SerializationModule.json()
        preferences = ChargingPreferences(appDataStore, json)
        fullChargeStore = FullChargeStore(appDataStore, json)
        qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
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
                candidatesEnabled = false,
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
            runStore = QualificationRunStore(appDataStore, json).also { runStore = it },
            fullChargeStore = fullChargeStore,
            buildIdentity = buildIdentity,
        )
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

    @Test
    fun `a build without candidates does not read back a One UI 9 device through the candidate decode`() = runTest {
        // Flag off: control and display resolve through the lab adapter.
        repository.currentAdapter().shouldBeInstanceOf<SamsungLabAdapter>()

        val readback = repository.syncReadback()

        withClue("syncReadback returned $readback") {
            (readback == null || readback is ChargeObservation.Unsupported) shouldBe true
        }
        // An owed restore still reads through the candidate it writes through.
        repository.restoreReadback() shouldBe
            ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)
    }
}
