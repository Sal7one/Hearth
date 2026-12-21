"""Hearth Quest text export for Anki Desktop."""

from html import escape
from pathlib import Path

from aqt import mw
from aqt.operations import QueryOp
from aqt.qt import QAction, QFileDialog, QInputDialog
from aqt.utils import askUser, qconnect, showInfo, showWarning

from .exporter import LANGUAGES, ExportError, deck_export


def _save(name, language, result):
    count, data = result
    summary = "1 note" if count == 1 else f"{count} notes"
    fields = "English, translation and optional example"
    if language == "Mandarin Chinese":
        fields = "English, translation, optional example and optional pinyin"
    if not askUser(
        f"Export {summary} from <b>{escape(name)}</b> to a local JSON file?<br><br>"
        f"Target language — {language}<br>"
        f"Fields in order — {fields}<br>"
        "Includes stable note IDs. Excludes subdecks, media, tags and study history.",
        defaultno=True,
    ):
        return
    path, _ = QFileDialog.getSaveFileName(
        mw, "Save Hearth Quest deck", f"hearth-{LANGUAGES[language]}.json", "JSON files (*.json)"
    )
    if not path:
        return
    target = Path(path)
    if target.suffix.lower() != ".json":
        target = Path(path + ".json")
    try:
        with target.open("xb") as stream:
            stream.write(data)
    except FileExistsError:
        showWarning("That file already exists. Export again with a new file name.")
    except OSError:
        showWarning("Could not save the export. Check available space and choose a writable location.")
    else:
        showInfo(f"Saved {summary} for Hearth Quest.")


def _failed(error):
    showWarning(str(error) if isinstance(error, ExportError) else "Anki could not read this deck.")


def _export():
    if not mw.col:
        showWarning("Open a collection and select the deck to export.")
        return
    deck = mw.col.decks.current()
    name, deck_id = deck["name"], deck["id"]
    language, confirmed = QInputDialog.getItem(
        mw, "Hearth Quest", "Target language of the current deck",
        ["Choose a language…", *LANGUAGES], 0, False,
    )
    if not confirmed or language not in LANGUAGES:
        return
    QueryOp(
        parent=mw,
        op=lambda col: deck_export(col, deck_id, LANGUAGES[language]),
        success=lambda result: _save(name, language, result),
    ).failure(_failed).with_progress().run_in_background()


action = QAction("Export current deck to Hearth Quest…", mw)
qconnect(action.triggered, _export)
mw.form.menuTools.addAction(action)
