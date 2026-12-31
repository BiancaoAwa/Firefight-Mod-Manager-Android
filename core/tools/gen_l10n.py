# -*- coding: utf-8 -*-
"""Generate the manager strings from the l10n_*.py tables into the apktool project.

Usage:
    python tools/gen_l10n.py

Output:
    work/v1341/res/values/ffm_strings.xml            <- English (default, all keys)
    work/v1341/res/values-<locale>/ffm_strings.xml   <- one file per language (missing keys fall back to English)

Only new files are written; the existing res/values*/strings.xml of the original APK is
left alone. work/v1341/res/values/public.xml already exists, so aapt2 keeps the existing
resource ids and the new strings get new ones.
"""

import os
import re
import sys
from xml.sax.saxutils import escape

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RES = os.path.join(ROOT, "work", "v1341", "res")
SRC = os.path.join(ROOT, "src")

sys.path.insert(0, HERE)
from l10n_data import EN, EN_KEYS, T  # noqa: E402
from l10n_extra import EN_EXTRA, T_EXTRA  # noqa: E402
from l10n_round3 import EN_R3, T_R3  # noqa: E402
from l10n_round4 import EN_R4, T_R4  # noqa: E402
from l10n_round5 import EN_R5, T_R5  # noqa: E402
from l10n_round6 import EN_R6, T_R6  # noqa: E402
from l10n_round7 import EN_R7, T_R7  # noqa: E402
from l10n_round8 import EN_R8, T_R8  # noqa: E402
from l10n_round9 import EN_R9, T_R9  # noqa: E402
from l10n_round10 import EN_R10, T_R10  # noqa: E402

# Round 2 keys (language switching / custom maps / merged main menu) are merged here so
# the 79 KB l10n_data.py does not have to be edited.
EN = list(EN) + list(EN_EXTRA)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_EXTRA.items():
    T.setdefault(_loc, {}).update(_d)

# Round 3 keys (the real UI rewrite).
EN = list(EN) + list(EN_R3)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R3.items():
    T.setdefault(_loc, {}).update(_d)

# Round 4 keys (one scrolling list / search / numbering / jump).
EN = list(EN) + list(EN_R4)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R4.items():
    T.setdefault(_loc, {}).update(_d)

# Round 5: no new English key, it only completes languages that covered part of the keys
# (EN_R5 is empty).
EN = list(EN) + list(EN_R5)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R5.items():
    T.setdefault(_loc, {}).update(_d)

# Round 6 keys (about page rework / help text / the exit prompt).
EN = list(EN) + list(EN_R6)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R6.items():
    T.setdefault(_loc, {}).update(_d)

# Round 7 keys (mod package reading: import verdicts, warnings, details page).
EN = list(EN) + list(EN_R7)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R7.items():
    T.setdefault(_loc, {}).update(_d)

# Round 8 key (direct launch takeover: the header button that starts the game).
EN = list(EN) + list(EN_R8)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R8.items():
    T.setdefault(_loc, {}).update(_d)

# Round 9 keys (manager 0.2.0: single list order, stacked mods, prerequisites, import report).
EN = list(EN) + list(EN_R9)
EN = list(EN) + list(EN_R10)
EN_KEYS = [k for k, _v in EN]
for _loc, _d in T_R9.items():
    T.setdefault(_loc, {}).update(_d)
for _loc, _d in T_R10.items():
    T.setdefault(_loc, {}).update(_d)

# Resource name validity: ffm_<key> must be lower-case letters/digits/underscore
NAME_RE = re.compile(r"^[a-z][a-z0-9_]*$")

# Resource folder aliases: Java's Locale maps the old ISO codes to legacy ones ("id" -> "in",
# "he" -> "iw"), and Android resource matching then looks in values-in / values-iw. Emit the
# same strings under both spellings so the language picker and the system locale agree.
LOCALE_ALIASES = {
    "id": ("id", "in"),
    "he": ("he", "iw"),
}

# Java Formatter conversions; t/T take one extra date/time suffix character.
_CONVERSIONS = "bBhHsScCdoxXeEfgGaAtT%n"
_BIDI = set("\u061c\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069")


