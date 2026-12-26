# Included by the production translation recipe through CMAKE_PROJECT_<name>_INCLUDE, which
# runs before llama exists. DEFER adds this target once the recipe has finished.
set(HEARTH_BENCH_CPP "${CMAKE_CURRENT_LIST_DIR}")
function(hearth_bench_translation)
    add_library(hearth_bench_translation SHARED "${HEARTH_BENCH_CPP}/translation_bench.cpp")
    target_include_directories(hearth_bench_translation PRIVATE "${HEARTH_BENCH_TRANSLATION}")
    target_link_libraries(hearth_bench_translation PRIVATE llama log)
    target_link_options(hearth_bench_translation PRIVATE -Wl,--exclude-libs,ALL
        "-Wl,--version-script=${HEARTH_BENCH_CPP}/translation_bench.map" -Wl,-z,max-page-size=16384)
endfunction()
cmake_language(DEFER CALL hearth_bench_translation)
