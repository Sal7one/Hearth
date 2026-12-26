# Hearth Bench

Measures how fast each build of Hearth's speech and translation engines runs on a real phone.
It is a separate app (`com.sal7one.hearth.bench`) and is never part of a Hearth release.

Every speed-up is relative to what Hearth does today: the same library, thread count and settings.
The app compares:

- CPU builds: ARMv8.0 (today), dot products, dot products plus matrix multiply, and both with
  GGML's repacked weights, which need a second copy of the weights in memory;
- thread counts of 2, 3, 4, 6 and 8;
- Vulkan and OpenCL, where Hearth ships them.

Only builds the phone's processor supports are run.

## Build and run

```
python bench/build_libraries.py
./gradlew -PhearthBench=true -PhearthAbis=arm64-v8a :bench:assembleRelease
python bench/run_on_phone.py --models FOLDER_WITH_GGUFS all
```

`build_libraries.py` needs `ANDROID_HOME`, NDK 27.0.12077973, CMake and Ninja. `run_on_phone.py` installs
the app over USB, copies the models, starts the run and prints the table. You can also open the app and use
it by hand: it downloads the models from the addresses pinned in Hearth's catalogue and checks each SHA-256.

## How it measures

- Each configuration runs alone in a new process, so memory peaks and caches do not carry over and
  a crash is reported as a result instead of ending the run.
- One warm-up item, then every item once. The whole list runs twice, the second time in reverse order.
- The app waits while Android reports the phone as warm, and repeats a run if the app was hidden during it.
- Text is compared with today's build, and speech also with the publisher's transcript (word errors).
  A build that returns no text counts as failed, not as fast.
- Audio and sentences are the seven English clips and four English to Arabic sentences of Hearth's
  benchmark suite (FLEURS, CC BY 4.0).

An emulator can test the app but not the engines' speed. The app and the script both say so.
