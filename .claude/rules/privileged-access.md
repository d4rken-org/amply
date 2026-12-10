# Privileged Access & Safety Boundary

Amply writes hidden/secure Android settings to control OEM charge protection. This is the highest-risk surface in the
app. Read this before modifying anything under `charging/core/access/`, the AIDL, or the capability gate.

Two on-demand companions: the **`oem-adapters` skill** holds the per-OEM keys, value domains, and write ordering the
gates below govern; the **`device-qualification` skill** holds the protocol and the ledger of physically-verified
devices that justify each gate's current width.

## Two Access Paths

`AccessResolver` probes both independently:

1. **Direct `WRITE_SECURE_SETTINGS`** — durable writes. Android blocks third-party *reads* of the hidden Pixel values,
   so WSS-only control can write but cannot verify hidden state.
2. **Shizuku** — the privileged path through the Porter Client SDK, served by either the **Porter** manager (a
   maintained Shizuku fork) or original **Shizuku v13+** (the SDK reports older Shizuku servers as incompatible).
   It provides exact configured-setting readback while running, and is preferred for reads and verification.

"Shizuku" elsewhere in these docs and in identifiers (`ShizukuController`, `BackendKind.SHIZUKU`,
`preferShizukuForWrites`, the `access/shizuku` package) means this path, whichever manager serves it. Manager
detection and backend choice belong to the SDK, reached only through `PorterGateway`/`PrivilegedLink`: Porter wins
whenever a package declares Porter's permission, even while Porter is stopped, otherwise Shizuku. A live connection
pins its backend until it dies.

`ChargingRepository` combines them: Shizuku for reads, direct WSS for durable writes, Shizuku for verification.

Granting WSS in development:

```bash
adb shell pm grant eu.darken.amply android.permission.WRITE_SECURE_SETTINGS
```

(All variants share the applicationId `eu.darken.amply`.) Alternatively start Shizuku or Porter, grant Amply access,
and optionally use the setup card to grant durable WSS.

## No Arbitrary Shell API

The Shizuku user service (`ChargingControlUserService`, AIDL `IChargingControlService`) exposes a **typed** interface
for get / put / WSS grant / diagnostic snapshots. Hard rules:

- `ProcessBuilder` receives **separate arguments** — no shell string is ever evaluated. Never construct a command
  string and pass it to a shell.
- Writes require a valid **namespace**, valid key/value **syntax**, and an explicit **key allowlist**. Do not widen
  the allowlist without an explicit, reviewed reason.
- Every writable key carries an explicit **per-key value domain** (`SettingWritePolicy`) — the boundary itself
  rejects out-of-domain values. The Samsung keys (`global protect_battery`, `global battery_protection_threshold`),
  the Xiaomi key (`secure security_pc_secure_protect_mode_key`), the Oplus keys (`system
  regular_charge_protection_switch_state`, `system smart_charge_protection_switch_state`), the Nothing key (`system
  nt_battery_health`), the Lenovo key (`system battery_protected_charge`), and the GrapheneOS key (`global
  battery_charge_limit`) are all **live** on gated devices (see Capability Gates).

## Capability Gates

### Pixel

Direct Pixel control requires **all** of:

- Google manufacturer
- A Google-supported Pixel 6a-or-newer model (Pixel Tablet excluded)
- Android 15 / API 35 or newer
- Telephony capability
- A resolvable Settings Intelligence charging-optimization action

This runtime gate deliberately avoids both a brittle exact-model allowlist and an unsafe version-only match. Devices
that fail the gate remain **diagnostics-only**. Do not loosen or short-circuit the gate to "make it work" on an
unqualified device — record the device in the qualification ledger (`device-qualification` skill) instead.

### Samsung

Samsung control requires **all** of: Samsung manufacturer, a **verified One UI range** (One UI 8.x for the
multi-mode adapter; One UI 4.x/5.x for the legacy toggle adapter — read from `ro.build.version.oneui`), a present
`global protect_battery` key, and the **system user** (the keys are device-wide; sessions are per-user). One UI
6.x/7.x and 9.x are unverified and reach **candidate adapters** (`samsung-oneui67-candidate-v1`,
`samsung-oneui9-candidate-v1`, same preconditions): guessed mappings offering only FixedLimit(80) and Unrestricted,
selected only in debug/beta builds and controllable only after a guided-run pass on the user's build (see
Enforcement Evidence Gate). Release builds and One UI 10+ fall through to the diagnostics-only lab adapter. Do not
widen the live ranges or promote a candidate without a qualified device; record results in the qualification ledger
(`device-qualification` skill).

