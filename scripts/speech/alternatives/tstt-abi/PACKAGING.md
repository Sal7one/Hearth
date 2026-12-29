# Android packaging for tstt

The Play and FOSS apps include `libhearth_tstt.so` in ARM64 and universal
APKs. It targets API 28 and uses Hearth's shared C++ runtime. Other Android
ABIs and Quest omit this library. Model weights are separate.

Use Python 3.11+, Git and Android NDK 27.0.12077973. Set `ANDROID_NDK_HOME`
or pass `--ndk PATH`. From Hearth's root, rebuild and compare against the
checked-in files with

```sh
python scripts/speech/alternatives/tstt-abi/stage.py
```

The first build fetches the [pinned SPE Labs sources](https://github.com/spelabs-ai/tstt/tree/25a4f6602c93e3d04a7bf45077aecb45f444cc42).
Later runs reuse the verified checkout. The [upstream build](../tstt/)
compiles ARMv8-A NEON, dot product and FP16 kernels for runtime dispatch.
The [adapter](../../../../common-jni/src/main/cpp/speech/tstt/tstt_backend.cpp)
exports `hearth_speech_backend_v1` for speech ABI 2.

After changing the adapter or updating the engine, use

```sh
python scripts/speech/alternatives/tstt-abi/stage.py --stage
```

Review the library and its entry in [SHA256SUMS](../../../../common-jni/src/main/jniLibs/SHA256SUMS),
the [MIT license](../../../../common-jni/src/main/assets/licenses/tstt/tstt-LICENSE.txt)
and the [build record](../../../../common-jni/src/main/assets/licenses/tstt/runtime-build.json).
The record includes source and builder hashes with LF line endings. For an
upstream update, keep the revision in the [builder](../tstt/build.py),
[adapter](../../../../common-jni/src/main/cpp/speech/tstt/versions.h)
and [release checks](../../../verify-release.py) in sync.

After building both QA editions, run `python scripts/verify-release.py`.
Android CI checks the packaged bytes, licenses, source hashes, export,
dependencies, ABI and 16 KiB segment alignment in both QA and release APKs.
