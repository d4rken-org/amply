package eu.darken.amply.charging.core.enforcement

import android.content.Intent
import android.os.BatteryManager
import eu.darken.amply.charging.core.BackendKind
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingPreferences
import eu.darken.amply.charging.core.ChargingRepository
import eu.darken.amply.charging.core.SettleScheduler
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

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
class UnobservedGapRecorderGlobalShadow {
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
@Config(sdk = [36], shadows = [UnobservedGapRecorderGlobalShadow::class])
class EnforcementRecorderUnobservedGapTest {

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
    private lateinit var enforcementStore: EnforcementEvidenceStore
    private lateinit var recorder: EnforcementRecorder
    private var offered = 0L
    private val steps = StepDispatcher()
    private lateinit var repository: ChargingRepository

    @Before
    fun setup() {
        UnobservedGapRecorderGlobalShadow.values.clear()
        UnobservedGapRecorderGlobalShadow.puts.clear()
        // Calibration decides Samsung-ness at construction; built first so it never touches its store.
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        UnobservedGapRecorderGlobalShadow.values[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        UnobservedGapRecorderGlobalShadow.values[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)

        val appDataStore = AppDataStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val json = SerializationModule.json()
        preferences = ChargingPreferences(appDataStore, json)
        fullChargeStore = FullChargeStore(appDataStore, json)
        qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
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
            evidenceStore = EnforcementEvidenceStore(appDataStore, buildIdentity, json).also { enforcementStore = it },
            qualificationStore = qualificationStore,
            runStore = QualificationRunStore(appDataStore, json).also { runStore = it },
            fullChargeStore = fullChargeStore,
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
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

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

    @Test
    fun `an unobservable tick between licensed ticks does not carry a climb across it`() = runTest {
        qualificationStore.record(
            QualificationEvidence(
                adapterId = "samsung-oneui9-candidate-v1",
                buildIdentity = buildIdentity.current(),
                protocolVersion = eu.darken.amply.charging.core.qualification.QualificationProtocol.PROTOCOL_VERSION,
                signal = FlowSignal.COUNTER,
                capPercent = 80,
                observedHoldPercent = 80,
                candidatePromotion = true,
                exercisedPolicies = listOf(ChargePolicy.FixedLimit(80).stableId, ChargePolicy.Unrestricted.stableId),
            ),
        ) shouldBe true
        repository.syncReadback() shouldBe ChargeObservation.Verified(ChargePolicy.FixedLimit(80), BackendKind.DIRECT_WSS)

        tick(79, 1_000L)
        // The protect key disappears for one tick: no self-qualified selection, nothing observable.
        UnobservedGapRecorderGlobalShadow.values.remove(SamsungChargingAdapter.KEY_PROTECT_BATTERY)
        tick(82, 31_000L)
        UnobservedGapRecorderGlobalShadow.values[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "1"
        // Back under the licensed 80, the level sits flat at 85: no rise is observed inside this window.
        tick(85, 61_000L)
        tick(85, 91_000L)
        tick(85, 121_000L)

        enforcementStore.currentState() shouldBe EnforcementEvidenceState.Absent
    }

    private class StepDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
        private val queued = LinkedBlockingQueue<Runnable>()

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            queued.add(block)
        }

        fun step(): Boolean = queued.poll(50L, TimeUnit.MILLISECONDS)?.also { it.run() } != null
    }
}
