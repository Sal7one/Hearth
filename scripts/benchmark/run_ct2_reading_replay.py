#!/usr/bin/env python3
"""Replay fixed English-to-Arabic reading inputs on Hearth's real CT2 host JNI."""
import argparse
from collections import Counter, defaultdict
import json
from math import ceil
import os
from pathlib import Path
import platform
from statistics import mean, median
import subprocess
import tempfile

from run_macos_translation import MANIFEST, chrf, machine_name


READING_CASES = {
    "coffee-water": ("Add fifteen grams of coffee and two hundred and fifty milliliters of water.",
                     "أضف خمسة عشر غرامًا من القهوة ومئتين وخمسين ملليلترًا من الماء."),
    "coffee-filter": ("Rinse the paper filter before brewing to reduce the papery taste.",
                      "اشطف الفلتر الورقي قبل التحضير لتقليل طعم الورق."),
    "coffee-negative": ("Do not pour boiling water directly onto the coffee.",
                        "لا تصب الماء المغلي مباشرة على القهوة."),
    "label-read-more": ("Read more", "اقرأ المزيد"),
    "label-try-again": ("Try again", "حاول مرة أخرى"),
    "subtitle-signal": ("Wait for the signal before crossing.", "انتظر الإشارة قبل العبور."),
    "subtitle-tickets": ("Tickets are available from 9:30 to 17:00.",
                         "التذاكر متاحة من الساعة 9:30 إلى الساعة 17:00."),
    "subtitle-name": ("Dr. Ahmed took twenty-five books to the library in Riyadh.",
                      "أخذ الدكتور أحمد خمسة وعشرين كتابًا إلى المكتبة في الرياض."),
}


def summarize(raw, cases, passes):
    sessions = defaultdict(list)
    for line in raw.splitlines():
        model, index, case, elapsed, status, output = line.split("\t", 5)
        sessions[model].append((int(index), case, float(elapsed), status, output))
    expected = Counter((index, case) for index in range(passes) for case in cases)
    if set(sessions) != {"ct2-quickmt-en-ar", "ct2-jisr-50m-en-ar-int8"}:
        raise ValueError("Missing or unexpected CT2 replay model")
    for model, samples in sessions.items():
        if Counter((index, case) for index, case, *_ in samples) != expected:
            raise ValueError(f"Incomplete replay for {model}")
        successes = sorted(value for _, _, value, status, _ in samples if status == "ok")
        failures = len(samples) - len(successes)
        scores = [chrf(cases[case][1], output) if status == "ok" else 0 for _, case, _, status, output in samples]
        yield {
            "model": model,
            "attempts": len(samples),
            "failed": failures,
            "p50Ms": round(median(successes), 2) if successes else None,
            "p95Ms": round(successes[ceil(.95 * len(successes)) - 1], 2) if successes else None,
            "meanSentenceChrFPlusPlus": round(mean(scores), 2),
            "examples": [{"case": case, "source": cases[case][0], "reference": cases[case][1],
                          "status": status, "output": output} for index, case, _, status, output in samples if index == 0],
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine-library", required=True, type=Path, help="Host libhearth_desktop_ct2 dynamic library")
    parser.add_argument("--classpath", required=True, help="Android common-jni and hearth-core class JARs, Kotlin stdlib and coroutines")
    parser.add_argument("--quickmt", required=True, type=Path, help="Installed verified QuickMT EN to AR model directory")
    parser.add_argument("--jisr", required=True, type=Path, help="Installed verified Jisr 50M INT8 EN to AR runtime directory")
    parser.add_argument("--java-bin", type=Path, help="Optional directory containing java and javac")
    parser.add_argument("--passes", type=int, default=10)
    config = parser.parse_args()
    if not 1 <= config.passes <= 30:
        parser.error("Use 1 to 30 measured passes per case")
    system = platform.system()
    if system not in ("Darwin", "Linux"):
        parser.error("The replay uses the macOS or Linux host CT2 build")
    suite = json.loads(MANIFEST.read_text(encoding="utf-8"))
    cases = {case["id"]: (case["text"], case["reference"]) for case in suite["cases"]
             if case["source"] == "en" and case["target"] == "ar"}
    cases.update(READING_CASES)
    source = Path(__file__).with_name("ct2-host") / "Ct2WarmReplay.java"
    java, javac = ((str(config.java_bin / name) for name in ("java", "javac"))
                   if config.java_bin else ("java", "javac"))
    with tempfile.TemporaryDirectory(prefix="hearth-ct2-replay-") as temporary:
        folder = Path(temporary)
        extension = "dylib" if system == "Darwin" else "so"
        (folder / f"libtransiber_ct2.{extension}").symlink_to(config.engine_library.resolve(strict=True))
        inputs = folder / "case-sources.tsv"
        inputs.write_text("".join(f"{name}\t{text}\n" for name, (text, _) in cases.items()), encoding="utf-8")
        subprocess.run([javac, "-encoding", "UTF-8", "-cp", config.classpath, "-d", temporary, str(source)], check=True)
        result = subprocess.run([java, "-Dfile.encoding=UTF-8", f"-Djava.library.path={temporary}", "-cp",
                                 os.pathsep.join([config.classpath, temporary]), "Ct2WarmReplay",
                                 str(config.quickmt), str(config.jisr), str(inputs), str(config.passes)],
                                check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8")
        print(json.dumps({"host": machine_name(), "system": system, "source": "en", "target": "ar", "cases": len(cases),
                          "passes": config.passes, "warmupPasses": 1, "deviceTest": False,
                          "models": list(summarize(result.stdout, cases, config.passes))}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
