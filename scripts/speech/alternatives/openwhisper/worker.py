"""One preloaded OpenWhisper recognizer in its own embedded Python interpreter."""
import array
import hashlib
import json
from pathlib import Path
import sys
from time import perf_counter_ns
import wave


def samples(path):
    with wave.open(str(path), "rb") as stream:
        if (stream.getframerate(), stream.getsampwidth(), stream.getnchannels()) != (16000, 2, 1):
            raise ValueError(f"Invalid WAV {path.name}")
        pcm = array.array("h", stream.readframes(stream.getnframes()))
    return array.array("f", (v / 32768 for v in pcm))


def main():
    from services.local_asr.transcribe_engine import TranscribeRecognizer, library_path
    model, device, threads, passes, *paths = sys.argv[1:]
    clips = [(Path(path).stem, samples(Path(path))) for path in paths]
    family = "cohere_transcribe" if Path(model).name.startswith("cohere-") else "parakeet_unified"
    runtime = str(Path(sys.executable).parent)
    with library_path(runtime).open("rb") as dll:
        digest = hashlib.file_digest(dll, "sha256").hexdigest()
    start = perf_counter_ns()
    recognizer = TranscribeRecognizer(runtime, model, device, family=family)
    rows = []
    try:
        # The app lets the runtime choose its worker count. Match Hearth here.
        recognizer.session.close()
        recognizer.session = recognizer.model.session(n_threads=int(threads))
        load = (perf_counter_ns() - start) / 1e6
        for clip, audio in [clips[0]] + clips * int(passes):
            start = perf_counter_ns()
            result = recognizer.transcribe(audio, language="en")
            ms = (perf_counter_ns() - start) / 1e6
            rows.append(dict(id=clip, ms=ms, load_ms=load, text=result["text"],
                             device=recognizer.device, library_sha256=digest,
                             execution=recognizer.gpu_name or recognizer.device))
    finally:
        recognizer.close()
    print(json.dumps(rows))


if __name__ == "__main__":
    main()
