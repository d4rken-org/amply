package eu.darken.amply.charging.core.adapter

import android.content.Context
import android.content.Intent
import android.provider.Settings
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.SettingProbe
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.access.SettingMutation
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.common.ca.toCaString
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samsung One UI battery protection via world-readable `global` settings. The live generations' value
 * mappings were verified on-device: writes apply synchronously and the
 * Settings UI reflects external changes immediately; only writes need WSS, reads are unprivileged.
 *
 * The keys are device-wide while Amply's session state is per Android user, so control is gated
 * to the system user.
 */
abstract class SamsungChargingAdapter : ChargingAdapter {

    abstract val supportedOneUiRange: IntRange

    override val verification = VerificationStrategy.SYNC_READBACK

    // No `EXTRA_CHARGING_STATUS` hold signal on One UI, so the limit-hold basis could never
    // arm; the cap itself is real and read-backable, which is all the any-level basis needs.
    override val reconnectGestureSupport = ReconnectSupport.ANY_LEVEL_ONLY

    override fun probe(device: DeviceInfo): AdapterSupport {
        val oneUi = device.oneUiVersion
        val matched = device.manufacturer.equals("Samsung", ignoreCase = true) &&
            oneUi != null && oneUi in supportedOneUiRange
        return AdapterSupport(
            matched = matched,
            controlEnabled = matched && device.hasProtectBattery && device.isSystemUser,
            detail = when {
                !matched -> R.string.adapter_detail_requires_samsung
                !device.hasProtectBattery -> R.string.adapter_detail_samsung_no_key
                !device.isSystemUser -> R.string.adapter_detail_secondary_user
                else -> R.string.adapter_detail_samsung_ready
            },
            contributionWanted = matched && !device.hasProtectBattery,
            requiredSettingMissing = matched && device.protectBatteryProbe == SettingProbe.ABSENT,
        )
    }

    override suspend fun apply(policy: ChargePolicy, backend: AccessBackend): Boolean {
        val changes = mutationsFor(policy) ?: return false
        if (!changes.all { backend.write(it) }) return false
        // Two-key transitions are not atomic and command success does not guarantee the final
        // configuration; the keys are synchronously readable, so require read-back equality.
        val observed = read(backend)
        return observed is ChargeObservation.Verified && observed.policy == policy
    }

    /** Ordered writes for [policy], or null if the policy is unsupported by this generation. */
    protected abstract fun mutationsFor(policy: ChargePolicy): List<SettingMutation>?