def fmt_specs(s):
    """Parse printf-style conversions of a Java format string.

    Returns a sorted list of (argument position, conversion letter); raises ValueError on
    an unterminated or unknown conversion. %% is skipped, %n takes no argument and the
    < flag reuses the previous argument. Automatic (unindexed) and indexed conversions
    must not be mixed in one string.
    """
    specs = []
    auto = 0
    last = 0
    seen_auto = False
    seen_index = False
    i = 0
    n = len(s)
    while i < n:
        if s[i] != "%":
            i += 1
            continue
        start = i
        i += 1
        if i < n and s[i] == "%":
            i += 1
            continue
        m = re.match(r"(\d+)\$", s[i:])
        pos = None
        if m:
            pos = int(m.group(1))
            i += len(m.group(0))
        flag_start = i
        while i < n and s[i] in "-#+ 0,(":
            i += 1
        flags = s[flag_start:i]
        while i < n and s[i].isdigit():
            i += 1
        if i < n and s[i] == ".":
            i += 1
            while i < n and s[i].isdigit():
                i += 1
        if i >= n or s[i] not in _CONVERSIONS:
            raise ValueError("bad conversion at %d: %r" % (start, s[start:start + 8]))
        conv = s[i]
        i += 1
        if conv in "tT":
            if i >= n:
                raise ValueError("date conversion without suffix at %d" % start)
            i += 1
        if conv in "%n":
            continue
        if "<" in flags:
            pos = last if last else 1
            seen_index = True
        elif pos is not None:
            seen_index = True
            last = pos
        else:
            auto += 1
            pos = auto
            last = pos
            seen_auto = True
        specs.append((pos, conv))
    if seen_auto and seen_index:
        raise ValueError("mixed indexed and automatic conversions")
    return sorted(specs)


def android_escape(v):
    """Escape for aapt2's <string> syntax.

    aapt2 treats an apostrophe as a syntax character: an unescaped ' fails the build with
    `error: unescaped apostrophe in string` (French/Italian/Turkish all hit this).
    A backslash is itself an escape prefix, so it has to be escaped first; a leading
    @ or ? would be read as a resource reference.

    aapt2 also collapses runs of spaces and trims leading/trailing spaces of an unquoted
    string, so a label like "Installed mods: " lost its trailing space and rendered as
    "Installed mods:3". Spaces on a boundary or in a run longer than one, tabs, carriage
    returns and control characters are therefore emitted as backslash escapes, which aapt2
    keeps verbatim.
    """
    out = []
    n = len(v)
    i = 0
    while i < n:
        ch = v[i]
        if ch == " ":
            j = i
            while j < n and v[j] == " ":
                j += 1
            run = j - i
            if i == 0 or j == n or run > 1:
                out.append("\\u0020" * run)
            else:
                out.append(" ")
            i = j
            continue
        if ch == "\\":
            out.append("\\\\")
        elif ch == "'":
            out.append("\\'")
        elif ch == '"':
            out.append('\\"')
        elif ch == "\n":
            out.append("\\n")
        elif ch == "\t":
            out.append("\\t")
        elif ch == "\r":
            out.append("\\u000d")
        else:
            cp = ord(ch)
            if cp < 0x20 or 0x7F <= cp <= 0x9F or ch in _BIDI or cp > 0xFFFF:
                if cp > 0xFFFF:
                    out.append(ch)
                else:
                    out.append("\\u%04x" % cp)
            else:
                out.append(ch)
        i += 1
    s = "".join(out)
    if s[:1] in ("@", "?"):
        s = "\\" + s
    elif s[:1] == "#":
        s = "\\u0023" + s[1:]
    return escape(s)


def xml_file(path, items):
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             "<!-- Firefight Mod Manager localization (generated by tools/gen_l10n.py) -->",
             "<resources>"]
    for k, v in items:
        lines.append('    <string name="ffm_%s">%s</string>' % (k, android_escape(v)))
    lines.append("</resources>")
    lines.append("")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))


def java_keys():
    """Literal keys passed to t("key") / t(c, "key") / tf("key", ...) / t(key: this) in Java."""
    found = set()
    pat = re.compile(r'\bt(?:f)?\(\s*(?:"([a-zA-Z0-9_]+)"(?!\s*\+)'
                     r'|(?:this|[a-zA-Z_][\w.]*)\s*,\s*"([a-zA-Z0-9_]+)"(?!\s*\+))')
    for dirpath, _dirs, files in os.walk(SRC):
        for fn in files:
            if not fn.endswith(".java"):
                continue
            with open(os.path.join(dirpath, fn), encoding="utf-8") as f:
                for m in pat.finditer(f.read()):
                    found.add(m.group(1) or m.group(2))
    return found


def java_format_keys():
    """Keys whose format string is passed through tf(...) (including the ternary key pick)."""
    found = set()
    key_re = re.compile(r'"([a-zA-Z0-9_]+)"')
    for dirpath, _dirs, files in os.walk(SRC):
        for fn in files:
            if not fn.endswith(".java"):
                continue
            with open(os.path.join(dirpath, fn), encoding="utf-8") as f:
                text = f.read()
            for m in re.finditer(r'\btf\(\s*([^,]*?)\s*,', text, re.S):
                found.update(key_re.findall(m.group(1)))
    return found


