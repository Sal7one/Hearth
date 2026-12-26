#include "translation_bench.h"
#include "text_model.h"
#include <cstdio>

namespace {
void* open(const char* path, int threads, int promptMode, char* error, int errorSize) {
    try { return new transiber::TextModel(path, threads, 0, promptMode); }
    catch (const std::exception& e) { std::snprintf(error, static_cast<size_t>(errorSize), "%s", e.what()); return nullptr; }
}
int translate(void* model, const char* prompt, char* text, int textSize) {
    std::string result; int status = 0;
    try { result = static_cast<transiber::TextModel*>(model)->translate(prompt); }
    catch (const std::exception& e) { result = e.what(); status = 1; }
    std::snprintf(text, static_cast<size_t>(textSize), "%s", result.c_str());
    return status;
}
void close(void* model) { delete static_cast<transiber::TextModel*>(model); }
}
extern "C" __attribute__((visibility("default"))) const HearthBenchTranslation* hearth_bench_translation_v1() {
    static const HearthBenchTranslation api{open, translate, close};
    return &api;
}
