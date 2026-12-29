"""Run public audio through an isolated Marmalade SpeedBenchmarkService over USB."""
import argparse
import collections
import csv
import hashlib
import json
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
import time
from zipfile import ZipFile

from fetch import MODELS, WORK, matches
from prepare import APK, EXPECTED, NATIVE

PACKAGE = "app.marmalade.stt.hearthbench"
SERVICE = PACKAGE + "/app.marmalade.stt.debug.SpeedBenchmarkService"
DEBUG = WORK / "src/app/build/outputs/apk/fdroid/debug/app-fdroid-arm64-v8a-debug.apk"
CORPUS = WORK / "corpus"
# Marmalade offers Nemotron hints for ar/hi/vi. English runs use its default detection.
LANGUAGES = {
    "parakeet-tdt-110m-en": {"en"},
    "cohere-transcribe-2-nano": set("ar de el en es fr it ja ko nl pl pt vi zh".split()),
    "nemotron-3-5-streaming-1120ms": {"ar", "hi", "vi", "en"},
}


def audio(manifest):
    with manifest.open(encoding="utf-8-sig", newline="") as source:
        rows = list(csv.DictReader(source, delimiter="\t"))
    if not rows or len(rows) != len({r["id"] for r in rows}):
        raise ValueError("Expected nonempty, unique clip IDs")
    for row in rows:
        key = row["id"]
        if not re.fullmatch(r"[A-Za-z0-9_-]+", key) or row["language"] != rows[0]["language"]:
            raise ValueError("Expected one language and safe clip IDs")
        row["wav"] = manifest.parent / "wavs" / (key + ".wav")
        if hashlib.sha256(row["wav"].read_bytes()).hexdigest() != row["sha256"]:
            raise ValueError(f"WAV checksum mismatch for {key}")
    return rows


