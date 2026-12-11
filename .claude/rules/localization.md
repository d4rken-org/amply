# Localization

## Current state

All user-facing text is extracted to string resources, and the app ships five translations besides the English base:
German (`values-de`), Spanish (`values-es`), Brazilian Portuguese (`values-pt-rBR`), Russian (`values-ru`) and
Simplified Chinese (`values-zh-rCN`). Hardcoded literals remain only in `@Preview` fixtures and in log-only messages;
duration units come from the `stats_duration_*` patterns via `durationUnits()`. Email subjects stay English
(`translatable="false"`) so reports land in the maintainer's inbox under a searchable title. The store listing
(`fastlane/metadata/android/`) is English-only.

`androidResources.generateLocaleConfig` derives the locale list for Android 13+'s per-app language setting from the
`values-*` folders; `app/src/main/res/resources.properties` declares the base as `en`.

## Keeping translations in sync

A change that adds or rewords a base string updates **every** translated locale in the same change; a reworded
string is retranslated, not left with the old meaning. Removing a base string removes it from every locale.

`tools/i18n/check_translations.py` checks structure, not meaning. Per locale listed in its `PLURAL_QUANTITIES`, in
every source set: the same keys as the base, the same `formatted` attribute, the same format tokens per string and
plural item (only `%%`, `%N$s` and `%N$d` are accepted; any other `%` in a formatted string fails), the locale's
plural categories, unescaped apostrophes and quotes, `...`, and a plain-language `values-xx`/`values-xx-rYY` folder
missing from `PLURAL_QUANTITIES`. It also fails a formatted base string holding a literal `%`, which needs
`formatted="false"`. CI (`check-translations` in `code-checks.yml`) runs the checker's own tests and then the
checker. Run both locally before pushing:

```bash
python3 -m unittest discover -s tools/i18n -p 'test_*.py'
python3 tools/i18n/check_translations.py          # every locale
python3 tools/i18n/check_translations.py ru       # one locale
```

Adding a locale also needs its plural categories in the script's `PLURAL_QUANTITIES`. Runtime resolution of
translated resources (plurals, single `%` signs, labels following a language change) is pinned by
`StringResourceFormatTest`.

Translation rules:

- Keep placeholders exact (`%1$s`, `%2$d`); reorder them within the sentence if the language needs it, never
  renumber. A literal percent is `%%` in formatted strings and a single `%` in `formatted="false"` ones.
- Every plural item keeps the count placeholder: Russian `one` also covers 21, 31, …
- Product, ROM and OEM names (Amply, Shizuku, Porter, One UI, HyperOS, ColorOS, …), settings keys and adb commands
  stay untranslated.
- Safety-relevant strings (whether a cap is enforced, confirmed, or restored) keep their exact claim strength.
- Strings marked `translatable="false"` appear only in the base file.

## Convention

- All user-facing text goes into `strings.xml`.
- Access from Compose/UI with `stringResource(R.string.…)` (or `context.getString(...)` off the UI thread).
- Use ordered placeholders for multi-argument strings: `%1$s is %2$d`.
- Use the ellipsis character `…`, not three dots `...`.

## String ID naming

Existing IDs are grouped by the surface they belong to (`session_notification_*`, `gesture_notification_*`,
`recovery_notification_*`, `tile_*`, `widget_*`). Follow that pattern:

- Prefix with the feature/surface (`dashboard_`, `setup_`, `settings_`, `diagnostics_`).
- Name by intent, not widget type — postfix actions with `_action` rather than prefixing `button_`.
- Set `formatted="false"` on strings that contain a literal `%` but no format args (as existing entries do).

## Resource location

- `app/src/main/res/values/strings.xml` — base English strings shared by both flavors.
- `app/src/foss/res/values/strings.xml` and `app/src/gplay/res/values/strings.xml` — flavor-specific strings.
- Translations sit in the matching source set under `values-<locale>/strings.xml`.
