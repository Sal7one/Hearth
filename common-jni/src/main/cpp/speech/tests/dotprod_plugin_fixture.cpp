#include "../backend_abi.h"
#include "../backend_versions.h"
#include "../expansion/versions.h"
#include "../modern_cpu/versions.h"

// A stand-in engine library that never recognizes speech. The build names it, its
// id and its revision, so the real loader decides which copy to accept.
#ifdef _WIN32
#define FIXTURE_EXPORT __declspec(dllexport)
#else
#define FIXTURE_EXPORT __attribute__((visibility("default")))
#endif

namespace {
int create(const HearthSpeechConfig* config, void** out) {
    *out = new int(0);
#if defined(FIXTURE_PACKED)
    if (config->num_threads == 8) return 1; // deliberately leave an instance to clean up
#else
    (void)config;
#endif
    return 0;
}
void destroy(void* p) { delete static_cast<int*>(p); }
int push(void*, const float*, size_t) { return 0; }
int next(void*, HearthSpeechResult*, int* available) { *available = 0; return 0; }
int finish(void*) { return 0; }
int reset(void*) { return 0; }
const char* error() { return ""; }
const HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), FIXTURE_ID, FIXTURE_REVISION,
    create, destroy, push, next, finish, reset, error, [](void*) {
#if defined(FIXTURE_PACKED)
        return "CPU · packed fixture";
#else
        return "CPU · fixture";
#endif
    }};
}
extern "C" FIXTURE_EXPORT const HearthSpeechBackend* FIXTURE_ENTRY() { return &api; }
