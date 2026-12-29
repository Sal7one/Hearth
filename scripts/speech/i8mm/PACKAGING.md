# ARM64 Q8 speech libraries

Android and Quest consume the same prebuilt libraries through `common-jni`.
The `_i8mm_q8.so` suffix keeps these libraries separate from Bench's generic
`_i8mm.so` and `_i8mm_repack.so` experiments. The production builds pack
selected Q8 encoder weights while loading the original model. Both CPU
fallbacks stay packaged alongside them.

## Verify a checkout or an APK

Run from the repository root with Python 3.11 or newer. These commands work
offline and require neither the Android SDK nor model downloads.

```sh
python -B scripts/speech/i8mm/stage.py
python -B scripts/speech/i8mm/stage.py --verify-apk path/to/android-arm64.apk --verify-apk path/to/quest.apk
```

The first command verifies the source hashes, upstream pins and both ARM64
libraries against `common-jni/src/main/assets/licenses/arm-i8mm/runtime-build.json`
and `common-jni/src/main/jniLibs/SHA256SUMS`. The second checks the packaged
copies of those libraries, the four CPU fallbacks and the bundled notices.
Use `scripts/verify-release.py` for the full Android release checks.

## Rebuild

Install Git, CMake 3.26 or newer, Ninja, and Android NDK 27.0.12077973.
Set `ANDROID_NDK_HOME` to that NDK directory. Run the following command to
build both libraries and compare the output with the committed copies.

```sh
python -B scripts/speech/i8mm/stage.py --build
```

The two recipes under `cohere/` and `nemo/` use pinned upstream revisions
and work in separate directories under `build/i8mm/`. They need network
access on a clean checkout. Set `HEARTH_BUILD_JOBS` to control parallelism.
The comparison requires an exact binary match. Rebuilding Nemotron in a
different directory can change the GNU build ID, even when the rest of
the stripped file is identical. Investigate any difference before staging.

To update the checked-in files after changing a recipe, run
`python -B scripts/speech/i8mm/stage.py --build --stage`.
Use `--stage` alone when both recipes have already been built separately.
Add `--fallbacks` when the shared [Nemotron live speech recipe](nemo/README.md#language-detection-during-live-speech)
changes, or after replacing its baseline or dot-product library. This
rebuilds and verifies both ARM64 fallback copies with the same language
handling as the packed runtime. For example, use
`python -B scripts/speech/i8mm/stage.py --build --fallbacks --stage`.

The staging step inspects both libraries before writing either one. It checks
the exported ABI, unique SONAMEs, CPU instructions, Android dependencies and
16 KiB page alignment. Review the new hashes and run the device comparison
in `android_smoke.py` before publishing. APK verification alone cannot
establish the runtime selected on a particular device, speed or accuracy.