Unlike Pixel's hidden secure settings, Samsung's `global` keys are world-readable: configured-state verification
works without Shizuku, and writes apply synchronously (no Settings-Intelligence-style async middleman).

### OnePlus / ColorOS (Oplus)

Oplus control requires **all** of: `ro.build.version.oplusrom == 15` (ColorOS/OxygenOS 15 — the property is
Oplus-exclusive and covers OnePlus/Oppo/Realme) and the system user. **Writes require Shizuku**: the two keys are in
the `system` namespace, which `WRITE_SECURE_SETTINGS` cannot write (reads are unprivileged). The adapter sets
`preferShizukuForWrites` and read-back-verifies, so a WSS-only write fails honestly. `oplusrom == 16` reaches the
**candidate adapter** `oplus-coloros16-candidate-v1` (same keys and write path, plus a read-only level key) under
the same candidate rules as Samsung's; release builds and other versions fall to the lab adapter. Do not widen the
live adapter or promote the candidate without a qualified device; record results in the qualification ledger
(`device-qualification` skill).

### Xiaomi

Two live adapters over the same per-user `secure` key (applied synchronously). Use `ro.mi.os.version.code`, NOT
the frozen legacy `ro.miui.ui.version.code`.

**HyperOS 2** (`xiaomi-hyperos2-v1`) requires **all** of: Xiaomi manufacturer (covers Redmi/POCO, which report
Xiaomi as manufacturer), `ro.mi.os.version.code == 2` (the two-mode feature is version-scoped, not model-scoped),
and the system user. Two deliberate assumptions: the feature is treated as present on any HyperOS 2 device (a
device lacking it reads the key absent → a harmless false claim of control), and daemon-level enforcement of
external writes is pending long-term observation (see Known gaps below).

