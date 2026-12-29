#!/usr/bin/env python3
"""Replay VoxNexus host token IDs through the actual Hearth Rust C API.

From the repo root, with the locked Rust crates cached and a local tokenizer:
    python -B scripts/translation/check_voxnexus_tokenizer.py
    python -B scripts/translation/check_voxnexus_tokenizer.py --tokenizer PATH

Optional positional arguments are original Windows ONNX runner JSON reports,
e.g. build/exp-voxnexus/ort120_final_spin0.json and ort132_ab_control.json.
With reports, also decode every captured model output and check EOS evidence.
This test neither downloads files nor runs ONNX inference or Android code.
"""
import argparse
import ctypes as c
import hashlib
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
MODEL = ROOT / "build/overlay-voxnexus/sherpa-onnx-voxnexus-mt-0.6b-int4"
PILOT = ROOT / "docs/research/android-live-translation/pilot.json"
CODES = dict(en="eng_Latn", es="spa_Latn", ar="arb_Arab", ru="rus_Cyrl", zh="zho_Hans")
# Captured Windows runner arrays, sorted by (case ID, source, target). Both ORT
# versions used the same encoder inputs but disagreed on six decoded sequences.
INPUT_SHA = "5b11857588175d45ff2b5700e7a2e49952028bac59438bcdbd6e7a1ec2bb9d8b"
OUTPUT_SHA = {
    "1.20.1": "26655669c0059e2e309d6fd16382c5d5e6d2489e23c5e1d89aa52efb31c9dc29",
    "1.32.0": "882d23b7850cace51f6433ab04bea3f72b13479107aa633f3d9548596ac541bf",
}
LITERAL = "Hello <eos> <bos> <src=eng_Latn> <tgt=spa_Latn> <start_of_turn> world"
LITERAL_IDS = [
    7189, 554, 85755, 486, 85819, 554, 27310, 85819, 554, 85762, 1646, 85795,
    943, 85790, 16643, 85760, 85819, 554, 85756, 5611, 85795, 55327, 85790,
    16643, 85760, 85819, 554, 2551, 85790, 1150, 85790, 764, 85819, 1634,
]
# FLEURS 1871 en→es decoder output, excluding terminal EOS.
SAMPLE_IDS = [2294, 745, 35782, 27542, 2280, 1003, 47640, 58516, 85775, 651, 10127,
              819, 5539, 6734, 10845, 85772]


def check(condition, detail):
    if not condition:
        raise ValueError(detail)


def digest(rows):
    payload = json.dumps([rows[key] for key in sorted(rows)], separators=(",", ":"))
    return hashlib.sha256(payload.encode()).hexdigest()


class Buffer(c.Structure):
    _fields_ = [("data", c.c_void_p), ("size", c.c_size_t)]


class RustTokenizer:
    def __init__(self, model):
        manifest = ROOT / "common-jni/src/main/cpp/translation/bpe-rust/Cargo.toml"
        target = ROOT / "build/handoff-rust"
        subprocess.run(["cargo", "rustc", "--offline", "--locked", "--manifest-path",
                        manifest, "--target-dir", target, "--lib", "--crate-type", "cdylib"],
                       check=True)
        library = {"win32": "hearth_byte_bpe.dll", "darwin": "libhearth_byte_bpe.dylib"}
        self.lib = c.CDLL(str(target / "debug" / library.get(sys.platform, "libhearth_byte_bpe.so")))
        ptr, size, u32 = c.c_void_p, c.c_size_t, c.c_uint32
        out = c.POINTER(Buffer)

        def bind(name, result, *arguments):
            fn = getattr(self.lib, "hearth_bpe_" + name)
            fn.restype, fn.argtypes = result, arguments
            return fn

        create = bind("create_literal", ptr, c.c_char_p, size, out)
        self.destroy = bind("destroy", None, ptr)
        self.free = bind("free_buffer", None, Buffer)
        self.free_ids = bind("free_ids", None, Buffer)
        self.lookup = bind("token_to_id", c.c_int, ptr, c.c_char_p, size, c.POINTER(u32), out)
        self.encode_ids = bind("encode_ids", c.c_int, ptr, c.c_char_p, size, out, out)
        self.decode_ids = bind("decode_ids", c.c_int, ptr, c.POINTER(u32), size, c.c_int, out, out)
        self.handle = self.call(create, model, len(model))

    def call(self, function, *args):
        error = Buffer()
        try:
            result = function(*args, c.byref(error))
            if not result:
                raise ValueError(c.string_at(error.data, error.size).decode() if error.data else "Rust FFI failed")
            return result
        finally:
            self.free(error)

    def token(self, text):
        value, raw = c.c_uint32(), text.encode()
        self.call(self.lookup, self.handle, raw, len(raw), c.byref(value))
        return value.value

    def encode(self, text):
        ids, raw = Buffer(), text.encode()
        self.call(self.encode_ids, self.handle, raw, len(raw), c.byref(ids))
        try:
            return c.cast(ids.data, c.POINTER(c.c_uint32))[:ids.size]
        finally:
            self.free_ids(ids)

    def decode(self, ids):
        check(ids and all(type(i) is int and 0 <= i < 128219 for i in ids), "invalid output IDs")
        text = Buffer()
        self.call(self.decode_ids, self.handle, (c.c_uint32 * len(ids))(*ids), len(ids), 1, c.byref(text))
        try:
            return c.string_at(text.data, text.size).decode() if text.data else ""
        finally:
            self.free(text)

    def frame(self, source, target, text):
        return [self.token("<bos>"), self.token(f"<src={CODES[source]}>"),
                self.token(f"<tgt={CODES[target]}>"), *self.encode(text), self.token("<eos>")]