def pack_codes():
    """ERR_* / WARN_* codes of ModPack.java whose mm_err_/mm_warn_ texts must exist."""
    out = []
    path = os.path.join(SRC, "com", "windowsgames", "firefight", "ModPack.java")
    try:
        with open(path, encoding="utf-8") as f:
            text = f.read()
    except OSError:
        return out
    for m in re.finditer(r'static final String ((?:ERR|WARN)_[A-Z0-9_]+)\s*=\s*"([^"]+)"', text):
        out.append((m.group(1), m.group(2)))
    return out


def main():
    errors = []
    for k in EN_KEYS:
        if not NAME_RE.match("ffm_" + k):
            errors.append("invalid resource name: ffm_" + k)
    if len(set(EN_KEYS)) != len(EN_KEYS):
        errors.append("duplicate key in EN")

    # Text hygiene: no control characters / bidi overrides / raw line breaks in the tables.
    for loc, d in [("en", dict(EN))] + sorted(T.items()):
        for k, v in d.items():
            if not isinstance(v, str):
                errors.append("%s.%s is not a string" % (loc, k))
                continue
            for ch in v:
                cp = ord(ch)
                if ch in "\t\r\n" or cp < 0x20 or 0x7F <= cp <= 0x9F or ch in _BIDI \
                        or 0xD800 <= cp <= 0xDFFF or cp in (0x2028, 0x2029):
                    errors.append("%s.%s contains control character U+%04X" % (loc, k, cp))
                    break

    # Format placeholders: every translation must keep exactly the conversions of English.
    en_specs = {}
    for k, v in EN:
        try:
            en_specs[k] = fmt_specs(v)
        except ValueError as e:
            errors.append("en.%s: %s" % (k, e))
            continue
        if en_specs[k]:
            # Positions must be contiguous 1..n so String.format never sees a hole.
            positions = sorted(set(p for p, _c in en_specs[k]))
            if positions != list(range(1, len(positions) + 1)):
                errors.append("en.%s: non-contiguous argument positions %s" % (k, positions))
    for loc in sorted(T):
        for k, v in T[loc].items():
            if k not in en_specs or not isinstance(v, str):
                continue
            try:
                tr = fmt_specs(v)
            except ValueError as e:
                errors.append("%s.%s: %s" % (loc, k, e))
                continue
            if tr != en_specs[k]:
                errors.append("%s.%s: placeholders %s do not match English %s"
                              % (loc, k, tr, en_specs[k]))
    tf_keys = java_format_keys()
    for k, specs in en_specs.items():
        if specs and k not in tf_keys:
            errors.append("en.%s has placeholders but is not passed through tf(...)" % k)

    # Data integrity: a language may only carry keys that exist in EN
    for loc, d in T.items():
        for k in d:
            if k not in EN_KEYS:
                errors.append("%s uses a key that is not in EN: %s" % (loc, k))

    # Error and warning codes of the package reader must all have a display text.
    for name, code in pack_codes():
        key = ("mm_err_" if name.startswith("ERR_") else "mm_warn_") + code
        if key not in EN_KEYS:
            errors.append("ModPack.%s has no localization key %s" % (name, key))

    # Every key used by Java must be defined
    used = java_keys()
    for k in sorted(used):
        if k not in EN_KEYS:
            errors.append("used by Java but not defined in EN: %s" % k)

    if errors:
        print("validation failed:")
        for e in errors:
            print("  -", e)
        return 1

    os.makedirs(os.path.join(RES, "values"), exist_ok=True)
    xml_file(os.path.join(RES, "values", "ffm_strings.xml"), EN)
    total = len(EN_KEYS)
    print("values/ (en)            %3d/%3d keys" % (total, total))

    rows = []
    for loc in sorted(T):
        d = T[loc]
        items = [(k, d[k]) for k in EN_KEYS if k in d]
        for alias in LOCALE_ALIASES.get(loc, (loc,)):
            out_dir = os.path.join(RES, "values-" + alias)
            os.makedirs(out_dir, exist_ok=True)
            xml_file(os.path.join(out_dir, "ffm_strings.xml"), items)
        rows.append((loc, len(d)))
        print("values-%-16s %3d/%3d keys" % (loc, len(d), total))

    print("\nlanguages: %d (+ default English)" % len(rows))
    print("keys actually referenced by Java: %d, all covered" % len(used))
    print("format strings checked: %d" % sum(1 for v in en_specs.values() if v))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
