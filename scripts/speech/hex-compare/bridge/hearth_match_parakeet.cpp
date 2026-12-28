// Benchmark-only plugin. Drive the same transcribe.cpp build as Hex through
// Hearth's speech ABI. No model catalog entry and no handles shared with Hex.
#include "backends/backend_guard.h"
#include "transcribe.h"
#include <memory>
#include <mutex>
#include <string_view>
#include <vector>

namespace {
using namespace stt::speech;

struct Model {
    const char *id, *architecture, *variant, *hint;
};
constexpr Model small{"parakeet_110m", "parakeet", "tdt_ctc-110m", nullptr};
constexpr Model unified{"parakeet_unified_en", "parakeet", "unified-en-0.6b", nullptr};
constexpr Model nemotron{"nemotron_hex", "parakeet", "nemotron-3.5-asr-streaming-0.6b", "en-US"};
#ifndef __ANDROID__
constexpr Model cohere{"cohere_v2", "cohere_v2", "cohere-transcribe-2.0-nano", "en"};
#endif

void check(transcribe_status status) {
    if (status == TRANSCRIBE_OK) return;
    const char* why = transcribe_status_string(status);
    throw std::runtime_error(why ? why : "transcribe.cpp error");
}

struct Instance {
    const Model& model;
    std::unique_ptr<transcribe_session, decltype(&transcribe_session_free)> session{nullptr, transcribe_session_free};
    std::vector<float> pcm;
    std::string result;
    std::string info;
    bool done = false;
    bool ready = false;

    Instance(const Model& spec, const HearthSpeechConfig& cfg) : model(spec) {
        if (!cfg.model || !*cfg.model || !cfg.acceleration || std::string_view(cfg.acceleration) != "cpu" ||
            !cfg.language || std::string_view(cfg.language) != "en" || cfg.num_threads < 1 || cfg.num_threads > 8)
            throw std::invalid_argument("Expected a GGUF file, en, cpu and 1-8 threads");

        static std::once_flag once;
        std::call_once(once, [] {
            // Model logging can include the recognized text.
            transcribe_log_set([](transcribe_log_level, const char*, void*) {}, nullptr);
        });
        transcribe_model_load_params load;
        transcribe_model_load_params_init(&load);
        load.backend = TRANSCRIBE_BACKEND_CPU;
        transcribe_session_params params;
        transcribe_session_params_init(&params);
        params.n_threads = cfg.num_threads;
        transcribe_session* raw = nullptr;
        const auto status = transcribe_open(cfg.model, &load, &params, &raw);
        session.reset(raw);
        check(status);
        if (!session) throw std::runtime_error("Missing transcribe.cpp session");
        const auto* weights = transcribe_get_model(session.get());
        if (!weights) throw std::runtime_error("Missing transcribe.cpp model");
        const char* arch = transcribe_model_arch_string(weights);
        const char* variant = transcribe_model_variant_string(weights);
        if (!arch || !variant || std::string_view(arch) != spec.architecture || std::string_view(variant) != spec.variant)
            throw std::invalid_argument(std::string("Wrong GGUF, expected ") + spec.variant);
        const char* backend = transcribe_model_backend(weights);
        if (!backend || (std::string_view(backend) != "CPU" && std::string_view(backend) != "cpu"))
            throw std::runtime_error("Expected transcribe.cpp CPU execution");
        info = std::string("Hearth benchmark: ") + variant + " / CPU / " + std::to_string(cfg.num_threads) +
               " threads / whole clip";
    }
};

template<const Model& spec> int create(const HearthSpeechConfig* cfg, void** out) {
    return guarded([&] {
        if (!out) throw std::invalid_argument("Missing handle destination");
        *out = nullptr;
        requireConfig(cfg);
        *out = new Instance(spec, *cfg);
    });
}

void destroy(void* handle) { delete static_cast<Instance*>(handle); }
const char* execution(void* handle) { return static_cast<Instance*>(handle)->info.c_str(); }

int push(void* handle, const float* audio, size_t count) {
    return guarded([&] {
        auto& state = *static_cast<Instance*>(handle);
        // Same samples as the offline comparator. Silence trimming and VAD
        // would change encoder input lengths and make the timings misleading.
        if (state.done || !audio || !count || count > 60 * 16000 - state.pcm.size())
            throw std::invalid_argument("Expected an unfinished 16 kHz clip up to 60 seconds");
        state.pcm.insert(state.pcm.end(), audio, audio + count);
    });
}
int finish(void* handle) {
    return guarded([&] {
        auto& state = *static_cast<Instance*>(handle);
        if (state.done) throw std::logic_error("Clip already finished");
        state.done = true;
        if (state.pcm.empty()) return;
        transcribe_run_params options;
        transcribe_run_params_init(&options);
        if (state.model.hint) options.language = state.model.hint;
        auto* session = state.session.get();
        check(transcribe_run(session, state.pcm.data(), static_cast<int>(state.pcm.size()), &options));
        if (transcribe_was_truncated(session)) throw std::runtime_error("Incomplete transcript");
        const char* text = transcribe_full_text(session);
        state.result = text ? text : "";
        state.ready = true;
    });
}
int next(void* handle, HearthSpeechResult* out, int* available) {
    return guarded([&] {
        auto& state = *static_cast<Instance*>(handle);
        if (!out || !available) throw std::invalid_argument("Missing result destination");
        *available = state.ready ? 1 : 0;
        if (state.ready) {
            *out = {sizeof(*out), state.result.c_str(), "en", 1, static_cast<int64_t>(state.pcm.size())};
            state.ready = false;
        }
    });
}
int reset(void* handle) {
    return guarded([&] {
        auto& state = *static_cast<Instance*>(handle);
        state.pcm.clear();
        state.result.clear();
        state.done = state.ready = false;
    });
}
template<const Model& spec> const HearthSpeechBackend* backend() {
    static const HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), spec.id,
        HEARTH_COMPARE_REVISION, create<spec>, destroy, push, next, finish, reset, lastError, execution};
    return &api;
}
} // namespace

#ifdef _WIN32
#define MATCH_API extern "C" __declspec(dllexport)
#else
#define MATCH_API extern "C" __attribute__((visibility("default")))
#endif
MATCH_API const HearthSpeechBackend* hearth_speech_backend_v1() { return backend<small>(); }
MATCH_API const HearthSpeechBackend* hearth_parakeet_unified_backend_v1() { return backend<unified>(); }
MATCH_API const HearthSpeechBackend* hearth_nemotron_hex_backend_v1() { return backend<nemotron>(); }
#ifndef __ANDROID__
MATCH_API const HearthSpeechBackend* hearth_cohere_v2_backend_v1() { return backend<cohere>(); }
#endif