def replay(path, rust, cases, inputs):
    report = json.loads(path.read_text(encoding="utf8"))
    output = {}
    for group in ("captions", "references"):
        for row in report[group]["rows"]:
            key = row["id"], row["source"], row["target"]
            check(key not in output and cases.get(key) == row["text"], f"wrong fixture {key}")
            check(inputs[key] == row["input_ids"], f"encoder mismatch {key}")
            check(row["ok"] and row["reached_eos"] and not row["error"], f"unfinished {key}")
            ids = row["output_ids"]
            check(rust.decode(ids).strip() == row["translation"], f"detokenization mismatch {key}")
            output[key] = ids
    check(output.keys() == inputs.keys(), "missing cases")
    check(digest(output) == OUTPUT_SHA[report["ort_version"]], "decoder output IDs changed")
    literal = report["e2e_special_token_injection"]
    check(literal["ok"] and literal["input"] == LITERAL and
          literal["input_ids"] == rust.frame("en", "es", LITERAL), "literal input mismatch")
    check(rust.decode(literal["output_ids"]).strip() == literal["translation"], "literal output mismatch")
    print(f"{path.name} matched all 70 input and output sequences, EOS flags and literal control case")
    return output


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tokenizer", type=Path, default=MODEL / "tokenizer.json")
    parser.add_argument("reports", nargs="*", type=Path)
    args = parser.parse_args()
    pilot = json.loads(PILOT.read_text(encoding="utf8"))
    files = next(a["files"] for a in pilot["windows_artifacts"] if a["id"] == "vox")
    pin = next(f for f in files if f["file"] == "tokenizer.json")
    check(args.tokenizer.stat().st_size == pin["bytes"], "wrong tokenizer size")
    model = args.tokenizer.read_bytes()
    check(hashlib.sha256(model).hexdigest() == pin["sha256"], "wrong tokenizer revision")
    cases = {(f"{r['clip']}#{r['line']}", "en", "es"): r["source"] for r in pilot["captions"]}
    for direction in pilot["directions"]:
        source, target = direction["source"], direction["target"]
        for case_id in direction["tests"]["vox"]["outputs"]:
            cases[case_id, source, target] = pilot["references"][case_id][source]
    rust = RustTokenizer(model)
    try:
        inputs = {key: rust.frame(key[1], key[2], text) for key, text in cases.items()}
        check(len(inputs) == 70 and digest(inputs) == INPUT_SHA, "encoder IDs changed")
        check(rust.encode(LITERAL) == LITERAL_IDS and rust.decode(LITERAL_IDS) == LITERAL,
              "control tokens did not survive literally")
        en_es = next(d for d in pilot["directions"] if (d["source"], d["target"]) == ("en", "es"))
        check(rust.decode(SAMPLE_IDS).strip() == en_es["tests"]["vox"]["outputs"]["1871"]["text"],
              "decoder sample changed")
        print("Rust matched 70 pilot inputs, literal IDs and round-trip, and the en-es decoder sample")
        baseline = None
        for report in args.reports:
            output = replay(report, rust, cases, inputs)
            if baseline is None:
                baseline = output
            else:
                first = sum(ids[0] == baseline[key][0] for key, ids in output.items())
                full = sum(ids == baseline[key] for key, ids in output.items())
                print(f"Compared with first report, {first}/70 first tokens and {full}/70 full outputs agree")
    finally:
        rust.destroy(rust.handle)


if __name__ == "__main__":
    main()