    override fun nativeSettingsIntent(context: Context): Intent {
        val specific = Intent(ACTION_BATTERY_PROTECTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (specific.resolveActivity(context.packageManager) != null) {
            specific
        } else {
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        const val KEY_PROTECT_BATTERY = DeviceInfo.KEY_PROTECT_BATTERY
        const val KEY_THRESHOLD = "battery_protection_threshold"

        /** Samsung Device Care's battery-protection screen (verified exported on One UI 8). */
        const val ACTION_BATTERY_PROTECTION = "com.samsung.android.sm.ACTION_BATTERY_PROTECTION"

        const val VALUE_OFF = "0"
        const val VALUE_MAXIMUM = "1"

        /**
         * Maximum protection switched on by Device Care itself for long-term charging, not by the user. Never
         * written by Amply (and not in the write allowlist); restoring from it writes [VALUE_MAXIMUM].
         */
        const val VALUE_MAXIMUM_LONG_TERM = "2"
        const val VALUE_PAUSE_AT_FULL = "3"
    }
}

@Singleton
class SamsungModernChargingAdapter @Inject constructor() : SamsungChargingAdapter() {
    override val id = "samsung-oneui8-v1"
    override val displayName = R.string.adapter_name_samsung_protection.toCaString()

    // One UI 8.x only: the 3=Standard mapping and the threshold slider were verified on 8.0.
    // One UI 6/7 (Basic/Adaptive/Maximum era) and future 9.x are unverified and must fall
    // through to the diagnostics-only lab adapter.
    override val supportedOneUiRange = 80000..89999

    override val supportedPolicies = listOf(
        ChargePolicy.FixedLimit(80),
        ChargePolicy.FixedLimit(85),
        ChargePolicy.FixedLimit(90),
        ChargePolicy.FixedLimit(95),
        ChargePolicy.PauseAtFull,
        ChargePolicy.Unrestricted,
    )

    // Reaches 100% while keeping Samsung's own pause/resume protection as a safety net in case
    // Amply cannot restore (force-stop, crash before boot recovery).
    override val sessionOverridePolicy = ChargePolicy.PauseAtFull

    override val observedSettingUris
        get() = listOf(
            Settings.Global.getUriFor(KEY_PROTECT_BATTERY),
            Settings.Global.getUriFor(KEY_THRESHOLD),
        )

    override suspend fun read(backend: AccessBackend): ChargeObservation {
        val protect = backend.read(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY)
        if (!protect.readable) {
            return ChargeObservation.Unknown(
                protect.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        return when (protect.value) {
            VALUE_OFF -> ChargeObservation.Verified(ChargePolicy.Unrestricted, backend.kind)
            VALUE_PAUSE_AT_FULL -> ChargeObservation.Verified(ChargePolicy.PauseAtFull, backend.kind)
            VALUE_MAXIMUM, VALUE_MAXIMUM_LONG_TERM -> {
                val threshold = backend.read(SettingNamespace.GLOBAL, KEY_THRESHOLD)
                if (!threshold.readable) {
                    return ChargeObservation.Unknown(
                        threshold.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
                    )
                }
                // Absent means the slider was never moved (80); anything present must be a valid tick.
                val raw = threshold.value
                val percent = if (raw == null) THRESHOLD_DEFAULT else raw.toIntOrNull()
                if (percent != null && percent in THRESHOLD_DOMAIN) {
                    ChargeObservation.Verified(
                        ChargePolicy.FixedLimit(percent),
                        backend.kind,
                        systemManaged = protect.value == VALUE_MAXIMUM_LONG_TERM,
                    )
                } else {
                    ChargeObservation.Unknown(
                        R.string.charging_reason_value_unrecognized.toCaString(
                            KEY_THRESHOLD, threshold.value.toString(),
                        ),
                        unrecognizedValue = true,
                    )
                }
            }
            else -> ChargeObservation.Unknown(
                R.string.charging_reason_value_unrecognized.toCaString(
                    KEY_PROTECT_BATTERY, protect.value.toString(),
                ),
                unrecognizedValue = true,
            )
        }
    }

    override fun mutationsFor(policy: ChargePolicy): List<SettingMutation>? = when (policy) {
        is ChargePolicy.FixedLimit -> if (policy.percent in THRESHOLD_DOMAIN) {
            // Threshold first so the mode write is the last observable change.
            listOf(
                SettingMutation(SettingNamespace.GLOBAL, KEY_THRESHOLD, policy.percent.toString()),
                SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_MAXIMUM),
            )
        } else {
            null
        }
        ChargePolicy.PauseAtFull -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_PAUSE_AT_FULL),
        )
        ChargePolicy.Unrestricted -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_OFF),
        )
        ChargePolicy.Adaptive -> null
    }

    companion object {
        const val THRESHOLD_DEFAULT = 80
        val THRESHOLD_DOMAIN = setOf(80, 85, 90, 95)
    }
}

@Singleton
class SamsungLegacyChargingAdapter @Inject constructor() : SamsungChargingAdapter() {
    override val id = "samsung-legacy-v1"
    override val displayName = R.string.adapter_name_samsung_protection.toCaString()

    // One UI 4.x/5.x: plain protect-battery toggle with a fixed 85% cap (verified on 4.1).
    // One UI 3.x and older are unverified; 6.x+ belongs to other generations.
    override val supportedOneUiRange = 40000..59999

    override val supportedPolicies = listOf(
        ChargePolicy.FixedLimit(LEGACY_LIMIT),
        ChargePolicy.Unrestricted,
    )

