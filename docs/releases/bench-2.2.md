# Hearth Bench 2.2 for Android

Compare speech engines on your own ARM64 phone. Install
**hearth-bench-2.2-arm64-v8a.apk** on Android 9 or newer. Bench runs
separately from the Hearth caption app and leaves its settings alone.

1. Open **Models** and choose a model. For a small first download, select
   **tstt · Conformer Small Q8** (14 MB).
2. Start **Quick**. Bench times the same recordings with different CPU settings.
3. Check both processing time and word errors before choosing a setup.

Bench now has 25 speech options across 17 backends, plus five translation
options. The three new tstt choices are Parakeet 110M, Conformer Small
and Cohere Transcribe 2 Nano. The reports distinguish engine and weight
changes from thread tuning. The speech.cpp matrix experiments are separate
command-line benchmarks.

This test build uses a developer certificate. If Android rejects an update
from a differently signed local build of Bench, keep your existing install
and its reports. Model weights download separately. Bench uses Internet
access for downloads. The test recordings are bundled and the app does
not request microphone permission.

The release APK passed signature, version, ARM64 library and alignment
checks. The new engines passed native session tests on a Galaxy S22 Ultra.
The timing data comes from public recordings. The full Bench 2.2 interface
was not tested on a device.

[Guide](https://github.com/Sal7one/Hearth/blob/bench-v2.2/bench/README.md) ·
[Samsung measurements](https://github.com/Sal7one/Hearth/tree/bench-v2.2/docs/benchmarks/2026-12-29-android-speech) ·
[Licenses](https://github.com/Sal7one/Hearth/blob/bench-v2.2/THIRD_PARTY_NOTICES.md) ·
[Privacy](https://github.com/Sal7one/Hearth/blob/bench-v2.2/PRIVACY.md)
