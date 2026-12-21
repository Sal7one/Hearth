"""Build the standalone Anki Desktop package without importing Anki or bundling user data."""

from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

HERE = Path(__file__).resolve().parent
SOURCE = HERE / "hearth_quest_export"
TARGET = HERE / "build" / "hearth-quest.ankiaddon"


def package(target=TARGET):
    target.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(target, "w", compression=ZIP_DEFLATED) as archive:
        for name in ("__init__.py", "exporter.py", "manifest.json"):
            archive.write(SOURCE / name, name)
        for name in ("LICENSE", "NOTICE"):
            archive.write(HERE.parents[2] / name, name)


if __name__ == "__main__":
    package()
    print(TARGET)
