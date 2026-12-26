#!/usr/bin/env bash
# =============================================================================
# run_common_utils_tests.sh — host tests for the common/ shared utils.
#
# No gradle, no Android, no network: compiles each util test directly with
# the system C++ compiler against json_utils.cpp + engine_interface.cpp
# (the only non-header common sources) and runs it. Mirrors the pattern of
# media/tests/run_media_engine_tests.sh.
#
# Environment overrides:
#   CXX        compiler (default: c++)
#   BUILD_DIR  keep everything under this dir (default: fresh mktemp)
#   KEEP=1     keep the temp build dir and print its path
# =============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
CPP_DIR="$(cd -- "${SCRIPT_DIR}/../.." && pwd)"
COMMON_DIR="${CPP_DIR}/common"

log() { printf '\033[1;36m[common-tests]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[common-tests] FATAL:\033[0m %s\n' "$*" >&2; exit 1; }

CXX_BIN="${CXX:-c++}"
command -v "${CXX_BIN}" >/dev/null 2>&1 || die "C++ compiler not found (set CXX=)"

BUILD_DIR="${BUILD_DIR:-$(mktemp -d)}"
trap 'if [ "${KEEP:-0}" = "1" ]; then echo "build dir: ${BUILD_DIR}"; else rm -rf "${BUILD_DIR}"; fi' EXIT

TESTS=(cancel_token pipe_progress job_future json_options pcm_buffer_range lease_registry utf8_utils audio_gate audio_utils_ingress audio_stream_resampler image_utils ring_buffer lifecycle_gate inference_stop_signal scoped_timer buffer_pool sha256 model_integrity marian_session_config arm_cpu_features)

OVERALL=0
for name in "${TESTS[@]}"; do
    SRC="${SCRIPT_DIR}/${name}_test.cpp"
    BIN="${BUILD_DIR}/${name}_test"
    [ -f "${SRC}" ] || die "test source not found: ${SRC}"
    log "compiling ${name}"
    "${CXX_BIN}" -std=c++17 -O1 -Wall -Wextra -fsanitize=address,undefined \
        -I"${COMMON_DIR}" \
        "${SRC}" "${COMMON_DIR}/json_utils.cpp" "${COMMON_DIR}/engine_interface.cpp" \
        -pthread -o "${BIN}"
    log "running ${name}"
    if "${BIN}"; then
        log "PASS ${name}"
    else
        log "FAIL ${name}"
        OVERALL=1
    fi
done

# Exercise JNI exception construction under a real JVM with -Xcheck:jni.
# Android's jni.h uses the same JNI call ABI, while the host VM catches
# pending-exception misuse and preserves supplementary Unicode in messages.
JDK_HOME="${JAVA_HOME:-}"
if [ -z "${JDK_HOME}" ] && [ "$(uname -s)" = Darwin ]; then
    JDK_HOME="$(/usr/libexec/java_home)"
fi
if [ -z "${JDK_HOME}" ] && [ "$(uname -s)" = Linux ] && command -v javac >/dev/null 2>&1; then
    JDK_HOME="$(dirname -- "$(dirname -- "$(readlink -f -- "$(command -v javac)")")")"
fi
[ -n "${JDK_HOME}" ] || die "JDK home required for jni_helper_test (set JAVA_HOME)"
case "$(uname -s)" in
    Darwin) JNI_PLATFORM=darwin ;;
    Linux) JNI_PLATFORM=linux ;;
    *) die "unsupported host platform for jni_helper_test" ;;
esac
log "compiling jni_helper"
"${CXX_BIN}" -std=c++17 -O1 -Wall -Wextra -fsanitize=address,undefined \
    -I"${JDK_HOME}/include" -I"${JDK_HOME}/include/${JNI_PLATFORM}" \
    -I"${COMMON_DIR}" "${SCRIPT_DIR}/jni_helper_test.cpp" "${CPP_DIR}/jni/jni_helper.cpp" \
    "${CPP_DIR}/core/core_jni.cpp" "${CPP_DIR}/core/vad.cpp" \
    "${COMMON_DIR}/json_utils.cpp" "${COMMON_DIR}/engine_interface.cpp" \
    -L"${JDK_HOME}/lib/server" -Wl,-rpath,"${JDK_HOME}/lib/server" -ljvm \
    -pthread -o "${BUILD_DIR}/jni_helper_test"
log "running jni_helper"
JNI_LSAN_OPTIONS="${LSAN_OPTIONS:+${LSAN_OPTIONS}:}suppressions=${SCRIPT_DIR}/jni_helper_lsan.supp"
if [ "${JNI_PLATFORM}" = linux ]; then
    # The suppression is scoped to JVM allocations, not our own C++ leaks.
    if LSAN_OPTIONS="${JNI_LSAN_OPTIONS}" "${BUILD_DIR}/jni_helper_test" --native-leak-probe >"${BUILD_DIR}/jni_leak_probe.log" 2>&1; then
        die "JNI LSan suppression unexpectedly hid a native C++ leak"
    fi
    if ! grep -q 'LeakSanitizer: detected memory leaks' "${BUILD_DIR}/jni_leak_probe.log"; then
        cat "${BUILD_DIR}/jni_leak_probe.log"
        die "JNI native-leak negative control failed for an unexpected reason"
    fi
    log "PASS JNI native-leak negative control"
fi
if LSAN_OPTIONS="${JNI_LSAN_OPTIONS}" "${BUILD_DIR}/jni_helper_test"; then
    log "PASS jni_helper"
else
    log "FAIL jni_helper"
    OVERALL=1
fi

if [ "${OVERALL}" -ne 0 ]; then
    die "one or more util tests failed"
fi
log "ALL UTIL TESTS PASS"
