#!/usr/bin/env python3
"""Check installable APK signatures/identity, contents and native runtime integrity."""
from pathlib import Path
import argparse, hashlib, json, os, re, subprocess, tempfile, zipfile
from native_abis import ABIS, source_set_digest, verify_elf
from apk_delivery import configured_identity, delivery_apk_path, select_subset, stray_delivery_apks, verify_delivery
from speech.i8mm.stage import verify_pins as verify_i8mm
if not __debug__:
    raise SystemExit("Verification requires Python assertions enabled; remove -O or PYTHONOPTIMIZE")

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--build-type", choices=["qa", "release"], default="qa")
parser.add_argument("--arm64-only", action="store_true", help="Verify both ARM64 QA APKs")
parser.add_argument("--allow-unsigned-for-signing", action="store_true",
                    help="Release-only internal pre-sign checks; unsigned APKs are NOT installable delivery artifacts")
parser.add_argument("--abis", help="Comma-separated subset of the ABIs this delivery ships; default is every ABI the repo builds")
parser.add_argument("--flavors", help="Comma-separated subset of product flavors; default is play,foss")
args = parser.parse_args()
build_type = args.build_type
if args.arm64_only and build_type != "qa":
    parser.error("--arm64-only applies only to QA builds")
if args.arm64_only and args.abis is not None:
    parser.error("--abis cannot be combined with --arm64-only")
if args.allow_unsigned_for_signing and build_type != "release":
    parser.error("--allow-unsigned-for-signing applies only to internal Release signing preparation")


def selection(name, known):
    try:
        return select_subset(getattr(args, name), known, name)
    except ValueError as error:
        parser.error(str(error))


abis = ("arm64-v8a",) if args.arm64_only else selection("abis", ABIS)
flavors = selection("flavors", ("play", "foss"))


def covers(available, what):
    """A full run demands every ABI; a narrowed run only demands its subset."""
    if abis == ABIS:
        assert set(available) == set(ABIS), what
    else:
        assert set(abis) <= set(available), what


root = Path(__file__).resolve().parents[1]
expected_identity = configured_identity((root/'app/build.gradle.kts').read_text(), build_type)
libroot = root / 'common-jni/src/main/jniLibs'
phone_assets = root / 'app/src/main/assets/phone-setup'
phone_crypto = json.loads((phone_assets / 'forge-source.json').read_text())
for name, digest in phone_crypto['files'].items():
    assert hashlib.sha256((phone_assets / name).read_bytes()).hexdigest() == digest, f'Phone crypto bundle changed: {name}'
vendor_hashes = {}
for native_root in (libroot, root/'hearth-onnx-runtime/src/main/jniLibs'):
    for line in (native_root / 'SHA256SUMS').read_text().splitlines():
        expected, name = line.split(None, 1)
        vendor_hashes["lib/" + name] = expected
        assert hashlib.sha256((native_root/name).read_bytes()).hexdigest() == expected, name

sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
if not sdk:
    props = root / 'local.properties'
    if props.exists():
        sdk = next((line.split('=',1)[1] for line in props.read_text().splitlines() if line.startswith('sdk.dir=')), None)
if not sdk:
    raise SystemExit('Set ANDROID_HOME or sdk.dir in local.properties')
sdk = Path(sdk)
exe = '.exe' if os.name == 'nt' else ''
readelf = next((sdk/'ndk/27.0.12077973/toolchains/llvm/prebuilt').glob(f'*/bin/llvm-readelf{exe}'))
aapt = sorted((sdk/'build-tools').glob(f'*/aapt2{exe}'))[-1]
apksigner = aapt.with_name('apksigner.bat' if os.name == 'nt' else 'apksigner')
assert apksigner.is_file(), f'Android build-tools apksigner missing: {apksigner}'
record = json.loads((root/'common-jni/src/main/assets/licenses/translation/runtime-build.json').read_text())
assert record['llama_revision'] == '64e9bceb2c3a856efed96feda784a50947049feb', 'Translation source pin changed'
covers(record['binaries'], 'Missing translation ABI')
for abi, binary in record['binaries'].items():
    if abi not in abis:
        continue
    assert binary['sourceSetSha256'] == source_set_digest(record['sources']), f'Translation {abi} source snapshot is stale'
    assert binary['bytes'] == (libroot/abi/binary['name']).stat().st_size, abi
    assert binary['sha256'] == hashlib.sha256((libroot/abi/binary['name']).read_bytes()).hexdigest(), abi
for name, digest in record['sources'].items():
    assert hashlib.sha256((root/name).read_bytes()).hexdigest() == digest, f'Translation runtime must be rebuilt: {name}'
gpu = record['vulkan']
assert gpu['abi'] == 'arm64-v8a', 'Vulkan runtime must remain optional ARM64 only'
assert gpu['dependencies'] == {'Vulkan-Headers':'19725e4d48082fe78e26622b15d3080ccd54112b', 'SPIRV-Headers':'01e0577914a75a2569c846778c2f93aa8e6feddd'}, 'Unpinned Vulkan headers'
gpu_binary = gpu['binary']
assert gpu_binary['name'] == 'libtransiber_translation_vulkan.so'
assert gpu_binary['sourceSetSha256'] == source_set_digest(record['sources']), 'Vulkan source snapshot is stale'
gpu_path = libroot/gpu['abi']/gpu_binary['name']
assert gpu_path.stat().st_size == gpu_binary['bytes']
assert hashlib.sha256(gpu_path.read_bytes()).hexdigest() == gpu_binary['sha256']

# ARMv8.2 copies of the GGML engines above. The app checks the CPU before opening one.
dotprod = json.loads((root/'common-jni/src/main/assets/licenses/arm-dotprod/runtime-build.json').read_text())
assert dotprod['march'] == 'armv8.2-a+dotprod', 'The CPU check in the app covers this march only'
assert dotprod['repack'] is False, 'Repacked weights need as much RAM as the model file'
for name, digest in dotprod['sources'].items():
    assert hashlib.sha256((root/name).read_bytes().replace(b'\r\n', b'\n')).hexdigest() == digest, f'ARMv8.2 engines must be rebuilt: {name}'
dotprod_libs = {item['file'] for item in dotprod['artifacts']}
assert dotprod_libs == {f'{name}_dotprod.so' for name in ('libtransiber_translation', 'libhearth_nemotron', 'libhearth_transcribepsy',
    'libhearth_transcribe_cpp', 'libhearth_audar', 'libhearth_owsm')}
