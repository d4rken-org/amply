import tempfile
import unittest
from pathlib import Path

import check_translations as ct

BASE = """<resources>
    <string name="plain">Restore now</string>
    <string name="limit">Limit to %1$d%%</string>
    <string name="literal" formatted="false">Charge to 100% once</string>
    <string name="separator">", "</string>
    <string name="fixed" translatable="false">FOSS</string>
    <plurals name="count">
        <item quantity="one">%1$d recording</item>
        <item quantity="other">%1$d recordings</item>
    </plurals>
</resources>
"""

GOOD_DE = """<resources>
    <string name="plain">Jetzt wiederherstellen</string>
    <string name="limit">Auf %1$d%% begrenzen</string>
    <string name="literal" formatted="false">Einmal auf 100% laden</string>
    <string name="separator">", "</string>
    <plurals name="count">
        <item quantity="one">%1$d Aufnahme</item>
        <item quantity="other">%1$d Aufnahmen</item>
    </plurals>
</resources>
"""

STRAY_PERCENT = "has a % that is not %%, %N$s or %N$d"


class CheckTranslationsTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.root = Path(self._tmp.name)
        self.write("main", "values", BASE)

    def write(self, source_set, folder, content):
        path = self.root / f"app/src/{source_set}/res/{folder}/strings.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def check_de(self, content):
        self.write("main", "values-de", content)
        return ct.check_locale("de", self.root)

    def assert_reported(self, problems, fragment):
        self.assertTrue(any(fragment in p for p in problems), problems)

    def test_clean_translation_passes(self):
        self.assertEqual(self.check_de(GOOD_DE), [])

    def test_missing_and_extra_keys(self):
        broken = GOOD_DE.replace('<string name="plain">Jetzt wiederherstellen</string>', "")
        broken = broken.replace("</resources>", '<string name="fixed">FOSS</string></resources>')
        problems = self.check_de(broken)
        self.assertIn("main/values-de: missing plain", problems)
        self.assertIn("main/values-de: fixed is not a translatable base string", problems)

    def test_dropped_placeholder(self):
        self.assert_reported(self.check_de(GOOD_DE.replace("Auf %1$d%% begrenzen", "Begrenzen")), "limit placeholders")

    def test_stray_percent_in_formatted_string(self):
        problems = self.check_de(GOOD_DE.replace("Auf %1$d%% begrenzen", "Auf %1$d%% begrenzen (100%)"))
        self.assert_reported(problems, f"limit {STRAY_PERCENT}")

    def test_percent_before_a_word_is_not_a_literal_percent(self):
        self.assert_reported(self.check_de(GOOD_DE.replace("Auf %1$d%% begrenzen", "Auf %1$d% sicher")), STRAY_PERCENT)

    def test_unsupported_conversion(self):
        self.assert_reported(self.check_de(GOOD_DE.replace("Auf %1$d%%", "Auf %1$q%%")), STRAY_PERCENT)

    def test_double_percent_in_unformatted_string(self):
        problems = self.check_de(GOOD_DE.replace("auf 100% laden", "auf 100%% laden"))
        self.assertIn('main/values-de: literal is formatted="false", write a single %', problems)

    def test_prose_percent_in_unformatted_string_is_fine(self):
        self.assertEqual(self.check_de(GOOD_DE.replace("auf 100% laden", "zu 100% sicher laden")), [])

    def test_placeholder_introduced_into_unformatted_string(self):
        problems = self.check_de(GOOD_DE.replace("auf 100% laden", "auf %1$d% laden"))
        self.assertIn("main/values-de: literal placeholders differ from the base", problems)

    def test_formatted_attribute_must_match(self):
        problems = self.check_de(GOOD_DE.replace('name="literal" formatted="false"', 'name="literal"'))
        self.assert_reported(problems, "literal formatted=None, base has 'false'")

    def test_every_plural_item_keeps_the_count(self):
        self.assert_reported(self.check_de(GOOD_DE.replace("%1$d Aufnahme<", "Eine Aufnahme<")), "count[one] placeholders")

    def test_plural_quantities_follow_the_locale(self):
        problems = self.check_de(GOOD_DE.replace('<item quantity="one">%1$d Aufnahme</item>', ""))
        self.assert_reported(problems, "count quantities ['other']")

    def test_escaping(self):
        self.assertEqual(ct._escape_problems("Don\\'t"), [])
        self.assertEqual(ct._escape_problems('"Don\'t"'), [])
        self.assertEqual(ct._escape_problems('", "'), [])
        self.assertEqual(ct._escape_problems('Say \\"hi\\"'), [])
        self.assertEqual(ct._escape_problems("Don't"), ["unescaped apostrophe, write \\'"])
        self.assertEqual(ct._escape_problems('Say "hi" now'), ['unescaped double quote, write \\"'])
        self.assertEqual(ct._escape_problems("@string/x"), ["leading @ or ? must be escaped"])
        self.assertEqual(ct._escape_problems("Wait..."), ["use … instead of ..."])

    def test_escaping_counts_backslash_runs(self):
        # An even run escapes only backslashes, so the quote or apostrophe after it is unescaped.
        self.assertEqual(ct._escape_problems('a \\\\" b'), ['unescaped double quote, write \\"'])
        self.assertEqual(ct._escape_problems("a \\\\' b"), ["unescaped apostrophe, write \\'"])
        self.assertEqual(ct._escape_problems('a \\\\\\" b'), [])
        self.assertEqual(ct._escape_problems("a \\\\\\' b"), [])

    def test_markup_attributes_are_not_display_text(self):
        tagged = (
            '<string name="tagged" xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">'
            '<xliff:g id="n">%1$d</xliff:g> {}</string></resources>'
        )
        self.write("main", "values", BASE.replace("</resources>", tagged.format("left")))
        self.assertEqual(self.check_de(GOOD_DE.replace("</resources>", tagged.format("übrig"))), [])

    def test_unparseable_file(self):
        problems = self.check_de("<resources><string name=")
        self.assertTrue(problems[0].startswith("main/values-de: XML parse error"), problems)

    def test_base_string_with_a_literal_percent_must_be_unformatted(self):
        self.write("main", "values", BASE.replace("</resources>", '<string name="hint">Keep 80% safe</string></resources>'))
        self.assert_reported(ct.check_base(self.root), "main/values: hint has a %")

    def test_run_checks_every_shipped_locale_and_reports_unknown_folders(self):
        self.write("main", "values-de", GOOD_DE)
        self.write("gplay", "values", BASE)
        self.write("gplay", "values-fr", GOOD_DE)
        problems = ct.run([], self.root)
        self.assertIn("values-fr: locale not in PLURAL_QUANTITIES", problems)
        self.assertIn("gplay/values-de: file missing", problems)
        self.assertIn("main/values-ru: file missing", problems)

    def test_run_fails_without_a_main_base(self):
        with tempfile.TemporaryDirectory() as empty:
            self.assertEqual(ct.run([], Path(empty)), ["main/values: base strings.xml missing"])

    def test_translation_without_base_in_its_source_set(self):
        self.write("foss", "values-de", GOOD_DE)
        self.assertIn("foss/values-de: no base values/strings.xml in foss", self.check_de(GOOD_DE))


if __name__ == "__main__":
    unittest.main()
