#include "../backends/backend_guard.h"
#include "../utterance_segmenter.h"
#include "../../common/pcm_validation.h"
#include "live_config.h"
#include "versions.h"
#include "transcribe.h"
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <deque>
#include <memory>
#include <mutex>
#include <string_view>

namespace stt::speech::parakeet {
namespace {
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
constexpr bool gpu = true;
#else
constexpr bool gpu = false;
#endif
constexpr auto processor = gpu ? "vulkan" : "cpu";
constexpr auto device = gpu ? TRANSCRIBE_BACKEND_VULKAN : TRANSCRIBE_BACKEND_CPU;

void check(transcribe_status status) {
    if (status == TRANSCRIBE_OK) return;
    const auto* reason = transcribe_status_string(status);
    throw std::runtime_error(std::string("transcribe.cpp (") + processor + "): " +
        (reason && *reason ? reason : "unknown error"));
}

void initialize() {
    static std::once_flag once;
    std::call_once(once, [] {
        // Keep decoded words and user paths out of process logs.
        transcribe_log_set([](transcribe_log_level, const char*, void*) {}, nullptr);
        transcribe_backend_init_params init;
        transcribe_backend_init_params_init(&init);
        init.allowed_backends = TRANSCRIBE_BACKEND_MASK_CPU;
        if (gpu) init.allowed_backends |= TRANSCRIBE_BACKEND_MASK_VULKAN;
        check(transcribe_init_backends_ex(&init));
    });
}

enum class Family { Parakeet, CohereNano };

#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
// A hybrid laptop may enumerate integrated graphics first. Prefer a discrete
// Vulkan device, retaining the runtime's Vulkan probe if none is suitable.
transcribe_device_t preferredGpu() {
    const int count = transcribe_device_count();
    for (int i = 0; i < count; ++i) {
        auto candidate = transcribe_device_get(i);
        transcribe_device_info info;
        transcribe_device_info_init(&info);
        if (candidate && transcribe_device_get_info(candidate, &info) == TRANSCRIBE_OK &&
            info.device_type == TRANSCRIBE_DEVICE_TYPE_GPU && info.kind && std::string_view(info.kind) == "vulkan")
            return candidate;
    }
    return nullptr;
}
#endif

struct Instance {
    Family family;
    std::string language, info;
    // transcribe_open returns a session owning its model. Never share a
    // model across callers performing concurrent inference.
    std::unique_ptr<transcribe_session, decltype(&transcribe_session_free)> session{nullptr, transcribe_session_free};
    std::unique_ptr<UtteranceSegmenter> segmenter;
    std::vector<float> clip;
    float threshold;
    bool finished = false;
    struct Result { std::string text; int64_t end; bool final; };
    std::deque<Result> pending;
    Result current;

    // Drafts reuse the loaded decoder sequentially. Only the small, bounded
    // endpointing buffer is copied, never a second set of model weights.
    const bool* allowDraft = nullptr;
    bool unified = false, visibleDraft = false;
    size_t maxSamples = 0, nextDraft = 0, untilCheck = 0, cooldown = 0;
    unsigned attempts = 0;

    void startUtterance() {
        visibleDraft = false;
        attempts = 0;
        untilCheck = nextDraft = (unified ? 2000u : 1200u) * 16;
    }

