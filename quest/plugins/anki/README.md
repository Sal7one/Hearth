# Anki Desktop export for Hearth Quest

Move a vocabulary deck from Anki Desktop to an open-source Hearth Quest build.
The add-on creates a local JSON file. It never contacts a server, modifies the
collection, or reads provider keys. You choose when to make and import a new copy.

## Install from source

From the Hearth checkout, run these commands with Python 3.10 or later.

```powershell
python -B quest/plugins/anki/test_export.py -v
python -B quest/plugins/anki/package.py
```

Open **Tools → Add-ons → Install from file** in Anki Desktop and select
`quest/plugins/anki/build/hearth-quest.ankiaddon`. Restart Anki.
The builder packs the [required manifest and add-on files at the archive root](https://docs.ankiweb.net/addons/sharing)
along with the repository license. No AnkiWeb upload or API key is required.

## Export a language

1. Select one deck in Anki Desktop. The add-on exports the notes of cards
   currently in that exact deck, including suspended cards. It excludes
   subdecks and exports a note shared by several cards once. Select a normal
   deck if you have moved cards into a temporary filtered deck.
2. Check the fields on a sample note. Field order determines the export.

   | Position | Contents | Limit in UTF-16 units |
   | --- | --- | --- |
   | 1 | English word or phrase, required | 120 |
   | 2 | Translation, required | 120 |
   | 3 | Example, optional | 240 |
   | 4 | Pinyin, optional for Mandarin only | 240 |

3. Choose **Tools → Export current deck to Hearth Quest…** and select
   Spanish, Mandarin Chinese, Russian or Arabic. Confirm the deck name,
   language and note count. Save to a new local file. The add-on strips HTML,
   sound markers and image tags. It omits tags, scheduling data, media and
   extra fields. Review sensitive content before transferring the file.
4. Copy the JSON to a folder accessible from the headset's file picker.
   In Hearth Quest, open **Settings → Plugins → Import file** and select the
   JSON. Check the language and count before choosing **Use this deck**.

**Each import replaces that language's previous Anki notes in Hearth.**
Keep all notes you want together in one deck per language. The app keeps
locally created cards, other languages and the review counts of matching IDs.
Removed Anki notes also lose their associated room pins.
Editing a note in Anki keeps its ID. Deleting it and creating another note
assigns a new ID. Reviews on the headset stay there.

## Format and limits

The snapshot contains 1–1,000 notes in UTF-8 without a BOM, up to 2 MiB.
The add-on rejects an invalid export as a whole. Each ID is the unpadded
URL-safe Base64 encoding of the note GUID in UTF-8. Language codes are
`es`, `zh`, `ru` and `ar`.

```json
{"version":1,"language":"zh","notes":[{"id":"YT9A","term":"cup","translation":"杯子","example":"给我一个杯子。","pinyin":"bēizi"}]}
```

The offline tests use a synthetic in-memory collection and inspect the
packaged archive. To check a desktop installation, export a small test deck,
edit one translation and export again. Compare the two IDs and import the
second file to verify the edit updates the original card.
