#!/usr/bin/env python3
"""Check every translated strings.xml against its base values/strings.xml.

Usage: tools/i18n/check_translations.py [locale-qualifier ...]   e.g. de pt-rBR
Without arguments it checks every locale in PLURAL_QUANTITIES, in every source set, and fails on a
plain-language locale folder (values-xx or values-xx-rYY) that is not listed there.
Exits non-zero on any problem.
"""
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE_SETS = ("main", "gplay", "foss")

# The shipped locales, with the CLDR plural categories Android resolves for each.
PLURAL_QUANTITIES = {
    "de": {"one", "other"},
    "es": {"one", "many", "other"},
    "pt-rBR": {"one", "many", "other"},
    "ru": {"one", "few", "many", "other"},
    "zh-rCN": {"other"},
}

# The only format tokens Amply's strings use. Any other % in a formatted string is an error: Android
# formats it, so "80% sicher" is the specifier "% s" and "(100%)" throws.
FORMAT_TOKEN = re.compile(r"%%|%\d+\$[sd]")
# In formatted="false" strings a lone % is prose; only something that looks like an argument counts.
RAW_PLACEHOLDER = re.compile(r"%(?:\d+\$)?[sd]")
LOCALE_DIR = re.compile(r"^values-([a-z]{2,3}(?:-r[A-Z]{2})?)$")


class Entry:
    def __init__(self, el):
        self.kind = el.tag
        self.translatable = el.get("translatable") != "false"
        self.formatted_attr = el.get("formatted")
        self.formatted = self.formatted_attr != "false"
        if el.tag == "plurals":
            self.items = {i.get("quantity"): "".join(i.itertext()) for i in el.findall("item")}
        else:
            self.items = {"": "".join(el.itertext())}


def _load(path):
    return {el.get("name"): Entry(el) for el in ET.parse(path).getroot()}


def _format_tokens(text):
    """The format tokens of a formatted string, or None if it holds a % that is not one."""
    tokens = []
    pos = text.find("%")
    while pos != -1:
        m = FORMAT_TOKEN.match(text, pos)
        if not m:
            return None
        tokens.append(m.group())
        pos = text.find("%", m.end())
    return Counter(tokens)


def _escape_problems(text):
    """Android drops an unescaped `"` and keeps what it encloses verbatim, apostrophes included."""
    problems = []
    quotes = []
    escaped = False
    for i, ch in enumerate(text):
        if escaped:
            escaped = False
        elif ch == "\\":
            escaped = True
        elif ch == '"':
            quotes.append(i)
        elif ch == "'" and len(quotes) % 2 == 0 and "unescaped apostrophe, write \\'" not in problems:
            problems.append("unescaped apostrophe, write \\'")
    # Amply only quotes a whole value, to keep its surrounding spaces (e.g. ", "). Anywhere else an
    # unescaped quote is almost always a literal quote that Android would silently drop.
    if quotes and quotes != [0, len(text) - 1]:
        problems.append('unescaped double quote, write \\"')
    if text.lstrip()[:1] in ("@", "?"):
        problems.append("leading @ or ? must be escaped")
    if "..." in text:
        problems.append("use … instead of ...")
    return problems


def _format_problems(label, base_text, text, formatted):
    if not formatted:
        problems = []
        if "%%" in text:
            problems.append(f"{label} is formatted=\"false\", write a single %")
        if Counter(RAW_PLACEHOLDER.findall(text)) != Counter(RAW_PLACEHOLDER.findall(base_text)):
            problems.append(f"{label} placeholders differ from the base")
        return problems
    have = _format_tokens(text)
    if have is None:
        return [f"{label} has a % that is not %%, %N$s or %N$d (a literal percent is %%)"]
    want = _format_tokens(base_text)
    if want is not None and have != want:
        return [f"{label} placeholders {dict(have)}, base has {dict(want)}"]
    return []


