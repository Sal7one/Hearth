#!/usr/bin/env bash
set -euo pipefail
SPEECH="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$(mktemp -d)"
trap 'rm -rf "$BUILD"' EXIT
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  "$SPEECH/tests/speech_test.cpp" "$SPEECH/speech_session.cpp" \
  "$SPEECH/../common/json_utils.cpp" "$SPEECH/../common/engine_interface.cpp" \
  -pthread -ldl -o "$BUILD/speech_test"
"$BUILD/speech_test"

# Exercise the shipping Parakeet adapter against a controlled engine, without
# downloading GGUF files or requiring a graphics driver on the test machine.
for GPU in 0 1; do
  "${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
    -DHEARTH_PARAKEET_VULKAN="$GPU" -I"$SPEECH/tests/fixtures/transcribe_cpp/include" \
    "$SPEECH/tests/parakeet_backend_test.cpp" "$SPEECH/speech_session.cpp" \
    "$SPEECH/../common/json_utils.cpp" "$SPEECH/../common/engine_interface.cpp" \
    -pthread -ldl -o "$BUILD/parakeet_backend_test"
  "$BUILD/parakeet_backend_test"
done

# Qwen ASR framing, language verdicts and genuine no-speech are independent of weights.
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  "$SPEECH/tests/audar_protocol_test.cpp" -o "$BUILD/audar_protocol_test"
"$BUILD/audar_protocol_test"

# Phonon 2/2.5 share a transducer adapter. Exercise real adapter language
# provenance, exact-once finals and ownership with only the external C API faked.
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  -I"$SPEECH/tests/fixtures/sherpa" \
  "$SPEECH/tests/phonon_backend_test.cpp" "$SPEECH/speech_session.cpp" \
  "$SPEECH/../common/json_utils.cpp" "$SPEECH/../common/engine_interface.cpp" \
  -pthread -ldl -o "$BUILD/phonon_backend_test"
"$BUILD/phonon_backend_test"

# The legacy Whisper adapter also serves live captions. Stub only its pinned C
# API so decoder failures exercise production worker/finalize/batch behavior.
CPP="$(dirname "$SPEECH")"
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  -DWHISPER_AVAILABLE=1 -I"$CPP/common" -I"$CPP/whisper/upstream/include" -I"$CPP/whisper/upstream/ggml/include" \
  "$CPP/whisper/tests/whisper_failure_test.cpp" "$CPP/whisper/whisper_engine.cpp" \
  "$CPP/common/json_utils.cpp" "$CPP/common/engine_interface.cpp" "$CPP/common/logging.cpp" \
  -pthread -o "$BUILD/whisper_failure_test"
"$BUILD/whisper_failure_test"

# Optional CPU builds of Whisper: accept a matching library and stay on the
# portable build when it is absent, incomplete or from another source revision.
"${CXX:-c++}" -std=c++17 -O1 -g -shared -fPIC -I"$CPP/whisper/upstream/include" -I"$CPP/whisper/upstream/ggml/include" \
  "$CPP/whisper/tests/cpu_variant_fixture.cpp" -o "$BUILD/libcpu_variant.so"
"${CXX:-c++}" -std=c++17 -O1 -g -shared -fPIC '-DFIXTURE_REVISION="other"' \
  -I"$CPP/whisper/upstream/include" -I"$CPP/whisper/upstream/ggml/include" \
  "$CPP/whisper/tests/cpu_variant_fixture.cpp" -o "$BUILD/libcpu_variant_other.so"
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  -I"$CPP/common" -I"$CPP/whisper/upstream/include" -I"$CPP/whisper/upstream/ggml/include" \
  "$CPP/whisper/tests/whisper_runtime_test.cpp" "$CPP/common/logging.cpp" \
  -pthread -ldl -o "$BUILD/whisper_runtime_test"
"$BUILD/whisper_runtime_test" "$BUILD/libcpu_variant.so" "$BUILD/libcpu_variant_other.so"