for item in dotprod['artifacts']:
    path = libroot/item['abi']/item['file']
    assert item['abi'] == 'arm64-v8a' and item['sourceSetSha256'] == source_set_digest(dotprod['sources']), item['file']
    assert path.stat().st_size == item['bytes'], item['file']
    assert hashlib.sha256(path.read_bytes()).hexdigest() == item['sha256'], item['file']

# Each optional runtime carries a separate immutable source snapshot and only ships on ARM64.
gpu_artifacts = {gpu_binary['name']: ('arm64-v8a', True)}
opencl = record['opencl']
assert opencl['abi'] == 'arm64-v8a'
assert opencl['dependencies'] == {'OpenCL-Headers': '30bc20a8e90468e231d7c639805ae61ad1fefa4f'}
opencl_binary = opencl['binary']
assert opencl_binary['name'] == 'libtransiber_translation_opencl.so'
assert opencl_binary['sourceSetSha256'] == source_set_digest(record['sources'])
opencl_path = libroot/opencl['abi']/opencl_binary['name']
assert opencl_path.stat().st_size == opencl_binary['bytes']
assert hashlib.sha256(opencl_path.read_bytes()).hexdigest() == opencl_binary['sha256']
gpu_artifacts[opencl_binary['name']] = ('arm64-v8a', False)

def verify_optional_snapshot(metadata, source_key, expected):
    for name, digest in metadata[source_key].items():
        assert hashlib.sha256((root/name).read_bytes()).hexdigest() == digest, f'GPU source snapshot is stale: {name}'
    artifacts = metadata.get('artifacts') or [dict(metadata['binary'], abi=metadata['abi'])]
    assert {item.get('file', item.get('name')) for item in artifacts} == set(expected)
    for item in artifacts:
        name = item.get('file', item.get('name'))
        assert item['abi'] == 'arm64-v8a', f'{name}: optional GPU runtime must be ARM64 only'
        assert item['sourceSetSha256'] == source_set_digest(metadata[source_key]), f'{name}: stale source digest'
        path = libroot/item['abi']/name
        assert path.stat().st_size == item['bytes']
        assert hashlib.sha256(path.read_bytes()).hexdigest() == item['sha256']
        gpu_artifacts[name] = (item['abi'], expected[name])

speech_gpu = json.loads((root/'common-jni/src/main/assets/licenses/speech/gpu-runtime-build.json').read_text())
assert speech_gpu['abi'] == 2
verify_optional_snapshot(speech_gpu, 'adapterSources', {'libhearth_transcribepsy_vulkan.so': True, 'libhearth_transcribepsy_opencl.so': False})
# Independently built multilingual STT plugins; CPU availability never loads Vulkan.
speech_expansion = json.loads((root/'common-jni/src/main/assets/licenses/speech-expansion/runtime-build.json').read_text())
assert speech_expansion['abi'] == 2
assert speech_expansion['architectures'] == ['arm64-v8a']
expansion_pin = re.search(r'HEARTH_TRANSCRIBE_CPP_REVISION "([a-f0-9]{40})"', (root/'common-jni/src/main/cpp/speech/expansion/versions.h').read_text()).group(1)
assert speech_expansion['sourceRevision'] == expansion_pin == 'fcdf11ce393741db1bf7a84c9d3b6d74c6684866'
assert speech_expansion['backends'] == ['cohere_asr', 'cohere_v2', 'funasr_mlt_nano', 'voxtral_realtime']
assert speech_expansion['publicExports'] == ['hearth_cohere_backend_v1', 'hearth_cohere_v2_backend_v1', 'hearth_funasr_backend_v1', 'hearth_speech_backlog_stats_v1', 'hearth_voxtral_backend_v1']
verify_optional_snapshot(speech_expansion, 'adapterSources', {'libhearth_transcribe_cpp.so': False, 'libhearth_transcribe_cpp_vulkan.so': True})

# OWSM and Audar are isolated CPU-only speech plugins, each with its own build snapshot.
speech_modern = json.loads((root/'common-jni/src/main/assets/licenses/speech-modern-cpu/runtime-build.json').read_text())
assert speech_modern['abi'] == 2 and speech_modern['architectures'] == ['arm64-v8a']
modern_speech_exports = {'libhearth_owsm.so': 'hearth_owsm_backend_v1', 'libhearth_audar.so': 'hearth_audar_backend_v1'}
modern_pins = {'owsm': '673ade451c9cba9c893fb0e606872d9dc44f21e3', 'audar_mtmd': '64e9bceb2c3a856efed96feda784a50947049feb'}
assert {item['backend'] for item in speech_modern['runtimes']} == set(modern_pins)
for item in speech_modern['runtimes']:
    assert item['sourceRevision'] == modern_pins[item['backend']]
    name = item['artifacts'][0]['file']
    assert item['publicExports'] == [modern_speech_exports[name]]
    assert item['artifacts'][0]['acceleration'] == 'cpu'
    verify_optional_snapshot(item, 'adapterSources', {name: False})

# Dedicated CPU translation runtime, not a generic ONNX/GGUF format shortcut.
ct2 = json.loads((root/'common-jni/src/main/assets/licenses/ct2/runtime-build.json').read_text())
assert ct2['ctranslate2Revision'] == '8c8cab2a954810216a45d65c1b8d56839c846e5b'
assert ct2['sentencepieceRevision'] == '17d7580d6407802f85855d2cc9190634e2c95624'
assert set(ct2['binaries']) == {'arm64-v8a'}
verify_optional_snapshot(dict(ct2, artifacts=[dict(item, abi=abi) for abi, item in ct2['binaries'].items()]),
                         'sources', {'libtransiber_ct2.so': False})
# Magpie CPU provider: both its runtime and JNI shim ship only on ARM64.
magpie_root = root/'hearth-tts-magpie/src/main'
magpie = json.loads((magpie_root/'assets/licenses/magpie/runtime-build.json').read_text())
for path, digest in magpie['sources'].items():
    assert hashlib.sha256((root/path).read_bytes()).hexdigest() == digest, f'Magpie source snapshot stale: {path}'
