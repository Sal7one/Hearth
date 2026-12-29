// Only upstream transcribe.cpp calls are mocked. The plugin ABI, model
// validation, utterance segmentation and SpeechNativeSession are production.
#include "../parakeet/parakeet_backend.cpp"
#include "../backend_registry.h"
#include "../speech_session.h"
#include <cassert>
#include <iostream>

struct transcribe_model {};
struct transcribe_session { transcribe_model weights; };
struct transcribe_device { bool discrete; };

namespace stub {
const char* arch = "parakeet";
const char* variant = "tdt_ctc-110m";
const char* resolved = HEARTH_PARAKEET_VULKAN ? "Vulkan1" : "CPU";
const char* declared = HEARTH_PARAKEET_VULKAN ? "vulkan" : "cpu";
const char* text = "Hello";
bool loadError = false, runError = false, truncated = false;
int instances = 0, calls = 0, rate = 16000;
std::vector<int> runLengths;
std::string language;
transcribe_device integrated{false}, discrete{true};
transcribe_device_t selected = nullptr;
bool failDiscrete = false;
}

extern "C" {
void transcribe_log_set(transcribe_log_callback, void*) {}
const char* transcribe_status_string(int) { return "fixture failure"; }
void transcribe_backend_init_params_init(transcribe_backend_init_params* p) { *p = {}; }
transcribe_status transcribe_init_backends_ex(const transcribe_backend_init_params* p) {
    assert(bool(p->allowed_backends & TRANSCRIBE_BACKEND_MASK_VULKAN) == bool(HEARTH_PARAKEET_VULKAN));
    return TRANSCRIBE_OK;
}
bool transcribe_backend_available(transcribe_backend_request request) { return request == TRANSCRIBE_BACKEND_VULKAN; }
int transcribe_device_count() { return 2; }
transcribe_device_t transcribe_device_get(int i) { return i == 0 ? &stub::integrated : &stub::discrete; }
void transcribe_device_info_init(transcribe_device_info* p) { *p = {}; }
transcribe_status transcribe_device_get_info(transcribe_device_t device, transcribe_device_info* p) {
    p->kind = std::string_view(stub::resolved) == "wrong" ? "cpu" : "vulkan";
    p->description = device->discrete ? "discrete graphics" : "integrated graphics";
    p->device_type = device->discrete ? TRANSCRIBE_DEVICE_TYPE_GPU : TRANSCRIBE_DEVICE_TYPE_IGPU;
    return TRANSCRIBE_OK;
}
transcribe_device_t transcribe_model_device(const transcribe_model*) { return stub::selected; }
void transcribe_model_load_params_init(transcribe_model_load_params* p) { *p = {}; }
void transcribe_session_params_init(transcribe_session_params* p) { *p = {}; }
transcribe_status transcribe_open(const char*, const transcribe_model_load_params* p,
                                  const transcribe_session_params* opts, transcribe_session** out) {
    assert(p->backend == (HEARTH_PARAKEET_VULKAN ? TRANSCRIBE_BACKEND_VULKAN : TRANSCRIBE_BACKEND_CPU));
    assert(opts->n_threads == 4);
    if (p->device && stub::failDiscrete) return TRANSCRIBE_ERR_BACKEND;
    stub::selected = p->device ? p->device : &stub::integrated;
    if (stub::loadError) return TRANSCRIBE_ERR_BACKEND;
    *out = new transcribe_session;
    ++stub::instances;
    return TRANSCRIBE_OK;
}
void transcribe_session_free(transcribe_session* p) { if (p) { --stub::instances; delete p; } }
const transcribe_model* transcribe_get_model(const transcribe_session* p) { return &p->weights; }
const char* transcribe_model_arch_string(const transcribe_model*) { return stub::arch; }
const char* transcribe_model_variant_string(const transcribe_model*) { return stub::variant; }
const char* transcribe_model_backend(const transcribe_model*) { return stub::resolved; }
void transcribe_capabilities_init(transcribe_capabilities* p) { *p = {}; }
transcribe_status transcribe_model_get_capabilities(const transcribe_model*, transcribe_capabilities* p) {
    p->native_sample_rate = stub::rate;
    return TRANSCRIBE_OK;
}
void transcribe_run_params_init(transcribe_run_params* p) { *p = {}; }
transcribe_status transcribe_run(transcribe_session*, const float*, int n, const transcribe_run_params* p) {
    assert(n > 0 && n <= 480000);
    stub::language = p->language ? p->language : "";
    ++stub::calls;
    stub::runLengths.push_back(n);
    return stub::runError ? TRANSCRIBE_ERR_BACKEND : TRANSCRIBE_OK;
}
bool transcribe_was_truncated(const transcribe_session*) { return stub::truncated; }
const char* transcribe_full_text(const transcribe_session*) { return stub::text; }
}