def verify_apk():
    if not matches(WORK / APK, EXPECTED):
        raise RuntimeError("Missing or incorrect Marmalade reference APK")
    with ZipFile(WORK / APK) as ref, ZipFile(DEBUG) as debug:
        libraries = NATIVE + ["libonnxruntime.so", "libonnxruntime4j_jni.so",
                             "libandroidx.graphics.path.so", "libdatastore_shared_counter.so"]
        expected = {"lib/arm64-v8a/" + lib for lib in libraries}
        if {name for name in debug.namelist() if name.endswith(".so")} != expected:
            raise RuntimeError("Unexpected native library set in debug APK")
        for member in expected:
            if debug.read(member) != ref.read(member):
                raise RuntimeError(f"Unexpected native library in debug build: {member}")
        manifest = debug.read("AndroidManifest.xml")
        for value in ("android.permission.INTERNET", "android.permission.RECORD_AUDIO",
                      "androidx.compose.ui.tooling.PreviewActivity", "androidx.activity.ComponentActivity"):
            if value.encode("utf-16le") in manifest or value.encode() in manifest:
                raise RuntimeError(f"Unexpected Android manifest entry: {value}")
    with DEBUG.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def measurements(raw, engines, clips, repeats, threads, platform, language, apk_digest, tuning="cpu"):
    """Translate warm decodes for Hearth's scorer, preserving retries in raw JSON."""
    if not raw.get("finished"):
        raise ValueError("Incomplete benchmark")
    for engine in engines:
        turns = [row for row in raw["results"] if row["engine"] == engine
                 and row["threads"] == threads and row["tuning"] == tuning and not row.get("disturbed")]
        if len(turns) != 1:
            raise ValueError(f"Expected one undisturbed turn for {engine}, got {len(turns)}")
        turn = turns[0]
        label = f"marmalade-{engine}-{turn['format']}-t{threads}"
        if tuning != "cpu":
            label += "-" + tuning
        files = {name: spec["sha256"] for name, spec in MODELS[engine].items()}
        bundle = hashlib.sha256(json.dumps(files, sort_keys=True).encode()).hexdigest()
        seen = collections.Counter()
        for d in turn["decodes"]:
            key = d["clip"]
            seen[key] += 1
            if key not in clips or abs(d["audioMs"] - clips[key]) > 1 or d["decodeMs"] <= 0:
                raise ValueError(f"Invalid timing or clip: {key}")
            yield {
                "platform": platform, "engine": label, "tuning": tuning,
                "language": language, "language_hint": turn["language"],
                "protocol": "warm-decode-after-utterance-split",
                "model_sha256": bundle, "executable_sha256": apk_digest,
                "run": seen[key], "id": key, "ms": d["decodeMs"], "text": d["text"],
                "load_ms": turn["loadMs"], "rss_kib": turn["peakRssMb"] * 1024,
                "utterances": d["utterances"], "max_thermal": turn["maxThermal"],
            }
        if seen != {key: repeats for key in clips}:
            raise ValueError(f"Incomplete measurements for {engine}: {seen}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--install", action="store_true", help="Install only into a free package name")
    parser.add_argument("--stage", action="store_true", help="Copy and verify model files")
    parser.add_argument("--stage-only", action="store_true", help="Stop after staging models and audio")
    parser.add_argument("--screen-on", action="store_true", help="Allow measuring while the screen stays on")
    parser.add_argument("--sessions", action="store_true", help="Also replay real-time sessions (see raw JSON)")
    parser.add_argument("--repeats", type=int, default=2, choices=range(1, 11))
    parser.add_argument("--threads", type=int, default=4, choices=range(1, 9))
    parser.add_argument("--tuning", choices=("cpu", "cpu-nospin", "cpu-pin", "cpu-nospin-pin"),
                        default="cpu", help="Choose one of Marmalade's ONNX Runtime CPU presets")
    parser.add_argument("--engines", nargs="+", default=list(MODELS), choices=list(MODELS))
    parser.add_argument("--manifest", type=Path, default=CORPUS / "manifest.tsv")
    args = parser.parse_args()
    clips = audio(args.manifest)
    language = clips[0]["language"]
    engines = list(dict.fromkeys(args.engines))
    for engine in engines:
        if language not in LANGUAGES[engine]:
            parser.error(f"{engine} unavailable for {language} in this benchmark. Select --engines explicitly.")
    digest = verify_apk()

    def adb(*cmd):
        return subprocess.check_output([args.adb, "-s", args.serial, *cmd],
                                       timeout=600).decode("utf8").strip()

    def private(*cmd):
        return adb("shell", "run-as", PACKAGE, *cmd)

    def stage(path, target):
        tmp = "/data/local/tmp/marmalade-" + secrets.token_hex(12)
        try:
            adb("push", str(path), tmp)
            private("cp", tmp, target)
            if int(private("stat", "-c", "%s", target)) != path.stat().st_size:
                raise ValueError("Truncated transfer: " + target)
        finally:
            adb("shell", "rm", "-f", tmp)

    def command(cmd, *flags, timeout=900):
        since = adb("shell", "date", "+%m-%dT%H:%M:%S.000").replace("T", " ")
        if not re.fullmatch(r"\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}", since):
            raise RuntimeError("Cannot determine device timestamp")
        adb("shell", "am", "start-foreground-service", "-n", SERVICE, "--es", "cmd", cmd, *flags)
        until = time.monotonic() + timeout
        while time.monotonic() < until:
            time.sleep(2)
            log = adb("logcat", "-d", "-T", since, "-s", "SpeedBench:I")
            if re.search(r"FAILED|ABORTED|cancelled|skipped, not staged|busy:", log):
                raise RuntimeError(log[-1400:])
            if cmd == "install":
                if all(re.search(rf"install {re.escape(name)}: (?:OK|already installed)", log) for name in engines):
                    return
            else:
                result = re.search(r"done .*/bench/(hearth-\d{8}-\d{6}\.json)", log)
                if result:
                    return json.loads(private("cat", "files/bench/" + result[1]))
        adb("shell", "am", "start-foreground-service", "-n", SERVICE, "--es", "cmd", "stop")
        raise TimeoutError(f"Marmalade {cmd} did not finish")

    platform = adb("shell", "getprop", "ro.product.model")
    if args.install:
        if f"package:{PACKAGE}" in adb("shell", "pm", "list", "packages", "--user", "current", PACKAGE).splitlines():
            raise RuntimeError("Already installed. Omit --install to reuse a verified build.")
        adb("install", "--user", "current", str(DEBUG))
    installed = adb("shell", "pm", "path", PACKAGE).removeprefix("package:")
    if not re.fullmatch(r"/data/app/[A-Za-z0-9=._~/-]+/base\.apk", installed):
        raise RuntimeError("Could not identify installed debug APK")
    if adb("shell", "sha256sum", installed).split()[0] != digest:
        raise RuntimeError("Installed APK does not match this build")
    if args.stage:
        for engine in engines:
            folder = "files/models/" + engine + ".partial"
            private("mkdir", "-p", folder)
            for name, spec in MODELS[engine].items():
                source = WORK / "models" / engine / name
                if not matches(source, spec):
                    raise ValueError(f"Missing or unverified weights: {source}")
                print(f"Staging {engine}/{name}", flush=True)
                stage(source, f"{folder}/{name}.part")
        command("install", "--es", "engines", ",".join(engines))
        print("Models installed", flush=True)
    private("mkdir", "-p", "files/bench-audio")
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        reference = Path(tmp) / "reference.txt"
        for row in clips:
            base = "files/bench-audio/" + row["id"]
            reference.write_text(row["reference"], encoding="utf8")
            stage(row["wav"], base + ".wav")
            stage(reference, base + ".txt")
            if private("sha256sum", base + ".wav").split()[0] != row["sha256"]:
                raise ValueError("Device audio hash mismatch")
    print(f"Audio verified. Debug APK SHA-256 {digest}", flush=True)
    if args.stage_only:
        return
    durations = {row["id"]: float(row["duration_ms"]) for row in clips}
    raw = command("run", "--es", "tag", "hearth", "--es", "engines", ",".join(engines),
                  "--es", "clips", ",".join(durations), "--es", "threads", str(args.threads),
                  "--es", "tunings", args.tuning,
                  "--ei", "repeats", str(args.repeats), "--es", "language", language,
                  "--ez", "sessions", str(args.sessions).lower(), "--es", "sessionClips", ",".join(durations),
                  "--ez", "screenOk", str(args.screen_on).lower(), timeout=2400)
    root = WORK / "reports"
    root.mkdir(exist_ok=True)
    stamp = raw["started"]
    if not re.fullmatch(r"\d{8}-\d{6}", stamp):
        raise RuntimeError("Unexpected report timestamp")
    report = root / (stamp + ".json")
    report.write_text(json.dumps(raw, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Raw report {report}", flush=True)
    results = list(measurements(raw, engines, durations, args.repeats, args.threads,
                                platform, language, digest, args.tuning))
    normalized = report.with_suffix(".jsonl")
    normalized.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in results), encoding="utf-8")
    print(f"Score with {normalized}", flush=True)


if __name__ == "__main__":
    main()
