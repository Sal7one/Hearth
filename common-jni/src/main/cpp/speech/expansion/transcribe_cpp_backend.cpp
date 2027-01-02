#include "../backends/backend_guard.h"
#include "../async_decode_queue.h"
#include "versions.h"
#include "speaker_turns.h"
#include "../utterance_segmenter.h"
#include "../../common/logging.h"
#include "transcribe.h"
#include "transcribe/voxtral_realtime.h"
#include <algorithm>
#include <array>
#include <atomic>
#include <cctype>
#include <deque>
#include <memory>
#include <mutex>
#include <string_view>

#ifndef HEARTH_TRANSCRIBE_ACCELERATION
#define HEARTH_TRANSCRIBE_ACCELERATION "cpu"
#endif

namespace stt::speech::expansion {
namespace {
thread_local std::string engineError;
void check(transcribe_status status) {
    if (status != TRANSCRIBE_OK) {
        const char* description = transcribe_status_string(status);
        throw std::runtime_error(std::string("transcribe.cpp: ") + (description ? description : "unknown status") +
            (engineError.empty() ? "" : ": " + engineError));
    }
}
// Upstream WARN messages can include model paths and untrusted metadata.
// Recognize only our guard's diagnostic and never forward the original string.
bool isVulkanAddressFallback(std::string_view message) {
    constexpr std::string_view prefix = "ggml_vulkan: Vulkan";
    constexpr std::string_view suffix =
        ": vkGetDeviceProcAddr(vkGetBufferDeviceAddress) is null, disabling buffer device address";
    if (message.substr(0, prefix.size()) != prefix) return false;
    message.remove_prefix(prefix.size());
    const auto digits = message.find_first_not_of("0123456789");
    return digits != 0 && digits != std::string_view::npos && message.substr(digits) == suffix;
}
void initialize() {
    static std::once_flag once;
    std::call_once(once, [] {
        // Install once before upstream creates models or worker threads. Storage
        // has thread lifetime; never point its global callback at an instance.
        transcribe_log_set([](transcribe_log_level level, const char* text, void*) {
            if (!text) return;
            if (level == TRANSCRIBE_LOG_LEVEL_ERROR) engineError.assign(text, std::min<size_t>(std::strlen(text), 4096));
            else if (level == TRANSCRIBE_LOG_LEVEL_WARN && isVulkanAddressFallback(text)) {
                LOG_W("Speech", "%s", "Vulkan entry point unavailable, disabling buffer device address");
            }
        }, nullptr);
        transcribe_backend_init_params params;
        transcribe_backend_init_params_init(&params);
        params.allowed_backends = TRANSCRIBE_BACKEND_MASK_CPU;
        if (std::string(HEARTH_TRANSCRIBE_ACCELERATION) == "vulkan") params.allowed_backends |= TRANSCRIBE_BACKEND_MASK_VULKAN;
        check(transcribe_init_backends_ex(&params));
    });
}
enum class Kind { Cohere, CohereV2, Fun, Voxtral };
struct Spec { const char *id, *arch, *variant, *label; };
Spec specification(Kind kind) {
    if (kind == Kind::Cohere) return {"cohere_asr", "cohere_asr", "cohere-transcribe-arabic-07-2026", "Cohere Arabic"};
    if (kind == Kind::CohereV2) return {"cohere_v2", "cohere_v2", "cohere-transcribe-2.0-nano", "Cohere Transcribe 2 Nano"};
    if (kind == Kind::Fun) return {"funasr_mlt_nano", "funasr_nano", "fun-asr-mlt-nano-2512", "Fun-ASR MLT Nano"};
    return {"voxtral_realtime", "voxtral_realtime", "voxtral-mini-4b-realtime-2602", "Voxtral Realtime"};
}
struct ModelDeleter { void operator()(transcribe_model* model) const { transcribe_model_free(model); } };
struct SessionDeleter { void operator()(transcribe_session* session) const { transcribe_session_free(session); } };
struct Recognizer {
    Kind kind;
    Spec spec;
    // Declaration order ensures session is freed before its borrowed model,
    // and the decode worker joins before the session/model it uses.
    std::unique_ptr<transcribe_model, ModelDeleter> model;
    std::unique_ptr<transcribe_session, SessionDeleter> session;
    std::unique_ptr<SpeakerTurns> speakers;
    UtteranceSegmenter segmenter;
    std::string language, execution;
    // Backs HearthSpeechBacklogStats::last_error until the next stats call.
    std::string lastErrorSnapshot;
    struct Text { std::string text, language; bool final; int64_t end; };
    // The decode worker publishes here; next() drains on the JNI caller thread.
    std::mutex readyMutex;
    std::atomic<uint64_t> generation{0};
    std::deque<Text> ready;
    Text current;
    // Voxtral's pinned partial path reprocesses accumulated audio. Endpoint
    // every bounded window, rather than retaining a recording-length buffer.
    AudioGate gate;
    std::array<float, 320> frame{};
    std::deque<float> preroll;
    size_t frameCount = 0, windowSamples = 0, quiet = 0;
    int64_t position = 0;
    size_t maximum, silence;
    bool active = false;
    // Declared last: its destructor joins the worker before the session above
    // is freed. Voxtral keeps its synchronous streaming lane (null decoder).
    std::unique_ptr<UtteranceDecodeQueue> decoder;
    static AudioGateConfig gateConfig(float db) {
        AudioGateConfig c; c.rmsThresholdDb = db; c.minActiveSamples = c.minSilenceSamples = 320;
        c.smoothingAlpha = c.attackAlpha = 1; c.zeroCrossingMax = 1; return c;
    }
    Recognizer(Kind selected, const HearthSpeechConfig& c, bool fileMode) : kind(selected), spec(specification(selected)),
        segmenter(c.max_utterance_ms, c.silence_ms, c.silence_threshold_db), language(c.language ? c.language : ""),
        gate(gateConfig(c.silence_threshold_db)), maximum(static_cast<size_t>(c.max_utterance_ms) * 16),
        silence(static_cast<size_t>(c.silence_ms) * 16) {
        requireConfig(&c);
        if (!c.model || !*c.model || !c.language || !c.acceleration || std::string(c.acceleration) != HEARTH_TRANSCRIBE_ACCELERATION)
            throw std::invalid_argument("transcribe.cpp model, language or acceleration mismatch");
        if (kind == Kind::Cohere && language != "ar" && language != "en")
            throw std::invalid_argument("Cohere Arabic requires ar or en; automatic language detection is unavailable");
        if (kind == Kind::CohereV2) {
            const std::string supported = " en fr de it es pt el nl pl zh ja ko vi ar ";
            if (language.size() != 2 || supported.find(" " + language + " ") == std::string::npos)
                throw std::invalid_argument("Unsupported Cohere Transcribe 2 source declaration. Select the spoken language.");
        }
        if (kind == Kind::Voxtral) {
            const std::string supported = " auto ar en fr es de ru zh ja it pt nl hi ko ";
            if (supported.find(" " + language + " ") == std::string::npos) throw std::invalid_argument("Unsupported Voxtral source declaration");
        }
        if (c.num_threads < 1 || c.num_threads > 8) throw std::invalid_argument("Speech thread budget must be 1..8");
        initialize();
        transcribe_model_load_params load; transcribe_model_load_params_init(&load);
        load.backend = std::string(c.acceleration) == "vulkan" ? TRANSCRIBE_BACKEND_VULKAN : TRANSCRIBE_BACKEND_CPU;
        transcribe_model* createdModel = nullptr;
        const auto loaded = transcribe_model_load_file(c.model, &load, &createdModel);
        model.reset(createdModel); check(loaded);
        if (!model) throw std::runtime_error("transcribe.cpp returned no model");
        const auto arch = transcribe_model_arch_string(model.get()), variant = transcribe_model_variant_string(model.get());
        if (kind == Kind::CohereV2 && variant && std::string(variant) == "cohere-transcribe-2.0" && !(c.encoder && *c.encoder)) {
            spec.variant = "cohere-transcribe-2.0";
            spec.label = "Cohere Transcribe 2";
        }
        if (!arch || spec.arch != std::string(arch) || !variant || spec.variant != std::string(variant))
            throw std::invalid_argument(std::string(spec.label) + " GGUF architecture/variant mismatch");
        transcribe_capabilities caps; transcribe_capabilities_init(&caps);
        check(transcribe_model_get_capabilities(model.get(), &caps));
        if (caps.native_sample_rate != 16000 || (kind == Kind::Voxtral && !caps.supports_streaming))
            throw std::invalid_argument("Speech GGUF capabilities do not match this adapter");
        transcribe_session_params params; transcribe_session_params_init(&params); params.n_threads = c.num_threads;
        transcribe_session* createdSession = nullptr;
        const auto opened = transcribe_session_init(model.get(), &params, &createdSession);
        session.reset(createdSession); check(opened);
        if (!session) throw std::runtime_error("transcribe.cpp returned no session");
        if (kind == Kind::CohereV2 && c.encoder && *c.encoder) {
            speakers = std::make_unique<SpeakerTurns>(c.encoder, load, c.num_threads, maximum, silence, c.acceleration, fileMode);
        }
        verifyBackend();
        if (kind != Kind::Voxtral) {
            // Utterance backends: capture only enqueues; this worker is the
            // sole caller of transcribe_run (sessions are not thread-safe).
            decoder = std::make_unique<UtteranceDecodeQueue>(kUtteranceBacklogSamples,
                [this](const DecodeJob& job) { decode(job); });
        }
    }
    void verifyBackend() {
        const char* backend = transcribe_model_backend(model.get());
        std::string resolved = backend ? backend : "";
        std::transform(resolved.begin(), resolved.end(), resolved.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        // ggml can append a decimal device index to Vulkan (for example, "Vulkan0").
        const std::string requested = HEARTH_TRANSCRIBE_ACCELERATION;
        const bool indexedVulkan = requested == "vulkan" && resolved.size() > requested.size() &&
            resolved.rfind(requested, 0) == 0 &&
            std::all_of(resolved.begin() + requested.size(), resolved.end(), [](char c) { return c >= '0' && c <= '9'; });
        if (resolved != requested && !indexedVulkan)
            throw std::runtime_error(std::string(spec.label) + " requested " + HEARTH_TRANSCRIBE_ACCELERATION +
                " but resolved to " + resolved + ". Select CPU explicitly to retry.");
        if (!execution.empty()) return;
        execution = std::string(spec.label) + (speakers ? " + Nemotron 3 Diarization" : "") + " · frontend: CPU · primary compute: " + resolved +
            (kind == Kind::Voxtral ? " · bounded windowed partials" : " · utterance finals");
    }
    transcribe_run_params runOptions() const {
        transcribe_run_params params; transcribe_run_params_init(&params);
        params.task = TRANSCRIBE_TASK_TRANSCRIBE; params.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
        // Voxtral cannot force a language. A known source is only the caller's
        // declaration for downstream MT when this port reports no detected language.
        params.language = kind == Kind::Voxtral || language == "auto" ? nullptr : language.c_str(); return params;
    }
    void publish(bool final, int64_t end, uint64_t tag, int speaker = 0) {
        if (transcribe_was_truncated(session.get())) throw std::runtime_error("transcribe.cpp output truncated; transcript is incomplete");
        verifyBackend();
        const char* text = transcribe_full_text(session.get()), *source = transcribe_detected_language(session.get());
        std::string value = text ? text : "";
        if (speaker > 0 && value.find_first_not_of(" \t\r\n") != std::string::npos)
            value = "[S" + std::to_string(speaker) + "] " + value;
        std::lock_guard<std::mutex> lock(readyMutex);
        if (tag != generation.load()) return; // reset superseded this timeline
        if (ready.size() >= 64) throw std::runtime_error("Speech result queue full; drain after every push");
        ready.push_back({std::move(value), source && *source ? source : language == "auto" ? "" : language, final, end});
    }
    // Decode-worker thread only for utterance backends.
    void decode(const DecodeJob& job) {
        const auto options = runOptions(); check(transcribe_run(session.get(), job.audio.data(), static_cast<int>(job.audio.size()), &options));
        publish(true, job.end, job.generation, job.speaker);
    }
    auto consumer() {
        return [this](const std::vector<float>& audio, int64_t end) { decoder->submit(audio, end, generation.load()); };
    }
    int backlogStats(HearthSpeechBacklogStats* out) {
        // Voxtral's streaming lane reports no asynchronous backlog.
        if (!decoder) return 1;
        const auto stats = decoder->stats();
        lastErrorSnapshot = stats.last_error;
        out->pending_samples = stats.pending_samples;
        out->dropped_samples = stats.dropped_samples;
        out->decoded_samples = stats.decoded_samples;
        out->inference_nanos = stats.inference_nanos;
        out->decode_failures = stats.decode_failures;
        out->last_error = lastErrorSnapshot.c_str();
        return 0;
    }
    void begin() {
        transcribe_stream_reset(session.get());
        const auto options = runOptions();
        transcribe_stream_params params; transcribe_stream_params_init(&params);
        transcribe_voxtral_realtime_stream_ext ext; transcribe_voxtral_realtime_stream_ext_init(&ext);
        ext.num_delay_tokens = 6; ext.min_decode_interval_ms = 500;
        if (!transcribe_model_accepts_ext_kind(model.get(), TRANSCRIBE_EXT_SLOT_STREAM, ext.ext.kind))
            throw std::invalid_argument("Voxtral GGUF does not accept the required streaming extension");
        params.family = &ext.ext; check(transcribe_stream_begin(session.get(), &options, &params));
        active = true; windowSamples = quiet = 0;
    }
    void feed(const float* audio, size_t count) {
        transcribe_stream_update update; transcribe_stream_update_init(&update);
        check(transcribe_stream_feed(session.get(), audio, static_cast<int>(count), &update));
        windowSamples += count;
        if (update.result_changed) publish(false, position, generation.load());
    }
    void endpoint() {
        if (!active) return;
        transcribe_stream_update update; transcribe_stream_update_init(&update);
        check(transcribe_stream_finalize(session.get(), &update)); publish(true, position, generation.load());
        transcribe_stream_reset(session.get()); active = false; windowSamples = quiet = 0; preroll.clear();
    }
    void consumeFrame(const float* audio, size_t count) {
        position += static_cast<int64_t>(count);
        const bool speech = gate.analyzeFloat(audio, count).isActive;
        if (!active && speech) {
            begin();
            if (!preroll.empty()) { std::vector<float> prior(preroll.begin(), preroll.end()); feed(prior.data(), prior.size()); preroll.clear(); }
        }
        if (active) {
            feed(audio, count); quiet = speech ? 0 : quiet + count;
            if (windowSamples >= maximum || quiet >= silence) endpoint();
        } else {
            preroll.insert(preroll.end(), audio, audio + count);
            while (preroll.size() > 3200) preroll.pop_front();
        }
    }
    auto speakerConsumer() {
        return [this](const std::vector<float>& audio, int64_t end, int speaker) {
            decoder->submit(audio, end, generation.load(), speaker);
        };
    }
    void push(const float* audio, size_t count) {
        if (speakers) { speakers->push(audio, count, speakerConsumer()); return; }
        if (kind != Kind::Voxtral) { segmenter.push(audio, count, consumer()); return; }
        while (count) {
            const size_t take = std::min(count, frame.size() - frameCount);
            std::copy_n(audio, take, frame.data() + frameCount);
            frameCount += take; audio += take; count -= take;
            if (frameCount == frame.size()) { consumeFrame(frame.data(), frameCount); frameCount = 0; }
        }
    }
    void finish() {
        if (speakers) {
            speakers->finish(speakerConsumer());
            // Flush every queued utterance before the host reads the tail.
            decoder->finishAndWait();
            return;
        }
        if (kind != Kind::Voxtral) {
            segmenter.finish(consumer());
            // Flush every queued utterance before the host reads the tail.
            decoder->finishAndWait();
            return;
        }
        if (frameCount) { consumeFrame(frame.data(), frameCount); frameCount = 0; }
        endpoint(); preroll.clear();
    }
    void reset() {
        ++generation;
        {
            std::lock_guard<std::mutex> lock(readyMutex);
            ready.clear(); current = {};
        }
        // The model session may only be touched once the worker is idle.
        if (decoder) { decoder->discardAndWait(); decoder->reopen(); }
        if (speakers) speakers->reset();
        verifyBackend();
        segmenter.reset(); transcribe_stream_reset(session.get()); gate.reset();
        frameCount = windowSamples = quiet = 0; position = 0; active = false; preroll.clear();
    }
};
template<Kind K, bool FileMode = false> int create(const HearthSpeechConfig* c, void** out) { return guarded([&] {
    if (!out) throw std::invalid_argument("Missing output handle");
    *out = nullptr;
    requireConfig(c); engineError.clear(); *out = new Recognizer(K, *c, FileMode);
}); }
void destroy(void* p) { delete static_cast<Recognizer*>(p); }
int push(void* p, const float* a, size_t n) { return guarded([&] { engineError.clear(); static_cast<Recognizer*>(p)->push(a, n); }); }
int next(void* p, HearthSpeechResult* r, int* available) { return guarded([&] {
    auto& t = *static_cast<Recognizer*>(p);
    std::lock_guard<std::mutex> lock(t.readyMutex);
    *available = !t.ready.empty(); if (!*available) return;
    t.current = std::move(t.ready.front()); t.ready.pop_front();
    *r = {sizeof(*r), t.current.text.c_str(), t.current.language.c_str(), t.current.final ? 1 : 0, t.current.end};
}); }
int finish(void* p) { return guarded([&] { engineError.clear(); static_cast<Recognizer*>(p)->finish(); }); }
int reset(void* p) { return guarded([&] { engineError.clear(); static_cast<Recognizer*>(p)->reset(); }); }
int backlogStats(void* p, HearthSpeechBacklogStats* out) {
    if (!p || !out || out->size != sizeof(*out)) return 1;
    try { return static_cast<Recognizer*>(p)->backlogStats(out); }
    catch (...) { return 1; }
}
const char* execution(void* p) { return static_cast<Recognizer*>(p)->execution.c_str(); }
const HearthSpeechBackend cohere{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "cohere_asr", HEARTH_TRANSCRIBE_CPP_REVISION,
    create<Kind::Cohere>, destroy, push, next, finish, reset, lastError, execution};
const HearthSpeechBackend cohereV2{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "cohere_v2", HEARTH_TRANSCRIBE_CPP_REVISION,
    create<Kind::CohereV2>, destroy, push, next, finish, reset, lastError, execution};
#ifndef __ANDROID__
// The desktop file reader can safely pause while a large diarization batch drains.
const HearthSpeechBackend cohereV2File{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "cohere_v2", HEARTH_TRANSCRIBE_CPP_REVISION,
    create<Kind::CohereV2, true>, destroy, push, next, finish, reset, lastError, execution};
#endif
const HearthSpeechBackend funasr{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "funasr_mlt_nano", HEARTH_TRANSCRIBE_CPP_REVISION,
    create<Kind::Fun>, destroy, push, next, finish, reset, lastError, execution};
const HearthSpeechBackend voxtral{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "voxtral_realtime", HEARTH_TRANSCRIBE_CPP_REVISION,
    create<Kind::Voxtral>, destroy, push, next, finish, reset, lastError, execution};
}
}
extern "C" __attribute__((visibility("default"))) int hearth_speech_backlog_stats_v1(void* p, HearthSpeechBacklogStats* out) {
    return stt::speech::expansion::backlogStats(p, out);
}
extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_cohere_backend_v1() { return &stt::speech::expansion::cohere; }
extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_cohere_v2_backend_v1() { return &stt::speech::expansion::cohereV2; }
extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_funasr_backend_v1() { return &stt::speech::expansion::funasr; }
extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_voxtral_backend_v1() { return &stt::speech::expansion::voxtral; }
#ifndef __ANDROID__
extern "C" __attribute__((visibility("default"))) const HearthSpeechBackend* hearth_cohere_v2_file_backend_v1() { return &stt::speech::expansion::cohereV2File; }
#endif
