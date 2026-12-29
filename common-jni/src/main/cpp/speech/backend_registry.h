#pragma once
#include "backend_abi.h"
#include "backend_versions.h"
#include "expansion/versions.h"
#include "modern_cpu/versions.h"
#include "parakeet/versions.h"
#include "tinyasr/versions.h"
#include "tstt/versions.h"
#include <stdexcept>
#include <string>
#include <string_view>

namespace stt::speech {
// These are trusted, build-time identifiers. A config cannot specify a path,
// symbol, revision or arbitrary suffix to pass to dlopen/dlsym.
enum class SpeechDevices { Cpu, CpuVulkan, CpuVulkanOpenCl };
struct BackendSpec {
    const char* id;
    const char* library;
    const char* symbol;
    const char* revision;
    SpeechDevices devices = SpeechDevices::Cpu;
    // Adapter contract for a paired model, never inferred from an ASR name.
    int speakerLabelLimit = 0;

    bool supports(std::string_view acceleration) const {
        return acceleration == "cpu" ||
            (acceleration == "vulkan" && devices != SpeechDevices::Cpu) ||
            (acceleration == "opencl" && devices == SpeechDevices::CpuVulkanOpenCl);
    }

    // Probe only backends with a packaged arm64 dot-product variant.
    // Parakeet ships the portable CPU build. ONNX and tstt dispatch internally.
    bool hasDotProductBuild() const {
        return std::string_view(library) != "libhearth_qwen" && std::string_view(id) != "tinyasr" &&
            std::string_view(id) != "parakeet" && std::string_view(id) != "tstt";
    }

    bool accepts(const HearthSpeechBackend* api) const {
        return api && api->abi_version == HEARTH_SPEECH_ABI_VERSION && api->size == sizeof(HearthSpeechBackend) &&
            api->id && std::string_view(id) == api->id && api->revision && std::string_view(revision) == api->revision &&
            api->create && api->destroy && api->push && api->next && api->finish && api->reset &&
            api->last_error && api->execution_info;
    }
};

inline constexpr BackendSpec speechBackends[] = {
    {"tinyasr", "libhearth_tinyasr", "hearth_speech_backend_v1", HEARTH_TINYASR_REVISION},
    {"parakeet", "libhearth_parakeet", "hearth_speech_backend_v1", HEARTH_PARAKEET_REVISION},
    {"tstt", "libhearth_tstt", "hearth_speech_backend_v1", HEARTH_TSTT_REVISION},
    {"moonshine", "libhearth_qwen", "hearth_moonshine_backend_v1", HEARTH_QWEN_REVISION},
    {"qwen3_asr", "libhearth_qwen", "hearth_speech_backend_v1", HEARTH_QWEN_REVISION},
    {"omnilingual_ctc", "libhearth_qwen", "hearth_omnilingual_backend_v1", HEARTH_QWEN_REVISION},
    {"phonon", "libhearth_qwen", "hearth_phonon_backend_v1", HEARTH_QWEN_REVISION},
    {"transcribepsy", "libhearth_transcribepsy", "hearth_speech_backend_v1", HEARTH_TRANSCRIBEPSY_REVISION, SpeechDevices::CpuVulkanOpenCl},
    {"nemotron_3_5", "libhearth_nemotron", "hearth_speech_backend_v1", HEARTH_NEMO_REVISION},
    {"cohere_asr", "libhearth_transcribe_cpp", "hearth_cohere_backend_v1", HEARTH_TRANSCRIBE_CPP_REVISION, SpeechDevices::CpuVulkan},
    {"cohere_v2", "libhearth_transcribe_cpp", "hearth_cohere_v2_backend_v1", HEARTH_TRANSCRIBE_CPP_REVISION, SpeechDevices::CpuVulkan, 8},
    {"funasr_mlt_nano", "libhearth_transcribe_cpp", "hearth_funasr_backend_v1", HEARTH_TRANSCRIBE_CPP_REVISION, SpeechDevices::CpuVulkan},
    {"voxtral_realtime", "libhearth_transcribe_cpp", "hearth_voxtral_backend_v1", HEARTH_TRANSCRIBE_CPP_REVISION, SpeechDevices::CpuVulkan},
    {"audar_mtmd", "libhearth_audar", "hearth_audar_backend_v1", HEARTH_AUDAR_REVISION},
    {"owsm", "libhearth_owsm", "hearth_owsm_backend_v1", HEARTH_OWSM_REVISION},
};

inline const BackendSpec& backendSpec(const std::string& id, const std::string& acceleration) {
    for (const auto& spec : speechBackends) {
        if (id != spec.id) continue;
        if (!spec.supports(acceleration)) throw std::invalid_argument("Unsupported speech backend acceleration");
        return spec;
    }
    throw std::invalid_argument("Unknown speech backend: " + id);
}
}
