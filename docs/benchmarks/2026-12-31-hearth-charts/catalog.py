"""Speech options in this checkout, independent of the benchmark observations.

Android means an ARM64 phone. Windows means an x64 build. Counts include optional
and experimental options. File imports with arbitrary names have no finite list.
"""
import json
import re
from collections import defaultdict
from pathlib import Path


ROOT = Path(__file__).resolve().parents[3]
APP = ROOT / "app/src/main/java/com/sal7one/transiber"
JNI = ROOT / "common-jni/src/main/java/com/sal7one/common_jni/speech"
CORE = ROOT / "hearth-core/src/commonMain/kotlin/com/sal7one/hearth/core"
DESKTOP = ROOT / "desktop-data/src/main/resources/desktop-models.json"
IMPORT_ONLY = {"qwen3-asr-1.7b"}
ANDROID_BACKENDS = {
    "AUDAR": "Audar", "COHERE": "Cohere Arabic", "COHERE_V2": "Cohere Transcribe 2",
    "FUNASR_MLT": "Fun-ASR MLT", "MOONSHINE": "Moonshine", "NEMOTRON_3_5": "Nemotron 3.5",
    "OMNILINGUAL_CTC": "Omnilingual CTC", "OWSM": "OWSM", "PARAKEET": "Parakeet",
    "PHONON": "Phonon", "QWEN3_ASR": "Qwen3-ASR", "TINYASR": "TinyASR",
    "TRANSCRIBEPSY": "TranscribePsy", "TSTT": "tstt", "VOXTRAL_REALTIME": "Voxtral Realtime",
}


def _read(file):
    return file.read_text(encoding="utf-8-sig")


def _android(include_imports):
    """Mirror SpeechArtifactCatalog.all, then include explicitly named import profiles."""
    profiles = {
        symbol: (model_id, ANDROID_BACKENDS[backend])
        for symbol, model_id, backend in re.findall(
            r'(\w+)\("([\w.-]+)",\s*SpeechBackend\.(\w+)\)', _read(JNI / "SpeechModels.kt"))
    }
    folders = APP / "models"
    # A download can override its profile ID. The calls contain one level of
    # nested arguments (mapOf for the file roles).
    downloads = re.findall(r'(?:SpeechDownload|gguf)\(SpeechProfile\.(\w+)((?:[^()]|\([^()]*\))*)\)',
                           _read(folders / "SpeechDownloads.kt"))
    tstt = re.findall(r'TsttModel\(SpeechProfile\.(\w+)', _read(JNI / "TsttCatalog.kt"))
    for symbol, args in downloads:
        model_id, family = profiles[symbol]
        artifact = re.search(r'\bartifactId\s*=\s*"([^"]+)"', args)
        yield (artifact.group(1) if artifact else model_id), family
    for symbol in {symbol for symbol, _ in downloads}:
        del profiles[symbol]
    for symbol in tstt:
        yield profiles.pop(symbol)

    # Audar's two-file download has a different ID from its runtime profile.
    components = _read(folders / "SpeechComponents.kt")
    audar_id = re.search(r'const val audarId = "([^"]+)"', components).group(1)
    yield audar_id, profiles.pop("AUDAR_ASR_V1_FLASH")[1]
    yield profiles.pop("COHERE_NEMOTRON_SPEAKERS")
    tiny = re.findall(r'TinyAsrPack\("([^"]+)"', _read(CORE / "models/TinyAsrCatalog.kt"))
    by_id = dict(profiles.values())
    for slug in tiny:
        model_id = f"tinyasr-{slug}"
        yield model_id, by_id.pop(model_id)

    # Avoid silently promoting a newly declared runtime profile to a downloadable model.
    if by_id.keys() != IMPORT_ONLY:
        raise ValueError(f"Review Android speech profiles without download entries: {sorted(by_id)}")
    if include_imports:
        yield from by_id.items()
    for checkpoint, quant in re.findall(r'entry\("([^"]+)",\s*"([^"]+)"', _read(folders / "WhisperDownloads.kt")):
        yield f"whisper-{checkpoint}-{quant.lower()}", "Whisper"
    for checkpoint in re.findall(r'entry\("([^"]+)"', _read(folders / "VoskDownloads.kt")):
        yield f"vosk-{checkpoint}", "Vosk"


def _windows():
    # DesktopModelLibrary includes cards with no platform filter on every desktop.
    for card in json.loads(_read(DESKTOP))["models"]:
        platforms = card.get("platforms")
        if card["stage"] == "STT" and (platforms is None or "windows-x64" in platforms):
            yield card["id"], card["family"]


def local_models(platform, *, include_imports=True):
    """Return local speech families mapped to sorted package IDs."""
    if platform not in {"android", "windows"}:
        raise ValueError("Expected android or windows")
    entries = _android(include_imports) if platform == "android" else _windows()
    families = defaultdict(list)
    seen = set()
    for model_id, family in entries:
        if model_id in seen:
            raise ValueError(f"Duplicate {platform} speech package: {model_id}")
        seen.add(model_id)
        families[family].append(model_id)
    return {f: sorted(families[f]) for f in sorted(families, key=str.casefold)}


def cloud_providers(platform):
    """Named remote STT providers, excluding custom URLs. Android Play only."""
    if platform not in {"android", "windows"}:
        raise ValueError("Expected android or windows")
    labels = dict(re.findall(r'^\s+([A-Z0-9_]+)\("([^"]+)",\s*"https://[^"]+",\s*listOf\([^)]+',
                             _read(CORE / "providers/CloudProvider.kt"), re.MULTILINE))
    if platform == "windows":
        return sorted(labels.values())
    config = _read(APP / "byok/CloudConfigStore.kt")
    batch = re.findall(r'\bCloudProvider\.(\w+)\.label', config)
    streams = re.findall(r'STREAMING_(\w+)\("Streaming · ([A-Za-z0-9]+)', config)
    return sorted({labels[name] for name in batch} | {label for _, label in streams})


if __name__ == "__main__":
    for platform in ("android", "windows"):
        families = local_models(platform)
        print(platform, len(families), "families,", sum(map(len, families.values())), "local options")
        print({family: len(ids) for family, ids in families.items()})
        print("Cloud providers", cloud_providers(platform))
