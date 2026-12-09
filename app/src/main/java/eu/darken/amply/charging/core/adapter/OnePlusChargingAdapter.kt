package eu.darken.amply.charging.core.adapter

import android.content.Context
import android.content.Intent
import android.provider.Settings
import eu.darken.amply.R
import eu.darken.amply.charging.core.ChargeObservation
import eu.darken.amply.charging.core.ChargePolicy
import eu.darken.amply.charging.core.DeviceInfo
import eu.darken.amply.charging.core.access.AccessBackend
import eu.darken.amply.charging.core.access.SettingMutation
import eu.darken.amply.charging.core.access.SettingNamespace
import eu.darken.amply.charging.core.access.SettingRead
import eu.darken.amply.common.ca.toCaString
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ColorOS / OxygenOS (Oplus) charging protection via two mutually-exclusive `system` keys
 * (verified on a OnePlus Nord CE4 Lite / ColorOS 15; see the qualification ledger in
 * .claude/skills/device-qualification/):
 *
 * - `regular_charge_protection_switch_state` — "Charging limit": a hard cap that keeps the
 *   battery at 80% while charging → [ChargePolicy.FixedLimit] at 80.
 * - `smart_charge_protection_switch_state` — "Smart charging": adaptive, defers to 100% until
 *   shortly before you need it → [ChargePolicy.Adaptive].
 *
 * The OEM enforces mutual exclusion (enabling one disables the other), so the two toggles form a
 * clean three-way selection: Charging limit, Smart charging, or neither (Unrestricted). The
 * paired `_status` mirrors follow the switch automatically, so only the `_switch_state` keys are
 * written. The threshold is a fixed 80% with no user control.
 *
 * The setting is a ColorOS ROM feature shared across the Oplus family (OnePlus/Oppo/Realme), so
 * control is gated to the ROM major version (`ro.build.version.oplusrom`, which is Oplus-exclusive
 * and thus also the family signal) plus the system user. **Writes require Shizuku**: these keys
 * are in the `system` namespace, which `WRITE_SECURE_SETTINGS` cannot write.
 */
@Singleton
class OnePlusChargingAdapter @Inject constructor() : ChargingAdapter {
    override val id = "oplus-coloros15-v1"
    override val displayName = R.string.adapter_name_oplus_protection.toCaString()

    override val supportedPolicies = listOf(
        ChargePolicy.FixedLimit(LIMIT_PERCENT),
        ChargePolicy.Adaptive,
        ChargePolicy.Unrestricted,
    )

    override val defaultProtectivePolicy = ChargePolicy.FixedLimit(LIMIT_PERCENT)
    override val verification = VerificationStrategy.SYNC_READBACK

    // FixedLimit(80) is a real cap and reads back synchronously; ColorOS publishes no hold signal.
    override val reconnectGestureSupport = ReconnectSupport.ANY_LEVEL_ONLY
    override val preferShizukuForWrites = true

    override fun probe(device: DeviceInfo): AdapterSupport {
        val matched = device.oplusRomVersion == QUALIFIED_OPLUS_VERSION
        return AdapterSupport(
            matched = matched,
            controlEnabled = matched && device.isSystemUser,
            detail = when {
                !matched -> R.string.adapter_detail_requires_oplus
                !device.isSystemUser -> R.string.adapter_detail_secondary_user
                else -> R.string.adapter_detail_oplus_ready
            },
            contributionWanted = false,
        )
    }

