"""Read-only deck export. No Anki, Qt or third-party imports are needed for tests."""

import base64
import json
import re
from html.parser import HTMLParser

LANGUAGES = {"Spanish": "es", "Mandarin Chinese": "zh", "Russian": "ru", "Arabic": "ar"}
MAX_NOTES = 1_000
MAX_BYTES = 2 * 1024 * 1024


class ExportError(ValueError):
    """An export issue we can explain without printing private note text."""


class _Text(HTMLParser):
    _breaks = {"br", "p", "div", "li", "hr", "tr", "td", "th"}
    _skip = {"script", "style", "template", "iframe", "audio", "video", "svg"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []
        self.hidden = []

    def handle_starttag(self, tag, attrs):
        if tag in self._skip:
            self.hidden.append(tag)
        elif tag in self._breaks:
            self.parts.append(" ")

    def handle_endtag(self, tag):
        if self.hidden and self.hidden[-1] == tag:
            self.hidden.pop()
        elif tag in self._breaks:
            self.parts.append(" ")

    def handle_data(self, data):
        if not self.hidden:
            self.parts.append(data)


def _plain(value):
    parser = _Text()
    parser.feed(value)
    parser.close()
    text = re.sub(r"\[sound:[^\]]*\]", " ", "".join(parser.parts), flags=re.IGNORECASE)
    return " ".join(text.split())


def _field(note, index, name, maximum):
    value = _plain(note.fields[index]) if index < len(note.fields) else ""
    if index < 2 and not value:
        raise ExportError(f"Note {note.id} needs text in field {index + 1} ({name}).")
    if len(value.encode("utf-16-le")) // 2 > maximum:
        raise ExportError(f"Note {note.id} exceeds {maximum} UTF-16 units in {name}.")
    if any(ord(char) < 32 for char in value):
        raise ExportError(f"Note {note.id} contains control characters in {name}.")
    return value


def deck_export(collection, deck_id, language):
    """Return the note count and a complete, validated UTF-8 document."""
    if language not in LANGUAGES.values():
        raise ExportError("Choose a supported target language.")
    # Exact deck membership avoids subdeck expansion and searching by user-provided names.
    ids = collection.db.list(
        "SELECT DISTINCT nid FROM cards WHERE did = ? ORDER BY nid LIMIT ?",
        deck_id, MAX_NOTES + 1,
    )
    if not ids:
        raise ExportError("This deck has no cards of its own. Select a deck with cards.")
    if len(ids) > MAX_NOTES:
        raise ExportError("This deck has more than 1,000 notes. Select a smaller deck.")
    rows = []
    seen = set()
    for note_id in ids:
        note = collection.get_note(note_id)
        key = base64.urlsafe_b64encode(note.guid.encode("utf-8")).decode("ascii").rstrip("=")
        if not 1 <= len(key) <= 96 or key in seen:
            raise ExportError(f"Note {note_id} has a missing, duplicate or oversized GUID.")
        seen.add(key)
        row = {
            "id": key,
            "term": _field(note, 0, "English", 120),
            "translation": _field(note, 1, "translation", 120),
            "example": _field(note, 2, "example", 240),
        }
        if language == "zh":
            row["pinyin"] = _field(note, 3, "pinyin", 240)
        rows.append(row)
    document = {"version": 1, "language": language, "notes": rows}
    data = json.dumps(document, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    if len(data) > MAX_BYTES:
        raise ExportError("The export exceeds 2 MiB. Select a smaller deck or shorten the examples.")
    return len(rows), data
