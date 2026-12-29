// Benchmark-only Hearth ABI adapter, isolated from production backend selection.
#include "recognizer.h"
#include "speech/backends/backend_guard.h"
#include "speech/utterance_segmenter.h"
#include "common/pcm_validation.h"
#include <deque>

namespace {
using namespace stt::speech;

#if defined(__aarch64__)
constexpr auto processor = DOTPROD ? " / CPU dotprod FP16" : " / CPU ARM64";
#else
constexpr auto processor = " / CPU";
#endif

struct Session {
    UtteranceSegmenter segmenter;
    gigacanary::Recognizer decoder;
    std::string info;
    struct Final { std::string text; int64_t end; };
    std::deque<Final> pending;
    Final current;
    bool finished = false;

    explicit Session(const HearthSpeechConfig& cfg) :
        segmenter(cfg.max_utterance_ms, cfg.silence_ms, cfg.silence_threshold_db),
        decoder(cfg.model, cfg.language, cfg.num_threads),
        info(decoder.variant + processor +
             " / " + std::to_string(cfg.num_threads) + " threads / utterance finals") {}

    auto consumer() {
        return [this](const std::vector<float>& audio, int64_t end) {
            if (pending.size() >= 64) throw std::runtime_error("Drain results after each push");
            auto text = decoder.decode(audio);
            if (text.find_first_not_of(" \t\r\n") != std::string::npos)
                pending.push_back({std::move(text), end});
        };
    }
};

Session& state(void* handle) {
    if (!handle) throw std::invalid_argument("Missing session");
    return *static_cast<Session*>(handle);
}
int create(const HearthSpeechConfig* cfg, void** out) {
    return guarded([&] {
        if (!out) throw std::invalid_argument("Missing output handle");
        *out = nullptr;
        requireConfig(cfg);
        if (!cfg->acceleration || std::string_view(cfg->acceleration) != "cpu")
            throw std::invalid_argument("GigaAM and Canary require CPU");
        if (cfg->encoder && *cfg->encoder)
            throw std::invalid_argument("This backend does not label speakers");
        *out = new Session(*cfg);
    });
}
void destroy(void* handle) { delete static_cast<Session*>(handle); }
const char* execution(void* handle) {
    return handle ? static_cast<Session*>(handle)->info.c_str() : nullptr;
}
int push(void* handle, const float* audio, size_t count) {
    return guarded([&] {
        auto& s = state(handle);
        if (s.finished) throw std::logic_error("Input already finished");
        if (!audio || !count || count > 16000 * 30 || !stt::pcm::normalized(audio, count))
            throw std::invalid_argument("Expected normalized mono 16 kHz audio");
        // A failed consumer can leave an interrupted segment. Require reset
        // before accepting further samples or attempting to flush that state.
        s.finished = true;
        s.segmenter.push(audio, count, s.consumer());
        s.finished = false;
    });
}
int finish(void* handle) {
    return guarded([&] {
        auto& s = state(handle);
        if (s.finished) throw std::logic_error("Input already finished");
        s.finished = true;
        s.segmenter.finish(s.consumer());
    });
}
int reset(void* handle) {
    return guarded([&] {
        auto& s = state(handle);
        s.segmenter.reset();
        s.pending.clear();
        s.current = {};
        s.finished = false;
    });
}
int next(void* handle, HearthSpeechResult* out, int* available) {
    return guarded([&] {
        auto& s = state(handle);
        if (!out || !available) throw std::invalid_argument("Missing result destination");
        *available = s.pending.empty() ? 0 : 1;
        if (!*available) return;
        s.current = std::move(s.pending.front());
        s.pending.pop_front();
        *out = {sizeof(*out), s.current.text.c_str(), s.decoder.language.c_str(), 1, s.current.end};
    });
}
} // namespace

#if defined(_WIN32)
#define GIGA_API extern "C" __declspec(dllexport)
#else
#define GIGA_API extern "C" __attribute__((visibility("default")))
#endif
GIGA_API const HearthSpeechBackend* hearth_speech_backend_v1() {
    static const HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend),
        "gigacanary", TCPP_PIN, create, destroy, push, next, finish, reset, lastError, execution};
    return &api;
}
