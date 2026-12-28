# Run Hex weights through Hearth

This CPU-only benchmark plugin implements Hearth's [speech ABI](../../../../common-jni/src/main/cpp/speech/backend_abi.h).
The [Android runner](../android/) calls it through `SpeechNativeSession`.
The [Windows runner](../windows/run.py) uses Hearth's desktop JNI loader.
The benchmark plugin stays outside the app bundle. Hearth's
[production Parakeet backend](../../../../common-jni/src/main/cpp/speech/parakeet/parakeet_backend.cpp)
uses the same speech ABI with its own live endpointing and desktop file handling.

The plugin receives 16 kHz mono audio, preserves silence and decodes once at
`finish`. It returns one English final per nonempty clip and keeps the model
loaded across resets. Use four threads. The limit here is 60 seconds and the
desktop JNI limit is 30 seconds. These tests measure offline transcription.

| Hearth backend ID | GGUF variant | Prompt | Available in |
| --- | --- | --- | --- |
| `parakeet_110m` | `tdt_ctc-110m` | None | Android, Windows |
| `parakeet_unified_en` | `unified-en-0.6b` | None | Android, Windows |
| `nemotron_hex` | `nemotron-3.5-asr-streaming-0.6b` | `en-US` | Android, Windows |
| `cohere_v2` | `cohere-transcribe-2.0-nano` | `en` | Windows |

Use **Parakeet 110M** for a direct comparison with Hex's Android English
benchmark. Android Cohere tests use Hearth's regular plugin. The Nemotron
proof uses Hex's GGUF conversion and differs from Hearth's native Nemotron
runtime. Neither is a measurement of streaming latency.

## Build both sides

Run from the Hearth repository root in x64 Visual Studio 2022 Developer
PowerShell with Git supporting `clone --revision`, Python 3, CMake and the Android SDK.
Use the SDK's CMake 3.22.1 package for Ninja and NDK 27.0.12077973 for arm64.
Start with empty output directories. If the pinned checkouts or archives are
already available, reuse them so both runners link the same object files.

```powershell
$work = 'build/hex-match'
$scripts = 'scripts/speech/hex-compare'
$sdk = "$env:LOCALAPPDATA/Android/Sdk"
$ndk = "$sdk/ndk/27.0.12077973"
$cmake = "$sdk/cmake/3.22.1/bin"
$source = 'https://github.com/anomalyco/transcribe.cpp.git'
git clone --depth 1 --revision 02da46dba7b7e4ce07b0882f9e2329590b09a983 https://github.com/anomalyco/hex.git "$work/hex"
```

### Android arm64

The [Hex build](../hex/build.py) retrieves the archive at
`60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19` and applies Hex's Android patches.
The bridge links the same four static archives from `android-hex/out` as
`englishbench`. Stage `bridge/android-exact/libhearth_match_parakeet.so`
under the phone test directory alongside Hearth's `libc++_shared.so`.

```powershell
python "$scripts/hex/build.py" android --ndk $ndk
& "$scripts/bridge/build.ps1" -Platform Android -Sdk $sdk
```

### Windows x64

Hex pins a different transcribe.cpp commit on desktop. Build an AVX2 CPU
runtime once for both the Windows port of Hex's benchmark and Hearth's DLL.
This comparator is separate from the GPU-accelerated Hex desktop app.

```powershell
git clone --depth 1 --revision e5570b1e4584eacfb075d245366dc22a940e0f6e $source "$work/tcpp/src"
$common = @('-G', 'Ninja', "-DCMAKE_MAKE_PROGRAM=$cmake/ninja.exe", '-DCMAKE_BUILD_TYPE=Release',
    '-DTRANSCRIBE_BUILD_TESTS=OFF', '-DTRANSCRIBE_INSTALL=OFF', '-DTRANSCRIBE_BUILD_SHARED=OFF',
    '-DTRANSCRIBE_GGML_BACKEND_DL=OFF', '-DTRANSCRIBE_METAL=OFF', '-DTRANSCRIBE_VULKAN=OFF',
    '-DTRANSCRIBE_USE_SYSTEM_BLAS=OFF', '-DTRANSCRIBE_USE_OPENMP=OFF', '-DGGML_OPENMP=OFF', '-DGGML_NATIVE=OFF')
cmake -S "$work/tcpp/src" -B "$work/tcpp/win-cpu" @common `
    -DCMAKE_TRY_COMPILE_CONFIGURATION=Release -DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreadedDLL `
    -DTRANSCRIBE_BUILD_EXAMPLES=ON -DTRANSCRIBE_BUILD_TOOLS=ON -DTRANSCRIBE_CPU_DISPATCH=OFF `
    -DGGML_AVX=ON -DGGML_AVX2=ON -DGGML_FMA=ON -DGGML_F16C=ON -DGGML_BMI2=ON
cmake --build "$work/tcpp/win-cpu" --target transcribe-cli transcribe-bench --parallel 4
python "$scripts/hex/build.py" windows
& "$scripts/bridge/build.ps1" -Platform Windows -Sdk $sdk
```

The DLL is `build/hex-match/bridge/windows/hearth_match_parakeet.dll`.
The Windows runner stages it in a private test directory.

### Optional Android control

The initial pilot used the same Android revision without the two Hex patches.
Keep its results separate. To reproduce it, reuse `$common` above and run
these commands. The output is `bridge/android/libhearth_match_parakeet.so`.

```powershell
git clone --depth 1 --revision 60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19 $source "$work/tcpp/android-src"
& "$cmake/cmake.exe" -S "$work/tcpp/android-src" -B "$work/tcpp/android" @common `
    "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" `
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared `
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_POSITION_INDEPENDENT_CODE=ON `
    '-DCMAKE_C_FLAGS=-fvisibility=hidden -ffunction-sections -fdata-sections' `
    '-DCMAKE_CXX_FLAGS=-fvisibility=hidden -ffunction-sections -fdata-sections -fvisibility-inlines-hidden' `
    -DGGML_CPU_ARM_ARCH=armv8-a -DTRANSCRIBE_BUILD_TOOLS=OFF -DTRANSCRIBE_BUILD_EXAMPLES=OFF
& "$cmake/cmake.exe" --build "$work/tcpp/android" --target transcribe --parallel 4
& "$scripts/bridge/build.ps1" -Platform AndroidControl -Sdk $sdk
```
