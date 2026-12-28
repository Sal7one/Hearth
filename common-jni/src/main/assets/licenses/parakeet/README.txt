Hearth Parakeet CPU speech adapter for Android arm64-v8a. No model weights included.
Runtime: https://github.com/anomalyco/transcribe.cpp/tree/60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19
Hex Android patches: https://github.com/anomalyco/hex/tree/02da46dba7b7e4ce07b0882f9e2329590b09a983/android/app/src/main/cpp
The patches disable debugger launches and limit the native registry to Parakeet.
Native sources and patches are MIT licensed. Model weights have separate terms.
See runtime-build.json and scripts/speech/parakeet/README.md for source pins and rebuild steps.
