#pragma once
#include "transcribe.h"
#include "../../../../common-jni/src/main/cpp/common/arm_cpu_features.h"
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace gigacanary {

inline void check(transcribe_status code) {
    if (code != TRANSCRIBE_OK) {
        const auto* error = transcribe_status_string(code);
        throw std::runtime_error(error ? error : "transcribe.cpp failed");
    }
}

inline void initialize() {
#if DOTPROD
    constexpr unsigned long fp16 = (1ul << 9) | (1ul << 10);
    if (!stt::deviceRunsArmV82DotProduct() || (getauxval(AT_HWCAP) & fp16) != fp16)
        throw std::runtime_error("ARMv8.2 dot-product and FP16 hardware required");
#endif
    static std::once_flag initialized;
    std::call_once(initialized, [] {
        transcribe_log_set([](transcribe_log_level, const char*, void*) {}, nullptr);
        transcribe_backend_init_params init;
        transcribe_backend_init_params_init(&init);
        init.allowed_backends = TRANSCRIBE_BACKEND_MASK_CPU;
        check(transcribe_init_backends_ex(&init));
    });
}

class Recognizer {
    std::unique_ptr<transcribe_session, decltype(&transcribe_session_free)> session{nullptr, transcribe_session_free};
public:
    const std::string language;
    std::string family, variant;

    Recognizer(const char* path, const char* lang, int threads) : language(lang ? lang : "") {
        if (!path || !*path || threads < 1 || threads > 8)
            throw std::invalid_argument("Expected a GGUF model and 1 to 8 CPU threads");
        const bool russian = language == "ru";
        if (!russian && language != "en" && language != "es" && language != "de" && language != "fr")
            throw std::invalid_argument("Expected an explicit supported language");
        initialize();
        transcribe_model_load_params load;
        transcribe_model_load_params_init(&load);
        load.backend = TRANSCRIBE_BACKEND_CPU;
        transcribe_session_params params;
        transcribe_session_params_init(&params);
        params.n_threads = threads;
        transcribe_session* raw = nullptr;
        const auto status = transcribe_open(path, &load, &params, &raw);
        session.reset(raw);
        check(status);
        if (!raw) throw std::runtime_error("Missing session");
        const auto* weights = transcribe_get_model(raw);
        if (!weights) throw std::runtime_error("Missing model");
        const char* backend = transcribe_model_backend(weights);
        if (!backend || (std::string_view(backend) != "CPU" && std::string_view(backend) != "cpu"))
            throw std::runtime_error("Unexpected backend");
        const char* arch = transcribe_model_arch_string(weights);
        const char* name = transcribe_model_variant_string(weights);
        if (!arch || !name) throw std::runtime_error("Missing model identity");
        family = arch;
        variant = name;
        const bool gigaam = family == "gigaam" && (variant == "gigaam-v3-e2e-ctc" || variant == "gigaam-v3-e2e-rnnt");
        const bool canary = family == "canary" && variant == "canary-180m-flash";
        if (!(russian ? gigaam : canary))
            throw std::invalid_argument("Use GigaAM v3 E2E for ru or Canary 180M Flash for en/es/de/fr");
        transcribe_capabilities caps;
        transcribe_capabilities_init(&caps);
        check(transcribe_model_get_capabilities(weights, &caps));
        if (caps.native_sample_rate != 16000) throw std::invalid_argument("Expected a 16 kHz model");
    }

    std::string decode(const std::vector<float>& samples) {
        transcribe_run_params options;
        transcribe_run_params_init(&options);
        options.language = language.c_str();
        check(transcribe_run(session.get(), samples.data(), static_cast<int>(samples.size()), &options));
        if (transcribe_was_truncated(session.get())) throw std::runtime_error("Truncated transcript");
        const char* value = transcribe_full_text(session.get());
        if (!value) throw std::runtime_error("Missing transcript");
        return value;
    }
};
} // namespace gigacanary
