#pragma once
#include <cstdint>
// What each hearth_bench_translation_<variant> library exports: Hearth's production
// TextModel with a chosen thread count, over one build of GGML's CPU kernels.
struct HearthBenchTranslation {
    void* (*open)(const char* model, int threads, int promptMode, char* error, int errorSize);
    int (*translate)(void* model, const char* prompt, char* text, int textSize); // 0 on success, else text is the error
    void (*close)(void* model);
};
using HearthBenchTranslationEntry = const HearthBenchTranslation* (*)();
