#!/usr/bin/env python3
"""Measure the official Hex 3.9.1 Windows x64 release on local 16 kHz English WAVs."""
import argparse
import csv
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from contextlib import contextmanager
from urllib.parse import urlencode, urlparse
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[4] / "build/hex-match"
HOME = ROOT / "official-windows"
SUPPORT = HOME / "support"
EXE = HOME / "hex.exe"
LOG = SUPPORT / "logs/process.log"
VERSION = "3.9.1"
EXE_SHA = "846e22792cda7a24328d1e1812030f818f871e695b0f9fac3b6c66f8ed85d1e7"

# Hex's own model IDs and GGUF files. Import its Android 110M model by content hash.
MODELS = {
    "110m": ("custom-7dd44c74a331d788", "tdt_ctc-110m", "parakeet-tdt_ctc-110m-Q8_0.gguf",
             "7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296"),
    "unified": ("parakeet_unified_en", "unified-en-0.6b", "parakeet-unified-en-0.6b-Q8_0.gguf",
                "4b50b6dd862bf6e346929aaf4f5eaacec003bfa3f56462d6c874b41ef2f38795"),
    "nano": ("cohere_transcribe_2_nano", "cohere-transcribe-2.0-nano", "cohere-transcribe-2.0-nano-Q8_0.gguf",
             "2afb16bce03e75f2c25aefc3dbc0eaba8734a98a6ddb3bba50147d6b6fcbcd89"),
    "nemo": ("nemotron_3_5_asr", "nemotron-3.5-asr-streaming-0.6b", "nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf",
             "b94545b313b3223fda7b2857a52681da813935c2127643d1e9ff0c23d988089c"),
}

def verify(path, expected):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
            raise ValueError(f"Unexpected SHA-256 for {path.name}")


def invoke(env, *args):
    return subprocess.check_output([EXE, *args], cwd=HOME, env=env,
                                   encoding="utf-8", timeout=180,
                                   creationflags=subprocess.CREATE_NO_WINDOW).strip()


def prepare(env, names):
    if not EXE.exists():
        url = f"https://github.com/anomalyco/hex/releases/download/v{VERSION}/hex-{VERSION}-windows-x64.exe"
        pending = EXE.with_suffix(".part")
        with urlopen(url, timeout=120) as src, pending.open("wb") as out:
            shutil.copyfileobj(src, out)
        verify(pending, EXE_SHA)
        pending.rename(EXE)
    verify(EXE, EXE_SHA)
    print(invoke(env, "--version"))
    print(invoke(env, "model", "devices"))
    for name in names:
        model_id, _, filename, sha = MODELS[name]
        source = ROOT / "models/hex" / filename
        verify(source, sha)
        if name == "110m":
            dest = SUPPORT / "models/custom/7dd44c74a331d788.gguf"
            if not dest.exists():
                invoke(env, "model", "import", source)
        else:
            dest = SUPPORT / "models" / filename
            if not dest.exists():
                shutil.copyfile(source, dest)
            verify(dest, sha)
            invoke(env, "model", "install", model_id, "--language", "en")
        verify(dest, sha)
        if not invoke(env, "model", "status", model_id).startswith("installed\tverified"):
            raise RuntimeError(f"Hex did not verify {model_id}")
        print(f"Verified {filename}")


@contextmanager
def service(env):
    """Use the same private localhost child as Hex's own file command."""
    child = subprocess.Popen([EXE, "service", "--embedded"], cwd=HOME, env=env,
                             stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             creationflags=subprocess.CREATE_NO_WINDOW)
    try:
        ready = json.loads(child.stdout.readline())
        if ready["pid"] != child.pid or not re.fullmatch(r"http://127\.0\.0\.1:[0-9]+", ready["url"]):
            raise RuntimeError("Unexpected service endpoint")
        port = urlparse(ready["url"]).port
        headers = {"Authorization": "Bearer " + ready["token"], "Connection": "close", "Content-Type": "audio/wav"}

        def request(model_id, audio):
            connection = http.client.HTTPConnection("127.0.0.1", port, timeout=120)
            path = "/transcriptions?" + urlencode({"model": model_id, "language": "en"})
            try:
                start = time.perf_counter_ns()
                connection.request("POST", path, audio, headers)
                response = connection.getresponse()
                raw = response.read()
                elapsed = (time.perf_counter_ns() - start) / 1e6
                if response.status != 200:
                    raise RuntimeError(f"{model_id} returned HTTP {response.status}")
                return elapsed, json.loads(raw)
            finally:
                connection.close()

        yield request
    finally:
        child.stdin.close()
        try:
            child.wait(timeout=10)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()
        child.stdout.close()


