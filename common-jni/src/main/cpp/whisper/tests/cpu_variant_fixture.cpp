#include "../whisper_runtime_api.h"

// A stand-in for an optional Whisper CPU build. It never decodes audio.
#ifndef FIXTURE_REVISION
#define FIXTURE_REVISION HEARTH_WHISPER_REVISION
#endif
#ifdef _WIN32
#define FIXTURE_EXPORT __declspec(dllexport)
#else
#define FIXTURE_EXPORT __attribute__((visibility("default")))
#endif

extern "C" FIXTURE_EXPORT const HearthWhisperApi* hearth_whisper_dotprod_api_v1() {
    static const HearthWhisperApi api = {
        1, sizeof(HearthWhisperApi), FIXTURE_REVISION,
#define FIXTURE_ADDRESS(name) reinterpret_cast<decltype(&::name)>(1),
        HEARTH_WHISPER_FUNCTIONS(FIXTURE_ADDRESS)
#undef FIXTURE_ADDRESS
        []() -> const char* { return "fixture"; }};
    return &api;
}
