"""Linux host check of the actual paced runner with a deliberately slow fake backend."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import wave

HERE = Path(__file__).resolve().parent
CPP = HERE.parents[3] / "common-jni/src/main/cpp"
FAKE = r'''
#include "speech/backend_abi.h"
#include "speech/tstt/versions.h"
#include <thread>

struct State { int samples = 0, event = 0; bool voice = false; };
extern "C" const HearthSpeechBackend* hearth_speech_backend_v1() {
    static const HearthSpeechBackend api{
        HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "tstt", HEARTH_TSTT_REVISION,
        [](const HearthSpeechConfig*, void** p) { *p = new State; return 0; },
        [](void* p) { delete static_cast<State*>(p); },
        [](void* p, const float* data, size_t count) {
            auto& s = *static_cast<State*>(p);
            if (!s.samples && data[0] != 0) {
                std::this_thread::sleep_for(std::chrono::milliseconds(65));
                s.voice = true;
                s.event = 1;
            }
            s.samples += count;
            return 0;
        },
        [](void* p, HearthSpeechResult* r, int* available) {
            auto& s = *static_cast<State*>(p);
            *available = s.event != 0;
            if (s.event) *r = {sizeof(*r), s.event == 1 ? "a" : "a \"quote\"\nb", "en", s.event == 2, s.samples};
            s.event = 0;
            return 0;
        },
        [](void* p) { auto& s = *static_cast<State*>(p); if (s.voice) s.event = 2; return 0; },
        [](void* p) { *static_cast<State*>(p) = State{}; return 0; },
        []() { return "test error"; }, [](void*) { return "test execution"; }
    };
    return &api;
}
'''


def main():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        cxx = [os.getenv("CXX", "c++"), "-std=c++17", "-I", CPP, "-pthread", "-Wall", "-Wextra"]
        subprocess.run([*cxx, HERE / "pacedbench.cpp", CPP / "speech/speech_session.cpp",
                        CPP / "common/engine_interface.cpp", CPP / "common/json_utils.cpp",
                        "-ldl", "-o", "pacedbench"], cwd=root, check=True)
        subprocess.run([*cxx, "-x", "c++", "-", "-shared", "-fPIC", "-o", "libhearth_tstt.so"],
                       input=FAKE, cwd=root, text=True, check=True)
        (root / "wavs").mkdir()
        for label, sample in [("voice", b"\x01\x00"), ("silence", b"\x00\x00")]:
            with wave.open(str(root / "wavs" / (label + ".wav")), "wb") as wav:
                wav.setparams((1, 2, 16000, 0, "NONE", ""))
                wav.writeframes(sample * 1608)  # Short last frame.
        env = dict(os.environ, LD_LIBRARY_PATH=tmp)
        command = ["./pacedbench", "tstt", "ignored", "4", "order.tsv", "12000", "40"]
        order = root / "order.tsv"
        order.write_text("voice\ten\nsilence\ten\nvoice\ten\n")
        output = subprocess.check_output(command, cwd=root, env=env, text=True)
        first, empty, last = map(json.loads, output.splitlines())
        for row in (first, last):
            assert row["audio_ms"] == 100.5 and row["elapsed_ms"] >= 140.5
            assert row["first_event_ms"] == row["first_text_ms"]
            assert row["first_text_lag_ms"] >= 64 and row["max_backlog_ms"] >= 44
            assert row["late_frames"] >= 2 and row["text"] == 'a "quote"\nb'
            partial, final = row["events"]
            assert partial["audio_end_samples"] == 320 and not partial["final"]
            assert final["audio_end_samples"] == 2248 and final["on_finish"]
            assert abs(row["last_final_lag_ms"] - (row["elapsed_ms"] - 140.5)) < .001
        assert empty["text"] == "" and empty["events"] == []
        assert empty["first_text_ms"] is None and empty["last_final_lag_ms"] is None
        for bad in ("voice\ten\nvoice\tes\n", "../voice\ten\n", "truncated\ten\n"):
            order.write_text(bad)
            (root / "wavs/truncated.wav").write_bytes(b"RIFF")
            run = subprocess.run(command, cwd=root, env=env, capture_output=True)
            assert run.returncode == 1 and not run.stdout
    print("Paced replay smoke passed")


if __name__ == "__main__":
    main()
