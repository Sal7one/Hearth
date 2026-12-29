#include "../backends/backend_guard.h"
#include "../utterance_segmenter.h"
#include "../../common/pcm_validation.h"
#include "versions.h"
#include "tstt.h"
#include <array>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <string_view>

namespace stt::speech::tstt {
namespace {

struct Final {
    std::string text;
    int64_t end;
};

struct Instance {
    // A model owns its mutable work arena and worker pool. Do not share it across sessions.
    std::unique_ptr<tstt_model, decltype(&tstt_free)> model{nullptr, tstt_free};
    UtteranceSegmenter segmenter;
    std::string language, info;
    std::deque<Final> pending;
    Final current;
    // Room beyond the ABI limit to detect a clipped UTF-8 transcript, even if the
    // engine removed an incomplete multibyte character at the end of the buffer.
    std::array<char, 32768 + 8> buffer{};
    bool finished = false;

    explicit Instance(const HearthSpeechConfig& cfg)
        : segmenter(cfg.max_utterance_ms, cfg.silence_ms, cfg.silence_threshold_db),
          language(cfg.language ? cfg.language : "") {
        if (!cfg.acceleration || std::string_view(cfg.acceleration) != "cpu")
            throw std::invalid_argument("tstt requires CPU acceleration");
        if (!cfg.model || !*cfg.model || (cfg.encoder && *cfg.encoder) ||
            (cfg.conv_frontend && *cfg.conv_frontend) || (cfg.decoder && *cfg.decoder) ||
            (cfg.tokenizer && *cfg.tokenizer))
            throw std::invalid_argument("tstt requires one model file");
        if (cfg.num_threads < 1 || cfg.num_threads > 32)
            throw std::invalid_argument("tstt threads must be 1..32");
        if (language.size() != 2)
            throw std::invalid_argument("Select the spoken language for tstt");

        {
            // Upstream initializes process-wide FFT lookup tables during load
            // with an unsynchronized flag. Decoding uses read-only tables.
            static std::mutex loadLock;
            std::lock_guard<std::mutex> lock(loadLock);
            model.reset(tstt_load(cfg.model));
        }
        if (!model) throw std::runtime_error("tstt could not load the model");
        const char* details = tstt_info(model.get());
        const std::string_view architecture(details ? details : "");
        // In this pinned release set_language silently accepts any language on
        // the English Conformer models. Check the loaded family first.
        if (architecture.find("cohere_asr_v2 ") == 0) {
            if (tstt_set_language(model.get(), language.c_str()) != 0)
                throw std::invalid_argument("Unsupported Cohere Transcribe 2 language");
        } else if (architecture.find("conformer ") == 0 || architecture.find("fastconformer ") == 0) {
            if (language != "en") throw std::invalid_argument("Select English for this tstt model");
        } else {
            throw std::invalid_argument("Unsupported tstt model architecture");
        }
        if (tstt_set_threads(model.get(), cfg.num_threads) != cfg.num_threads)
            throw std::runtime_error("tstt could not start the requested CPU threads");
        info = "tstt / CPU / " + std::to_string(cfg.num_threads) + " threads / " + details;
    }

    auto consumer() {
        return [this](const std::vector<float>& audio, int64_t end) {
            if (pending.size() >= 64) throw std::runtime_error("Drain tstt results after each push");
            const int n = tstt_transcribe(model.get(), audio.data(), static_cast<int>(audio.size()),
                                          buffer.data(), buffer.size());
            if (n < 0) throw std::runtime_error("tstt transcription failed");
            if (n > 32768 || buffer[n] || std::strlen(buffer.data()) != static_cast<size_t>(n))
                throw std::runtime_error("Invalid or oversized tstt transcript");
            std::string_view text(buffer.data(), n);
            if (text.find_first_not_of(" \r\n\t") != std::string_view::npos)
                pending.push_back({std::string(text), end});
        };
    }
};

Instance& session(void* handle) {
    if (!handle) throw std::invalid_argument("Missing tstt session");
    return *static_cast<Instance*>(handle);
}

int create(const HearthSpeechConfig* cfg, void** out) {
    return guarded([&] {
        if (!out) throw std::invalid_argument("Missing tstt output handle");
        *out = nullptr;
        requireConfig(cfg);
        *out = new Instance(*cfg);
    });
}
void destroy(void* handle) { delete static_cast<Instance*>(handle); }
const char* execution(void* handle) { return handle ? session(handle).info.c_str() : ""; }

int push(void* handle, const float* data, size_t count) {
    return guarded([&] {
        auto& s = session(handle);
        if (s.finished) throw std::logic_error("Speech input is already finished");
        if (!data || !count || count > 16000 * 30 || !pcm::normalized(data, count))
            throw std::invalid_argument("Expected finite normalized mono 16 kHz audio");
        s.segmenter.push(data, count, s.consumer());
    });
}
int finish(void* handle) {
    return guarded([&] {
        auto& s = session(handle);
        if (s.finished) throw std::logic_error("Speech input is already finished");
        s.finished = true;
        s.segmenter.finish(s.consumer());
    });
}
int reset(void* handle) {
    return guarded([&] {
        auto& s = session(handle);
        s.segmenter.reset();
        s.pending.clear();
        s.current = {};
        s.finished = false;
    });
}
int next(void* handle, HearthSpeechResult* out, int* available) {
    return guarded([&] {
        if (!out || !available) throw std::invalid_argument("Missing result destination");
        auto& s = session(handle);
        *available = !s.pending.empty();
        if (!*available) return;
        s.current = std::move(s.pending.front());
        s.pending.pop_front();
        *out = {sizeof(*out), s.current.text.c_str(), s.language.c_str(), 1, s.current.end};
    });
}
} // namespace

const HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend),
    "tstt", HEARTH_TSTT_REVISION, create, destroy, push, next, finish, reset, lastError, execution};
} // namespace stt::speech::tstt

extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_speech_backend_v1() {
    return &stt::speech::tstt::api;
}