assert magpie['sourceSetSha256'] == source_set_digest(magpie['sources']), 'Magpie source set changed'
assert magpie['source']['revision'] == 'caa3f47c7c75fa2e9e6340272ebad57c1647dd44'
assert magpie['source']['ggmlRevision'] == 'bd4f514db14d87fded667787a7a963bfbaa98e89'
assert magpie['runtime']['abi'] == 'arm64-v8a' and magpie['runtime']['backend'] == 'CPU'
magpie_binary = magpie_root/'jniLibs/arm64-v8a/libhearth_magpie.so'
assert magpie_binary.stat().st_size == magpie['runtime']['bytes']
assert hashlib.sha256(magpie_binary.read_bytes()).hexdigest() == magpie['runtime']['sha256']
assert hashlib.sha256((root/'scripts/voice/nemo-tts-inject.cmake').read_bytes()).hexdigest() == magpie['build']['injectionSha256']
assert hashlib.sha256((root/'scripts/voice/magpie.map').read_bytes()).hexdigest() == magpie['build']['exportsSha256']
vendor_hashes['lib/arm64-v8a/libhearth_magpie.so'] = magpie['runtime']['sha256']
gpu_artifacts['libhearth_magpie.so'] = ('arm64-v8a', False)

# Experimental Ming local TTS: two prebuilt ARM64 DSOs pinned in hearth-tts-ming.
ming_root = root/'hearth-tts-ming/src/main/jniLibs/arm64-v8a'
ming_libs = {
    'libming_jni.so': '3c45361ee6e7d297a470b5b43ac34378407e45f8d4ce6d661cbf561cc52f0178',
    'libming_jni_scalar.so': '2703bb050a7dc3e33162ac7aaadbbfc856dbe5dc0d44b2d0fbd3de7023380744',
}
for name, digest in ming_libs.items():
    binary = ming_root/name
    assert binary.is_file(), f'Missing pinned Ming JNI: {binary}'
    assert hashlib.sha256(binary.read_bytes()).hexdigest() == digest, f'Pinned Ming JNI changed: {name}'
    vendor_hashes[f'lib/arm64-v8a/{name}'] = digest
    gpu_artifacts[name] = ('arm64-v8a', False)

# Independently packaged OmniVoice CPU provider; trained language IDs and models are pinned.
omnivoice_root = root/'hearth-tts-omnivoice/src/main'
omnivoice = json.loads((omnivoice_root/'assets/licenses/omnivoice/runtime-build.json').read_text())
for path, digest in omnivoice['sources'].items():
    assert hashlib.sha256((root/path).read_bytes()).hexdigest() == digest, f'OmniVoice source snapshot stale: {path}'
assert omnivoice['sourceSetSha256'] == source_set_digest(omnivoice['sources']), 'OmniVoice source set changed'
assert omnivoice['source']['revision'] == '1a468d8b9d65b3544ca1004d2d7c05dfc65d1f3e'
assert omnivoice['source']['ggmlRevision'] == 'cc5df49a6b878db2b68b9a7b45976e279594627d'
assert omnivoice['runtime']['abi'] == 'arm64-v8a' and omnivoice['runtime']['backend'] == 'CPU'
omnivoice_binary = omnivoice_root/'jniLibs/arm64-v8a/libhearth_omnivoice.so'
assert omnivoice_binary.stat().st_size == omnivoice['runtime']['bytes']
assert hashlib.sha256(omnivoice_binary.read_bytes()).hexdigest() == omnivoice['runtime']['sha256']
vendor_hashes['lib/arm64-v8a/libhearth_omnivoice.so'] = omnivoice['runtime']['sha256']
gpu_artifacts['libhearth_omnivoice.so'] = ('arm64-v8a', False)

# Optional MOSS ONNX runtime shares the single ORT package; no duplicated STT/translation JNI.
moss_root = root/'hearth-tts-moss/src/main'
moss = json.loads((moss_root/'assets/licenses/moss/runtime-build.json').read_text())
for path, digest in moss['sources'].items():
    assert hashlib.sha256((root/path).read_bytes()).hexdigest() == digest, f'MOSS source snapshot stale: {path}'
assert moss['sourceSetSha256'] == source_set_digest(moss['sources']), 'MOSS source set changed'
assert moss['source']['revision'] == '8b7bcc9341b3b4ef3a3a58ba1338a7d85ff133eb'
assert moss['source']['sentencepieceRevision'] == '17d7580d6407802f85855d2cc9190634e2c95624'
assert moss['runtime']['abi'] == 'arm64-v8a' and moss['runtime']['backend'] == 'ONNX Runtime CPU'
moss_binary = moss_root/'jniLibs/arm64-v8a/libhearth_moss.so'
assert moss_binary.stat().st_size == moss['runtime']['bytes']
assert hashlib.sha256(moss_binary.read_bytes()).hexdigest() == moss['runtime']['sha256']
vendor_hashes['lib/arm64-v8a/libhearth_moss.so'] = moss['runtime']['sha256']
gpu_artifacts['libhearth_moss.so'] = ('arm64-v8a', False)

# Isolated Chatterbox V3 provider, shared ORT plus pinned graph/Perth preparation.
chatterbox_root = root/'hearth-tts-chatterbox/src/main'
chatterbox = json.loads((chatterbox_root/'assets/licenses/chatterbox/runtime-build.json').read_text())
for path, digest in chatterbox['sources'].items():
    assert hashlib.sha256((root/path).read_bytes()).hexdigest() == digest, f'Chatterbox source snapshot stale: {path}'
assert chatterbox['sourceSetSha256'] == source_set_digest(chatterbox['sources']), 'Chatterbox source set changed'
assert chatterbox['source']['revision'] == '1a9a4fc00a6caa8c8bb9bee533225f40661e4220'
assert chatterbox['source']['perthRevision'] == 'ff1c8ac55a976971245cdd53c18d6131ca00d993'
assert chatterbox['runtime']['abi'] == 'arm64-v8a' and chatterbox['runtime']['backend'] == 'ONNX Runtime CPU'
assert chatterbox['modelPreparation']['graph']['outputSha256'] == '60f1451649fcef2014208084f546328f3a4e32c635d57983da7dcf75e9e3dbe8'
chatterbox_binary = chatterbox_root/'jniLibs/arm64-v8a/libhearth_chatterbox.so'
assert chatterbox_binary.stat().st_size == chatterbox['runtime']['bytes']
assert hashlib.sha256(chatterbox_binary.read_bytes()).hexdigest() == chatterbox['runtime']['sha256']
vendor_hashes['lib/arm64-v8a/libhearth_chatterbox.so'] = chatterbox['runtime']['sha256']
gpu_artifacts['libhearth_chatterbox.so'] = ('arm64-v8a', False)

