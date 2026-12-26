#include "whisper_runtime_api.h"

// The same pinned Whisper and GGML as libcommon_jni, compiled for ARMv8.2 with
// dot products. WhisperRuntime opens it only after checking the CPU, because its
// code crashes on older phones.
extern "C" __attribute__((visibility("default")))
const HearthWhisperApi* hearth_whisper_dotprod_api_v1() {
    static const HearthWhisperApi api = [] {
        HearthWhisperApi value = hearthWhisperCpuApi();
        value.deviceDescription = []() -> const char* { return "CPU · ARMv8.2 dot product"; };
        return value;
    }();
    return &api;
}
