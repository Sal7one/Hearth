"""Offline tests for pinned expansion headers, build inputs and the Vulkan BDA guard."""
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

REPO = Path(__file__).resolve().parents[2]
FIXTURES = REPO / 'common-jni/src/main/cpp/speech/tests/fixtures'
SPEECH = REPO / 'scripts/speech'


class ExpansionFixtureTest(unittest.TestCase):
    def test_public_header_fixture_pin_and_hashes(self):
        root = FIXTURES / 'transcribe_cpp'
        record = json.loads((root / 'provenance.json').read_text())
        self.assertEqual(record['sourceRevision'], 'fcdf11ce393741db1bf7a84c9d3b6d74c6684866')
        self.assertEqual(set(record['files']), {'LICENSE', 'include/transcribe.h', 'include/transcribe/voxtral_realtime.h',
            'include/transcribe/diarize.h', 'include/transcribe/nemotron3_diar.h'})
        for name, digest in record['files'].items():
            self.assertEqual(hashlib.sha256((root / name).read_bytes()).hexdigest(), digest, name)
        self.assertIn('TRANSCRIBE_EXT_KIND_VOXTRAL_REALTIME_STREAM', (root / 'include/transcribe/voxtral_realtime.h').read_text())

    def test_sources_snapshot_tracks_recipe_and_real_adapter_inputs(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location('expansion_sources', Path(__file__).with_name('expansion-runtime-sources.py'))
        module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
        snapshot = module.snapshot()
        for path in ('common-jni/src/main/cpp/speech/expansion/transcribe_cpp_backend.cpp',
                     'common-jni/src/main/cpp/speech/expansion/versions.h',
                     'common-jni/src/main/cpp/speech/expansion/speaker_turns.h',
                     'common-jni/src/main/cpp/speech/async_decode_queue.h',
                     'common-jni/src/main/cpp/speech/backend_abi.h',
                     'common-jni/src/main/cpp/common/audio_gate.h',
                     'common-jni/src/main/cpp/common/logging.h',
                     'scripts/speech/build-expansion-runtimes.sh', 'scripts/speech/expansion/adapter.cmake',
                     'scripts/speech/transcribe-cpp.cmake',
                     'scripts/speech/patches/ggml-vulkan-bda-guard.patch'):
            self.assertIn(path, snapshot)
        self.assertFalse(any('tests/fixtures/' in path for path in snapshot))

    def test_vulkan_guard_build_and_patch_reconfigure(self):
        # Use the real project include and patch with a minimal upstream target.
        # The C++ fixture supplies the two device-lookup results without a GPU.
        with tempfile.TemporaryDirectory() as temp:
            project = Path(temp)
            source = project / 'upstream'
            vulkan_dir = Path('ggml/src/ggml-vulkan')
            upstream_file = source / vulkan_dir / 'ggml-vulkan.cpp'
            upstream_file.parent.mkdir(parents=True)
            fixture = FIXTURES / 'vulkan_bda/ggml-vulkan.cpp'
            shutil.copyfile(fixture, upstream_file)
            (upstream_file.parent / 'CMakeLists.txt').write_text('add_executable(ggml-vulkan ggml-vulkan.cpp)\n')
            (project / 'CMakeLists.txt').write_text('''cmake_minimum_required(VERSION 3.26)
project(hearth_transcribe_cpp LANGUAGES CXX)
add_subdirectory("${TRANSCRIBE_SOURCE}/ggml/src/ggml-vulkan" backend)
''')
            (project / 'expansion').mkdir()
            adapter = project / 'expansion/adapter.cmake'
            shutil.copyfile(SPEECH / 'expansion/adapter.cmake', adapter)
            (project / 'patches').mkdir()
            patch = project / 'patches/ggml-vulkan-bda-guard.patch'
            shutil.copyfile(SPEECH / 'patches' / patch.name, patch)
            output = project / 'build'
            build = ['cmake', '--build', output, '--target', 'ggml-vulkan']

            def run(*command, expected=0):
                result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
                self.assertEqual(result.returncode, expected, result.stdout)
                return result.stdout

            run('cmake', '-S', project, '-B', output, '-G', 'Ninja',
                f'-DCMAKE_PROJECT_hearth_transcribe_cpp_INCLUDE={adapter}',
                f'-DTRANSCRIBE_SOURCE={source}', '-DHEARTH_SPEECH_ACCELERATION=vulkan')
            run(*build)
            run(output / 'backend/ggml-vulkan')

            # Change only the patch and invoke the build, without manually configuring.
            original_patch = patch.read_text()
            marker = 'BDA guard fixture regeneration marker'
            updated_patch = original_patch.replace('// Hearth: vkGetInstanceProcAddr()', f'// {marker}: vkGetInstanceProcAddr()')
            self.assertNotEqual(original_patch, updated_patch)
            patch.write_text(updated_patch)
            run(*build)
            generated = output / 'vendored' / vulkan_dir / upstream_file.name
            self.assertIn(marker, generated.read_text())
            run(output / 'backend/ggml-vulkan')
            self.assertEqual(upstream_file.read_bytes(), fixture.read_bytes())

            patch.write_text('unapplicable patch\n')
            self.assertIn('ggml-vulkan BDA guard patch failed', run(*build, expected=1))

if __name__ == '__main__': unittest.main()