    override val defaultProtectivePolicy = ChargePolicy.FixedLimit(LEGACY_LIMIT)

    override val observedSettingUris
        get() = listOf(Settings.Global.getUriFor(KEY_PROTECT_BATTERY))

    override suspend fun read(backend: AccessBackend): ChargeObservation {
        val protect = backend.read(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY)
        if (!protect.readable) {
            return ChargeObservation.Unknown(
                protect.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        return when (protect.value) {
            VALUE_OFF -> ChargeObservation.Verified(ChargePolicy.Unrestricted, backend.kind)
            VALUE_MAXIMUM -> ChargeObservation.Verified(ChargePolicy.FixedLimit(LEGACY_LIMIT), backend.kind)
            else -> ChargeObservation.Unknown(
                R.string.charging_reason_value_unrecognized.toCaString(
                    KEY_PROTECT_BATTERY, protect.value.toString(),
                ),
                unrecognizedValue = true,
            )
        }
    }

    override fun mutationsFor(policy: ChargePolicy): List<SettingMutation>? = when (policy) {
        ChargePolicy.FixedLimit(LEGACY_LIMIT) -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_MAXIMUM),
        )
        ChargePolicy.Unrestricted -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_OFF),
        )
        else -> null
    }

    companion object {
        const val LEGACY_LIMIT = 85
    }
}

/**
 * A Samsung generation whose `protect_battery` values are guessed from user reports, not verified:
 * only `1` = FixedLimit(80) and `0` = Unrestricted are offered, and only a guided qualification run
 * passing on the user's own build proves them and enables control. It decodes exactly the raw rows its
 * own writes leave behind and refuses everything else, so a restore never replaces a mode it cannot
 * reproduce.
 */
abstract class SamsungCandidateChargingAdapter : SamsungChargingAdapter() {
    override val mappingVerified = false
    override val enforcementEvidenceRequired = true

    override val supportedPolicies = listOf(
        ChargePolicy.FixedLimit(CANDIDATE_LIMIT),
        ChargePolicy.Unrestricted,
    )
    override val sessionOverridePolicy = ChargePolicy.Unrestricted
    override val defaultProtectivePolicy = ChargePolicy.FixedLimit(CANDIDATE_LIMIT)

    override val reconnectGestureSupport = ReconnectSupport.NONE

    override val observedSettingUris
        get() = listOf(
            Settings.Global.getUriFor(KEY_PROTECT_BATTERY),
            Settings.Global.getUriFor(KEY_THRESHOLD),
        )

    // The generation's other modes are still unmapped, so a settings capture stays useful even where
    // the probe allows control.
    override fun probe(device: DeviceInfo): AdapterSupport =
        super.probe(device).let { it.copy(contributionWanted = it.matched) }

    /** Whether [raw] (null = row absent) is a threshold this generation's writes leave in place. */
    protected abstract fun isKnownThreshold(raw: String?): Boolean

    /**
     * Whether a [policy] write sets the threshold itself. Such a write needs no prerequisite read:
     * whatever the row held before, the write replaces it and the read-back verifies the result.
     */
    protected open fun writesThreshold(policy: ChargePolicy): Boolean = false

    /**
     * Refuses before the first mutation when a row the write leaves alone would not decode afterwards.
     * The read-back after the write would fail anyway, but only once `protect_battery` had already
     * changed — a hardware change Amply then reports as a failure and cannot verify or undo.
     */
    override suspend fun apply(policy: ChargePolicy, backend: AccessBackend): Boolean {
        if (mutationsFor(policy) == null) return false
        if (!writesThreshold(policy)) {
            val threshold = backend.read(SettingNamespace.GLOBAL, KEY_THRESHOLD)
            if (!threshold.readable || !isKnownThreshold(threshold.value)) return false
        }
        return super.apply(policy, backend)
    }

