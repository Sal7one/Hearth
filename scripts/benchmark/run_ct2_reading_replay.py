#!/usr/bin/env python3
"""Replay fixed English ↔ Arabic caption and reading inputs on Hearth's real CT2 host JNI."""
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


def summarize(raw, cases, passes, pair="en-ar", precision=False):
    sessions = defaultdict(list)
    for line in raw.splitlines():
        model, index, case, elapsed, status, output = line.split("\t", 5)
        sessions[model].append((int(index), case, float(elapsed), status, output))
    expected = Counter((index, case) for index in range(passes) for case in cases)
    models = ({f"ct2-quickmt-{pair}-fp32", f"ct2-quickmt-{pair}-int8"} if precision
              else {f"ct2-quickmt-{pair}", f"ct2-jisr-50m-{pair}-int8"})
    if set(sessions) != models:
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
    parser.add_argument("--pair", choices=("en-ar", "ar-en"), default="en-ar")
    parser.add_argument("--engine-library", required=True, type=Path, help="Host libhearth_desktop_ct2 dynamic library")
    parser.add_argument("--classpath", required=True, help="Android common-jni and hearth-core class JARs, Kotlin stdlib and coroutines")
    parser.add_argument("--quickmt", required=True, type=Path, help="Installed verified QuickMT directory for the selected direction")
    comparison = parser.add_mutually_exclusive_group(required=True)
    comparison.add_argument("--precision", action="store_true", help="Compare QuickMT FP32 and INT8 on the same files")
    comparison.add_argument("--jisr", type=Path, help="Installed verified Jisr 50M INT8 directory for the selected direction")
    parser.add_argument("--java-bin", type=Path, help="Optional directory containing java and javac")
    parser.add_argument("--passes", type=int, default=10)
    config = parser.parse_args()
    if not 1 <= config.passes <= 30:
        parser.error("Use 1 to 30 measured passes per case")
    system = platform.system()
    if system not in ("Darwin", "Linux"):
        parser.error("The replay uses the macOS or Linux host CT2 build")
    suite = json.loads(MANIFEST.read_text(encoding="utf-8"))
    src, tgt = config.pair.split("-")
    cases = {case["id"]: (case["text"], case["reference"]) for case in suite["cases"]
             if case["source"] == src and case["target"] == tgt}
    cases.update(READING_CASES if src == "en" else {key: (ar, en) for key, (en, ar) in READING_CASES.items()})
    runner = "QuickMtPrecisionReplay" if config.precision else "Ct2WarmReplay"
    source = Path(__file__).with_name("ct2-host") / f"{runner}.java"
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
                                 os.pathsep.join([config.classpath, temporary]), runner,
                                 str(config.quickmt), str(config.jisr or ""), str(inputs), str(config.passes), config.pair],
                                check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8")
        print(json.dumps({"host": machine_name(), "system": system, "source": src, "target": tgt, "cases": len(cases),
                          "passes": config.passes, "warmupPasses": 1, "deviceTest": False,
                          "models": list(summarize(result.stdout, cases, config.passes, config.pair, config.precision))}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