# Isolated Oute GGML CPU provider, with its exact patched recipe and combined DAC contract.
oute_root = root/'hearth-tts-oute/src/main'
oute = json.loads((oute_root/'assets/licenses/oute/runtime-build.json').read_text())
for path, digest in oute['sources'].items():
    assert hashlib.sha256((root/path).read_bytes()).hexdigest() == digest, f'Oute source snapshot stale: {path}'
assert oute['sourceSetSha256'] == source_set_digest(oute['sources']), 'Oute source set changed'
assert oute['source']['revision'] == '74b8237a4c1796f76bb0ed7f483b8e52e7d4d5c7'
assert oute['runtime']['abi'] == 'arm64-v8a' and oute['runtime']['backend'] == 'CPU'
oute_binary = oute_root/'jniLibs/arm64-v8a/libhearth_oute.so'
assert oute_binary.stat().st_size == oute['runtime']['bytes']
assert hashlib.sha256(oute_binary.read_bytes()).hexdigest() == oute['runtime']['sha256']
vendor_hashes['lib/arm64-v8a/libhearth_oute.so'] = oute['runtime']['sha256']
gpu_artifacts['libhearth_oute.so'] = ('arm64-v8a', False)

whisper_gpu = json.loads((root/'common-jni/src/main/assets/licenses/whisper-vulkan/runtime-build.json').read_text())
assert whisper_gpu['apiVersion'] == 1
assert whisper_gpu['vendorTreeSha256'] == '5f3464bc06c04426d66eae69e5e510d32fb76621b524c42ab25b4294f035a920'
verify_optional_snapshot(whisper_gpu, 'sources', {'libhearth_whisper_vulkan.so': True})

speech = json.loads((root/'common-jni/src/main/assets/licenses/speech/runtime-build.json').read_text())
for name, digest in speech['adapterSources'].items():
    assert hashlib.sha256((root/name).read_bytes()).hexdigest() == digest, f'Speech runtime must be rebuilt: {name}'
pins = dict(re.findall(r'#define\s+(HEARTH_\w+_REVISION)\s+"([0-9a-f]+)"', (root/'common-jni/src/main/cpp/speech/backend_versions.h').read_text()))
assert speech['abi'] == 2, 'Speech ABI mismatch'
assert pins == speech['pins'] == speech_gpu['pins'], 'Speech runtime revision mismatch'
tiny_dir = root / 'common-jni/src/main/assets/licenses/tinyasr'
tiny = json.loads((tiny_dir/'runtime-build.json').read_text())
tiny_catalog = json.loads((root/'docs/models/tinyasr.json').read_text(encoding='utf-8'))
assert tiny['revision'] == tiny_catalog['runtimeRevision']
assert f'#define HEARTH_TINYASR_REVISION "{tiny["revision"]}"' in (root/'common-jni/src/main/cpp/speech/tinyasr/versions.h').read_text()
assert tiny['sourceSetSha256'] == source_set_digest(tiny['sources'])
for name, digest in tiny['sources'].items():
    assert hashlib.sha256((root/name).read_bytes()).hexdigest() == digest, f'TinyASR must be rebuilt: {name}'
assert {(a['abi'], a['file']) for a in tiny['artifacts']} == {(abi, 'libhearth_tinyasr.so') for abi in ABIS}
for artifact in tiny['artifacts']:
    name = f"lib/{artifact['abi']}/{artifact['file']}"
    assert vendor_hashes[name] == artifact['sha256'], f'TinyASR pin mismatch: {name}'
    assert (libroot/artifact['abi']/artifact['file']).stat().st_size == artifact['bytes']

def arm64_speech_plugin(backend, revision_define):
    folder = root / 'common-jni/src/main/assets/licenses' / backend
    manifest = json.loads((folder / 'runtime-build.json').read_text())
    assert manifest['abi'] == 2 and manifest['architectures'] == ['arm64-v8a']
    assert manifest['backends'] == [backend] and manifest['publicExports'] == ['hearth_speech_backend_v1']
    assert manifest['modelWeightsIncluded'] is False and manifest['api'] == 28 and manifest['march'] == 'armv8-a'
    assert manifest['ndk'] == '27.0.12077973'
    versions = root / 'common-jni/src/main/cpp/speech' / backend / 'versions.h'
    assert f'#define {revision_define} "{manifest["sourceRevision"]}"' in versions.read_text().splitlines()
    sources = manifest['adapterSources']
    common_inputs = ('speech/backend_abi.h', 'speech/backends/backend_guard.h', 'speech/utterance_segmenter.h',
                     'common/audio_gate.h', 'common/pcm_validation.h', f'speech/{backend}/versions.h',
                     f'speech/{backend}/{backend}_backend.cpp')
    assert {'common-jni/src/main/cpp/' + path for path in common_inputs} <= sources.keys()
    for path, digest in sources.items():
        source = (root / path).read_bytes().replace(b'\r\n', b'\n')
        assert hashlib.sha256(source).hexdigest() == digest, f'Rebuild {backend}: {path}'
    for name, digest in manifest['notices'].items():
        assert hashlib.sha256((folder / name).read_bytes()).hexdigest() == digest, name
    binary, = manifest['artifacts']
    library = f'libhearth_{backend}.so'
    assert binary['abi'] == 'arm64-v8a' and binary['file'] == library
    assert binary['acceleration'] == 'cpu' and binary['minPageAlignment'] >= 16384
    assert binary['sourceSetSha256'] == source_set_digest(sources)
    assert vendor_hashes['lib/arm64-v8a/' + library] == binary['sha256']
    assert (libroot / 'arm64-v8a' / library).stat().st_size == binary['bytes']
    return manifest


parakeet = arm64_speech_plugin('parakeet', 'HEARTH_PARAKEET_ANDROID_REVISION')
assert 'common-jni/src/main/cpp/speech/parakeet/live_config.h' in parakeet['adapterSources']
assert parakeet['sourceRevision'] == '60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19'
assert parakeet['sourceArchiveSha256'] == '45dbe23f9d061ba9182ff93770c61fa608cd53c8f3b6503c4efca1c9fd1045f6'
assert parakeet['hexRevision'] == '02da46dba7b7e4ce07b0882f9e2329590b09a983'
assert set(parakeet['notices']) == {'transcribe.cpp-LICENSE.txt', 'ggml-LICENSE.txt', 'Hex-LICENSE.txt',
                                    'miniz-LICENSE.txt', 'silero-vad-LICENSE.txt', 'README.txt'}

