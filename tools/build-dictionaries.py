"""Build the optional Tapex dictionaries from a pinned Kaikki Russian Wiktionary snapshot."""
import argparse
import gzip
import hashlib
import json
from pathlib import Path
import re
import unicodedata
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

SOURCE_SHA = "38a93e90ffc2ad189cabdfd948bb41ebd9593f385d69bd32cdd8d6cb432abe77"
LICENSE = """Text © contributors to Russian Wiktionary, CC BY-SA 4.0
https://creativecommons.org/licenses/by-sa/4.0/
Source and history: https://ru.wiktionary.org/wiki/<headword> (URL-encode the headword).
For aliases use the referenced headword. See the page history for contributors.
Extracted by Wiktextract via https://kaikki.org/ruwiktionary/rawdata.html
Dump 2026-12-02, extraction 2026-12-13. Adapted for Tapex: selected Russian
and English entries, shortened senses and translations, no usage examples,
normalised spellings and indexed word forms. Adapted data: CC BY-SA 4.0.
"""
WORD = {"ru": re.compile("[а-яё]+(?:-[а-яё]+)*"), "en": re.compile("[a-z]+(?:[-'][a-z]+)*")}


def normal(text):
    return unicodedata.normalize("NFC", text).replace("\u0301", "").replace("‑", "-").replace("’", "'").lower()


def add(table, key, title, values, limit):
    for value in values:
        text = " ".join(value.split())
        if not text or len(text) > 280 or "◆" in text or "http" in text or "{{" in text:
            continue
        if text.lower().startswith(("отсутствует", "значение неизвестно", "форма ", "нет определения")):
            continue
        if not re.search("[а-яёa-z]", text, re.I):
            continue
        stored, entries = table.setdefault(key, (title, []))
        if stored != title or len(entries) >= limit:
            break
        if text not in entries:
            entries.append(text)


def extract(path):
    tables = {"ru": {}, "ru-en": {}, "en-ru": {}}
    aliases = {}
    with gzip.open(path) as src:
        for line in src:
            item = json.loads(line)
            lang = item.get("lang_code")
            if lang not in WORD:
                continue
            title = item["word"]
            key = normal(title)
            if not WORD[lang].fullmatch(key) or len(key) > 80 or title != key:
                continue
            meanings = (g for sense in item.get("senses", []) if not sense.get("form_of")
                        for g in sense.get("glosses", []))
            add(tables["ru" if lang == "ru" else "en-ru"], key, title, meanings, 3)
            if lang == "ru":
                translations = (t["word"] for t in item.get("translations", [])
                                if t.get("lang_code") == "en" and t.get("word"))
                add(tables["ru-en"], key, title, translations, 5)
            for form in item.get("forms", []):
                spelling = normal(form.get("form", ""))
                if not WORD[lang].fullmatch(spelling) or len(spelling) > 80 or spelling == key:
                    continue
                if aliases.setdefault(spelling, key) != key:
                    aliases[spelling] = None  # Do not guess between homonyms.
    return tables, aliases


def pack(out, name, table, aliases):
    filename = name + "-20261202.zip"
    path = out / filename
    keys = sorted(table.keys() | {k for k, v in aliases.items() if v in table})
    index = []
    with ZipFile(path, "w") as archive:
        def entry(label, text):
            archive.writestr(ZipInfo(label), text.encode("utf-8"), compress_type=ZIP_DEFLATED, compresslevel=7)
        entry("LICENSE.txt", LICENSE)
        for start in range(0, len(keys), 1024):
            rows = []
            for key in keys[start:start + 1024]:
                if key in table:
                    title, meanings = table[key]
                    text = (", " if name == "ru-en" else " • ").join(meanings)
                    rows.append(key + "\t=" + text)
                else:
                    rows.append(key + "\t@" + aliases[key])
            entry(str(len(index)), "\n".join(rows))
            index.append(keys[start])
        entry("index", "\n".join(index))
    return dict(id=name, file=filename, words=len(table), forms=len(keys)-len(table),
                bytes=path.stat().st_size, sha256=hashlib.sha256(path.read_bytes()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    with args.snapshot.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != SOURCE_SHA:
            parser.error("Unknown dump. Review the source, attribution, schema and version before updating.")
    args.output.mkdir(parents=True, exist_ok=True)
    tables, aliases = extract(args.snapshot)
    packs = []
    for name, table in tables.items():
        spec = pack(args.output, name, table, aliases)
        print(spec, flush=True)
        packs.append(spec)
    (args.output / "catalog.json").write_text(json.dumps(packs, indent=2)+"\n", encoding="utf-8", newline="\n")
    (args.output / "LICENSE.txt").write_text(LICENSE, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