def read_clips(directory):
    clips = []
    with (directory / "manifest.tsv").open(encoding="utf-8-sig") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            key = row["id"]
            if not re.fullmatch(r"[\w-]+", key) or row["language"] != "en":
                raise ValueError("Expected an English benchmark clip ID")
            path = directory / "wavs" / f"{key}.wav"
            audio = path.read_bytes()
            if hashlib.sha256(audio).hexdigest() != row["sha256"]:
                raise ValueError(f"{key} WAV hash mismatch")
            clips.append((key, path, audio, float(row["duration_ms"])))
    if not clips:
        raise ValueError("Empty corpus")
    return clips


def backend(offset, variant, device):
    with LOG.open("rb") as f:
        f.seek(offset)
        lines = f.read().decode("utf-8", "replace").splitlines()
    loads = [s for s in lines if "loaded local transcription model" in s]
    expected = "vulkan" if device == "gpu" else "cpu"
    if len(loads) != 1 or f'backend="{expected}"' not in loads[0] or f'variant="{variant}"' not in loads[0]:
        raise RuntimeError("Unexpected model or device in Hex log. Check the driver and model status.")
    return re.search(r'device="([^"]+)"', loads[0])[1].strip()


def offset():
    return LOG.stat().st_size if LOG.exists() else 0


def row(model, device, kind, iteration, key, elapsed, text):
    model_id, variant, file, sha = MODELS[model]
    label = "Vulkan" if device == "gpu" else "CPU"
    return dict(platform="Windows", engine=f"Hex {variant} Q8_0 {label} {kind}",
                run=iteration, id=key, ms=round(elapsed, 3), text=text,
                model_id=model_id, timing=kind, version=VERSION, weights_sha256={file: sha},
                hex_exe_sha256=EXE_SHA, threads_requested="Hex default")


def save(path, rows):
    with path.open("x", encoding="utf-8") as stream:
        for observation in rows:
            stream.write(json.dumps(observation, ensure_ascii=False) + "\n")
    print(f"{path.name}  {len(rows)} observations")


def local_measurements(env, output, device, names, rounds, vocabulary):
    corpora = {"vocabulary": read_clips(ROOT / "hex-corpus/vocabulary")} if vocabulary else {
        "fleurs": read_clips(ROOT / "corpus"), "hjfk": read_clips(ROOT / "hex-corpus")}
    results = {key: [] for key in corpora}
    with service(env) as request:
        for model in names:
            model_id, variant, _, _ = MODELS[model]
            start = offset()
            batch = {key: [] for key in corpora}
            for iteration in range(rounds + 1):
                for name, clips in corpora.items():
                    if iteration == 0 and name == "hjfk":
                        continue
                    for key, _, audio, duration in (clips if iteration else clips[:1]):
                        ms, answer = request(model_id, audio)
                        if abs(answer["durationMs"] - duration) > 1:
                            raise RuntimeError(f"{key}: duration mismatch")
                        batch[name].append(row(model, device, "warmed-local-http", iteration,
                                               key, ms, answer["transcript"]))
            time.sleep(0.2)
            actual = backend(start, variant, device)
            print(f"{variant} on {actual}", flush=True)
            for name, observations in batch.items():
                results[name].extend(dict(r, device=actual) for r in observations)
    for name, observations in results.items():
        save(output / f"{device}-{name}-local.jsonl", observations)


def internal_measurements(env, output, names, rounds, paced):
    clips = read_clips(ROOT / ("hex-corpus" if paced else "corpus"))
    offline, release = [], []
    for model in names:
        model_id, variant, _, _ = MODELS[model]
        for iteration in range(1 if paced else 0, rounds + 1):
            for key, path, _, duration in (clips if iteration else clips[:1]):
                start = offset()
                report = invoke(env, "stream-bench", path, "--model", model_id, "--language",
                                "en", "--speed", "1" if paced else "100")
                parsed = dict(line.split("\t", 1) for line in report.splitlines() if "\t" in line)
                actual = backend(start, variant, "gpu")
                if abs(int(parsed["audio_ms"]) - duration) > 1:
                    raise RuntimeError(f"{key}: duration mismatch")
                timing = row(model, "gpu", "offline_ms", iteration, key, int(parsed["offline_ms"]), parsed["offline"])
                offline.append(dict(timing, device=actual))
                if paced:
                    match = re.fullmatch(r"(\d+) \((.+)\)", parsed["release_ms"])
                    if not match:
                        raise RuntimeError("Unknown Hex stream-bench response")
                    timing = row(model, "gpu", "release_ms", iteration, key, int(match[1]), parsed["stream"])
                    release.append(dict(timing, device=actual, source=match[2], speed=1, held_tail_ms=200,
                                        word_differences=parsed["word_differences"]))
            print(f"{variant}  run {iteration}", flush=True)
    save(output / ("hjfk-offline.jsonl" if paced else "fleurs-offline.jsonl"), offline)
    if release:
        save(output / "hjfk-release.jsonl", release)


