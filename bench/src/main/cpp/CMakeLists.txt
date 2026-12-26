cmake_minimum_required(VERSION 3.22)
project(hearth_bench LANGUAGES C CXX)
set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(HEARTH "${CMAKE_CURRENT_SOURCE_DIR}/../../../../common-jni/src/main/cpp")
set(WHISPER "${HEARTH}/whisper/upstream")

# Hearth compiles its baseline Whisper into libcommon_jni and exports none of it, so the same
# sources are built here again. The dot-product copy is the shipped library from common-jni.
file(GLOB GGML "${WHISPER}/ggml/src/*.c" "${WHISPER}/ggml/src/*.cpp")
file(GLOB_RECURSE GGML_CPU "${WHISPER}/ggml/src/ggml-cpu/*.c" "${WHISPER}/ggml/src/ggml-cpu/*.cpp")
list(FILTER GGML_CPU EXCLUDE REGEX ".*/(arch/(powerpc|s390|riscv|loongarch|avx)|kleidiai|spacemit)/.*")
function(whisper_build name)
    add_library(${name} STATIC "${WHISPER}/src/whisper.cpp" ${GGML} ${GGML_CPU})
    target_include_directories(${name} PUBLIC "${WHISPER}/include" "${WHISPER}/ggml/include" "${WHISPER}/ggml/src"
        "${WHISPER}/ggml/src/ggml-cpu" "${WHISPER}/src")
    target_compile_definitions(${name} PRIVATE GGML_USE_CPU=1 WHISPER_VERSION="1.8.2" GGML_VERSION="0.9.4"
        GGML_COMMIT="19ceec8" GGML_SCHED_MAX_COPIES=4)
    target_compile_options(${name} PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections -w ${ARGN})
endfunction()
whisper_build(whisper_baseline)
whisper_build(whisper_i8mm -march=armv8.2-a+dotprod+i8mm)

add_library(hearth_whisper_i8mm SHARED "${HEARTH}/whisper/whisper_dotprod_plugin.cpp")
target_link_libraries(hearth_whisper_i8mm PRIVATE whisper_i8mm log)
target_link_options(hearth_whisper_i8mm PRIVATE -Wl,--exclude-libs,ALL -Wl,-Bsymbolic
    "-Wl,--version-script=${HEARTH}/whisper/dotprod_exports.map")

add_library(hearth_bench SHARED bench_jni.cpp "${HEARTH}/speech/speech_session.cpp"
    "${HEARTH}/common/json_utils.cpp" "${HEARTH}/common/engine_interface.cpp")
target_include_directories(hearth_bench PRIVATE "${HEARTH}" "${HEARTH}/common" "${HEARTH}/whisper")
target_compile_options(hearth_bench PRIVATE -Wall -Wextra)
target_link_libraries(hearth_bench PRIVATE whisper_baseline log dl)
target_link_options(hearth_bench PRIVATE -Wl,--exclude-libs,ALL)
