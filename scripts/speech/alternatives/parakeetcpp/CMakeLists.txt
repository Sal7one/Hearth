cmake_minimum_required(VERSION 3.22)
project(hearth_parakeetcpp_benchmark LANGUAGES C CXX)

# Only build the local speech recognizer. No HTTP server, speaker-ID or CED.
set(PARAKEET_BUILD_CLI OFF CACHE BOOL "")
set(PARAKEET_BUILD_SERVER OFF CACHE BOOL "")
set(PARAKEET_WITH_CED OFF CACHE BOOL "")
set(PARAKEET_WITH_VOICEDETECT OFF CACHE BOOL "")
set(GGML_NATIVE OFF CACHE BOOL "")
set(GGML_OPENMP OFF CACHE BOOL "")
set(GGML_BUILD_TESTS OFF CACHE BOOL "")
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "")
set(GGML_BLAS OFF CACHE BOOL "")
set(BUILD_SHARED_LIBS OFF CACHE BOOL "")

add_subdirectory("${PARAKEET_SOURCE}" engine EXCLUDE_FROM_ALL)
# Upstream assumes its project is built at CMAKE_SOURCE_DIR.
target_include_directories(dr_wav_impl PRIVATE "${PARAKEET_SOURCE}/third_party")
target_include_directories(parakeet PRIVATE "${PARAKEET_SOURCE}/third_party")
add_executable(parakeetcpp-bench bench.cpp)
target_compile_features(parakeetcpp-bench PRIVATE cxx_std_17)
target_include_directories(parakeetcpp-bench PRIVATE "${PARAKEET_SOURCE}/src")
target_link_libraries(parakeetcpp-bench PRIVATE parakeet)

set(HEARTH_CPP "${CMAKE_CURRENT_LIST_DIR}/../../../../common-jni/src/main/cpp")
add_executable(parakeetcpp-eou eou.cpp "${HEARTH_CPP}/common/json_utils.cpp")
target_compile_features(parakeetcpp-eou PRIVATE cxx_std_17)
target_include_directories(parakeetcpp-eou PRIVATE "${PARAKEET_SOURCE}/src" "${HEARTH_CPP}")
target_link_libraries(parakeetcpp-eou PRIVATE parakeet)