template<class F> void expectError(F action, const char* message) {
    try { action(); assert(false); }
    catch (const std::exception& e) { assert(std::string(e.what()).find(message) != std::string::npos); }
}

int main() {
    using namespace stt::speech;
    using namespace stub;
    const auto& api = *hearth_speech_backend_v1();
    assert(backendSpec("parakeet", "cpu").accepts(&api));
#if HEARTH_PARAKEET_VULKAN
    assert(hearth_parakeet_vulkan_ready() == 1);
#endif
    HearthSpeechConfig cfg{sizeof(cfg), "english.gguf", "", "", "", "", "en", 4, 0, 1000, 200, -45, declared, ""};
    auto openSession = [&] { SpeechNativeSession session(api, cfg); };
    cfg.language = "es"; expectError(openSession, "requires English"); cfg.language = "en";
    cfg.acceleration = "opencl"; expectError(openSession, "acceleration"); cfg.acceleration = declared;
    loadError = true; expectError(openSession, "fixture failure"); loadError = false;
    variant = "other"; expectError(openSession, "variant mismatch"); variant = "tdt_ctc-110m";
    rate = 8000; expectError(openSession, "sample rate"); rate = 16000;
    const auto previousBackend = resolved;
    resolved = "wrong"; expectError(openSession, "resolved to"); resolved = previousBackend;
    assert(instances == 0);
#if HEARTH_PARAKEET_VULKAN
    {
        failDiscrete = true;
        SpeechNativeSession fallback(api, cfg);
        assert(fallback.executionInfo().find("integrated graphics") != std::string::npos);
        failDiscrete = false;
    }
#endif
    const std::vector<float> quiet(16000), speech(16000, 0.2f);
    {
        SpeechNativeSession s(api, cfg);
        assert(s.executionInfo().find("110M") != std::string::npos);
#if HEARTH_PARAKEET_VULKAN
        assert(s.executionInfo().find("discrete graphics") != std::string::npos);
#endif
        s.push(quiet.data(), quiet.size(), 0);
        s.finish();
        assert(calls == 0);
        s.reset();
        s.push(speech.data(), 3200, 0);
        auto final = s.push(quiet.data(), 3200, 3200);
        assert(final.find("\"audioEndSamples\":6400") != std::string::npos);
        assert(final.find("\"text\":\"Hello\"") != std::string::npos && language.empty());
        assert(s.finish().find("Hello") == std::string::npos && calls == 1);
        s.reset();
        assert(s.push(speech.data(), speech.size(), 0).find("Hello") != std::string::npos);
        assert(s.finish().find("Hello") == std::string::npos && calls == 2);
        s.reset();
        s.push(speech.data(), 640, 0);
        s.reset();
        s.finish();
        assert(calls == 2);
        s.reset();
        runError = true;
        expectError([&] { s.push(speech.data(), speech.size(), 0); }, "fixture failure");
        runError = false;
        expectError([&] { s.finish(); }, "fixture failure");
        s.reset();
        truncated = true;
        expectError([&] { s.push(speech.data(), speech.size(), 0); }, "Incomplete");
        truncated = false;
        s.reset();
        s.push(speech.data(), 3201, 0);
        assert(s.finish().find("Hello") != std::string::npos);
    }
#if !HEARTH_PARAKEET_VULKAN
    {
        // No proposal changes the audio used for a final. Neither benchmarks
        // nor manual 1.2 s windows opt into extra decoder work.
        auto live = cfg;
        live.max_utterance_ms = 6000;
        live.silence_ms = 600;
        SpeechNativeSession standard(api, live);
        runLengths.clear();
        for (int i = 0; i < 6; ++i) standard.push(speech.data(), 16000, i * 16000);
        assert((runLengths == std::vector<int>{96000}));
        SpeechNativeSession eager(api, cfg, false, true);
        assert(eager.executionInfo().find("drafts") == std::string::npos);
        SpeechNativeSession s(api, live, false, true);
        assert(s.executionInfo().find("live drafts") != std::string::npos);
        runLengths.clear();
        s.push(speech.data(), 16000, 0);
        assert(runLengths.empty());
        auto draft = s.push(speech.data(), 3200, 16000);
        assert(draft.find("\"final\":false") != std::string::npos);
        assert(draft.find("\"utteranceId\":1") != std::string::npos);
        assert(draft.find("\"audioEndSamples\":19200") != std::string::npos);
        // Matching hypotheses are conflated, full finals stay lossless.
        for (int i = 6; i < 29; ++i)
            assert(s.push(speech.data(), 3200, i * 3200).find("Hello") == std::string::npos);
        text = "Hello world";
        auto confirmed = s.push(speech.data(), 3200, 29 * 3200);
        assert(confirmed.find("\"text\":\"Hello world\"") != std::string::npos);
        assert(confirmed.find("\"final\":true") != std::string::npos);
        assert(confirmed.find("\"utteranceId\":1") != std::string::npos);
        assert(confirmed.find("\"audioEndSamples\":96000") != std::string::npos);
        assert((runLengths == std::vector<int>{19200, 44800, 80000, 96000}));
        assert(s.finish().find("Hello") == std::string::npos);

        s.reset();
        runLengths.clear();
        for (int i = 0; i < 6; ++i) s.push(quiet.data(), 16000, i * 16000);
        assert(runLengths.empty());
        s.reset();
        s.push(speech.data(), 16000, 0);
        s.push(quiet.data(), 3200, 16000);
        assert(runLengths.empty());  // no preview as the speaker pauses
        assert(s.push(quiet.data(), 6400, 19200).find("\"final\":true") != std::string::npos);
        assert((runLengths == std::vector<int>{19200}));

        // A full queue suppresses speculation without discarding a PCM sample.
        s.reset();
        runLengths.clear();
        std::vector<uint8_t> pcm16(32000, 12);
        s.pushPcm16(pcm16.data(), 16000, 0);
        s.pushPcm16(pcm16.data(), 3200, 16000, false);
        assert(runLengths.empty());
        assert(s.pushPcm16(pcm16.data(), 320, 19200).find("\"final\":false") != std::string::npos);
        text = " ";
        auto retract = s.finish();
        assert(retract.find("\"text\":\"\"") != std::string::npos);
        assert(retract.find("\"final\":true") != std::string::npos);
        assert((runLengths == std::vector<int>{19520, 19520}));
        text = "Hello";
        s.reset();
        s.push(speech.data(), 16000, 0);
        s.push(speech.data(), 3200, 16000);
        s.reset();
        assert(s.finish().find("Hello") == std::string::npos);
    }
    {
        variant = "unified-en-0.6b";
        auto live = cfg;
        live.max_utterance_ms = 8000;
        SpeechNativeSession s(api, live, false, true);
        runLengths.clear();
        s.push(speech.data(), 16000, 0);
        assert(runLengths.empty());
        assert(s.push(speech.data(), 16000, 16000).find("\"final\":false") != std::string::npos);
        for (int i = 2; i < 8; ++i) s.push(speech.data(), 16000, i * 16000);
        assert((runLengths == std::vector<int>{32000, 96000, 128000}));
    }
#endif
    {
        variant = "unified-en-0.6b";
        SpeechNativeSession file(*hearth_parakeet_file_backend_v1(), cfg);
        assert(file.executionInfo().find("Unified") != std::string::npos);
        int before = calls;
        file.push(quiet.data(), 16000, 0);
        file.finish();
        assert(calls == before);
        file.reset();
        for (int i = 0; i < 30; ++i) file.push(speech.data(), 16000, i * 16000);
        assert(calls == before);
        assert(file.finish().find("\"audioEndSamples\":480000") != std::string::npos && calls == before + 1);
        file.reset();
        for (int i = 0; i < 30; ++i) file.push(speech.data(), 16000, i * 16000);
        expectError([&] { file.push(speech.data(), 1, 480000); }, "30 seconds");
    }
    {
        const auto& nano = *parakeet::backend<parakeet::Family::CohereNano, true>();
        arch = "cohere_v2"; variant = "cohere-transcribe-2.0-nano";
        cfg.language = "es"; cfg.encoder = "speakers.gguf";
        expectError([&] { SpeechNativeSession s(nano, cfg); }, "speaker labeling");
        cfg.encoder = "";
        SpeechNativeSession s(nano, cfg);
        s.push(speech.data(), 4000, 0);
        assert(s.finish().find("\"language\":\"es\"") != std::string::npos && language == "es");
    }
    assert(instances == 0);
    std::cout << "parakeet_backend_test (" << declared << ") PASS\n";
}
