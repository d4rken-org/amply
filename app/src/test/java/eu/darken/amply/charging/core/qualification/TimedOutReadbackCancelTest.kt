package eu.darken.amply.charging.core.qualification

import android.Manifest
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Settings.Global as a map whose direct `protect_battery` read is blocked, so reads fall back to Shizuku. */
@Implements(Settings.Global::class)
class TimedOutReadbackGlobalShadow {
    companion object {
        val values = ConcurrentHashMap<String, String>()

        @JvmStatic
        @Implementation
        fun getString(cr: ContentResolver, name: String): String? {
            if (name == SamsungChargingAdapter.KEY_PROTECT_BATTERY) throw SecurityException("blocked")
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
@Config(sdk = [36], shadows = [TimedOutReadbackGlobalShadow::class])
class TimedOutReadbackCancelTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buildIdentity = object : BuildIdentitySource {
        override fun current() = "test-build"
    }

    /** A real `withTimeout` expiry: the exception a stalled Shizuku bind surfaces as. */
    private val timeout: TimeoutCancellationException = runBlocking {
        try {
            withTimeout(1) { delay(1_000) }
            error("no timeout")
        } catch (e: TimeoutCancellationException) {
            e
        }
    }

    private var readsThrown = 0

    /** The privileged user service, in-process: the first read stalls out, every later one answers. */
    private val service = object : IChargingControlService.Stub() {
        override fun readSetting(namespace: String, key: String): String? {
            if (readsThrown == 0) {
                readsThrown++
                throw timeout
            }
            return TimedOutReadbackGlobalShadow.values[key]
        }

        override fun writeSetting(namespace: String, key: String, value: String): Boolean {
            TimedOutReadbackGlobalShadow.values[key] = value
            return true
        }

        override fun grantWriteSecureSettings(packageName: String): Boolean = true
        override fun snapshotSettings(namespace: String): String = ""
        override fun writeLineageSetting(key: String, value: String): Boolean = false
        override fun dumpLineageChargingControl(): String = ""
        override fun destroy() = Unit
    }

    private lateinit var runStore: QualificationRunStore
    private lateinit var runner: QualificationRunner
    private val processIdentity = ProcessIdentity()
    private val steps = StepDispatcher()

    @Before
    fun setup() {
        TimedOutReadbackGlobalShadow.values.clear()
        val batteryReader = BatteryReader(context, nonSamsungBatteryUnitCalibration(context))
        ShadowBuild.setManufacturer("samsung")
        ShadowSystemProperties.override("ro.build.version.oneui", "90000")
        TimedOutReadbackGlobalShadow.values[SamsungChargingAdapter.KEY_PROTECT_BATTERY] = "0"
        TimedOutReadbackGlobalShadow.values[SamsungChargingAdapter.KEY_THRESHOLD] = "80"
        shadowOf(context as Application).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC)
                putExtra(BatteryManager.EXTRA_LEVEL, 60)
                putExtra(BatteryManager.EXTRA_SCALE, 100)
                putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            },
        )

