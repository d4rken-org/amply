package eu.darken.amply.charging.core.enforcement

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import eu.darken.amply.battery.core.BatteryReader
import eu.darken.amply.battery.core.nonSamsungBatteryUnitCalibration
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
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
import eu.darken.amply.charging.core.qualification.FlowSignal
import eu.darken.amply.charging.core.qualification.QualificationEvidence
import eu.darken.amply.charging.core.qualification.QualificationEvidenceStore
import eu.darken.amply.charging.core.qualification.QualificationProtocol
import eu.darken.amply.charging.core.qualification.QualificationRunStore
import eu.darken.amply.common.AppDataStore
import eu.darken.amply.common.serialization.SerializationModule
import eu.darken.amply.fullcharge.core.FullChargeStore
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
import kotlin.coroutines.CoroutineContext

/** Settings.Global backed by a plain map, so a test can change the native rows between ticks. */
@Implements(Settings.Global::class)
class SelfQualifiedRecorderGlobalShadow {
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
 * The real recorder, end to end, on a self-qualified One UI 9 candidate with no opt-in: the licence
 * rule and the reset have to hold through [EnforcementRecorder.offer], not only in the pure helpers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [SelfQualifiedRecorderGlobalShadow::class])
class EnforcementRecorderSelfQualifiedTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buildIdentity = object : BuildIdentitySource {
        override fun current() = "test-build"
    }
    private val rows = SelfQualifiedRecorderGlobalShadow.values
    private val steps = StepDispatcher()

    private lateinit var qualificationStore: QualificationEvidenceStore
    private lateinit var enforcementStore: EnforcementEvidenceStore
    private lateinit var repository: ChargingRepository
    private lateinit var recorder: EnforcementRecorder
    private var offered = 0L

    @Before
    fun setup() {
        rows.clear()
        // Calibration decides Samsung-ness at construction; built first so it never touches its store.
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        rows[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        rows[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)

        val appDataStore = AppDataStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val json = SerializationModule.json()
        val preferences = ChargingPreferences(appDataStore, json)
        qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
        enforcementStore = EnforcementEvidenceStore(appDataStore, buildIdentity, json)
        val runStore = QualificationRunStore(appDataStore, json)
        val shizukuController = ShizukuController(context, FakePorterGateway())
        val registry = AdapterRegistry(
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
        )
        repository = ChargingRepository(
            context = context,
            registry = registry,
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
            fullChargeStore = FullChargeStore(appDataStore, json),
            buildIdentity = buildIdentity,
        )
        recorder = EnforcementRecorder(
            context = context,
            registry = registry,
            evidenceStore = enforcementStore,
            preferences = preferences,
            buildIdentity = buildIdentity,
            repository = repository,
            batteryReader = batteryReader,
            runStore = runStore,
            qualificationStore = qualificationStore,
            dispatcher = steps,
        )
        runBlocking {
            // A build-scoped pass, and no opt-in: observation rests on the pass alone.
            qualificationStore.record(
                QualificationEvidence(
                    adapterId = "samsung-oneui9-candidate-v1",
                    buildIdentity = buildIdentity.current(),
                    protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
                    signal = FlowSignal.COUNTER,
                    capPercent = 80,
                    observedHoldPercent = 80,
                    candidatePromotion = true,
                    exercisedPolicies = listOf(
                        ChargePolicy.FixedLimit(80).stableId,
                        ChargePolicy.Unrestricted.stableId,
                    ),
                ),
            ) shouldBe true
            repository.syncReadback() shouldBe
                ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)
        }
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

    /** Offer one plugged tick and run the recorder until it has fully processed it. */
    private fun tick(percent: Int, at: Long) {
        recorder.offer(
            RawEnforcementTick(
                plugged = true,
                percent = percent,
                sessionActive = false,
                batteryIntent = null,
                wallMillis = at,
            ),
        )
        // Done when the recorder reports this tick processed, not when its queue merely looks idle:
        // a tick parked on store I/O leaves the queue empty without being finished.
        offered++
        val deadline = System.currentTimeMillis() + 8_000L
        while (recorder.processedTicks.value < offered && System.currentTimeMillis() < deadline) steps.step()
        recorder.processedTicks.value shouldBe offered
    }

    private fun stored() = runBlocking { enforcementStore.currentState() }

    @Test
    fun `a native excursion the pass never exercised does not splice into a refutation`() {
        tick(79, 1_000L)
        // The user switches to a mode the candidate cannot decode; the level climbs under it.
        rows[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "4"
        runBlocking { repository.syncReadback() }
            .shouldBeInstanceOf<ChargeObservation.Unknown>().unrecognizedValue shouldBe true
        tick(81, 31_000L)
        tick(83, 61_000L)
        tick(85, 91_000L)
        // Back to the licensed 80, the level sits flat at 85.
        rows[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        tick(85, 121_000L)
        tick(85, 151_000L)
        tick(85, 181_000L)

        stored() shouldBe EnforcementEvidenceState.Absent
    }

    @Test
    fun `a climb through the licensed cap is still refuted (control)`() {
        tick(79, 1_000L)
        tick(81, 31_000L)
        tick(83, 61_000L)

        val evidence = stored().shouldBeInstanceOf<EnforcementEvidenceState.Present>().evidence
        evidence.verdict shouldBe EnforcementVerdict.REFUTED
        evidence.adapterId shouldBe "samsung-oneui9-candidate-v1"
        evidence.capPercent shouldBe 80
    }

    private class StepDispatcher : CoroutineDispatcher() {
        private val queued = LinkedBlockingQueue<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queued.add(block)
        }

        fun step(): Boolean = queued.poll(50L, TimeUnit.MILLISECONDS)?.also { it.run() } != null
    }
}