def suite(env, output):
    # Match the order of the original run. A process holds one model at a time.
    def choose(device):
        (SUPPORT / "settings.json").write_text(json.dumps({"transcription_device": device}), encoding="utf-8")

    for device in ("gpu", "cpu"):
        choose(device)
        local_measurements(env, output, device, list(MODELS), 3, False)
    choose("gpu")
    internal_measurements(env, output, ["unified", "nemo"], 1, True)
    internal_measurements(env, output, ["unified", "nemo"], 3, False)
    for device in ("gpu", "cpu"):
        choose(device)
        local_measurements(env, output, device, ["110m"], 3, True)

    # Provide one complete set in the layout consumed by collect.py.
    combined = output / "results"
    combined.mkdir()
    for corpus, suffix in (("fleurs", ""), ("hjfk", "_hjfk"), ("vocabulary", "_vocab")):
        data = b"".join((output / f"{d}-{corpus}-local.jsonl").read_bytes() for d in ("gpu", "cpu"))
        (combined / f"win_hex_local{suffix}.jsonl").write_bytes(data)
    for stem, suffix in (("fleurs-offline", ""), ("hjfk-offline", "_hjfk"), ("hjfk-release", "_hjfk_release")):
        shutil.copyfile(output / f"{stem}.jsonl", combined / f"win_hex{suffix}.jsonl")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["prepare", "suite", "local", "vocabulary", "offline", "paced"])
    parser.add_argument("--device", choices=["cpu", "gpu"], default="gpu")
    parser.add_argument("--vk-index", type=int, help="Raw Vulkan device index. Verify via Hex's model devices output.")
    parser.add_argument("--models", nargs="+", choices=MODELS)
    parser.add_argument("--rounds", type=int, help="Default 3, except paced defaults to 1")
    args = parser.parse_args()
    if os.name != "nt":
        parser.error("Use a Windows x64 machine")
    if args.mode == "suite" and (args.models or args.rounds is not None or args.device != "gpu"):
        parser.error("The full suite uses both devices, all four models and the original round counts")
    fast = args.mode in ("offline", "paced")
    defaults = ["unified", "nemo"] if fast else ["110m"] if args.mode == "vocabulary" else list(MODELS)
    names = args.models or defaults
    if fast and (args.device != "gpu" or not set(names) <= {"unified", "nemo"}):
        parser.error("stream-bench requires a GPU and a streaming model")
    if len(set(names)) != len(names) or (args.rounds is not None and args.rounds < 1):
        parser.error("Choose distinct models and a positive round count")
    rounds = args.rounds or (1 if args.mode == "paced" else 3)
    (SUPPORT / "models").mkdir(exist_ok=True, parents=True)
    env = dict(os.environ, HEX_APPLICATION_SUPPORT_DIR=str(SUPPORT), APPDATA=str(HOME / "roaming"),
               LOCALAPPDATA=str(HOME / "local"), HOME=str(HOME / "home"), HEX_STREAMING="1", RUST_LOG="info")
    if args.vk_index is not None:
        env["GGML_VK_VISIBLE_DEVICES"] = str(args.vk_index)
    if args.mode == "prepare":
        return prepare(env, names)

    verify(EXE, EXE_SHA)
    for name in names:
        if not invoke(env, "model", "status", MODELS[name][0]).startswith("installed\tverified"):
            parser.error(f"Run prepare for {name} first")
    output = HOME / f"{time.time_ns()}-{args.mode}"
    output.mkdir()
    print(output, flush=True)
    if args.mode == "suite":
        return suite(env, output)
    (SUPPORT / "settings.json").write_text(json.dumps({"transcription_device": args.device}), encoding="utf-8")
    if fast:
        internal_measurements(env, output, names, rounds, args.mode == "paced")
    else:
        local_measurements(env, output, args.device, names, rounds, args.mode == "vocabulary")


if __name__ == "__main__":
    main()
