# Build Commands

Single module (`:app`), two flavors (`foss`, `gplay`), three build types (`debug`, `beta`, `release`). Use the Gradle
wrapper (`./gradlew`). Build/test on **JDK 21** (Robolectric needs it for Android SDK 36); compiled bytecode targets
**Java 17**. CI runs on JDK 21 (`.github/workflows/code-checks.yml`).

## Build

```bash
# Debug APKs
./gradlew assembleFossDebug
./gradlew assembleGplayDebug

# Release APKs (minified; signed when signing material is present, unsigned otherwise — see the `release` skill)
./gradlew assembleFossRelease
./gradlew assembleGplayRelease

# Clean
./gradlew clean
```

## Test

```bash
# Unit tests per flavor (JVM + Robolectric)
./gradlew testFossDebugUnitTest
./gradlew testGplayDebugUnitTest

# Most of what CI runs (it also compiles the screenshot sources and checks the release tooling,
# see .github/workflows/code-checks.yml)
./gradlew testFossDebugUnitTest testGplayDebugUnitTest \
  lintVitalFossBeta lintVitalFossRelease lintVitalGplayBeta lintVitalGplayRelease \
  assembleFossDebug assembleGplayDebug
bash fastlane/check_metadata_length.sh
python3 -m unittest discover -s tools/i18n -p 'test_*.py'
python3 tools/i18n/check_translations.py
```

## Lint

```bash
./gradlew lintFossDebug
./gradlew lintGplayDebug
```

## Play Store Screenshots

Rendered from `@Preview` composables on the JVM — see the `release` skill.

## Install & Inspect

```bash
adb install app/build/outputs/apk/foss/debug/app-foss-debug.apk

# Amply logs use the AMP: tag prefix
adb logcat | grep AMP:

# All variants share the single applicationId (variants are mutually exclusive on a device)
adb shell pm clear eu.darken.amply
```

## Context Management

Per the project's global rules, run gradle builds/tests through the **`devtools:build-runner`** agent (Task tool)
rather than directly, so verbose output stays out of the main conversation. It should report only pass/fail,
compilation errors with file:line, and warning counts. Run gradle directly in the main context only when the user
explicitly asks for full output.

## Pitfalls

- **Plugin versions live in the root `build.gradle.kts`** (AGP, KSP, Kotlin Compose plugin, Hilt) — all applied with
  `apply false` and pulled into `:app`. Keep KSP and the Kotlin Compose plugin compatible with the Kotlin toolchain.
- The Porter SDK (`sdk` + `shizuku-compat`) comes from JitPack, restricted by `includeGroup` in `settings.gradle.kts`.
  Never let `shizuku-compat` coexist with `dev.rikka.shizuku:provider`: both ship `moe.shizuku.api.BinderContainer`
  and the app crashes on launch.
- `buildFeatures { aidl = true; buildConfig = true; compose = true }` are all enabled — the Shizuku `IChargingControlService.aidl`
  and `BuildConfig.ENABLE_PIXEL_LAB_ADAPTER` depend on this.
- `testOptions.unitTests.isIncludeAndroidResources = true` — Robolectric tests can read resources.
- CI (`.github/workflows/code-checks.yml`) is matrix-based (CAPod-style): `lintVital{Foss,Gplay}{Beta,Release}`,
  `assemble{Foss,Gplay}Debug`, `test{Foss,Gplay}DebugUnitTest`, plus a fastlane metadata length check and a
  translation check. A change that only compiles under one flavor still fails CI, and lintVital compiles the
  beta/release sources — but CI does **not** run R8 packaging. Run
  `./gradlew assembleFossRelease assembleGplayRelease` locally before a release.