    Instance(Family kind, const HearthSpeechConfig& cfg, bool file, const bool* drafts) :
        family(kind), language(cfg.language ? cfg.language : "") {
        if (!cfg.model || !*cfg.model || !cfg.acceleration || std::string_view(cfg.acceleration) != processor)
            throw std::invalid_argument("Missing speech model or acceleration mismatch");
        if (cfg.num_threads < 1 || cfg.num_threads > 32)
            throw std::invalid_argument("Speech threads must be 1..32");
        if (family == Family::CohereNano) {
            const std::string allowed = " en fr de it es pt el nl pl zh ja ko vi ar ";
            if (language.size() != 2 || allowed.find(" " + language + " ") == std::string::npos)
                throw std::invalid_argument("Choose a supported Cohere Transcribe 2 language");
            if (cfg.encoder && *cfg.encoder)
                throw std::invalid_argument("This Cohere backend does not support speaker labeling");
        } else if (language != "en") {
            throw std::invalid_argument("Parakeet requires English (en)");
        }
        if (!std::isfinite(cfg.silence_threshold_db) || cfg.silence_threshold_db < -100 || cfg.silence_threshold_db > -10)
            throw std::invalid_argument("Invalid silence threshold");
        threshold = std::pow(10.f, cfg.silence_threshold_db / 20.f);
        if (!file) segmenter = std::make_unique<UtteranceSegmenter>(
            cfg.max_utterance_ms, cfg.silence_ms, cfg.silence_threshold_db);

        initialize();
        transcribe_model_load_params load;
        transcribe_model_load_params_init(&load);
        load.backend = device;
        transcribe_session_params options;
        transcribe_session_params_init(&options);
        options.n_threads = cfg.num_threads;
        transcribe_session* raw = nullptr;
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
        load.device = preferredGpu();
#endif
        auto status = transcribe_open(cfg.model, &load, &options, &raw);
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
        if (load.device && (status == TRANSCRIBE_ERR_BACKEND || status == TRANSCRIBE_ERR_OOM)) {
            if (raw) transcribe_session_free(raw);
            raw = nullptr;
            load.device = nullptr;
            status = transcribe_open(cfg.model, &load, &options, &raw);
        }
#endif
        session.reset(raw);
        check(status);
        if (!session) throw std::runtime_error("transcribe.cpp returned no session");
        const auto* model = transcribe_get_model(session.get());
        if (!model) throw std::runtime_error("transcribe.cpp returned no model");
        const auto* arch = transcribe_model_arch_string(model);
        const auto* variant = transcribe_model_variant_string(model);
        const std::string_view type(arch ? arch : ""), name(variant ? variant : "");
        if (family == Family::Parakeet && type == "parakeet" && name == "tdt_ctc-110m")
            info = "Parakeet TDT-CTC 110M";
        else if (family == Family::Parakeet && type == "parakeet" && name == "unified-en-0.6b")
            info = "Parakeet Unified English 0.6B";
        else if (family == Family::CohereNano && type == "cohere_v2" && name == "cohere-transcribe-2.0-nano")
            info = "Cohere Transcribe 2 Nano";
        else throw std::invalid_argument("Speech GGUF architecture or variant mismatch");
        transcribe_capabilities caps;
        transcribe_capabilities_init(&caps);
        check(transcribe_model_get_capabilities(model, &caps));
        if (caps.native_sample_rate != 16000) throw std::invalid_argument("Speech model requires a different sample rate");
        verifyBackend();
        info += std::string(" / primary compute: ") + processor;
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
        const auto selected = transcribe_model_device(model);
        if (!selected || (load.device && selected != load.device))
            throw std::runtime_error("Vulkan device selection failed");
        transcribe_device_info details;
        transcribe_device_info_init(&details);
        check(transcribe_device_get_info(selected, &details));
        if (!details.kind || std::string_view(details.kind) != "vulkan")
            throw std::runtime_error("Expected a Vulkan device");
        const char* label = details.description && *details.description ? details.description : details.name;
        if (label && *label) info += std::string(" / ") + label;
#endif
        unified = name == "unified-en-0.6b";
        if (drafts && !gpu && !file && kind == Family::Parakeet &&
            cfg.max_utterance_ms >= (unified ? 4000 : 2000)) {
            allowDraft = drafts;
            maxSamples = static_cast<size_t>(cfg.max_utterance_ms) * 16;
            startUtterance();
            info += " / live drafts + utterance finals";
        } else info += " / utterance finals";
    }
    void verifyBackend() const {
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
        // ggml reports an ordinal display name (e.g. Vulkan1). Verify the
        // selected device's stable backend kind, including after inference.
        const auto selected = transcribe_model_device(transcribe_get_model(session.get()));
        if (!selected) throw std::runtime_error("Vulkan device selection failed");
        transcribe_device_info details;
        transcribe_device_info_init(&details);
        check(transcribe_device_get_info(selected, &details));
        if (!details.kind || std::string_view(details.kind) != "vulkan")
            throw std::runtime_error(std::string("Requested vulkan but transcribe.cpp resolved to ") +
                (details.kind ? details.kind : "unknown"));
#else
        const auto* value = transcribe_model_backend(transcribe_get_model(session.get()));
        std::string actual = value ? value : "";
        std::transform(actual.begin(), actual.end(), actual.begin(),
            [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        if (actual != processor) throw std::runtime_error(std::string("Requested ") + processor +
            " but transcribe.cpp resolved to " + actual);
#endif
    }
    void decode(const std::vector<float>& audio, int64_t end, bool final) {
        if (pending.size() >= 64) throw std::runtime_error("Drain speech results after each push");
        transcribe_run_params options;
        transcribe_run_params_init(&options);
        options.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
        if (family == Family::CohereNano) options.language = language.c_str();
        check(transcribe_run(session.get(), audio.data(), static_cast<int>(audio.size()), &options));
        verifyBackend();
        if (transcribe_was_truncated(session.get())) throw std::runtime_error("Incomplete speech transcript");
        const auto* text = transcribe_full_text(session.get());
        if (!text) throw std::runtime_error("transcribe.cpp returned a null transcript");
        if (std::string_view(text).find_first_not_of(" \t\r\n") != std::string_view::npos) {
            pending.push_back({text, end, final});
            if (!final) visibleDraft = true;
        } else if (final && visibleDraft) {
            // A speculative word was retracted. Clear it, never promote it.
            pending.push_back({"", end, true});
        }
    }
    auto consumer() {
        return [this](const std::vector<float>& audio, int64_t end) {
            decode(audio, end, true);
            startUtterance();
        };
    }
    void maybeDraft(const float* audio, size_t count) {
        if (!allowDraft) return;
        cooldown -= std::min(cooldown, count);
        if (count < untilCheck) { untilCheck -= count; return; }
        untilCheck = 0;
        if (!*allowDraft || cooldown || !pending.empty() || attempts >= (unified ? 2u : 4u)) return;
        // A quiet tail is already on the way to a final. Avoid speculative
        // work during pauses or near a mandatory endpoint.
        const size_t recent = std::min<size_t>(count, 320);
        double energy = 0;
        for (size_t i = count - recent; i < count; ++i) energy += audio[i] * audio[i];
        if (energy <= threshold * threshold * recent) return;
        auto snapshot = *segmenter;
        snapshot.finish([&](const std::vector<float>& prefix, int64_t end) {
            if (prefix.size() < nextDraft) { untilCheck = nextDraft - prefix.size(); return; }
            if (prefix.size() + (unified ? 1600u : 600u) * 16 >= maxSamples) {
                untilCheck = maxSamples;
                return;
            }
            const auto start = std::chrono::steady_clock::now();
            decode(prefix, end, false);
            const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
                std::chrono::steady_clock::now() - start).count();
            ++attempts;
            // Throttle on slower CPUs. One expensive preview suppresses all
            // further speculation for 30 seconds of audio, across endpoints.
            if (elapsed >= (unified ? 500 : 400)) cooldown = 30 * 16000;
            untilCheck = (unified ? 3200u : 1000u + attempts * 600u) * 16;
            nextDraft = prefix.size() + untilCheck;
        });
    }
    void push(const float* audio, size_t count) {
        if (finished) throw std::logic_error("Speech input is already finished");
        if (!audio || !count || count > 16000 * 30 || !pcm::normalized(audio, count))
            throw std::invalid_argument("Expected finite normalized mono 16 kHz audio");
        if (segmenter) {
            segmenter->push(audio, count, consumer());
            maybeDraft(audio, count);
        } else {
            // Desktop files and pre-windowed input already have boundaries.
            if (count > 16000 * 30 - clip.size()) throw std::invalid_argument("Speech clip exceeds 30 seconds");
            clip.insert(clip.end(), audio, audio + count);
        }
    }
    void finish() {
        if (finished) throw std::logic_error("Speech input is already finished");
        finished = true;
        if (segmenter) segmenter->finish(consumer());
        else if (std::any_of(clip.begin(), clip.end(), [this](float x) { return std::abs(x) > threshold; }))
            decode(clip, static_cast<int64_t>(clip.size()), true);
    }
    void reset() {
        if (segmenter) segmenter->reset();
        clip.clear();
        pending.clear();
        current = {};
        startUtterance();
        cooldown = 0;
        finished = false;
    }
};

template<Family kind, bool file> int create(const HearthSpeechConfig* cfg, void** out) {
    return guarded([&] {
        if (!out) throw std::invalid_argument("Missing output handle");
        *out = nullptr;
        const bool* drafts = nullptr;
        if (kind == Family::Parakeet && !file && !gpu && cfg && cfg->size == sizeof(LiveConfig)) {
            drafts = reinterpret_cast<const LiveConfig*>(cfg)->allowDraft;
            if (!drafts) throw std::invalid_argument("Missing Parakeet draft control");
        } else requireConfig(cfg);
        *out = new Instance(kind, *cfg, file, drafts);
    });
}
void destroy(void* handle) { delete static_cast<Instance*>(handle); }
const char* execution(void* handle) { return static_cast<Instance*>(handle)->info.c_str(); }
int push(void* handle, const float* audio, size_t count) {
    return guarded([&] { static_cast<Instance*>(handle)->push(audio, count); });
}
int finish(void* handle) { return guarded([&] { static_cast<Instance*>(handle)->finish(); }); }
int reset(void* handle) { return guarded([&] { static_cast<Instance*>(handle)->reset(); }); }
int next(void* handle, HearthSpeechResult* out, int* available) {
    return guarded([&] {
        if (!out || !available) throw std::invalid_argument("Missing result destination");
        auto& state = *static_cast<Instance*>(handle);
        *available = !state.pending.empty();
        if (!*available) return;
        state.current = std::move(state.pending.front());
        state.pending.pop_front();
        *out = {sizeof(*out), state.current.text.c_str(), state.language.c_str(), state.current.final ? 1 : 0, state.current.end};
    });
}
template<Family kind, bool file> const HearthSpeechBackend* backend() {
    static const HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend),
        kind == Family::Parakeet ? "parakeet" : "cohere_v2", HEARTH_PARAKEET_REVISION,
        create<kind, file>, destroy, push, next, finish, reset, lastError, execution};
    return &api;
}
} // namespace
} // namespace stt::speech::parakeet

#ifdef _WIN32
#define PARAKEET_API extern "C" __declspec(dllexport)
#else
#define PARAKEET_API extern "C" __attribute__((visibility("default")))
#endif
using namespace stt::speech::parakeet;
PARAKEET_API const HearthSpeechBackend* hearth_speech_backend_v1() { return backend<Family::Parakeet, false>(); }
#ifndef __ANDROID__
PARAKEET_API const HearthSpeechBackend* hearth_parakeet_file_backend_v1() { return backend<Family::Parakeet, true>(); }
#endif
#ifdef _WIN32
PARAKEET_API const HearthSpeechBackend* hearth_cohere_v2_backend_v1() { return backend<Family::CohereNano, false>(); }
PARAKEET_API const HearthSpeechBackend* hearth_cohere_v2_file_backend_v1() { return backend<Family::CohereNano, true>(); }
#endif
#if defined(HEARTH_PARAKEET_VULKAN) && HEARTH_PARAKEET_VULKAN
PARAKEET_API int hearth_parakeet_vulkan_ready() {
    try { initialize(); return transcribe_backend_available(TRANSCRIBE_BACKEND_VULKAN) ? 1 : 0; }
    catch (...) { return 0; }
}
#endif
