# CLAUDE.md

This file provides guidance to AI coding assistants when working with code in this repository.

## About Amply

Amply is an **experimental Android controller for OEM battery charge-protection modes**. Its primary action
temporarily allows a full charge, then restores the user's protective policy at 100%, on unplug, or at a safety
timeout.

Several control adapters exist — six OEM adapters plus two custom-ROM adapters (LineageOS, GrapheneOS). **Pixel charging optimization** is capability-gated to Pixel 6a and newer phones on
Android 15+ when Google's charging-optimization controller is present. **Samsung battery protection** (global
`protect_battery` keys) is gated to verified One UI generations — One UI 8 multi-mode, and the legacy One UI 4/5
toggle — on the system user; One UI 6/7 and 9 get **candidate adapters** (see below). **Xiaomi charging
protection** (secure `security_pc_secure_protect_mode_key`) has two adapters: binary Adaptive/Unrestricted gated to the HyperOS 2.x ROM (`ro.mi.os.version.code == 2`), and a
HyperOS 3 three-mode variant adding a FixedLimit(80) hard cap — gated to HyperOS 3 **plus a qualified-codename
allowlist** (mode `2` is not HyperOS-3-wide and cannot be probed at runtime).
**OnePlus/ColorOS charging protection** (mutually-exclusive `system` keys `regular_/smart_charge_protection_switch_state`
= FixedLimit(80)/Adaptive) is gated to ColorOS 15 (`ro.build.version.oplusrom == 15`) across the Oplus family
(OnePlus/Oppo/Realme) — **writes require Shizuku** (system namespace); ColorOS 16 gets a candidate adapter.
**Candidate adapters** guess the value mapping (FixedLimit(80)/Unrestricted only, no reconnect gesture), are selected
only in debug/beta builds, and enable control only after the user's own guided qualification run passes on that
build (self-serve); release builds keep those generations diagnostics-only. **Nothing OS charge limit** (`system
nt_battery_health`, `0`/`2`/`3` = Unrestricted/FixedLimit(70)/FixedLimit(80); absent, `1` and `4` are refused) is
gated to the `com.nothing.feature` marker, a qualified (codename, model) pair (Phone (3a) Pro `Asteroids`/`A059P`)
and `sdk == 36` as the Nothing OS 4.x proxy (no app-readable Nothing OS version exists) on the system user —
**writes require Shizuku** (system namespace). **Lenovo battery protection** (`system battery_protected_charge`,
`0`/`1` = Unrestricted/FixedLimit(60); absent and other values are refused) is gated to a qualified (codename, model)
pair (Tab V7 `PB-6505M`/`Lenovo PB-6505M`) and `sdk == 28` on the system user, with no ROM marker — **writes
require Shizuku** (system namespace). **LineageOS charging control** (the private
`lineagesettings` provider, keys `charging_control_enabled`/`_mode`/`_charging_limit`) is manufacturer-agnostic —
it matches every LineageOS build that ships the provider (plus the system user), but control is gated on
**enforcement evidence for that build** (HAL enforcement is per-build, and a read-back proves only that the ROM
stored the value): a device stays a candidate with controls off until a maintainer qualified its codename or the
user explicitly enables control on an unconfirmed build, and loses them for good if the battery is seen charging
past the cap. Observation can only ever **refute** a cap, never confirm one — no passively observable signal tells
a cap hold from a thermal or weak-supply pause. **Reads are unprivileged
(ContentResolver), writes require Shizuku** (the shell UID holds `lineageos.permission.WRITE_SETTINGS`, which
`WRITE_SECURE_SETTINGS` does not cover). **GrapheneOS charge limit**
(`global battery_charge_limit`, binary FixedLimit(80)/Unrestricted) is gated to GrapheneOS identity (its
`app.grapheneos.*` core packages; no property/feature/fingerprint marker exists) plus the system user —
**reads AND writes require Shizuku**: GrapheneOS marks the key `@Protected`, denying it to all third-party
packages including WSS holders, with only the shell UID exempt. The ROM **latches the key at plug-session start**
(`policyLatchesAtPlug`), so external writes take effect at the next unplug→replug — handled by a
pending-until-replug verification state and a 30s session grace window; the reconnect gesture is unsupported
there. Other Pixels, Samsung on other One UI versions, unqualified Xiaomi devices, Oplus devices on neither ColorOS
15 nor 16, unqualified Nothing and Lenovo devices, and LineageOS builds without the settings provider remain
diagnostics-only. See the
qualification
ledger (`.claude/skills/device-qualification/`) for the verified devices and mappings.

