# Compare an Android speech engine

Start with the [Samsung results](../../../docs/benchmarks/2026-12-29-android-speech/README.md).
To check the exported scores without a phone, run these commands from Hearth's
root with Python 3.11 or later.

```sh
python -B scripts/speech/alternatives/export.py --check
python -B -m unittest discover -s scripts/speech/alternatives
```

## Choose a path

| Path | What runs |
| --- | --- |
| [Hearth](../hex-compare/android/README.md) | Native Android speech session, CPU libraries from the APK and one fixed language per process |
| [tstt ABI](tstt-abi/README.md) | The Hearth path with the same library, model pins and window as the experimental ARM64 Android option |
| [tstt](tstt/README.md) and [Cohere Q4](tstt-cohere/README.md) | Whole-clip C decoder for comparison |
| [speech.cpp](speechcpp/README.md) and [exports](speechcpp-models/README.md) | Cohere Nano, Nemotron 3.5, optional I8MM packing |
| [parakeet.cpp](parakeetcpp/README.md) | TDT vs CTC and a separate Realtime EOU streaming model |
| [CrispASR](crispasr/README.md) | Parakeet, Phonon 2 and X-ASR |
| [GigaAM and Canary](gigaam/README.md) | Russian CTC and RNN-T, multilingual Canary, experimental ABI adapter |
| [Marmalade](marmalade/README.md) | Separate Android service, ONNX Runtime, own timing boundaries |
| [Paced replay](paced/README.md) | Native transcript events as frames arrive at recording speed |
| [OpenWhisper](openwhisper/README.md) | Separate Windows CPU check |

## Reproduce the Parakeet comparison

Use a dedicated ARM64 test phone with USB debugging authorized. Select one device
with `ANDROID_SERIAL`. This path does not install an app, open the microphone
or read installed app data. Use only trusted builds and verified weights.
Use Android NDK 27.0.12077973. Build an ARM64 Play QA APK first. The
[Hex comparison](../hex-compare/README.md) describes how to populate
`build/hex-match/models/hex/` with the pinned GGUF weights.

```powershell
$base = 'build/hex-match'
$alt = 'scripts/speech/alternatives'
python scripts/speech/hex-compare/fixtures.py --hearth-only
python scripts/speech/hex-compare/android/build.py --ndk "$env:ANDROID_NDK_HOME"
python "$alt/tstt/fetch.py" accurate tiny
$dir = '/data/local/tmp/hearth-speech'
adb shell "mkdir $dir && mkdir $dir/wavs"
if ($LASTEXITCODE) { throw 'Use a new test directory' }
foreach ($file in 'hearthbench','libc++_shared.so','libhearth_parakeet.so','libhearth_tstt.so') {
    adb push "$base/android-hearth/$file" "$dir/"
}
adb push "$base/models/hex/parakeet-tdt_ctc-110m-Q8_0.gguf" "$dir/"
adb push build/alternatives/tstt/models/accurate.q8.tstt "$dir/"
adb push "$base/corpus/wavs/." "$dir/wavs/"
adb shell "cd $dir && chmod 700 hearthbench && sha256sum hearthbench *.so *.gguf *.tstt"
$manifest = "$base/corpus/manifest.tsv"
$out = 'build/alternatives/benchmark/repeat'
python -B "$alt/android.py" $manifest hearth-110 tstt-110 --dir $dir --rounds 6 --out $out
if ($LASTEXITCODE) { throw 'Incomplete comparison' }
$rows = (Get-ChildItem $out -Filter '*.jsonl').FullName
python -B "$alt/score.py" $manifest $rows --baseline hearth-110-t4-w12000 --runs 6 --verify-wavs --json "$out/summary.json"
```

Check the hashes against the [recorded inputs](../../../docs/benchmarks/2026-12-29-android-speech/data/runs.json)
and the [native library manifest](../../../common-jni/src/main/jniLibs/SHA256SUMS).
A rebuilt comparator can have a different executable hash. Record it.
For the 100-clip comparison, follow the [corpus recipe](corpus/README.md),
push `heldout/en/wavs/.` into the same WAV directory, add `tiny.q8.tstt`,
select `heldout/en/manifest.tsv` and run `hearth-110 tstt-110 tstt-small`
with two rounds in a new output directory. Use the same pass count for scoring.

## Compare speech.cpp with identical weights

Build the [default and I8MM variants](speechcpp/README.md) and stage both
executables and the two [verified weights](speechcpp-models/README.md) in
the directory above. Only run the optimized build on a compatible chip.
The runner checks I8MM, dot product and FP16. Keep the default chunk size
for Nemotron. These commands reuse the seven-clip manifest and WAVs.

```powershell
foreach ($model in 'nano','nemo') {
    $out = "build/alternatives/benchmark/i8$model"
    python -B "$alt/android.py" $manifest "speechcpp-$model" "speechcpp-i8mm-$model" --dir $dir --rounds 2 --out $out
    if ($LASTEXITCODE) { throw 'Incomplete comparison' }
    $rows = (Get-ChildItem $out -Filter '*.jsonl').FullName
    python -B "$alt/score.py" $manifest $rows --baseline "speechcpp-$model-t4" --runs 2 --verify-wavs --json "$out/summary.json"
}
```

Check the per-process logs for positive `repacked_tensors` and compare
the transcripts as well as edit counts. The Samsung Nemotron runs had
identical word errors with one difference in sentence punctuation and case.

## Add a candidate

Keep the build recipe, revision, model terms and CPU requirements together.
The standalone programs read a UTF-8 order file with one ID and language
per row, separated by a tab. For each row they emit six tab-separated fields
in order — ID, wall ms, process CPU ms, model load ms, peak RSS in KiB and
text. Send logs to stderr and return a failure code on incomplete inference.
Keep empty text in the output. Add the invocation to `RUNNERS` in [android.py](android.py).
For app integration, use the [speech ABI](../../../common-jni/src/main/cpp/speech/backend_abi.h)
and check lifecycle, language support, memory, file validation and packaging.

Each run starts a fresh process per engine, discards one warm-up, reverses
clip and engine order on even passes and checks every staged audio digest.
The runner waits at Android thermal level 2 or battery temperature 40 °C
before starting a process. It stops on severe thermal status during a run.
It records executable and model hashes, not their trustworthiness. Verify
downloads separately. Preserve logs and hashes with the results.

Compare within the same suite. Nonidentical weights or tuning yield a comparison
of complete setups. A change to packing alone needs the same weights, CPU
settings, language, decoding and timing protocol, plus repeatable scores.
Use the paced runner for native event timing. Visible subtitle delay requires
a separate capture of the app, translation and display.