def check_base(root=ROOT):
    """Formatted base strings must only hold supported tokens, or every locale inherits the problem."""
    problems = []
    for source_set in SOURCE_SETS:
        path = root / f"app/src/{source_set}/res/values/strings.xml"
        if not path.exists():
            continue
        for name, entry in _load(path).items():
            if not entry.formatted:
                continue
            for quantity, text in entry.items.items():
                if _format_tokens(text) is None:
                    label = f"{name}[{quantity}]" if quantity else name
                    problems.append(
                        f"{source_set}/values: {label} has a % that is not %%, %N$s or %N$d"
                        " (literal-percent strings without arguments need formatted=\"false\")"
                    )
    return problems


def check_locale(locale, root=ROOT):
    problems = []
    for source_set in SOURCE_SETS:
        base_path = root / f"app/src/{source_set}/res/values/strings.xml"
        path = root / f"app/src/{source_set}/res/values-{locale}/strings.xml"
        where = f"{source_set}/values-{locale}"
        if not base_path.exists():
            if path.exists():
                problems.append(f"{where}: no base values/strings.xml in {source_set}")
            continue
        base = {k: v for k, v in _load(base_path).items() if v.translatable}
        if not path.exists():
            problems.append(f"{where}: file missing")
            continue
        try:
            translated = _load(path)
        except ET.ParseError as e:
            problems.append(f"{where}: XML parse error: {e}")
            continue
        problems += [f"{where}: missing {k}" for k in sorted(base.keys() - translated.keys())]
        problems += [f"{where}: {k} is not a translatable base string" for k in sorted(translated.keys() - base.keys())]
        for name in sorted(base.keys() & translated.keys()):
            b, t = base[name], translated[name]
            if b.kind != t.kind:
                problems.append(f"{where}: {name} is a {t.kind}, base is a {b.kind}")
                continue
            if b.formatted_attr != t.formatted_attr:
                problems.append(f"{where}: {name} formatted={t.formatted_attr!r}, base has {b.formatted_attr!r}")
            if b.kind == "plurals":
                wanted = PLURAL_QUANTITIES.get(locale)
                if wanted is None:
                    problems.append(f"{where}: no plural rule for {locale}, add it to PLURAL_QUANTITIES")
                elif set(t.items) != wanted:
                    problems.append(f"{where}: {name} quantities {sorted(t.items)}, expected {sorted(wanted)}")
            for quantity, text in t.items.items():
                label = f"{name}[{quantity}]" if quantity else name
                # Every plural item keeps the base's count: Russian "one" also covers 21, 31, ...
                base_text = b.items.get("other", "") if b.kind == "plurals" else b.items[""]
                if not text.strip():
                    problems.append(f"{where}: {label} is empty")
                    continue
                problems += [f"{where}: {p}" for p in _format_problems(label, base_text, text, b.formatted)]
                problems += [f"{where}: {label} {p}" for p in _escape_problems(text)]
    return problems


def discover_locales(root=ROOT):
    found = set()
    for source_set in SOURCE_SETS:
        res = root / f"app/src/{source_set}/res"
        if not res.is_dir():
            continue
        for d in res.iterdir():
            m = LOCALE_DIR.match(d.name)
            if m and (d / "strings.xml").exists():
                found.add(m.group(1))
    return found


def run(locales, root=ROOT):
    if not (root / "app/src/main/res/values/strings.xml").exists():
        return ["main/values: base strings.xml missing"]
    problems = check_base(root)
    if not locales:
        unknown = discover_locales(root) - PLURAL_QUANTITIES.keys()
        problems += [f"values-{u}: locale not in PLURAL_QUANTITIES" for u in sorted(unknown)]
        locales = sorted(PLURAL_QUANTITIES)
    for locale in locales:
        problems += check_locale(locale, root)
    return problems


def main():
    problems = run(sys.argv[1:])
    for p in problems:
        print(p)
    print(f"{len(problems)} problem(s)")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