Package: `eu.darken.amply`. License: GPL-3.0-or-later. Status: pre-launch (current version in `VERSION`).

## Project Shape

Single Gradle module (`:app`), flavors and build types are declared in `app/build.gradle.kts`. Two non-obvious
constraints:

- **Java**: build/test toolchain needs **JDK 21** (Robolectric requires it to emulate Android SDK 36); compiled
  bytecode still targets **Java 17** (`compileOptions`/`jvmTarget` in `app/build.gradle.kts`).
- **Every variant shares the single applicationId** `eu.darken.amply` — no build-type suffixes. Because signing
  certificates differ, installed variants are mutually exclusive on a device; switching requires an uninstall.

## Package Layout (feature/core/ui)

Under `app/src/main/java/eu/darken/amply/`:

- `charging/core` — policies, device capability checks, OEM adapters, WSS, Shizuku access (`access/shizuku`, `adapter`)
  ("Shizuku" here and in these docs means the Porter SDK privileged path, served by Porter or Shizuku v13+)
- `charging/core/enforcement` — the observed-enforcement gate: verdict engine, durable evidence, monitor watcher
- `charging/core/qualification` — the guided qualification run: an *active* cut → resume → cut challenge that
  proves the charging hardware obeys a cap, where the enforcement gate can only ever refute one
- `fullcharge/core` — temporary sessions, boot recovery, reconnect gesture
- `main/ui` — activity, onboarding, dashboard, settings, setup guide, `qualification`, `tile`, `widget`
- `diagnostics/core` + `diagnostics/ui` — "Help add support" contribution wizard: read-only multi-mode setting
  discovery + on-device privacy review
- `common` — shared DataStore owner (`AppDataStore`) and cross-feature primitives
- `common/datastore` — the `createValue()` settings DSL every preference facade is built on (`DataStoreValue`)
- `common/serialization` — the single `Json` plus `ChargePolicySerializer`, for JSON-backed setting records
- `common/theming` — brand, Material You, mode, contrast preferences
- `common/settings` — reusable hierarchical settings rows/sections
- `common/debug/logging` — opt-in debug sessions and logging backends

AIDL boundary: `app/src/main/aidl/eu/darken/amply/charging/core/access/shizuku/IChargingControlService.aidl`.

## Important File Locations

- `version.properties` + `VERSION` — versioning source of truth (parsed by the buildSrc `ProjectConfigPlugin`) and
  its drift mirror; bump via `tools/release/bump.sh`, never by hand
- `buildSrc/` — `ProjectConfig` (packageName/SDKs/version) plus shared build helpers
- `app/build.gradle.kts` — flavors, build types, signing wiring, dependencies
- `build.gradle.kts` (root) — plugin versions (AGP, KSP, Kotlin Compose, Hilt)
- `.github/workflows/code-checks.yml` — CI (builds + tests + lint for both flavors)
- `app/src/main/res/values/strings.xml` — base English strings; translations live in `values-<locale>/`, checked by
  `tools/i18n/check_translations.py`

## Rules

Always-loaded topic guidance lives in `.claude/rules/`:

- `architecture.md` — data flow, `ChargeObservation`, session/recovery, reconnect gesture, pitfalls
- `privileged-access.md` — Shizuku/WSS access paths, capability gates, AIDL safety boundary (read before touching control code)
- `build-commands.md` — gradle build/test/lint commands, flavors, build types
- `code-style.md` — Kotlin/Compose conventions, logging, DataStore
- `testing.md` — JUnit 5 + Kotest conventions (JUnit 4 only for Robolectric)
- `commit-guidelines.md` — commit/PR format and prefixes
- `localization.md` — string conventions, shipped locales, keeping translations in sync
- `agent-instructions.md` — sub-agent usage and working principles

Loaded on demand, as skills (`.claude/skills/`) — there are **no nested `CLAUDE.md` files** in this repo, all
guidance lives under `.claude/`:

- `oem-adapters` — per-OEM adapter detail (keys, value domains, write ordering, session overrides)
- `device-qualification` — physical qualification protocol, verified-device ledger, per-OEM known gaps
- `release` — versioning, `bump.sh`, signing, release workflows, store metadata + screenshots

## Safety Boundary (read first)

Amply has **no arbitrary shell API**. The Shizuku user service executes argument-separated commands, validates
namespaces and values, and **allowlists every writable setting**. The temporary override relies on a `specialUse`
foreground service because dormant apps cannot reliably receive power-disconnect broadcasts. Never widen the writable
allowlist, bypass the capability gate, or introduce a shell-string execution path. See `rules/privileged-access.md`.
