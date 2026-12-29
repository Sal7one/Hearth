# Melser v67 native English to Spanish probe

Run from the Hearth root in an **x64 Native Tools Command Prompt for Visual Studio 2022** with Python 3.10+.
Use a trusted, existing Windows CT2 Release build and a local Hearth `ct2-melser-v67-en-es` import ZIP.
The probe runs offline. It compiles only [probe.cpp](probe.cpp), reusing the static libraries and link list from
`build/ct2-runtime/windows-x64/ct2_smoke.vcxproj`. The executable and extracted model live in a temporary directory under `build/`.

```bat
set CT2_VERBOSE=1
python -B scripts/translation/melser-probe/run.py build/ct2-melser-v67-en-es.zip > build/melser-probe.json
```

If the dependencies are missing, the separate `python scripts/desktop/build-native.py --stage ct2` setup step can
fetch and build them. To make the ZIP from already downloaded model files, run
`python scripts/translation/ct2/package.py ct2-melser-v67-en-es PATH_TO_FILES build/ct2-melser-v67-en-es.zip`.
The probe accepts `--native PATH` for an existing trusted build of this probe linked like Hearth's `ct2_smoke`
with the CT2 wrapper include directory added. Automatic compilation is Windows x64 only.

## Reading the result

The runner checks the manifest, five exact filenames, byte counts and SHA-256 hashes against
[Hearth's model inventory](../../../docs/handoff/models/translation.json) before inference.
It opens the current [Ct2Model](../../../common-jni/src/main/cpp/translation/ct2/ct2_model.h) in mode 6
with two requested threads, INT8_FLOAT32, greedy decoding, unknown tokens disabled and a 384-token limit.
Source and target use separate SentencePiece files. The wrapper appends a single source EOS.
Check the stderr report for Ruy and the selected compute type.

After one warm-up, inspect the JSON rows for three FLEURS references and ten Parakeet final lines
from the [public pilot](../../../docs/research/android-live-translation/pilot.json), followed by five
synthetic checks. Review the price, Sahel spelling, repetition, punctuation and literal tags by eye.
The probe fails if the literal tags become special source pieces, an idle abort changes the warm-up
translation or a retired session accepts a new request. Successful execution can still produce bad translations.

These are single-pass host timings. Opening excludes ZIP checks and compilation. Translation includes
tokenization and decoding. This skips JNI, Kotlin's standalone punctuation bypass, live audio, in-flight
cancellation, Android ARM kernels and thermal testing. Do not infer phone speed or accuracy from these medians.
