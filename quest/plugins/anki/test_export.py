import json
import sqlite3
import sys
import unittest
from types import SimpleNamespace
from zipfile import ZipFile

import package

# Load the standalone formatter without running Anki's menu registration.
sys.path.insert(0, str(package.SOURCE))
from exporter import ExportError, deck_export


class Collection:
    def __init__(self):
        self.sql = sqlite3.connect(":memory:")
        self.sql.execute("create table cards (nid integer, did integer)")
        self.db = SimpleNamespace(list=self._list)
        self.notes = {}

    def _list(self, sql, *args):
        return [row[0] for row in self.sql.execute(sql, args)]

    def add(self, nid, *fields, deck=7, guid=None):
        self.sql.execute("insert into cards values (?,?)", (nid, deck))
        self.notes[nid] = SimpleNamespace(id=nid, guid=str(nid) if guid is None else guid, fields=fields)

    def get_note(self, nid):
        return self.notes[nid]


class ExportTest(unittest.TestCase):
    def setUp(self):
        self.col = Collection()
        self.addCleanup(self.col.sql.close)

    def test_one_note_for_two_cards_and_no_other_deck_or_hidden_fields(self):
        self.col.add(1, "other", "otro", deck=8)
        self.col.add(2, "a <b>cup</b><br> &amp; saucer", "<style>secret</style>la taza",
                     "[sound:secret.mp3]Hola<img src='hidden'>", "private", guid="a?@")
        self.col.sql.execute("insert into cards values (2,7)")
        count, data = deck_export(self.col, 7, "es")
        self.assertEqual(1, count)
        document = json.loads(data.decode("utf-8"))
        self.assertEqual(document, {"version": 1, "language": "es", "notes": [
            {"id": "YT9A", "term": "a cup & saucer", "translation": "la taza", "example": "Hola"},
        ]})
        self.col.notes[2].fields = ["glass", "vaso"]
        self.assertEqual("YT9A", json.loads(deck_export(self.col, 7, "es")[1])["notes"][0]["id"])

    def test_unicode_guid_and_pinyin(self):
        self.col.add(1, "cup", "杯子", "给我一个杯子。", "bēizi", "unused", guid="𠮷")
        _, data = deck_export(self.col, 7, "zh")
        self.assertIn("杯子".encode(), data)
        row = json.loads(data.decode("utf-8"))["notes"][0]
        self.assertEqual("bēizi", row["pinyin"])
        self.assertRegex(row["id"], r"^[A-Za-z0-9_-]{1,96}$")
        self.assertNotIn(b"unused", data)

    def test_required_fields_guid_and_language(self):
        with self.assertRaises(ExportError):
            deck_export(self.col, 7, "es")
        self.col.add(1, "<img src='picture.jpg'>", "صورة")
        with self.assertRaisesRegex(ExportError, "field 1"):
            deck_export(self.col, 7, "ar")
        self.col.notes[1].fields = ["picture"]
        with self.assertRaisesRegex(ExportError, "field 2"):
            deck_export(self.col, 7, "ar")
        self.col.notes[1].fields = ["picture", "صورة"]
        self.col.add(2, "cup", "كوب", guid="1")
        for lang in ("ar", "fr"):
            with self.assertRaises(ExportError):
                deck_export(self.col, 7, lang)
        for value in ("", "a" * 73):
            self.col.notes[2].guid = value
            with self.assertRaises(ExportError):
                deck_export(self.col, 7, "ar")

    def test_utf16_limits_count_supplementary_characters_twice(self):
        self.col.add(1, "🌻" * 60, "花", "🌻" * 120, "huā")
        self.assertEqual(1, deck_export(self.col, 7, "zh")[0])
        for index, size in enumerate([120, 120, 240, 240]):
            fields = ["flower", "花", "", ""]
            fields[index] = "🌻" * (size // 2) + "x"
            self.col.notes[1].fields = fields
            with self.assertRaisesRegex(ExportError, "UTF-16"):
                deck_export(self.col, 7, "zh")

    def test_full_document_bounds_are_enforced_without_truncation(self):
        for i in range(1000):
            self.col.add(i, "cup", "чашка")
        self.assertEqual(1000, deck_export(self.col, 7, "ru")[0])
        for note in self.col.notes.values():
            note.fields = ["英" * 120, "文" * 120, "甲" * 240, "乙" * 240]
        with self.assertRaisesRegex(ExportError, "2 MiB"):
            deck_export(self.col, 7, "zh")
        self.col.add(1000, "cup", "чашка")
        with self.assertRaisesRegex(ExportError, "1,000"):
            deck_export(self.col, 7, "ru")

    def test_installable_archive_has_only_the_expected_root_files(self):
        package.package()
        with ZipFile(package.TARGET) as archive:
            self.assertIsNone(archive.testzip())
            self.assertEqual(set(archive.namelist()), {"__init__.py", "manifest.json", "exporter.py", "LICENSE", "NOTICE"})
            self.assertEqual("hearth_quest_export", json.loads(archive.read("manifest.json"))["package"])
            for name in ("__init__.py", "exporter.py"):
                compile(archive.read(name), name, "exec")


if __name__ == "__main__":
    unittest.main()
