#include "../speech_session.h"
#include "../backend_registry.h"
#include "../qwen_language.h"
#include "../endpoint_budget.h"
#include "../source_language.h"
#include "../utterance_segmenter.h"
#include <cassert>
#include <cstring>
#include <fcntl.h>
#include <iostream>
#include <limits>
#include <unistd.h>

using namespace stt::speech;
namespace {
int checks = 0, destroyed = 0;
void check(bool ok) { ++checks; if (!ok) std::cerr << "Failed check " << checks << "\n"; assert(ok); }
template<class F> void fails(F f, const std::string& substring) {
    try { f(); check(false); } catch (const std::exception& e) { check(std::string(e.what()).find(substring) != std::string::npos); }
}
struct Fake { int pending = 0; int64_t offset = 0; bool fail = false; };
int create(const HearthSpeechConfig*, void** out) { *out = new Fake; return 0; }
void destroy(void* p) { ++destroyed; delete static_cast<Fake*>(p); }
int push(void* p, const float*, size_t n) { auto& f = *static_cast<Fake*>(p); f.offset += n; f.pending = 2; return 0; }
int next(void* p, HearthSpeechResult* out, int* available) {
    auto& f = *static_cast<Fake*>(p); *available = f.pending > 0;
    if (*available) { --f.pending; *out = {sizeof(*out), "重复 مرحبا", "zh-CN", f.pending == 0, f.offset}; }
    return 0;
}
int finish(void* p) { static_cast<Fake*>(p)->pending = 1; return 0; }
int reset(void* p) { *static_cast<Fake*>(p) = {}; return 0; }
const char* error() { return "原因: invalid graph 🧪"; }
HearthSpeechBackend api{HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "fake", "test", create, destroy, push, next, finish, reset, error,
    [](void*) { return "CPU · fixture"; }};
using Segment = std::pair<std::vector<float>, int64_t>;
std::vector<Segment> segmented(const std::vector<float>& audio, size_t chunk) {
    UtteranceSegmenter s(1000, 200, -45);
    std::vector<Segment> out;
    auto emit = [&](const std::vector<float>& a, int64_t e) { out.emplace_back(a, e); };
    for (size_t i = 0; i < audio.size(); i += chunk) s.push(audio.data() + i, std::min(chunk, audio.size() - i), emit);
    s.finish(emit); s.finish(emit); return out;
}
}
int main() {
    for (const auto& spec : speechBackends) {
        check(&backendSpec(spec.id, "cpu") == &spec);
        check(spec.speakerLabelLimit == (std::string(spec.id) == "cohere_v2" ? 8 : 0));
        check(spec.supports("opencl") == (std::string(spec.id) == "transcribepsy"));
        check(!spec.supports("../../plugin"));
        auto candidate = api;
        candidate.id = spec.id;
        candidate.revision = spec.revision;
        check(spec.accepts(&candidate));
        check(!spec.accepts(nullptr));
        candidate.id = "other";
        check(!spec.accepts(&candidate));
        candidate.id = spec.id;
        candidate.revision = "wrong revision";
        check(!spec.accepts(&candidate));
        candidate.revision = spec.revision;
        candidate.execution_info = nullptr;
        check(!spec.accepts(&candidate));
        candidate.execution_info = api.execution_info;
        candidate.abi_version++;
        check(!spec.accepts(&candidate));
    }
    check(backendSpec("cohere_v2", "vulkan").speakerLabelLimit == 8);
    const auto& tsttBackend = backendSpec("tstt", "cpu");
    check(!tsttBackend.hasDotProductBuild());
    check(std::string(tsttBackend.library) == "libhearth_tstt");
    check(std::string(tsttBackend.revision) == HEARTH_TSTT_REVISION);
    fails([] { backendSpec("tstt", "vulkan"); }, "Unsupported speech backend acceleration");
    const std::string tstt = R"({"backend":"tstt","model":"cohere_nano.q8.tstt","frontend":"","encoder":"","decoder":"","tokenizer":"","language":"es","numThreads":4,"rightContext":3,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    SpeechConfig tsttConfig(tstt);
    check(std::string(tsttConfig.value.model) == "cohere_nano.q8.tstt");
    check(std::string(tsttConfig.value.language) == "es" && tsttConfig.value.num_threads == 4);
    for (const char* invalid : {"", "auto", "ru", "es-ES"}) {
        auto bad = tstt;
        bad.replace(bad.find("\"es\"") + 1, 2, invalid);
        fails([&] { SpeechConfig c(bad); }, "Unsupported tstt source");
    }
    for (const char* invalid : {"", "sound.gguf"}) {
        auto bad = tstt;
        bad.replace(bad.find("cohere_nano.q8.tstt"), std::strlen("cohere_nano.q8.tstt"), invalid);
        fails([&] { SpeechConfig c(bad); }, "one .tstt model");
    }
    auto extraTsttRole = tstt;
    extraTsttRole.insert(extraTsttRole.find("\"\"") + 1, "other.tstt");
    fails([&] { SpeechConfig c(extraTsttRole); }, "one .tstt model");
    {
        auto candidate = api;
        candidate.id = "tstt";
        auto cfg = tsttConfig.value;
        auto open = [&] { SpeechNativeSession s(candidate, cfg); };
        cfg.model = "unregistered.tstt";
        fails(open, "Unknown tstt");
        char scratch[] = "/tmp/hearth-tstt-XXXXXX";
        check(::mkdtemp(scratch) != nullptr);
        const auto file = std::string(scratch) + "/tiny.q8.tstt";
        cfg.model = file.c_str();
        fails(open, "Unsupported language");
        cfg.language = "en";
        fails(open, "wrong size");
        // A correct name and byte count cannot authorize untrusted contents.
        int fd = ::open(file.c_str(), O_CREAT | O_EXCL | O_WRONLY, 0600);
        check(fd >= 0 && ::ftruncate(fd, 13939686) == 0 && ::close(fd) == 0);
        fails(open, "SHA-256");
        check(::unlink(file.c_str()) == 0 && ::rmdir(scratch) == 0);
    }
    check(!backendSpec("parakeet", "cpu").hasDotProductBuild());
    fails([] { backendSpec("parakeet", "vulkan"); }, "Unsupported speech backend acceleration");
    const std::string parakeet = R"({"backend":"parakeet","model":"parakeet.gguf","frontend":"","encoder":"","decoder":"","tokenizer":"","language":"en","numThreads":4,"rightContext":3,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    SpeechConfig parakeetConfig(parakeet);
    check(std::string(parakeetConfig.value.model) == "parakeet.gguf");
    check(!parakeetConfig.allowI8mm);
    check(!parakeetConfig.parakeetDrafts);
    const auto withDrafts = parakeet.substr(0, parakeet.size() - 1) + R"(,"parakeetDrafts":)";
    check(SpeechConfig(withDrafts + "true}").parakeetDrafts);
    fails([&] { SpeechConfig c(withDrafts + "1}"); }, "parakeetDrafts");
    auto otherEngine = withDrafts + "true}";
    otherEngine.replace(otherEngine.find("parakeet"), 8, "moonshine");
    fails([&] { SpeechConfig c(otherEngine); }, "parakeetDrafts");
    const auto withI8mm = parakeet.substr(0, parakeet.size() - 1) + R"(,"allowI8mm":)";
    check(!SpeechConfig(withI8mm + "false}").allowI8mm);
    check(SpeechConfig(withI8mm + "true}").allowI8mm);
    fails([&] { SpeechConfig c(withI8mm + "1}"); }, "allowI8mm");
    for (const char* invalid : {"", "auto", "es"}) {
        auto bad = parakeet;
        bad.replace(bad.find("\"en\"") + 1, 2, invalid);
        fails([&] { SpeechConfig c(bad); }, "requires English");
    }
    auto missingParakeet = parakeet;
    missingParakeet.erase(missingParakeet.find("parakeet.gguf"), 13);
    fails([&] { SpeechConfig c(missingParakeet); }, "GGUF model");
    check(!backendSpec("tinyasr", "cpu").hasDotProductBuild());
    fails([] { backendSpec("tinyasr", "vulkan"); }, "Unsupported speech backend acceleration");
    const std::string tiny = R"({"backend":"tinyasr","model":"zh.tzf.gz","frontend":"silero_vad.onnx.gz","encoder":"","decoder":"","tokenizer":"","language":"zh-hans","numThreads":4,"rightContext":3,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    SpeechConfig tinyConfig(tiny);
    check(std::string(tinyConfig.value.language) == "zh-hans");
    check(std::string(tinyConfig.value.conv_frontend) == "silero_vad.onnx.gz");
    for (const char* invalid : {"", "auto", "en,es", "en es"}) {
        auto bad = tiny;
        bad.replace(bad.find("zh-hans"), 7, invalid);
        fails([&] { SpeechConfig c(bad); }, "one explicit language");
    }
    auto missingVad = tiny;
    missingVad.erase(missingVad.find("silero_vad.onnx.gz"), std::strlen("silero_vad.onnx.gz"));
    fails([&] { SpeechConfig c(missingVad); }, "Silero VAD");
    fails([] { loadBackend("cohere_v2", "opencl"); }, "Unsupported speech backend acceleration");
    fails([] { loadBackend("nemotron_3_5", "vulkan"); }, "Unsupported speech backend acceleration");
    fails([] { loadBackend("transcribepsy", "cpu/../plugin"); }, "Unsupported speech backend acceleration");
    check(primaryLanguageCode("ru-RU") == "ru");
    check(samePrimaryLanguage("ru-RU", "RU"));
    check(!samePrimaryLanguage("ru-RU", "en-US"));
    check(!samePrimaryLanguage("", "ru"));
    EndpointBudget endpoint(4000);
    check(!endpoint.observe(false, false, 160000)); // silence never finalizes
    check(!endpoint.observe(true, false, 160000));
    check(!endpoint.observe(true, false, 223999));
    check(endpoint.observe(true, false, 224000)); // continuous Russian needs no pause
    check(!endpoint.observe(true, true, 224000));
    check(!endpoint.observe(true, false, 500000)); // real final begins a new budget
    endpoint.reset();
    check(!endpoint.observe(true, false, 0));
    check(qwenLanguageName("auto").empty());
    check(qwenLanguageName("ru") == "Russian");
    check(qwenLanguageName("zh") == "Chinese");
    check(qwenLanguageName("ar") == "Arabic");
    check(qwenLanguageName("yue") == "Cantonese");
    check(qwenLanguageName("fil") == "Filipino");
    fails([] { qwenLanguageName("ur"); }, "Unsupported Qwen source language");

    std::vector<float> audio(48000, 0.1f);
    std::fill(audio.begin(), audio.begin() + 4000, 0);
    std::fill(audio.begin() + 22000, audio.begin() + 26000, 0);
    auto reference = segmented(audio, 320);
    for (size_t chunk : {size_t(1), size_t(173), size_t(800), size_t(16000)}) check(segmented(audio, chunk) == reference);
    for (auto& [a, end] : reference) { check(a.size() <= 16000); check(end <= 48000); }
    check(segmented(std::vector<float>(32000, 0), 173).empty());
    const auto continuous = segmented(std::vector<float>(48000, 0.1f), 173);
    check(continuous.size() == 3);
    check(continuous[0].second == 16000 && continuous[2].second == 48000);
    check(continuous[0].first.size() + continuous[1].first.size() + continuous[2].first.size() == 48000);
    // A wrapped pre-roll ring must retain exactly the latest 200ms, in order.
    // Confirmed endpoint silence keeps 200ms decoder context but still moves
    // the event to its original input-clock endpoint (no timestamp shortening).
    std::vector<float> phrase(4800 + 8000 + 9600, 0);
    for (size_t i = 0; i < 4800; ++i) phrase[i] = static_cast<float>(i % 101) / 1000000;
    std::fill(phrase.begin() + 4800, phrase.begin() + 12800, 0.1f);
    std::vector<float> expected(phrase.begin() + 1600, phrase.begin() + 16000);
    for (size_t chunk : {size_t(1), size_t(173), size_t(320), size_t(16000)}) {
        UtteranceSegmenter s(4000, 600, -45);
        std::vector<Segment> out;
        auto emit = [&](const std::vector<float>& a, int64_t e) { out.emplace_back(a, e); };
        for (size_t i = 0; i < phrase.size(); i += chunk)
            s.push(phrase.data() + i, std::min(chunk, phrase.size() - i), emit);
        s.finish(emit); s.finish(emit);
        check(out.size() == 1);
        check(out[0].first == expected);
        check(out[0].second == static_cast<int64_t>(phrase.size()));
    }
    // An inter-word pause is not endpoint padding: retain it in full when
    // speech resumes, and trim only silence following the last active frame.
    {
        UtteranceSegmenter s(4000, 600, -45);
        std::vector<float> paused(25600, 0);
        std::fill(paused.begin(), paused.begin() + 6400, 0.1f);
        std::fill(paused.begin() + 12800, paused.begin() + 16000, 0.2f);
        std::vector<Segment> out;
        auto emit = [&](const std::vector<float>& a, int64_t e) { out.emplace_back(a, e); };
        s.push(paused.data(), paused.size(), emit);
        check(out.size() == 1 && out[0].second == 25600);
        check(out[0].first == std::vector<float>(paused.begin(), paused.begin() + 19200));
        s.push(paused.data(), 173, emit); // discard a sub-frame tail on reset
        s.reset(); out.clear();
        s.push(paused.data(), 320, emit); s.finish(emit);
        check(out.size() == 1 && out[0].first.size() == 320 && out[0].second == 320);
        fails([&] { s.push(nullptr, 1, emit); }, "Missing utterance audio");
    }
    fails([] { UtteranceSegmenter s(0, 200, -45); }, "limits");
    fails([] { UtteranceSegmenter s(1000, 200, std::numeric_limits<float>::quiet_NaN()); }, "threshold");
    HearthSpeechConfig config{}; config.size = sizeof(config);
    {
        SpeechNativeSession session(api, config);
        float samples[320]{};
        auto a = session.push(samples, 320, 0);
        stt::JsonValue parsed; std::string decoded;
        check(stt::JsonUtils::parse(a, parsed));
        parsed.find("events")->arrayItems()[0].find("text")->asString(decoded);
        check(decoded == "重复 مرحبا");
        check(a.find("\"final\":true") != std::string::npos);
        check(a.find("\"utteranceId\":1") != std::string::npos);
        check(a.find("\"revision\":2") != std::string::npos);
        fails([&] { session.push(samples, 320, 0); }, "discontinuity");
        auto b = session.push(samples, 320, 320);
        check(b.find("\"utteranceId\":2") != std::string::npos);
        check(b.find("\"acceptedSamples\":640") != std::string::npos);
        session.finish();
        fails([&] { session.push(samples, 320, 640); }, "finished");
        fails([&] { session.finish(); }, "finished");
        session.reset();
        check(session.push(samples, 320, 0).find("\"acceptedSamples\":320") != std::string::npos);
        fails([&] { session.push(nullptr, 0, 320); }, "1..16000");
    }
    check(destroyed == 1);
    auto broken = api;
    broken.push = [](void*, const float*, size_t) { return 9; };
    {
        SpeechNativeSession session(broken, config); float s = 0;
        fails([&] { session.push(&s, 1, 0); }, "原因: invalid graph 🧪");
        fails([&] { session.finish(); }, "原因: invalid graph 🧪");
    }
    check(destroyed == 2);
    {
        auto quiet = api;
        quiet.push = [](void* opaque, const float* block, size_t count) {
            auto& state = *static_cast<Fake*>(opaque);
            for (size_t i = 0; i < count; ++i) {
                const auto bits = static_cast<int>(state.offset + i);
                const auto expected = static_cast<float>(bits >= 32768 ? bits - 65536 : bits) / 32768.f;
                if (block[i] != expected) return 1;
            }
            state.offset += count;
            return 0;
        };
        SpeechNativeSession session(quiet, config);
        std::vector<uint8_t> raw(1 + 65536 * 2);
        for (size_t i = 0; i < 65536; ++i) {
            raw[1 + 2 * i] = static_cast<uint8_t>(i);
            raw[2 + 2 * i] = static_cast<uint8_t>(i >> 8);
        }
        fails([&] { session.pushPcm16(nullptr, 1, 0); }, "1..16000");
        fails([&] { session.pushPcm16(raw.data(), 16001, 0); }, "1..16000");
        size_t offset = 0;
        for (size_t n : {1, 16000, 16000, 16000, 16000, 1535}) {
            check(session.pushPcm16(raw.data() + 1 + 2 * offset, n, offset).empty());
            offset += n;
        }
        fails([&] { session.pushPcm16(raw.data(), 1, 0); }, "discontinuity");
        const auto tail = session.finish();
        check(tail.find("\"acceptedSamples\":65536") != std::string::npos);
        check(tail.find("\"final\":true") != std::string::npos);
        fails([&] { session.pushPcm16(raw.data(), 1, 65536); }, "finished");
        session.reset();
        check(session.pushPcm16(raw.data() + 1, 1, 0).empty());
    }
    {
        const uint8_t block[] = {0, 0};
        SpeechNativeSession session(api, config);
        check(session.pushPcm16(block, 1, 0).find("\"final\":true") != std::string::npos);
        SpeechNativeSession failed(broken, config);
        fails([&] { failed.pushPcm16(block, 1, 0); }, "原因: invalid graph 🧪");
        fails([&] { failed.pushPcm16(block, 1, 0); }, "原因: invalid graph 🧪");
    }
    fails([] { loadBackend("not-a-backend"); }, "Unknown speech backend");
    fails([] { SpeechConfig c("{\"backend\":\"qwen3_asr\",\"backend\":\"nemotron_3_5\"}"); }, "Speech config");
    const std::string omni = R"({"backend":"omnilingual_ctc","model":"model.int8.onnx","frontend":"","encoder":"","decoder":"","tokenizer":"tokens.txt","language":"ar","numThreads":2,"rightContext":0,"maxUtteranceMs":4000,"silenceMs":400,"silenceThresholdDb":-45})";
    check(SpeechConfig(omni).backend == "omnilingual_ctc");
    auto missingTokens = omni;
    missingTokens.replace(missingTokens.find("tokens.txt"), std::strlen("tokens.txt"), "");
    fails([&] { SpeechConfig c(missingTokens); }, "requires ONNX model and tokens");
    auto unsupportedSource = omni;
    unsupportedSource.replace(unsupportedSource.find("\"ar\""), 4, "\"he\"");
    fails([&] { SpeechConfig c(unsupportedSource); }, "Unsupported Omnilingual source declaration");
    const std::string moonshine = R"({"backend":"moonshine","model":"tokens.txt","frontend":"","encoder":"encoder_model.ort","decoder":"decoder_model_merged.ort","tokenizer":"","language":"auto","numThreads":2,"rightContext":0,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    for (const char* language : {"auto", "en", "ar", "es", "ja", "ko", "uk", "vi", "zh"}) {
        auto localized = moonshine;
        localized.replace(localized.find("\"auto\""), 6, std::string("\"") + language + "\"");
        SpeechConfig c(localized);
        check(c.backend == "moonshine" && std::string(c.value.language) == language);
    }
    auto missingMoonshineDecoder = moonshine;
    missingMoonshineDecoder.replace(missingMoonshineDecoder.find("decoder_model_merged.ort"), std::strlen("decoder_model_merged.ort"), "");
    fails([&] { SpeechConfig c(missingMoonshineDecoder); }, "requires tokens, encoder and merged decoder");
    auto unsupportedMoonshineLanguage = moonshine;
    unsupportedMoonshineLanguage.replace(unsupportedMoonshineLanguage.find("\"auto\""), 6, "\"de\"");
    fails([&] { SpeechConfig c(unsupportedMoonshineLanguage); }, "Unsupported Moonshine source declaration");
    const std::string phonon = R"({"backend":"phonon","model":"tokens.txt","frontend":"joiner.int8.onnx","encoder":"encoder.int8.onnx","decoder":"decoder.int8.onnx","tokenizer":"","language":"auto","numThreads":4,"rightContext":3,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    for (const char* language : {"auto", "en", "es", "fr", "de", "it", "pt", "nl", "pl", "ru", "uk", "ro", "cs", "sk", "bg", "hr", "sv", "da", "fi", "et", "lv", "lt", "hu", "sl", "mt", "el"}) {
        auto localized = phonon;
        localized.replace(localized.find("\"auto\""), 6, std::string("\"") + language + "\"");
        SpeechConfig c(localized);
        check(c.backend == "phonon" && std::string(c.value.language) == language);
    }
    auto missingJoiner = phonon;
    missingJoiner.replace(missingJoiner.find("joiner.int8.onnx"), std::strlen("joiner.int8.onnx"), "");
    fails([&] { SpeechConfig c(missingJoiner); }, "Phonon requires tokens, joiner, encoder and decoder");
    for (const char* language : {"ar", "zh", "ja", "no", "en-US", "", "e", "en fr", "en es", "auto en", "mt el", " en", "en "}) {
        auto unsupported = phonon;
        unsupported.replace(unsupported.find("\"auto\""), 6, std::string("\"") + language + "\"");
        fails([&] { SpeechConfig c(unsupported); }, "Unsupported Phonon source declaration");
    }
    const std::string psy = R"({"backend":"transcribepsy","model":"model.gguf","frontend":"","encoder":"","decoder":"","tokenizer":"","language":"auto","numThreads":2,"rightContext":3,"maxUtteranceMs":4000,"silenceMs":600,"silenceThresholdDb":-45})";
    for (const char* language : {"auto", "en", "nl", "fr", "de", "it", "pl", "pt", "es"}) {
        auto localized = psy;
        localized.replace(localized.find("\"auto\""), 6, std::string("\"") + language + "\"");
        SpeechConfig c(localized);
        check(c.backend == "transcribepsy" && std::string(c.value.language) == language);
    }
    auto unsupportedPsy = psy;
    unsupportedPsy.replace(unsupportedPsy.find("\"auto\""), 6, "\"ar\"");
    fails([&] { SpeechConfig c(unsupportedPsy); }, "Unsupported TranscribePsy source declaration");
    auto missingPsy = psy;
    missingPsy.replace(missingPsy.find("model.gguf"), std::strlen("model.gguf"), "");
    fails([&] { SpeechConfig c(missingPsy); }, "requires a GGUF model path");
    for (const std::string backend : {"owsm", "audar_mtmd"}) {
        auto modern = psy;
        modern.replace(modern.find("transcribepsy"), std::strlen("transcribepsy"), backend);
        if (backend == "audar_mtmd") modern.replace(modern.find("\"encoder\":\"\""), std::strlen("\"encoder\":\"\""), "\"encoder\":\"encoder.gguf\"");
        check(SpeechConfig(modern).backend == backend);
        auto unsupported = modern;
        unsupported.replace(unsupported.find("\"auto\""), 6, "\"de\"");
        fails([&] { SpeechConfig c(unsupported); }, "Auto, Arabic or English");
        fails([&] { loadBackend(backend, "vulkan"); }, "Unsupported speech backend acceleration");
        if (backend == "audar_mtmd") {
            modern.replace(modern.find("encoder.gguf"), std::strlen("encoder.gguf"), "");
            fails([&] { SpeechConfig c(modern); }, "complete GGUF package");
        }
    }
    std::cout << "speech_test: " << checks << " checks PASS\n";
}
