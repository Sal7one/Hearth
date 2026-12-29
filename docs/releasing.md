# Building and publishing Hearth

The source is self-contained. Use the [README toolchain and gates](../README.md#build).
The application ID remains `com.sal7one.transiber` for compatibility; Hearth is the
visible name. Both flavors support ARM64, ARMv7, x86_64 and x86, Android 9+, with playback
capture on Android 10+. Universal APKs include all four architectures.
The new CT2, Magpie and Cohere/Fun-ASR/Voxtral runtimes are optional ARM64 components;
other architectures retain their supported existing engines. TVs use cloud connections
and cannot install or execute downloaded local models.

| Variant | Network | Translation/download differences |
| --- | --- | --- |
| play | Explicit cloud connections and HTTPS downloads | Includes Google ML Kit SDK/packs and provider clients |
| foss | No Internet/network-state permissions | No ML Kit, cloud actions or download delegation; import models locally |

Both flavors use the same application ID within a build type, so they replace one
another rather than installing side by side. Do not uninstall to switch if you need
to retain app-private history, keys and models. Both QA artifacts use `.qa` and debug
signing. Different computers may have different debug keys, so their QA APKs may not
upgrade each other. Debug builds use `.debug`; release uses the base ID.

## Before publishing

1. Run tests, native host suites, package tests, both QA builds and
   `python3 scripts/verify-release.py`. The verifier checks permissions, native
   dependency closure, 16 KB page alignment, packaged vendor hashes and provenance,
   plus `apksigner` verification and the current package ID/version. All delivery
   APKs must use the same signer. An unsigned APK must never be offered for installation.
2. Scan all Git history with Gitleaks, including tags/branches:
   `gitleaks git --log-opts='--all' --redact=100 .`. CI pins Gitleaks and its checksum.
   Also scan the final source archive with `gitleaks dir --redact=100` after extraction.
3. Check `git status --short`, `git diff --check`, and ignored tracked files with
   `git ls-files --cached --ignored --exclude-standard`. No credentials, model
   weights, APKs, local SDK configuration or signing material belong in source.
4. Build from a clean checkout with ANDROID_HOME set. Keep the existing tagged
   native libraries and license assets; do not download model weights into Git.
5. Include changelog, privacy, third-party notices and actual tested-device limits.
   Enable GitHub private vulnerability reporting before directing users to it.

Create a source-only archive from the reviewed commit, never by zipping the working
folder (which contains ignored models/builds/local configuration):

```sh
git archive --format=zip --prefix=hearth/ HEAD -o /tmp/hearth-source.zip
```

The repository's Android workflow builds both QA APKs and uploads them as CI
artifacts. It does not publish releases or contain production signing secrets.
Creating the GitHub repository, pushing and publishing a release are explicit
maintainer actions. No repository URL is assumed in these instructions.

The speech host suite in both Android and native-host CI explicitly uses
`CXX=clang++`, matching the compiler family used by Android's NDK. Its private
Whisper function table currently uses declarations that GCC rejects even though
Clang builds the production adapters. The workflow prints the selected compiler
version; [GitHub's Ubuntu runner software list](https://github.com/actions/runner-images/blob/main/images/ubuntu/Ubuntu2404-Readme.md)
includes Clang. Local runs can select an installed LLVM compiler with
`CXX=/path/to/clang++ bash common-jni/src/main/cpp/speech/tests/run_speech_tests.sh`.
All address/undefined-behavior sanitizers and test assertions remain enabled.
This CI toolchain choice does not establish GCC support or change any native
source, vendored runtime binary or provenance record.

## Installable QA downloads

Until a production signing key is configured, use the release-optimized,
debug-signed QA variant for GitHub installation downloads:

```sh
./gradlew :app:assemblePlayQa :app:assembleFossQa
python3 -m unittest discover -s scripts -p 'test_apk_delivery.py'
python3 scripts/verify-release.py
```

Upload `app/build/outputs/apk/{play|foss}/qa/*.apk` with names containing `qa`
and describe them as debug-signed test builds. ARM64 is appropriate for the
Galaxy S25 Ultra and S22 Ultra; universal supports all four bundled CPUs.
QA uses `com.sal7one.transiber.qa` and installs alongside the base-ID Release
app. Keep the existing QA signing key for updates; never advise uninstalling as
a routine fix because that removes app-private history, keys and models.

## Production speech dispatch checks

Android 0.34.0 (build 130) and Quest share the ARM64 CPU libraries for
Cohere Transcribe 2.0 Nano Q8 and Nemotron 3.5 ASR 0.6B Q8. Check both
the files in the APKs and the engine selected when a model opens.

1. Run the speech host suite above. Check that unsupported CPUs, low
   memory and failed initialization keep the standard CPU path. Explicit
   GPU choices and other models must keep their existing engines.
2. Run `python3 scripts/verify-release.py` on the full Android QA builds.
   It checks both `_i8mm_q8.so` libraries in ARM64 and universal APKs,
   their build records, native dependencies, exports, alignment and
   notices. For Quest, run the [APK checks](../scripts/speech/i8mm/PACKAGING.md)
   on both Offline and Connected. Keep both the dot-product and portable
   CPU fallbacks in each ARM64 package.
3. On an authorized ARM64 device with I8MM, replay the same audio through
   production Kotlin and JNI with automatic selection and with I8MM disabled.
   Use Python 3.11+ and a new output directory. Set `SERIAL` to the device
   ID and `COHERE_GGUF` and `NEMOTRON_GGUF` to the pinned model paths.
   The test APK keeps its files separate from the user's Hearth app.

```sh
./gradlew -PhearthAbis=arm64-v8a :common-jni:assembleDebugAndroidTest
adb -s "$SERIAL" install -r -t common-jni/build/outputs/apk/androidTest/debug/common-jni-debug-androidTest.apk
python3 scripts/speech/hex-compare/fixtures.py --hearth-only
python3 scripts/speech/i8mm/android_smoke.py --serial "$SERIAL" \
  --cohere "$COHERE_GGUF" --nemo "$NEMOTRON_GGUF" --out build/i8mm/qa-130
```

Check that the automatic sessions report `ARM I8MM packed Q8` and the
controls stay on the standard CPU path. Review both summary files for
timing, word errors and changed transcripts. On an ARM64 device without
I8MM, add `--expect-fallback` and choose a separate output directory.
Report these as English replay measurements with 12-second windows.
Live caption delay and headset performance require separate measurements.

## Android 0.33.0 signing change

**The 0.30.6 GitHub APKs require a fresh install to move to 0.33.0 or
0.34.0.** The QA certificate changed with 0.33.0 while the package ID
stayed the same. Android cannot install either build over 0.30.6 or keep
both versions in the same user profile.

Keep 0.30.6 installed if its local data matters. Removing it deletes private
history, stored API keys and downloaded models. Before choosing a fresh
install, save any needed exports outside the app, check that the files open,
and confirm you can retrieve your credentials and models. A settings export
does not preserve all private data. Never put keys in Git or release assets.

## Verifying updates after 0.33.0

**0.34.0 (build 130) must update 0.33.0 (build 129) in place.** Use a
clean checkout and the same QA certificate for both editions. Keep the
signing file securely backed up outside the repository. The verifier pins
the two published 0.33.0 ARM64 APK hashes and their signing certificate.
It rejects the old 0.30.6 signer and any attempt to verify 0.33.0 as an
upgrade to itself.

```sh
./gradlew :app:assemblePlayQa :app:assembleFossQa
python3 scripts/verify-release.py
gh release download v0.33.0 --repo Sal7one/Hearth --pattern 'hearth-0.33.0-*-arm64-v8a-qa.apk' --dir build/qa-previous
python3 scripts/verify-qa-upgrade.py --previous-dir build/qa-previous --evidence-dir build/qa-evidence
```

The upgrade check compares the published file hashes and signing certificate,
checks the package name and increasing version code, then records the current
ARM64 hashes. It does not install an APK. If the check fails, keep the last
working download available. Once the release commit is tagged locally,
run the packaging gate on that same checkout.

```sh
python3 scripts/package-android-qa.py --tag "$(git describe --tags --exact-match HEAD)" --evidence-dir build/qa-evidence
```

The resulting `build/releases/<tag>` folder contains all ten installable
APKs, the corresponding aria2 source, validation receipts and checksums.
When adding the [TinyASR presets](setup-bundles-and-portable-workflows.md#tinyasr-presets)
or other assets, regenerate the checksums for the complete download set.

## Production signing

Release builds deliberately have **no signing configuration**. These commands produce
unsigned APKs for both flavors:

```sh
./gradlew :app:assemblePlayRelease :app:assembleFossRelease
python3 scripts/verify-release.py --build-type release --allow-unsigned-for-signing
```

The explicit option permits internal checks before signing and prints **NOT
INSTALLABLE**. Without it, the verifier rejects unsigned APKs. Do not upload
these inputs as app downloads.

Create and securely back up a release keystore outside this repository using Android
Studio's **Generate Signed Bundle / APK** flow, or use an existing release key. With
Android build-tools 36.0.0 installed, the command-line signing flow is:

```sh
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -P 16 -f 4 \
  app/build/outputs/apk/play/release/app-play-arm64-v8a-release-unsigned.apk /tmp/hearth-play-aligned.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" sign \
  --ks /absolute/private/path/hearth-release.jks --ks-key-alias hearth \
  --out app/build/outputs/apk/play/release/app-play-arm64-v8a-release.apk /tmp/hearth-play-aligned.apk
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --verbose --print-certs \
  app/build/outputs/apk/play/release/app-play-arm64-v8a-release.apk
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 -v 4 \
  app/build/outputs/apk/play/release/app-play-arm64-v8a-release.apk
```

The signing tool prompts for passwords; do not put them in shell arguments or Git.
Repeat for both flavors and every ABI/universal APK, then run
`python3 scripts/verify-release.py --build-type release` without the unsigned
option. The verifier prefers the signed output filenames shown above. Keep the same key for future release
upgrades and bump versionCode/versionName per release. APKs and a SHA-256 checksum
file belong in GitHub release assets, not committed source. Google Play publication
additionally requires its current store declarations and signing workflow; a passing
local build is not store approval.

## Android QA downloads

The [Android 0.34.0 release](https://github.com/Sal7one/Hearth/releases/tag/v0.34.0)
lists individual Play and FOSS APKs for the supported CPUs, universal APKs and
SHA256SUMS. The [installation guide](installing-qa.md) covers choosing a build,
updating in place and checking its checksum.