    override suspend fun read(backend: AccessBackend): ChargeObservation {
        val regular = backend.read(SettingNamespace.SYSTEM, KEY_REGULAR)
        val smart = backend.read(SettingNamespace.SYSTEM, KEY_SMART)
        if (!regular.readable || !smart.readable) {
            return ChargeObservation.Unknown(
                regular.error ?: smart.error ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        val regularOn = regular.enabled() ?: return unrecognized(KEY_REGULAR, regular.value)
        val smartOn = smart.enabled() ?: return unrecognized(KEY_SMART, smart.value)
        return when {
            // Mutual exclusion is OEM-enforced; both on means an external writer left an
            // inconsistent state Amply should not overwrite.
            regularOn && smartOn -> ChargeObservation.Unknown(
                R.string.charging_reason_values_unrecognized.toCaString(
                    KEY_REGULAR, regular.value.toString(), KEY_SMART, smart.value.toString(),
                ),
                unrecognizedValue = true,
            )
            regularOn -> ChargeObservation.Verified(ChargePolicy.FixedLimit(LIMIT_PERCENT), backend.kind)
            smartOn -> ChargeObservation.Verified(ChargePolicy.Adaptive, backend.kind)
            else -> ChargeObservation.Verified(ChargePolicy.Unrestricted, backend.kind)
        }
    }

    override suspend fun apply(policy: ChargePolicy, backend: AccessBackend): Boolean {
        // Write the "off" key first to avoid a transient both-on state during the transition.
        val changes = when (policy) {
            ChargePolicy.FixedLimit(LIMIT_PERCENT) -> listOf(KEY_SMART to OFF, KEY_REGULAR to ON)
            ChargePolicy.Adaptive -> listOf(KEY_REGULAR to OFF, KEY_SMART to ON)
            ChargePolicy.Unrestricted -> listOf(KEY_REGULAR to OFF, KEY_SMART to OFF)
            else -> return false
        }
        val mutations = changes.map { (key, value) -> SettingMutation(SettingNamespace.SYSTEM, key, value) }
        if (!mutations.all { backend.write(it) }) return false
        val observed = read(backend)
        return observed is ChargeObservation.Verified && observed.policy == policy
    }

    override val observedSettingUris
        get() = listOf(
            Settings.System.getUriFor(KEY_REGULAR),
            Settings.System.getUriFor(KEY_SMART),
        )

    override fun nativeSettingsIntent(context: Context): Intent {
        val specific = Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (specific.resolveActivity(context.packageManager) != null) {
            specific
        } else {
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** null value or "0" = off, "1" = on, anything else = unrecognized (returns null). */
    private fun SettingRead.enabled(): Boolean? = when (value) {
        null, OFF -> false
        ON -> true
        else -> null
    }

    private fun unrecognized(key: String, value: String?) = ChargeObservation.Unknown(
        R.string.charging_reason_value_unrecognized.toCaString(key, value.toString()),
        unrecognizedValue = true,
    )

    companion object {
        const val KEY_REGULAR = "regular_charge_protection_switch_state"
        const val KEY_SMART = "smart_charge_protection_switch_state"
        const val ON = "1"
        const val OFF = "0"
        const val LIMIT_PERCENT = 80

        // ColorOS/OxygenOS 15 (ro.build.version.oplusrom). Verified on OnePlus; assumed across the
        // Oplus family. A future v16 stays unqualified until checked, mirroring the other gates.
        const val QUALIFIED_OPLUS_VERSION = 15
    }
}

/**
 * ColorOS/OxygenOS 16 candidate. 16 builds (GitHub #134 realme RMX5000, #139 OnePlus CPH2663) carry the same
 * two switch keys plus [KEY_LEVEL], the user-chosen limit (80–100 in 5% steps, kept while the switch is off,
 * off-step values accepted by the firmware). Hold evidence on 16 is weak and partly contradictory, so "regular
 * switch on = cap at the level" is a guess only a guided run proves.
 *
 * Offers only FixedLimit(80) and Unrestricted, and decodes only with the level reading exactly `80`. The level
 * is read, never written: a FixedLimit(80) write refuses unless the user already set 80. An absent switch row
 * decodes as off, like on ColorOS 15, so re-applying such a state may create a `0` row where none was.
 */
@Singleton
class OplusColorOs16CandidateAdapter @Inject constructor() : ChargingAdapter {
    override val id = "oplus-coloros16-candidate-v1"
    override val displayName = R.string.adapter_name_oplus_protection.toCaString()

    override val mappingVerified = false
    override val enforcementEvidenceRequired = true
    override val candidateBaselineHint = R.string.adapter_candidate_hint_oplus_coloros16

    override val supportedPolicies = listOf(
        ChargePolicy.FixedLimit(CANDIDATE_LIMIT),
        ChargePolicy.Unrestricted,
    )
    override val sessionOverridePolicy = ChargePolicy.Unrestricted
    override val defaultProtectivePolicy = ChargePolicy.FixedLimit(CANDIDATE_LIMIT)
    override val verification = VerificationStrategy.SYNC_READBACK
    override val reconnectGestureSupport = ReconnectSupport.NONE
    override val preferShizukuForWrites = true

    override fun probe(device: DeviceInfo): AdapterSupport {
        val matched = device.oplusRomVersion == CANDIDATE_OPLUS_VERSION
        return AdapterSupport(
            matched = matched,
            controlEnabled = matched && device.isSystemUser,
            detail = when {
                !matched -> R.string.adapter_detail_requires_oplus
                !device.isSystemUser -> R.string.adapter_detail_secondary_user
                else -> R.string.adapter_detail_oplus_ready
            },
            // Smart charging and every level but 80 are still unmapped.
            contributionWanted = matched,
        )
    }

    override suspend fun read(backend: AccessBackend): ChargeObservation {
        val regular = backend.read(SettingNamespace.SYSTEM, KEY_REGULAR)
        val smart = backend.read(SettingNamespace.SYSTEM, KEY_SMART)
        val level = backend.read(SettingNamespace.SYSTEM, KEY_LEVEL)
        if (!regular.readable || !smart.readable || !level.readable) {
            return ChargeObservation.Unknown(
                regular.error ?: smart.error ?: level.error
                    ?: R.string.charging_reason_settings_unreadable.toCaString(),
            )
        }
        val regularOn = regular.enabled() ?: return unrecognized(KEY_REGULAR, regular.value)
        val smartOn = smart.enabled() ?: return unrecognized(KEY_SMART, smart.value)
        if (regularOn && smartOn) {
            return ChargeObservation.Unknown(
                R.string.charging_reason_values_unrecognized.toCaString(
                    KEY_REGULAR, regular.value.toString(), KEY_SMART, smart.value.toString(),
                ),
                unrecognizedValue = true,
            )
        }
        if (smartOn) return unrecognized(KEY_SMART, smart.value)
        if (level.value != LEVEL_CANDIDATE) return unrecognized(KEY_LEVEL, level.value)
        val policy = if (regularOn) ChargePolicy.FixedLimit(CANDIDATE_LIMIT) else ChargePolicy.Unrestricted
        return ChargeObservation.Verified(policy, backend.kind)
    }

    override suspend fun apply(policy: ChargePolicy, backend: AccessBackend): Boolean {
        // Write the "off" key first to avoid a transient both-on state during the transition.
        val changes = when (policy) {
            ChargePolicy.FixedLimit(CANDIDATE_LIMIT) -> listOf(KEY_SMART to OFF, KEY_REGULAR to ON)
            ChargePolicy.Unrestricted -> listOf(KEY_REGULAR to OFF, KEY_SMART to OFF)
            else -> return false
        }
        // Every state decodes only at level 80, Unrestricted included, and the level is never
        // written: at any other level the switches would change and then fail the read-back.
        val level = backend.read(SettingNamespace.SYSTEM, KEY_LEVEL)
        if (!level.readable || level.value != LEVEL_CANDIDATE) return false
        val mutations = changes.map { (key, value) -> SettingMutation(SettingNamespace.SYSTEM, key, value) }
        if (!mutations.all { backend.write(it) }) return false
        val observed = read(backend)
        return observed is ChargeObservation.Verified && observed.policy == policy
    }

    override val observedSettingUris
        get() = listOf(
            Settings.System.getUriFor(KEY_REGULAR),
            Settings.System.getUriFor(KEY_SMART),
            Settings.System.getUriFor(KEY_LEVEL),
        )

    override fun nativeSettingsIntent(context: Context): Intent = OemChargingShortcuts.genericBatterySettings(context)

    /** null value or "0" = off, "1" = on, anything else = unrecognized (returns null). */
    private fun SettingRead.enabled(): Boolean? = when (value) {
        null, OFF -> false
        ON -> true
        else -> null
    }

    private fun unrecognized(key: String, value: String?) = ChargeObservation.Unknown(
        R.string.charging_reason_value_unrecognized.toCaString(key, value.toString()),
        unrecognizedValue = true,
    )

    companion object {
        const val KEY_REGULAR = OnePlusChargingAdapter.KEY_REGULAR
        const val KEY_SMART = OnePlusChargingAdapter.KEY_SMART
        const val ON = OnePlusChargingAdapter.ON
        const val OFF = OnePlusChargingAdapter.OFF

        /** The user-chosen "Charging limit" level. Read only; not in the write allowlist. */
        const val KEY_LEVEL = "regular_charge_protection_open_power_level"
        const val LEVEL_CANDIDATE = "80"
        const val CANDIDATE_LIMIT = 80
        const val CANDIDATE_OPLUS_VERSION = 16
    }
}