tstt = arm64_speech_plugin('tstt', 'HEARTH_TSTT_REVISION')
assert tstt['sourceRepository'] == 'https://github.com/spelabs-ai/tstt.git'
assert tstt['sourceRevision'] == '25a4f6602c93e3d04a7bf45077aecb45f444cc42'
assert tstt['notices'] == {'tstt-LICENSE.txt': '499e39da68d83bf252c24208a3e956dd1b766783d10511444e8891072358efe2'}
assert tstt['runtimeKernels'] == ['neon', 'dotprod', 'fp16']
assert tstt['artifacts'][0]['dependencies'] == ['libc++_shared.so', 'libc.so', 'libdl.so', 'libm.so']
for builder in ('tstt/build.py', 'tstt-abi/build.py', 'tstt-abi/exports.map'):
    assert 'scripts/speech/alternatives/' + builder in tstt['adapterSources'], builder
plugins = {'parakeet': parakeet, 'tstt': tstt}
plugin_binaries = {binary['file']: binary for manifest in plugins.values() for binary in manifest['artifacts']}

dotprod_pins = {'translation': record['llama_revision'], 'nemotron': pins['HEARTH_NEMO_REVISION'],
    'transcribepsy': pins['HEARTH_TRANSCRIBEPSY_REVISION'], 'transcribe_cpp': expansion_pin,
    'audar': modern_pins['audar_mtmd'], 'owsm': modern_pins['owsm']}
assert {item['engine']: item['sourceRevision'] for item in dotprod['artifacts']} == dotprod_pins, 'ARMv8.2 engines use other sources than their baselines'
i8mm_libs = verify_i8mm()
for item in i8mm_libs.values():
    assert item['sourceRevision'] == dotprod_pins[item['engine']], item['file']
speech_pairs = {(r['abi'], r['file']) for r in speech['artifacts']}
required_speech = {(a, f) for a in abis for f in ('libhearth_qwen.so', 'libhearth_nemotron.so', 'libhearth_transcribepsy.so')}
if abis == ABIS:
    assert speech_pairs == required_speech, 'Missing speech ABI'
else:
    assert required_speech <= speech_pairs, 'Missing speech ABI'
for artifact in speech['artifacts']:
    assert artifact['sourceSetSha256'] == source_set_digest(speech['adapterSources']), f"Speech {artifact['abi']} source snapshot is stale"
    name = artifact['file']
    binary = libroot/artifact['abi']/name
    assert binary.stat().st_size == artifact['bytes'], name
    assert hashlib.sha256(binary.read_bytes()).hexdigest() == artifact['sha256'], name

ocr_assets = root/'common-jni/src/main/assets/ocr'
for entry in json.loads((ocr_assets/'provenance.json').read_text()):
    data = (ocr_assets/f"{entry['id']}.json").read_bytes()
    assert hashlib.sha256(data).hexdigest() == entry['dictionary_sha256'], entry['id']
    assert len(json.loads(data)) == entry['classes'], entry['id']

manga = json.loads((ocr_assets/'manga-provenance.json').read_text())
assert hashlib.sha256((ocr_assets/'manga.json').read_bytes()).hexdigest() == manga['dictionary_sha256']
assert len(json.loads((ocr_assets/'manga.json').read_text())) == manga['classes'] == 6144

expected_libs = {'libtransiber_translation.so','libcommon_jni.so','libc++_shared.so','libvosk.so','libonnxruntime.so','libhearth_qwen.so','libhearth_nemotron.so','libhearth_transcribepsy.so','libandroidx.graphics.path.so','libdatastore_shared_counter.so','libimage_processing_util_jni.so'}
expected_libs.add('libhearth_tinyasr.so')
# Prebuilt TTS families are ARM64-only: their wrappers and runtime DSOs travel together.
# So is Whisper's ARMv8.2 build, which Gradle compiles beside libcommon_jni.
arm64_only_libs = {
    *plugin_binaries,
    'libhearth_whisper_dotprod.so', *dotprod_libs, *i8mm_libs,
    'libhearth_chatterbox_jni.so', 'libhearth_chatterbox.so',
    'libhearth_magpie_jni.so', 'libhearth_magpie.so',
    'libhearth_moss_jni.so', 'libhearth_moss.so',
    'libhearth_omnivoice_jni.so', 'libhearth_omnivoice.so',
    'libhearth_oute_jni.so', 'libhearth_oute.so',
    'libhearth_supertonic_jni.so',
}
platform = {'liblog.so','libandroid.so','libjnigraphics.so','libm.so','libdl.so','libc.so','libz.so'}
delivery_signers = None
unsigned_inputs = 0
architectures = (*abis, 'universal') if len(abis) > 1 else abis
apk_root = root/'app/build/outputs/apk'
strays = stray_delivery_apks(apk_root, build_type, flavors, abis)
if strays:
    raise SystemExit('Unexpected APKs for the selected --abis/--flavors delivery: '
                     + ', '.join(str(path.relative_to(root)) for path in strays)
                     + '; check the selection and remove extra APKs')