# Dot-product builds of the GGML engines: open the matching copy, otherwise the baseline.
EXT=so; [ "$(uname -s)" = Darwin ] && EXT=dylib
mkdir -p "$BUILD/plugins"
plugin() {
  "${CXX:-c++}" -std=c++17 -O1 -shared -fPIC "-DFIXTURE_ID=\"$2\"" "-DFIXTURE_REVISION=$3" "-DFIXTURE_ENTRY=$4" \
    "${@:5}" "$SPEECH/tests/dotprod_plugin_fixture.cpp" -o "$BUILD/plugins/$1.$EXT"
}
plugin libhearth_nemotron nemotron_3_5 HEARTH_NEMO_REVISION hearth_speech_backend_v1
plugin libhearth_nemotron_dotprod nemotron_3_5 HEARTH_NEMO_REVISION hearth_speech_backend_v1
plugin libhearth_transcribe_cpp cohere_v2 HEARTH_TRANSCRIBE_CPP_REVISION hearth_cohere_v2_backend_v1
plugin libhearth_transcribe_cpp_dotprod cohere_v2 HEARTH_TRANSCRIBE_CPP_REVISION hearth_cohere_v2_backend_v1
plugin libhearth_audar audar_mtmd HEARTH_AUDAR_REVISION hearth_audar_backend_v1
plugin libhearth_audar_dotprod audar_mtmd '"other"' hearth_audar_backend_v1
plugin libhearth_owsm owsm HEARTH_OWSM_REVISION hearth_owsm_backend_v1
compile_dispatch() {
  # Simulate an I8MM CPU with the specified available RAM in KiB on the host.
  "${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
    "-DHEARTH_TEST_I8MM_CAPABILITIES=$1" \
    "$SPEECH/tests/dotprod_backend_test.cpp" "$SPEECH/speech_session.cpp" \
    "$CPP/common/json_utils.cpp" "$CPP/common/engine_interface.cpp" \
    -pthread -ldl -o "$BUILD/dotprod_backend_test"
}
dispatch() {
  DYLD_LIBRARY_PATH="$BUILD/plugins" LD_LIBRARY_PATH="$BUILD/plugins" "$BUILD/dotprod_backend_test" "$1"
}
compile_dispatch 2097152
dispatch missing
plugin libhearth_nemotron_i8mm_q8 nemotron_3_5 '"other"' hearth_speech_backend_v1 -DFIXTURE_PACKED
plugin libhearth_transcribe_cpp_i8mm_q8 cohere_v2 '"other"' hearth_cohere_v2_backend_v1 -DFIXTURE_PACKED
dispatch wrong-revision
plugin libhearth_nemotron_i8mm_q8 nemotron_3_5 HEARTH_NEMO_REVISION hearth_speech_backend_v1 -DFIXTURE_PACKED
plugin libhearth_transcribe_cpp_i8mm_q8 cohere_v2 HEARTH_TRANSCRIBE_CPP_REVISION hearth_cohere_v2_backend_v1 -DFIXTURE_PACKED
dispatch packed
compile_dispatch 524288
dispatch low-memory

# Fake the QVAC model API, retaining the production plugin and owner session.
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  -I"$SPEECH/tests/fakes" \
  "$SPEECH/tests/transcribepsy_backend_test.cpp" "$SPEECH/speech_session.cpp" \
  "$CPP/common/json_utils.cpp" "$CPP/common/engine_interface.cpp" \
  -pthread -ldl -o "$BUILD/transcribepsy_backend_test"
"$BUILD/transcribepsy_backend_test"
"${CXX:-c++}" -std=c++17 -O1 -g -Wall -Wextra -fsanitize=address,undefined \
  -I"$SPEECH/tests/fakes" \
  "$SPEECH/tests/transcribepsy_gpu_test.cpp" "$SPEECH/speech_session.cpp" \
  "$CPP/common/json_utils.cpp" "$CPP/common/engine_interface.cpp" \
  -pthread -ldl -o "$BUILD/transcribepsy_gpu_test"
"$BUILD/transcribepsy_gpu_test"