**HyperOS 3** (`xiaomi-hyperos3-v1`, adds mode `2` = Battery protection, hard cap 80%) requires **all** of:
Xiaomi manufacturer, `ro.mi.os.version.code == 3`, a **physically-qualified device codename**
(`XiaomiHyperOs3ChargingAdapter.QUALIFIED_CODENAMES`, ships with `tanzanite`), and the system user. The gate
CANNOT be version-only: mode `2` is model-/build-dependent within HyperOS 3 (a Poco F5 `marblein` on HyperOS
3.0.2 carries only the two old modes), the version property exposes no minor version, and no runtime probe for
mode-2 presence exists — the key is absent in factory state and reading it returns only the current value. Both-
direction hardware enforcement of external shell-UID writes was demonstrated on `tanzanite` (issue #48); no
hardware hold signal exists in `dumpsys battery`, so verification is read-back only. The boundary write domain
for the key is `{0,1,2}` **globally** — accepted on HyperOS 2 because no Amply code path emits `2` there and the
HyperOS 2 decode refuses it. Widen the codename allowlist only with a qualified device plus a ledger row
(`device-qualification` skill); unqualified HyperOS 3 devices fall to the lab adapter.

### Nothing

Nothing OS control (`nothing-os4-v1`) requires **all** of: Nothing manufacturer, the `com.nothing.feature` system
feature (`DeviceInfo.hasNothingFeature`, via `hasSystemFeature`, fail closed), a qualified (codename, model) pair
(ships ("Asteroids", "A059P"), the Phone (3a) Pro; case-insensitive), `sdk == 36`, and the system user. It is the
first OEM gate using the SDK level as a ROM-version proxy: no app-readable Nothing OS version signal exists (the
`com.nothing.feature.OS.V2_x` features are stale on Nothing OS 4.x, and the contribution wizard's `rom_version` is
user-typed), so SDK 36 stands in for Nothing OS 4.x and a Nothing OS 5 / Android 17 build stops matching until
requalified. The model is required so the untested Phone (3a) (model A059, likely the same `asteroids` tree) stays
diagnostics-only. The feature marker excludes an aftermarket ROM for the same hardware (a PixelOS port for the
`asteroids` tree), which reports the same manufacturer, model, codename and SDK; whether every such ROM drops the
marker is unverified. **Writes require Shizuku**: `system nt_battery_health` is in the `system` namespace, which
`WRITE_SECURE_SETTINGS` cannot write (reads are unprivileged). The adapter sets `preferShizukuForWrites` and
read-back-verifies. Write domain `{0,2,3}` (`0` = Unrestricted, `2` = FixedLimit(70), `3` = FixedLimit(80)); an
absent key, `1` and `4` decode as `Unknown(unrecognizedValue = true)` (no hardware evidence, and the factory meaning
of absent is unverified), so sessions refuse and charge rules decline rather than overwrite them. There is no lab
adapter: other Nothing devices get the null selection. Do not widen the pair list or the SDK without a qualified
device; record results in the qualification ledger (`device-qualification` skill).

### Lenovo

Lenovo control (`lenovo-batteryprotection-v1`) requires **all** of: Lenovo manufacturer, a qualified (codename,
model) pair (ships ("PB-6505M", "Lenovo PB-6505M"), the Tab V7; case-insensitive), `sdk == 28`, and the system user.
No Lenovo ROM marker or version signal is known, so the pair and the SDK carry the whole gate; an Android update on
the tablet stops it matching until requalified. **Writes require Shizuku**: `system battery_protected_charge` is in
the `system` namespace, which `WRITE_SECURE_SETTINGS` cannot write. Android 9 has no wireless debugging, so without
root Shizuku or Porter needs an adb host to restart after a reboot; a restore owed across the reboot cannot complete
until access is back and recovery runs again. Whether an unprivileged read works on this build is unverified; if the
direct read throws, the sync-read fallback consults Shizuku when it is ready, while a direct read returning null
decodes as never set and does not fall back. The adapter sets `preferShizukuForWrites` and
read-back-verifies. Write domain `{0,1}` (`0` = Unrestricted, `1` = FixedLimit(60), the lowest cap any adapter
offers); an absent key or any other value decodes as `Unknown(unrecognizedValue = true)` (the factory meaning of
absent is unverified), so sessions refuse and charge rules decline rather than overwrite it. There is no lab adapter:
other Lenovo devices get the null selection. Do not widen the pair list or the SDK without a qualified device; record
results in the qualification ledger (`device-qualification` skill).

### GrapheneOS

GrapheneOS control requires **all** of: GrapheneOS identity (`DeviceInfo.isGrapheneOs` — resolved from the OS's
core `app.grapheneos.*` system packages (FLAG_SYSTEM required) via PackageManager `<queries>` entries; **no**
graphene property, system feature, or fingerprint marker exists, verified on a real device) and the system user.
**Key presence is deliberately NOT a gate condition and cannot be**: GrapheneOS declares the key
`@Protected(read = SYSTEM_UI, readWrite = SETTINGS)` (frameworks_base `c30c6393`) and its SettingsProvider throws
`SecurityException` on reads and writes from every other package — **including `WRITE_SECURE_SETTINGS` holders**;
the check is package-based and runs after the permission check (`e87c93a2`). The unprivileged probe therefore
reads absent whether the key exists or not (verified via the issue-#49 beta report: probe false while the same
report showed the limit enforcing). The feature is treated as present on any GrapheneOS build (Xiaomi-precedent
assumption; their platform ships it for every Google device, which is every device GrapheneOS supports). Accepted
failure mode, same class as Xiaomi's: on a build without the feature a shell-UID write could still create the row
and read back, yielding a harmless false claim of configured control — no battery hazard, and the hardware decode
(state 4) stays honest.

**Access is Shizuku-only.** The one usable exemption in their enforcement is the shell UID ("ADB is used for
testing"), which is how the Shizuku user service executes `settings get/put`. The adapter sets
`preferShizukuForWrites`; direct reads come back unreadable (SecurityException → `access_read_blocked`) and
`readSyncDirectFirst` falls through to the Shizuku backend. The key is binary (`1` = fixed 80% cap with bypass
charging, `0` = off); an **absent key decodes as the factory off state** — upstream reads it through
`BoolSetting(GLOBAL, BATTERY_CHARGE_LIMIT, /* default */ false)`, so a never-toggled device has no row and
charges unrestricted.

The defining quirk is **`policyLatchesAtPlug`**: the ROM samples the key only at plug-session start, so an external
write reads back correctly but has no hardware effect until the next unplug→replug (the native Settings toggle
applies live because Settings pokes the charging service directly). Three mechanisms handle this — the
pending-until-replug verification state (condition-based, no settling clock), the session engine's 30s replug grace
window (a disconnect during a session opens a window instead of restoring, so the user's replug latches the
override rather than a premature restore), and `reapply == apply` (no observer to re-trigger). While enforcing, the
device reports the stock-Pixel hardware signal (`EXTRA_CHARGING_STATUS` = 4), which the adapter decodes for real
enforcement evidence. The reconnect gesture is unsupported — its override write lands strictly after the replug
broadcast, which the ROM has already sampled past.

Qualification is **remote** (issue #49, Pixel 9 Pro XL `komodo`, GrapheneOS 2026080501 / Android 17): the tester
physically observed enforcement (held at 80% with the shield and state 4), the latch behavior, and — via the
0.3.2-beta0 report — that package detection works from app context while unprivileged key access is denied.
Shizuku-path writes are the same shell-UID mechanism the tester's adb commands proved. Record any new evidence in
the qualification ledger (`device-qualification` skill).

### LineageOS

LineageOS control requires **all** of: LineageOS (`DeviceInfo.isLineageOs`), the `lineagesettings` provider
present, the system user, and clearing the **enforcement evidence gate** for this exact build (a maintainer
codename, or the user's explicit opt-in on an unconfirmed build, and no refutation — see "Enforcement evidence gate"
below). The adapter *matches* every provider-carrying LineageOS build; what it may *do* there is decided by the
gate, not by a codename.

**Detect LineageOS with the `org.lineageos.android` system feature, never `ro.lineage.build.version`.** All five
`ro.lineage.*` properties are labelled `u:object_r:custom_version_prop:s0`, which SELinux denies to
`untrusted_app`. `SystemProperties.get` returns an *empty string* on denial instead of throwing, so the read fails
silently and a LineageOS device is indistinguishable from stock — which routed every LineageOS build to an OEM
adapter (verified on oriole / LineageOS 23.2 / Android 16). `hasSystemFeature` needs no `<queries>` entry and no
permission. `lineageOsVersion` remains a **secondary identity signal** — `isLineageOs` ORs it in so derivatives that
relabel the property still match — and is normally null on real hardware; it is not "diagnostics only".

`QUALIFIED_CODENAMES` survives as the **maintainer fast path** only (still empty): a codename there is the ONLY
route to the confirmed tier, since nothing Amply can observe confirms a cap (see below). It is deliberately no
longer what makes the adapter reachable, because HAL capability is
*build*-scoped — oriole exposed the LIMIT mode bit on LineageOS 20 and dropped it on 23.2 on identical hardware —
so a bare codename entry claims more than any single qualification run proves. Add one only with a qualified device
plus a ledger row, and only when you mean every build on that device.

LineageOS is **manufacturer-agnostic** (it runs on many OEMs), so the Lineage live/lab adapters are ordered
**before all OEM adapters** in `AdapterRegistry` — a LineageOS build on Samsung/Xiaomi/OnePlus hardware must never
be swallowed by a manufacturer-based lab adapter. A build **without** the settings provider does not match the live
adapter at all and falls to `LineageLabAdapter` (diagnostics/contribution), which keeps that ordering for it.

The three keys live in the private `content://lineagesettings/system` provider — **NOT** any AOSP `settings`
namespace. Modeled as `SettingNamespace.LINEAGE_SYSTEM`: **reads are unprivileged** (`LineageSettingsClient`,
ContentResolver — the provider declares no readPermission), **writes require Shizuku** (`content insert`, the shell
UID holds `lineageos.permission.WRITE_SETTINGS`; `WRITE_SECURE_SETTINGS` cannot write it). The adapter sets
`preferShizukuForWrites`, and `AutoWssGrantCoordinator` skips the WSS auto-grant for it (WSS is useless here).
Writable keys/domains (`LineageSettingWritePolicy`, independent of the adapter): `charging_control_enabled` ∈
{0,1}, `charging_control_mode` = 3 (LIMIT only; mode 0 is invalid, disabling is via enabled=0), and
`charging_control_charging_limit` ∈ {70,75,80,85,90,95}. Verification is `SYNC_READBACK` (read-back equality).

**Crucial gate rationale:** the setting can be written while the `vendor.lineage.health.IChargingControl` HAL never
actually limits (the `mIsLimitSet:false` class of bug) — setting readback does **not** prove hardware enforcement.
That is why control is never granted on "any LineageOS device": either the maintainer proved the hardware (a ledger
row), or the user accepted an explicitly unconfirmed build that Amply keeps watching for a refutation. The adapter also
**refuses** (reads
`Unknown(unrecognizedValue=true)`) any native state it cannot restore exactly — AUTO/CUSTOM schedule modes, off-tick
limits, or an absent/malformed `enabled` — so a temporary session never clobbers the user's own choice.

## Enforcement Evidence Gate

For adapters that set `ChargingAdapter.enforcementEvidenceRequired` (LineageOS and the candidate adapters), a
settings read-back is **not** a licence to offer control: it proves the ROM stored the value, not that the charging
hardware acts on it.
`AdapterRegistry.select()` therefore takes an explicit `EnforcementEvidenceState` — **no default**, so "the caller
forgot", "not read yet" and "genuinely nothing stored" cannot collapse into control-enabled — and resolves a tier in
this order: **REFUTED** (or a corrupt record, which may be one) → control off, contribution wanted; **CONFIRMED**
(a maintainer codename, and nothing else) → control as probed; **UNVERIFIED** (the user accepted the unconfirmed
build) → control as probed, but no surface may claim the cap is proven; otherwise **CANDIDATE** → control off.
Callers that only need adapter *capabilities* pass `EnforcementEvidenceState.Loading`, which can never enable
control. A probe that **already** refused control (secondary user, missing provider) short-circuits the whole
resolution: enforcement stays null and no surface offers an opt-in that could not change anything.

**Candidate adapters** (`ChargingAdapter.mappingVerified = false`) guess the value mapping itself, not just the
hardware's obedience, so the UNVERIFIED opt-in does not exist for them: `resolveEnforcement` ignores it and
`startEnforcementVerification()` refuses to record it. A candidate leaves CANDIDATE only through a guided-run pass
(`SELF_QUALIFIED`, below) and loses control to a refutation like any other adapter. A candidate session needs a
**verified** current state as its restore target (`SessionStartDecision.UnverifiedCurrentState` otherwise): every
fallback (last request, stored protective policy, adapter default) is a value the guessed mapping has not proven
it can put back. Candidates are matched only where `@CandidateAdaptersEnabled` (`ENABLE_QUALIFICATION_RUN`) holds;
elsewhere the registry skips them and the same-OEM lab adapter matches.

The gate governs **new control only**. A restore the user is already owed — the session restore, its rollback, boot
recovery of one — goes through `ChargingRepository.restorePersistent()`, which applies every adapter precondition
but not the evidence tier: an OTA mid-session changes the build identity, and refusing the owed protective write
would strand the device in the session's Unrestricted state. Its selection, `AdapterRegistry.selectForRestore()`,
also matches candidates **whatever the build flag says**, as do the lookups that restore depends on
(`restoreReadback()` for boot recovery's convergence check and the running session's native-change guard, and the
running session's observed URIs, override policy, plug latching and hardware decode in `ChargeSessionService`): a
session or run started on a beta must still restore after an update to a release build. Charge rules never activate
on a candidate adapter, passed or not (`RuleChargeGateway.supportedPolicyIds()` is empty there, from the cached
adapter facts), so no rule ever owes a restore through one, and the dashboard's conditions card and the rules
screen both say so, with no way there to add a rule or switch one on, nor before the adapter resolves (existing
ones can still be switched off or deleted); every rule write, restores included, stays on the gated
`applyTemporary()`.
`syncReadback()` itself and every other read stay flag-respecting. A guided run's own writes use
`selectForQualificationRun()` — ungated tier, but flag-respecting, since they are new control — and everything
that can arm or start something new stays on the flag-respecting selection. Before each run write
`applyForQualification` re-reads the setting inside the write lock and writes nothing if it no longer reads as the
run's previous command (or baseline before the first write) or reads as an unmapped native value; the runner ends
that run `CONFIGURATION_DRIFT`.

Pending recovery work is **not** automatically an owed restore, so every recovery target carries a persisted
`RecoveryOrigin` and `writeRecoveryTarget()` dispatches on it: `SESSION_RESTORE` takes the ungated path,
`USER_REQUEST` (a widget/tile persistent choice, which `setPersistentPolicy` persists *before* its write) stays on
the gated `reapplyPersistent()`. A fresh user write — `Unrestricted` included — must not reach a build the gate
refuses just because a process death turned it into recovery work. The field's default is the gated
`USER_REQUEST`, so a record from a build without it cannot bypass the gate either.

Evidence is produced by `charging/core/enforcement/`: a pure `EnforcementVerdictEngine` over the monitor's battery
ticks, persisted by `EnforcementEvidenceStore`. Three properties are load-bearing and must not be relaxed:

- **Observation can only refute, never confirm — `EnforcementVerdict` has exactly one value.** No passively
  observable signal distinguishes a cap hold from a thermal or weak-supply pause. `EXTRA_CHARGING_STATUS` == 4
  looked like one, but it is *session-scoped*: measured on a Pixel 6 / LineageOS 23.2, the extra read 4 while the
  device was actively charging at level 70 under an 80% cap — it means "limit mode is enabled for this plug
  session", exactly as `StatsLimitHitDetector`'s KDoc documents for Pixel. The only field that differs between a
  cap hold and a thermal pause is `EXTRA_STATUS`, which both produce. So Amply never claims a cap is verified from
  observation; the confirmed tier comes solely from physical qualification. Earning a real confirmation takes an
  active challenge, which is the guided run below, and its pass is a separate record, never a verdict here.
  **REFUTE keys on an upward level trend** through
  the cap from any starting level, needs no hardware signal, and deliberately ignores the reported battery status,
  which a ROM can misreport while charging past the limit.
- Evidence is scoped to a **composite build identity** (fingerprint + incremental + build time + provider version
  code, hashed). `Build.FINGERPRINT` alone is useless here: LineageOS spoofs it to stock.
- A refutation is **terminal** for its scope, and a corrupt record is treated as a refutation. Both are fail-closed
  on purpose — the one error this gate exists to prevent is claiming protection that isn't there.

`EnforcementRecorder` watches a build when the user opted in on a verified mapping (every tick evaluated, and kept
alive only while Amply's persistent journal holds a cap), or when its tier is `SELF_QUALIFIED` on any mapping —
always, whatever the journal says, since the licensed cap can be set natively — so a refutation can outrank a pass.
A self-qualified build is watched **within its licence**, an earlier opt-in included: a tick is evaluated only for a
`Verified` readback of a licensed policy, because a pass at 80 says nothing about a native 70. Any other tick
**resets** the climb instead of skipping it, as does any tick nothing observes (no adapter, secondary user,
observation disabled), so neither a native excursion the pass never exercised nor an unobserved gap can splice into
a refutation (worked example in `enforcementTickAction`'s KDoc). A stale opt-in on an unqualified candidate is
ignored here as in the gate: charging past a guessed cap refutes the guess, not the hardware.

## Guided Qualification Run

`charging/core/qualification/` is the **active** counterpart to the passive gate above: instead of watching, it
drives the cap and watches the hardware answer. Behind `BuildConfig.ENABLE_QUALIFICATION_RUN` (debug/beta only
until a real device pass), which also gates candidate-adapter selection: a run is the only way a candidate earns
control. `QualificationRunEngine`'s cut → resume → cut sequence is the "guided two-cap challenge"
`EnforcementVerdictEngine`'s KDoc names as the only way to earn a real confirmation.

Rules that must not be relaxed:

- **A phase timeout is `INCONCLUSIVE`, never `REFUTED`.** Refutation stays reachable only from an observed climb
  past the cap, with the same `OVERSHOOT_ALLOWANCE` the passive engine uses. A cold room or a weak charger must
  never permanently disable control on a working device.
- **A run may not refute a mapping it guessed.** On a candidate adapter the commanded value is an assumption — a
  One UI 6/7 device whose `protect_battery` means "cap at 85" charges past a commanded 80 while enforcing
  perfectly. That is `CAP_MISMATCH`, never a refutation. A number in its `observed_hold_percent` is a measured
  hold, possibly the first cut's, and not necessarily the level at which the mismatch was decided; `none` means no
  hold was confirmed. The level a climb crossed the band at is never evidence of an alternative cap.
- **A candidate's first cut must approach the cap from below**, because only a hold reached by climbing into the
  cap shows that the guessed value means that cap; a cut engaged above it shows only that charging stops. A
  candidate run starts at `cap - CANDIDATE_APPROACH_MARGIN` or lower (65 for an 80 cap; above it eligibility
  answers `ABOVE_APPROACH_START`) and charges up to that level with the cap off. A control phase that ends at or
  above cap − `OVERSHOOT_ALLOWANCE` (77 for an 80 cap), or at an unreadable level, is `APPROACH_OVERSHOT`, checked
  before the control's rate: a mode that stops wherever it is switched on would otherwise "hold" in the band. CUT_1
  therefore writes the cap below the band and anchors only at a readable level of at least cap − allowance, only
  after a settled reading below the band was seen (a first settled reading already at or above it is
  `APPROACH_OVERSHOT`: the climb was never observed), and only before `APPROACH_BUDGET_MILLIS` runs out
  (`NO_APPROACH`); its hold counts only at a readable level inside the band **77–82** (cap − allowance ≤ hold <
  cap + allowance, `CAP_MISMATCH` outside) and only if its whole hold window ends within
  `CANDIDATE_CUT_BUDGET_MILLIS`, judged on a sample at or before that deadline (a later one ends `NO_CUT`). The band's upper bound is the passive engine's refutation
  threshold, so a pass can never license a level observation would refute. CUT_2 follows the resume from above and
  only has to stop. All of these are inconclusive, never refuted.
- **A phase window is never re-anchored mid-phase, with one bounded exception.** Re-anchoring on activity
  reintroduces the "long enough without a big enough jump" logic that made a slow charge look like a stopped one.
  The exception is a candidate's CUT_1, which re-anchors on every valid level *rise* inside the band, measured
  against the last valid level rather than the anchor (79 → 78 → 79 restarts the window), so the hold is judged
  since the last rise rather than across the approach; a drop never re-anchors, a window anchored on a sample
  without a charge counter on a counter-signal run stays pending until an in-band sample carries one, and the
  phase is bounded from its write by `CANDIDATE_CUT_BUDGET_MILLIS` instead of the anchor-relative
  `PHASE_BUDGET_MILLIS`. Do not extend it to any other phase.
- **Configuration drift aborts without restoring.** Once a phase's write has settled, a `Verified` readback of
  another policy *or* an `Unknown(unrecognizedValue)` readback is `CONFIGURATION_DRIFT`; in PREFLIGHT, before any
  write, the same two conditions are checked against the run's captured baseline. A newer native choice must not
  be overwritten by the close-out restore. A read error or a merely last-requested state is not drift.
- **A pass is stored in its own record**, `qualification.result.v1`, never as a constant in `EnforcementVerdict`.
  The two record different things — passive observation versus a driven experiment with a protocol version, a run
  shape and a measurement signal — and only one of them can ever be positive. (An earlier version of this note
  claimed a positive constant there would be outright fail-open via a record that lost `algorithmVersion`; that
  was overstated, since such a record decodes as version 0 and is then scoped out by the algorithm-version check.
  The separation stands on the domain difference, not on that argument.) Bumping `ALGORITHM_VERSION` instead
  would be actively unsafe: `scope()` would read every existing version-2 record as `Absent`, silently
  un-refuting every already-refuted device.
  The new record's fail-closed guard is an explicit `protocolVersion` **plus a credibility check** — a one-constant
  *positive* enum has no safe default, so a record carrying only a matching build and protocol version would
  otherwise decode as a pass with no adapter, cap, signal or exercised policies. Its `Corrupt` state means **not
  qualified** — the opposite direction from the enforcement store's, and the same principle: the unreadable state
  is the restrictive one.
- **A pass licenses only the policies the run exercised** (`AdapterSupport.licensedPolicies`), enforced at both
  the display and the write path. A run writes two policies and proves nothing about the adapter's others, which
  matters most on a candidate device where the value mapping is itself a guess. A candidate run is single-cap, so
  its pass licenses exactly FixedLimit(80) and Unrestricted, the only two policies a candidate offers.
- **Every phase is judged against the run's own baseline rate**, never an absolute threshold. A fixed
  "charging has stopped" bar is simultaneously too high for a weak supply — a phone charging steadily at 100 mA
  sits under it forever and reads as held, which is a false pass — and meaningless on a battery whose capacity or
  reporting units are unknown. Do not reintroduce one.
- **`EnforcementStatus.SELF_QUALIFIED`, not `CONFIRMED`.** `CONFIRMED` means a maintainer physically qualified the
  device and earned a ledger row; a local pass is one user's device, one build, reset by an OTA. A refutation
  still outranks it.
- **`ChargingRepository.applyForQualification` requires a run token** matching a live `QualificationRunStore`
  record. It is ungated for the same reason `restorePersistent` is, and the token is what stops that from
  becoming a general bypass. Its writes are non-persistent, so the user's protective baseline and the reconnect
  gesture's arming basis survive the run.
- **The restore is registered before the first write**, as a `FullChargeStore` recovery target with
  `RecoveryOrigin.SESSION_RESTORE`, so process death and reboot are covered by the shipped boot recovery rather
  than anything new.
- **No write-allowlist change, ever, for this feature.** Every key and value a run writes is already in
  `SettingWritePolicy` / `LineageSettingWritePolicy`. If a future adapter needs a new one, that is a boundary
  change reviewed on its own merits, not a qualification-run change.

Excluded adapters and why: `policyLatchesAtPlug` (GrapheneOS, a future HONOR adapter) — mid-run writes have no
hardware effect until a replug, so the sequence is structurally impossible; Adaptive-only adapters (Xiaomi
HyperOS 2) — `enforcementIsConditional`, nothing to challenge on demand; Pixel — already maintainer-qualified with
a real hardware signal.

## Foreground Service Requirement

The temporary override uses a `specialUse` foreground service because dormant apps cannot reliably receive
power-disconnect broadcasts. Consequences to respect:

- Force-stopping Amply or revoking its privilege can prevent restoration of the protective policy.
- Porter's permission is an Android runtime permission: uninstalling Porter, or revoking Amply's grant in Porter,
  kills Amply's process. During a temporary session this can defer the protective restore until Amply next starts;
  interruption detection surfaces it, as it does a force-stop.
- **Google Play publication must stay gated on approval of the declared `specialUse` foreground-service use case.**

## Diagnostics

The Settings → Diagnostics workflow (Shizuku-only) captures before/after setting differences. Reports **redact common
identifiers**: changed settings outside the known charging keys stay withheld unless the user includes them, and
the full report is shown before it leaves the device. Besides setting differences, a report carries only device and
build identity (including the `Build.DEVICE` codename), app and capture metadata, and the contributor's own notes.
Never widen what a diagnostic report emits beyond that.

## Qualifying a new device / OEM

Adding or widening a live adapter requires **physical qualification**, not just a settings mapping — a setting can
read back correctly while the charging HAL never actually limits. Do not loosen or short-circuit a gate to "make it
work" on an unqualified device.

The full protocol, the ledger of physically-verified devices, and the per-OEM known gaps live in the
**`device-qualification` skill** (`.claude/skills/device-qualification/SKILL.md`). Read it before qualifying a
device, widening a gate, or adding a codename to an allowlist.