    override suspend fun read(backend: AccessBackend): ChargeObservation {
        val protect = backend.read(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY)
        if (!protect.readable) {
            return ChargeObservation.Unknown(
                protect.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        val policy = when (protect.value) {
            VALUE_MAXIMUM -> ChargePolicy.FixedLimit(CANDIDATE_LIMIT)
            VALUE_OFF -> ChargePolicy.Unrestricted
            else -> return unrecognized(KEY_PROTECT_BATTERY, protect.value)
        }
        val threshold = backend.read(SettingNamespace.GLOBAL, KEY_THRESHOLD)
        if (!threshold.readable) {
            return ChargeObservation.Unknown(
                threshold.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        if (!isKnownThreshold(threshold.value)) return unrecognized(KEY_THRESHOLD, threshold.value)
        return ChargeObservation.Verified(policy, backend.kind)
    }

    private fun unrecognized(key: String, value: String?) = ChargeObservation.Unknown(
        R.string.charging_reason_value_unrecognized.toCaString(key, value.toString()),
        unrecognizedValue = true,
    )

    companion object {
        const val CANDIDATE_LIMIT = 80
        const val THRESHOLD_CANDIDATE = "80"
    }
}

/**
 * One UI 9.x candidate. `1` = Maximum is consistent across GitHub #127 and #140, and #127 saw an external
 * threshold write enforced live in Maximum; `0` = Off comes from #140. `3` and `4` contradict between the
 * two reports, so they are never written and decode as unrecognized. The threshold row is written and
 * decoded as exactly `80`; absent is refused, since its meaning on 9.x is unverified.
 */
@Singleton
class SamsungOneUi9CandidateAdapter @Inject constructor() : SamsungCandidateChargingAdapter() {
    override val id = "samsung-oneui9-candidate-v1"
    override val displayName = R.string.adapter_name_samsung_protection.toCaString()
    override val supportedOneUiRange = 90000..99999
    override val candidateBaselineHint = R.string.adapter_candidate_hint_samsung_oneui9

    override fun isKnownThreshold(raw: String?) = raw == THRESHOLD_CANDIDATE

    // The 80% write sets the threshold itself; Off leaves it alone, so it must already read 80.
    override fun writesThreshold(policy: ChargePolicy) = policy is ChargePolicy.FixedLimit

    override fun mutationsFor(policy: ChargePolicy): List<SettingMutation>? = when (policy) {
        // Threshold first so the mode write is the last observable change.
        ChargePolicy.FixedLimit(CANDIDATE_LIMIT) -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_THRESHOLD, THRESHOLD_CANDIDATE),
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_MAXIMUM),
        )
        ChargePolicy.Unrestricted -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_OFF),
        )
        else -> null
    }
}

/**
 * One UI 6.x/7.x candidate. GitHub #144 (One UI 6.1): `0` = Off, `1` = Maximum fixed at 80% (the threshold
 * reads 80 and has no picker), and external `1`/`3` writes stopped and resumed charging live; an external
 * `0` was never tested, and One UI 7 has no evidence at all. Writes only `protect_battery`; the threshold
 * must be absent or `80`.
 */
@Singleton
class SamsungOneUi67CandidateAdapter @Inject constructor() : SamsungCandidateChargingAdapter() {
    override val id = "samsung-oneui67-candidate-v1"
    override val displayName = R.string.adapter_name_samsung_protection.toCaString()
    override val supportedOneUiRange = 60000..79999
    override val candidateBaselineHint = R.string.adapter_candidate_hint_samsung_oneui67

    override fun isKnownThreshold(raw: String?) = raw == null || raw == THRESHOLD_CANDIDATE

    // Neither write touches the threshold (writesThreshold stays false), so both need one that already decodes.
    override fun mutationsFor(policy: ChargePolicy): List<SettingMutation>? = when (policy) {
        ChargePolicy.FixedLimit(CANDIDATE_LIMIT) -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_MAXIMUM),
        )
        ChargePolicy.Unrestricted -> listOf(
            SettingMutation(SettingNamespace.GLOBAL, KEY_PROTECT_BATTERY, VALUE_OFF),
        )
        else -> null
    }
}