        val appDataStore = AppDataStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(tempFolder.root, "test.preferences_pb") },
        )
        val json = SerializationModule.json()
        val preferences = ChargingPreferences(appDataStore, json)
        val fullChargeStore = FullChargeStore(appDataStore, json)
        val qualificationStore = QualificationEvidenceStore(appDataStore, buildIdentity, json)
        val enforcementStore = EnforcementEvidenceStore(appDataStore, buildIdentity, json)
        runStore = QualificationRunStore(appDataStore, json)
        val link = FakeLink(ManagerBackend.SHIZUKU).apply {
            serviceFlow = {
                flow {
                    emit(service)
                    awaitCancellation()
                }
            }
        }
        val shizukuController = ShizukuController(
            context,
            FakePorterGateway(
                initialLink = link,
                manager = PrivilegedManager.Installed(ManagerBackend.SHIZUKU, "moe.shizuku.privileged.api", connected = true),
            ),
        )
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
            dispatcher = steps,
        )
    }

    @After
    fun teardown() {
        storeScope.cancel()
        ShadowSystemProperties.reset()
    }

    /** Harness control: the same ticks without the stalled read close the run (passes today). */
    @Test
    fun `control - without the timeout the cancel closes the run`() {
        readsThrown = 1
        openRun()
        stepUntil { runner.isRunningBlocking() && steps.idle() }

        runner.offer(RawQualificationTick(sessionActive = false))
        stepUntil { steps.idle() }
        cancelOffStepThread()
        runner.offer(RawQualificationTick(sessionActive = false))
        stepUntil { runner.lastResult.value != null }
        drainUntilRunCleared()

        runner.lastResult.value?.terminal shouldBe RunTerminal.Aborted(AbortReason.USER_CANCELLED)
        runBlocking { runStore.currentRun() } shouldBe null
    }

    @Test
    fun `a sync readback that times out once does not stop the run from honouring a cancel`() {
        openRun()
        // Startup repair finds the record ours and leaves it alone.
        stepUntil { runner.isRunningBlocking() && steps.idle() }

        runner.offer(RawQualificationTick(sessionActive = false))
        stepUntil { readsThrown == 1 && steps.idle() }
        readsThrown shouldBe 1

        cancelOffStepThread()
        runner.offer(RawQualificationTick(sessionActive = false))
        stepUntil { runner.lastResult.value != null }
        drainUntilRunCleared()

        runner.lastResult.value?.terminal shouldBe RunTerminal.Aborted(AbortReason.USER_CANCELLED)
        runBlocking { runStore.currentRun() } shouldBe null
    }

    private fun openRun() {
        val now = System.currentTimeMillis()
        runBlocking {
            runStore.put(
                QualificationRunRecord(
                    baseline = ChargePolicy.FixedLimit(80),
                    runId = "run-f18",
                    runToken = "token-f18",
                    adapterId = "samsung-oneui9-candidate-v1",
                    buildIdentity = buildIdentity.current(),
                    protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
                    shape = RunShape.FIXED_CAP,
                    candidate = true,
                    lowCap = 80,
                    releasePolicy = ChargePolicy.Unrestricted,
                    phase = RunPhase.BASELINE,
                    commanded = ChargePolicy.Unrestricted.stableId,
                    runStartedAtWallMillis = now - 60_000L,
                    phaseStartedAtWallMillis = now - 30_000L,
                    commandedAtWallMillis = now - 30_000L,
                    commandAckedAtWallMillis = now - 30_000L,
                    signal = FlowSignal.LEVEL,
                    provenance = WorkProvenance(
                        token = processIdentity.token,
                        pid = 1,
                        bootCount = 1,
                        createdAtMillis = now - 60_000L,
                    ),
                ),
            )
        }
    }

    private fun QualificationRunner.isRunningBlocking() = runBlocking { isRunning() }

    /**
     * `runner.cancel()` from its own thread, stepping the runner's dispatcher until it returns: work
     * the call waits on may be queued there, and only this thread runs it.
     */
    private fun cancelOffStepThread() {
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        thread(name = "readback-cancel") {
            try {
                runBlocking { runner.cancel() }
            } catch (e: Throwable) {
                failure.set(e)
            } finally {
                done.countDown()
            }
        }
        stepUntil { done.count == 0L } shouldBe true
        failure.get()?.let { throw it }
    }

    /** Steps [steps] until its queue is empty and the run record is gone; fails after 8 s. */
    private fun drainUntilRunCleared() {
        stepUntil { steps.idle() && runBlocking { runStore.currentRun() } == null } shouldBe true
    }

    private fun stepUntil(timeoutMillis: Long = 8_000L, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            steps.step()
        }
        return condition()
    }

    private class StepDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
        private val queued = LinkedBlockingQueue<Runnable>()

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            queued.add(block)
        }

        fun idle(): Boolean = queued.isEmpty()

        fun step(): Boolean = queued.poll(100L, TimeUnit.MILLISECONDS)?.also { it.run() } != null
    }
}
