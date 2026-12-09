package eu.darken.amply.charging.core.qualification

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.components.SingletonComponent
import eu.darken.amply.battery.core.BatteryReader
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.ChargingRepository
import eu.darken.amply.charging.core.enforcement.BuildIdentitySource
import eu.darken.amply.charging.core.enforcement.EnforcementEvidenceStore
import eu.darken.amply.common.debug.logging.Logging
import eu.darken.amply.fullcharge.core.BootCountProvider
import eu.darken.amply.fullcharge.core.FullChargeStore
import eu.darken.amply.fullcharge.core.ProcessIdentity
import eu.darken.amply.fullcharge.core.RecoveryOrigin
import eu.darken.amply.fullcharge.core.WorkProvenance
import eu.darken.amply.rules.core.RuleApplier
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@Config(application = HiltTestApplication::class, sdk = [36])
@RunWith(RobolectricTestRunner::class)
class PreflightCloseOutRestoreTest {

    @get:Rule val hiltRule = HiltAndroidRule(this)

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun runStore(): QualificationRunStore
        fun fullChargeStore(): FullChargeStore
        fun repository(): ChargingRepository
        fun qualificationEvidenceStore(): QualificationEvidenceStore
        fun enforcementEvidenceStore(): EnforcementEvidenceStore
        fun buildIdentity(): BuildIdentitySource
        fun batteryReader(): BatteryReader
        fun ruleApplier(): RuleApplier
        fun processIdentity(): ProcessIdentity
        fun bootCountProvider(): BootCountProvider
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var deps: Deps

    @Before
    fun setup() {
        hiltRule.inject()
        deps = EntryPointAccessors.fromApplication(context, Deps::class.java)
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).apply {
                putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC)
                putExtra(BatteryManager.EXTRA_LEVEL, 60)
                putExtra(BatteryManager.EXTRA_SCALE, 100)
                putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            },
        )
    }

    private class LogWatcher(private val marker: String) : Logging.Logger {
        @Volatile var seen: Boolean = false

        override fun log(priority: Logging.Priority, tag: String, message: String, metadata: Map<String, Any>?) {
            if (message.contains(marker)) seen = true
        }
    }

    @Test
    fun `a run closed out before its first write restores nothing`() {
        val runStore = deps.runStore()
        val fullChargeStore = deps.fullChargeStore()
        val runner = QualificationRunner(
            context = context,
            repository = deps.repository(),
            runStore = runStore,
            evidenceStore = deps.qualificationEvidenceStore(),
            enforcementStore = deps.enforcementEvidenceStore(),
            fullChargeStore = fullChargeStore,
            buildIdentity = deps.buildIdentity(),
            batteryReader = deps.batteryReader(),
            ruleApplier = deps.ruleApplier(),
            processIdentity = deps.processIdentity(),
            bootCountProvider = deps.bootCountProvider(),
            dispatcher = StandardTestDispatcher(TestCoroutineScheduler()),
        )
        val writes = LogWatcher("apply(policy=")
        runBlocking {
            // Still in PREFLIGHT with nothing commanded, left behind by a process that died.
            runStore.put(
                QualificationRunRecord(
                    baseline = ChargePolicy.FixedLimit(80),
                    runId = "run-f17",
                    runToken = "token-f17",
                    adapterId = "samsung-oneui9-candidate-v1",
                    buildIdentity = "build-a",
                    protocolVersion = QualificationProtocol.PROTOCOL_VERSION,
                    candidate = true,
                    lowCap = 80,
                    releasePolicy = ChargePolicy.Unrestricted,
                    phase = RunPhase.PREFLIGHT,
                    commanded = null,
                    runStartedAtWallMillis = 1_000L,
                    phaseStartedAtWallMillis = 1_000L,
                    provenance = WorkProvenance(token = "a-dead-process", pid = 2, bootCount = 1, createdAtMillis = 1_000L),
                ),
            )
            // Registered at start, before the first write.
            fullChargeStore.setPendingRecoveryTarget(
                policy = ChargePolicy.FixedLimit(80),
                workId = "run-f17",
                origin = RecoveryOrigin.SESSION_RESTORE,
            )

            Logging.install(writes)
            try {
                runCatching { runner.startupRepair() }
            } finally {
                Logging.remove(writes)
            }

            runStore.currentRun() shouldBe null
            writes.seen shouldBe false

            fullChargeStore.clearPendingRecoveryTarget()
        }
    }
}
