cmake_minimum_required(VERSION 3.22)
project(HearthHexCompare LANGUAGES CXX)

# Link the comparator's own static archives. The two platforms use different
# transcribe.cpp pins. Build these separately from the production backends.
get_filename_component(HEARTH "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(MATCH "${HEARTH}/build/hex-match/tcpp" CACHE PATH "Root of Hex transcribe.cpp builds")
add_library(hearth_match_parakeet SHARED hearth_match_parakeet.cpp)
target_compile_features(hearth_match_parakeet PRIVATE cxx_std_17)
set_target_properties(hearth_match_parakeet PROPERTIES CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN ON)
target_include_directories(hearth_match_parakeet PRIVATE "${HEARTH}/common-jni/src/main/cpp/speech")
if(ANDROID)
    set(ANDROID_HEX "${HEARTH}/build/hex-match/android-hex" CACHE PATH "Hex Android benchmark build")
    set(PIN "60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19")
    option(UNPATCHED_ANDROID "Use the initial unpatched control build" OFF)
    if(UNPATCHED_ANDROID)
        set(SOURCE_DIR "${MATCH}/android-src")
        set(LIB_DIR "${MATCH}/android")
    else()
        set(SOURCE_DIR "${ANDROID_HEX}/src")
        set(LIB_DIR "${ANDROID_HEX}/out")
        file(SHA256 "${ANDROID_HEX}/tcpp-60bed89.tar.gz" ARCHIVE)
        if(NOT ARCHIVE STREQUAL "45dbe23f9d061ba9182ff93770c61fa608cd53c8f3b6503c4efca1c9fd1045f6")
            message(FATAL_ERROR "Unexpected Hex Android transcribe.cpp archive")
        endif()
    endif()
    target_link_options(hearth_match_parakeet PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
    target_link_libraries(hearth_match_parakeet PRIVATE -Wl,--start-group
        "${LIB_DIR}/src/libtranscribe.a"
        "${LIB_DIR}/ggml/src/libggml.a"
        "${LIB_DIR}/ggml/src/libggml-cpu.a"
        "${LIB_DIR}/ggml/src/libggml-base.a"
        -Wl,--end-group android log)
elseif(MSVC)
    set(SOURCE_DIR "${MATCH}/src")
    set(LIB_DIR "${MATCH}/win-cpu")
    set(PIN "e5570b1e4584eacfb075d245366dc22a940e0f6e")
    target_compile_options(hearth_match_parakeet PRIVATE /utf-8)
    target_link_libraries(hearth_match_parakeet PRIVATE
        "${LIB_DIR}/src/transcribe.lib"
        "${LIB_DIR}/ggml/src/ggml.lib"
        "${LIB_DIR}/ggml/src/ggml-cpu.lib"
        "${LIB_DIR}/ggml/src/ggml-base.lib")
else()
    message(FATAL_ERROR "Benchmark supports Android arm64 and MSVC x64")
endif()
if(MSVC OR UNPATCHED_ANDROID)
    execute_process(COMMAND git -C "${SOURCE_DIR}" rev-parse HEAD OUTPUT_VARIABLE REVISION
        OUTPUT_STRIP_TRAILING_WHITESPACE COMMAND_ERROR_IS_FATAL ANY)
    if(NOT REVISION STREQUAL PIN)
        message(FATAL_ERROR "Wrong transcribe.cpp revision: ${REVISION}, expected ${PIN}")
    endif()
endif()
target_compile_definitions(hearth_match_parakeet PRIVATE TRANSCRIBE_STATIC HEARTH_COMPARE_REVISION="${PIN}")
target_include_directories(hearth_match_parakeet PRIVATE "${SOURCE_DIR}/include")
