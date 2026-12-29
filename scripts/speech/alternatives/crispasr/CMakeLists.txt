cmake_minimum_required(VERSION 3.22)
project(hearth_crispasr_bench LANGUAGES C CXX)

# Only the Parakeet / Phonon and X-ASR decoders and GGML CPU backend are needed.
# No media decoders, HTTP model loader, full CLI or shared GGML dependency.
set(BUILD_SHARED_LIBS OFF)
set(GGML_NATIVE OFF)
set(GGML_OPENMP OFF)
set(GGML_BLAS OFF)
set(GGML_BUILD_TESTS OFF)
set(GGML_BUILD_EXAMPLES OFF)
set(GGML_CCACHE OFF)
add_subdirectory("${CRISPASR_ROOT}/ggml" ggml EXCLUDE_FROM_ALL)
set(src "${CRISPASR_ROOT}/src")
add_executable(crispasr-bench
    bench.cpp
    "${src}/parakeet.cpp"
    "${src}/core/gguf_loader.cpp"
    "${src}/core/mel.cpp"
    "${src}/crispasr_imatrix.cpp")
add_executable(crispasr-xbench
    bench.cpp
    "${src}/xasr.cpp"
    "${src}/core/gguf_loader.cpp"
    "${src}/core/kaldi_fbank.cpp")
target_compile_definitions(crispasr-xbench PRIVATE HEARTH_XASR)
foreach(runner crispasr-bench crispasr-xbench)
    target_compile_features(${runner} PRIVATE cxx_std_17)
    target_include_directories(${runner} PRIVATE
        "${src}" "${CRISPASR_ROOT}/include" "${CRISPASR_ROOT}/ggml/src")
    target_link_libraries(${runner} PRIVATE ggml ${CMAKE_DL_LIBS})
    if(ANDROID)
        target_link_libraries(${runner} PRIVATE log)
        target_link_options(${runner} PRIVATE "-Wl,-z,max-page-size=16384")
    endif()
endforeach()