for flavor, architecture in [(f, a) for f in flavors for a in architectures]:
    flavor_libs = expected_libs | ({"libtranslate_jni.so"} if flavor == "play" else set())
    apk = delivery_apk_path(apk_root, flavor, architecture, build_type)
    assert apk.is_file(), f'Build {flavor} {build_type} first'
    try:
        signers = verify_delivery(apk, aapt, apksigner, expected_identity, args.allow_unsigned_for_signing)
    except ValueError as error:
        raise SystemExit(f'{apk.name}: {error}') from error
    if signers is None:
        unsigned_inputs += 1
    elif delivery_signers is None:
        delivery_signers = signers
    else:
        assert signers == delivery_signers, f'{apk.name}: signer differs from the other delivery APKs; upgrades would fail'
    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as tmp:
        native = [n for n in archive.namelist() if n.startswith('lib/') and n.endswith('.so')]
        for notice in tiny_dir.iterdir():
            if notice.is_file():
                assert archive.read('assets/licenses/tinyasr/' + notice.name) == notice.read_bytes(), notice.name
        for backend, manifest in plugins.items():
            for name in (*manifest['notices'], 'runtime-build.json'):
                asset = f'assets/licenses/{backend}/{name}'
                assert archive.read(asset) == (root / 'common-jni/src/main' / asset).read_bytes(), asset
        packaged_abis = set(abis) if architecture == 'universal' else {architecture}
        aria_abis = packaged_abis & {'arm64-v8a', 'x86_64'} if flavor == 'play' else set()
        aria_name = 'libhearth_aria2c.so'
        if flavor == 'play':
            aria_manifest = json.loads(archive.read('assets/downloads/aria2-runtime.json'))
            assert aria_manifest['httpOnly'] is True
            assert aria_manifest['signature']['scriptSha256'] == hashlib.sha256((root/'scripts/downloads/build-aria2-android.py').read_bytes()).hexdigest(), 'aria2 builder differs from the packaged binary provenance'
            assert aria_manifest['signature']['helperSha256'] == hashlib.sha256((root/'scripts/native_abis.py').read_bytes()).hexdigest(), 'aria2 native verification helper changed'
            assert aria_manifest['correspondingSourceSha256'] == hashlib.sha256((root/'build/aria2-corresponding-source.tar.gz').read_bytes()).hexdigest(), 'aria2 corresponding sources differ from the runtime build'
            for notice in ('aria2-COPYING.txt', 'GPL-3.0.txt', 'OpenSSL-LICENSE.txt', 'NDK-NOTICE.txt', 'NDK-TOOLCHAIN-NOTICE.txt', 'NOTICE.txt'):
                assert len(archive.read('assets/downloads/' + notice)) > 100, notice
            for abi in aria_abis:
                binary = archive.read(f'lib/{abi}/{aria_name}')
                pin = aria_manifest['binaries'][abi]
                assert len(binary) == pin['bytes'] and hashlib.sha256(binary).hexdigest() == pin['sha256'], 'aria2 build pin changed'
        else:
            assert not any(name.startswith('assets/downloads/') for name in archive.namelist()), 'Offline APK contains downloader runtime assets'
        all_expected = (flavor_libs
                        | ({aria_name} if aria_abis else set())
                        | {name for name, (abi, _) in gpu_artifacts.items() if abi in packaged_abis}
                        | (arm64_only_libs if 'arm64-v8a' in packaged_abis else set()))
        assert {Path(n).name for n in native} == all_expected, native
        assert {n.split('/')[1] for n in native} == packaged_abis
        assert all({Path(n).name for n in native if n.startswith('lib/' + abi + '/')}
                   == flavor_libs
                   | {name for name, (target_abi, _) in gpu_artifacts.items() if abi == target_abi}
                   | ({aria_name} if abi in aria_abis else set())
                   | (arm64_only_libs if abi == 'arm64-v8a' else set()) for abi in packaged_abis)
        for name in native:
            abi = name.split('/')[1]
            file = Path(tmp)/abi/Path(name).name
            file.parent.mkdir(exist_ok=True)
            data = archive.read(name)
            verify_elf(abi, data)
            if name in vendor_hashes:
                assert hashlib.sha256(data).hexdigest() == vendor_hashes[name], f'Packaged vendor runtime changed: {name}'
            file.write_bytes(data)
            info = subprocess.check_output([readelf, '-lW', file], text=True)
            aligns = [int(line.split()[-1],16) for line in info.splitlines() if line.strip().startswith('LOAD ')]
            required_alignment = 16384 if abi in ('arm64-v8a', 'x86_64') else 4096
            assert aligns and min(aligns) >= required_alignment, f'{name}: page alignment {aligns}'
            dynamic = subprocess.check_output([readelf, '-d', file], text=True)
            needed = set(re.findall(r'\(NEEDED\).*?\[(.*?)\]', dynamic))
            allowed_platform = platform | ({'libvulkan.so'} if gpu_artifacts.get(file.name, (None, False))[1] else set())
            assert not needed - flavor_libs - allowed_platform, (name, needed)
            if file.name == 'libhearth_tinyasr.so':
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                assert exports == {'hearth_speech_backend_v1'}, exports
                assert not needed - {'libc.so', 'libm.so', 'libdl.so', 'liblog.so'}, needed
            if file.name in plugin_binaries:
                plugin_binary = plugin_binaries[file.name]
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                assert exports == {'hearth_speech_backend_v1'}, exports
                assert sorted(needed) == plugin_binary['dependencies']
                assert not needed - {'libandroid.so', 'libc++_shared.so', 'libc.so', 'libm.so', 'libdl.so', 'liblog.so'}, needed
                assert re.findall(r'\(SONAME\).*?\[(.*?)\]', dynamic) == [file.name]
                assert min(aligns) == plugin_binary['minPageAlignment']
            if file.name in ('libtransiber_translation.so', gpu_binary['name'], opencl_binary['name']):
                prefix = 'Java_com_sal7one_common_1jni_translation_' + ({'libtransiber_translation_vulkan.so': 'LocalTranslationVulkanNative_', 'libtransiber_translation_opencl.so': 'LocalTranslationOpenClNative_'}.get(file.name, 'LocalTranslationNative_'))
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = [line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)]
                methods = {'promptProtocolVersion', 'create', 'translate', 'cancel', 'destroy'}
                if file.name in gpu_artifacts: methods.add('executionInfo')
                if file.name == opencl_binary['name']: methods.add('configureCache')
                assert set(exports) == {prefix + method for method in methods}, (file.name, exports)
                assert not needed & {'libvosk.so', 'libcommon_jni.so', 'libhearth_qwen.so', 'libhearth_nemotron.so', 'libhearth_transcribepsy.so'}, needed
                if file.name == gpu_binary['name']:
                    assert 'libvulkan.so' in needed, 'Vulkan backend missing from the optional GPU runtime'
                    assert prefix + 'executionInfo' in exports, 'GPU execution status JNI missing'
                else:
                    assert 'libvulkan.so' not in needed, 'CPU runtime must not load the Vulkan driver'
            if file.name.startswith('libhearth_transcribe_cpp') or file.name == 'libtransiber_ct2.so':
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name.startswith('libhearth_transcribe_cpp'):
                    assert exports == set(speech_expansion['publicExports']), (file.name, exports)
                else:
                    assert exports == {'Java_com_sal7one_common_1jni_translation_Ct2Native_' + method for method in ('protocolVersion', 'create', 'translate', 'cancel', 'destroy')}, (file.name, exports)
                assert not needed & {'libvosk.so', 'libcommon_jni.so', 'libonnxruntime.so'}, (file.name, needed)
            if file.name in modern_speech_exports:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                assert exports == {modern_speech_exports[file.name]}, (file.name, exports)
                assert not needed & {'libvosk.so', 'libcommon_jni.so', 'libonnxruntime.so', 'libvulkan.so', 'libOpenCL.so'}, (file.name, needed)
            if file.name == 'libhearth_supertonic_jni.so':
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                assert exports == {'Java_com_sal7one_common_1jni_voice_SupertonicNative_' + name for name in ('create','synthesize','cancel','destroy')}, exports
                assert 'libonnxruntime.so' in needed and 'libcommon_jni.so' not in needed, needed
            if file.name in {'libhearth_chatterbox.so', 'libhearth_chatterbox_jni.so'}:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name == 'libhearth_chatterbox_jni.so':
                    assert exports == {'Java_com_sal7one_common_1jni_voice_ChatterboxNative_' + name for name in ('available','create','voices','synthesize','cancel','destroy')}, exports
                else:
                    assert exports == {'hearth_chatterbox_' + name for name in ('create','destroy','cancel','voice_count','voice_name','synthesize','last_error')}, exports
                    assert 'libonnxruntime.so' in needed, needed
                assert not needed & {'libcommon_jni.so','libvulkan.so','libOpenCL.so'}, needed
            if file.name in {'libhearth_moss.so', 'libhearth_moss_jni.so'}:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name == 'libhearth_moss_jni.so':
                    assert exports == {'Java_com_sal7one_common_1jni_voice_MossNative_' + name for name in ('available','create','voices','synthesize','cancel','destroy')}, exports
                else:
                    assert exports == {'hearth_moss_' + name for name in ('create','destroy','cancel','voice_count','voice_name','synthesize','last_error')}, exports
                    assert 'libonnxruntime.so' in needed, needed
                assert not needed & {'libcommon_jni.so','libvulkan.so','libOpenCL.so'}, needed
            if file.name in ming_libs:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                required = {'Java_com_sal7one_common_1jni_MingNative_' + method for method in ('abiVersion', 'modelName', 'synthesizeWav')}
                assert required <= exports, (file.name, sorted(required - exports))
                assert not needed - platform, (file.name, needed)
            if file.name in {'libhearth_magpie.so', 'libhearth_magpie_jni.so'}:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name == 'libhearth_magpie_jni.so':
                    assert exports == {'Java_com_sal7one_common_1jni_voice_MagpieNative_' + name for name in ('available', 'create', 'voices', 'synthesize', 'cancel', 'destroy')}, exports
                else:
                    assert len(exports) == 12 and all(name.startswith('nemo_speech_tts_') for name in exports), exports
                assert not needed & {'libcommon_jni.so', 'libonnxruntime.so', 'libvulkan.so'}, needed
            if file.name in {'libhearth_oute.so', 'libhearth_oute_jni.so'}:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name == 'libhearth_oute_jni.so':
                    assert exports == {'Java_com_sal7one_common_1jni_voice_OuteNative_' + name for name in ('available','create','synthesize','cancel','destroy')}, exports
                else:
                    assert exports == {'hearth_oute_' + name for name in ('abi','last_error','create','synthesize','cancel','destroy')}, exports
                assert not needed & {'libcommon_jni.so','libonnxruntime.so','libvulkan.so','libOpenCL.so'}, needed
            if file.name in {'libhearth_omnivoice.so', 'libhearth_omnivoice_jni.so'}:
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                if file.name == 'libhearth_omnivoice_jni.so':
                    assert exports == {'Java_com_sal7one_common_1jni_voice_OmniVoiceNative_' + name for name in ('available', 'create', 'languages', 'synthesize', 'cancel', 'destroy')}, exports
                else:
                    assert exports == {'ov_' + name for name in ('version','last_error','audio_free','init_default_params','init','free','log_set','tts_default_params','synthesize','duration_sec_to_tokens','num_codebooks','n_languages','language_id','language_name','extract_voice_ref','voice_ref_free')}, exports
                assert not needed & {'libcommon_jni.so', 'libonnxruntime.so', 'libvulkan.so', 'libOpenCL.so'}, needed
            if file.name in gpu_artifacts:
                assert ('libvulkan.so' in needed) == gpu_artifacts[file.name][1], f'{name}: unexpected Vulkan linkage'
                assert 'libOpenCL.so' not in needed, f'{name}: OpenCL must use the optional namespace-safe loader'
                if file.name.startswith('libhearth_transcribepsy_') or file.name == 'libhearth_whisper_vulkan.so':
                    symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                    exports = [line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)]
                    expected_exports = (['hearth_speech_backend_v1', 'hearth_speech_backlog_stats_v1']
                                        if file.name.startswith('libhearth_transcribepsy_') else ['hearth_whisper_vulkan_api_v1'])
                    assert sorted(exports) == sorted(expected_exports), (file.name, exports)
            else:
                assert not needed & {'libvulkan.so', 'libOpenCL.so'}, f'{name}: CPU load must not probe GPU drivers'
            if file.name in dotprod_libs or file.name in i8mm_libs:
                baseline = libroot/abi/file.name.replace('_dotprod', '').replace('_i8mm_q8', '')
                def exported(library):
                    symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', library], text=True)
                    return {line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)}
                assert exported(file) == exported(baseline), f'{name}: exports differ from its baseline'
                assert not needed & {'libcommon_jni.so', 'libonnxruntime.so'}, needed
                if file.name in i8mm_libs:
                    metadata = i8mm_libs[file.name]
                    assert re.findall(r'\(SONAME\).*?\[(.*?)\]', dynamic) == [file.name]
                    assert needed == set(metadata['dependencies']) and min(aligns) == metadata['minPageAlignment'], name
            if file.name == 'libhearth_whisper_dotprod.so':
                symbols = subprocess.check_output([readelf, '--dyn-syms', '-W', file], text=True)
                exports = [line.split()[-1] for line in symbols.splitlines() if re.search(r'\b(?:GLOBAL|WEAK)\s+DEFAULT\s+\d+\s+', line)]
                assert exports == ['hearth_whisper_dotprod_api_v1'], (file.name, exports)
                assert not needed & {'libcommon_jni.so', 'libonnxruntime.so'}, needed
            if file.name == 'libcommon_jni.so':
                assert 'libvosk.so' not in needed, 'Vosk must remain behind its local C API loader: its exported static libc++ conflicts with speech plugins'
                assert 'libc++_shared.so' in needed

        for item in phone_assets.iterdir():
            if item.is_file():
                assert archive.read('assets/phone-setup/' + item.name) == item.read_bytes(), item.name
        for family in ['speech', 'translation', 'whisper-vulkan', 'speech-expansion', 'speech-modern-cpu', 'ct2', 'arm-dotprod', 'arm-i8mm']:
            name = f'assets/licenses/{family}/runtime-build.json'
            assert archive.read(name) == (root/'common-jni/src/main'/name).read_bytes(), name
            for notice in (root/'common-jni/src/main/assets/licenses'/family).rglob('*'):
                if notice.is_file():
                    packaged = 'assets/licenses/' + family + '/' + notice.relative_to(root/'common-jni/src/main/assets/licenses'/family).as_posix()
                    assert archive.read(packaged) == notice.read_bytes(), f'Runtime notice changed or missing: {packaged}'
        for asset in (magpie_root/'assets').rglob('*'):
            if asset.is_file():
                packaged = 'assets/' + asset.relative_to(magpie_root/'assets').as_posix()
                assert archive.read(packaged) == asset.read_bytes(), f'Magpie source/notice changed or missing: {packaged}'
        for asset in (omnivoice_root/'assets').rglob('*'):
            if asset.is_file():
                packaged = 'assets/' + asset.relative_to(omnivoice_root/'assets').as_posix()
                assert archive.read(packaged) == asset.read_bytes(), f'OmniVoice source/notice changed or missing: {packaged}'
        for asset in (oute_root/'assets').rglob('*'):
            if asset.is_file():
                packaged = 'assets/' + asset.relative_to(oute_root/'assets').as_posix()
                assert archive.read(packaged) == asset.read_bytes(), f'Oute source/notice changed or missing: {packaged}'
        for asset in (chatterbox_root/'assets').rglob('*'):
            if asset.is_file():
                packaged = 'assets/' + asset.relative_to(chatterbox_root/'assets').as_posix()
                assert archive.read(packaged) == asset.read_bytes(), f'Chatterbox source/notice changed or missing: {packaged}'
        for asset in (moss_root/'assets').rglob('*'):
            if asset.is_file():
                packaged = 'assets/' + asset.relative_to(moss_root/'assets').as_posix()
                assert archive.read(packaged) == asset.read_bytes(), f'MOSS source/notice changed or missing: {packaged}'
        for item in ocr_assets.glob('*.json'):
            assert archive.read('assets/ocr/' + item.name) == item.read_bytes(), item.name
        assert 'assets/licenses/ggml-cpu-NOTICES.txt' in archive.namelist()
        assert 'assets/licenses/ocr/NOTICE.txt' in archive.namelist()
        for item in (root/'hearth-tts-supertonic/src/main/assets/licenses/voice').iterdir():
            assert archive.read('assets/licenses/voice/' + item.name) == item.read_bytes(), item.name
        for item in (root/'hearth-onnx-runtime/src/main/assets/licenses/onnxruntime-1.20.0').iterdir():
            assert archive.read('assets/licenses/onnxruntime-1.20.0/' + item.name) == item.read_bytes(), item.name
        assert 'assets/licenses/speech/runtime-build.json' in archive.namelist()
        assert 'assets/licenses/translation/runtime-build.json' in archive.namelist()
        assert 'assets/licenses/vosk/COPYING' in archive.namelist()
    permissions = subprocess.check_output([aapt, 'dump', 'permissions', apk], text=True)
    assert ('android.permission.INTERNET' in permissions) == (flavor == 'play')
    assert ('android.permission.ACCESS_NETWORK_STATE' in permissions) == (flavor == 'play')
    assert 'android.permission.CAMERA' in permissions
    assert 'android.permission.READ_MEDIA_VIDEO' not in permissions
    # Service binding permissions are NOT uses-permission entries: inspect the packaged
    # binary manifest as well, including declarations contributed by dependencies.
    manifest = subprocess.check_output([aapt, 'dump', 'xmltree', apk, '--file', 'AndroidManifest.xml'], text=True)
    assert 'com.sal7one.transiber.HearthApplication' in manifest, 'Process-wide model audit application missing'
    # Service-owned overlay windows use ApplicationInfo's policy, not the Activity
    # underneath. Require the opt-in on the application itself in every delivered APK.
    application_attributes = re.search(r'(?ms)^\s*E: application\b(.*?)(?=^\s*E:|\Z)', manifest)
    assert application_attributes and re.search(
        r'android:enableOnBackInvokedCallback\([^)]*\)=(?:true|\(type 0x12\)0xffffffff)(?:\s|$)',
        application_attributes.group(1)), f'{flavor}: service overlay Back callbacks are disabled'
    optional_native = re.findall(r'(?ms)^\s*E: uses-native-library\b(.*?)(?=^\s*E:|\Z)', manifest)
    opencl_declarations = [block for block in optional_native if 'libOpenCL.so' in block]
    assert len(opencl_declarations) == 1 and re.search(r'android:required[^\n]*=(?:false|\(type 0x12\)0x0)(?:\s|$)', opencl_declarations[0]), 'OpenCL must remain an optional vendor library'
    assert 'com.sal7one.transiber.translation.TranslateSelectionActivity' in manifest, f'{flavor}: text translation activity missing'
    assert 'android.intent.action.PROCESS_TEXT' in manifest and 'text/html' in manifest, f'{flavor}: selected-text or rich-text share action missing'
    assert 'android.intent.category.LEANBACK_LAUNCHER' in manifest, 'TV launcher missing'
    assert 'android:banner' in manifest, 'TV banner missing'
    assert 'com.sal7one.transiber.caption.OverlayControlsActivity' in manifest, 'Remote overlay controls missing'
    assert 'com.sal7one.transiber.caption.StopHearthActivity' in manifest, 'Emergency TV stop launcher missing'
    assert 'android.service.quicksettings.action.QS_TILE_PREFERENCES' in manifest, 'Tile controls shortcut missing'
    assert 'android.service.quicksettings.TOGGLEABLE_TILE' in manifest, 'Caption tile toggle semantics missing'
    for sensitive in ('android.permission.BIND_ACCESSIBILITY_SERVICE',
                      'android.accessibilityservice.AccessibilityService',
                      'android.permission.BIND_NOTIFICATION_LISTENER_SERVICE',
                      'android.permission.READ_SMS', 'android.permission.RECEIVE_SMS',
                      'android.permission.REQUEST_INSTALL_PACKAGES'):
        assert sensitive not in manifest, f'{flavor}: unexpected sensitive access: {sensitive}'
    signature_status = 'UNSIGNED: signing preparation only, NOT INSTALLABLE' if signers is None else 'signature and current package/version verified'
    print(f'{flavor} {architecture} {build_type}: {apk.stat().st_size} bytes; {signature_status}; ABI/ELF, page alignment and permissions PASS')
if unsigned_inputs:
    print(f'Internal pre-sign content verification PASS ({unsigned_inputs} unsigned APKs). NOT valid for installable delivery.')
else:
    print('Standalone installable artifact verification PASS (signatures, current package/version and contents)')
