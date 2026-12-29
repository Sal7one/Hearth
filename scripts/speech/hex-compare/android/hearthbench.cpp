// A shell runner for comparing Android native speech on identical audio.
// Same decode boundary and output as Hex android/benchmark/native.cpp.
// Same chunking, JSON event handling, final text and reset as Hearth Bench.
#include "speech/backend_registry.h"
#include "speech/speech_session.h"
#include "common/arm_cpu_features.h"
#include "common/sha256.h"
#include "whisper/whisper_context_window.h"
#include "whisper/whisper_runtime_api.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <dlfcn.h>
#include <fstream>
#include <sstream>
#include <sys/resource.h>

namespace {
using namespace stt;
using namespace stt::speech;
using J = JsonValue;

double ms(clockid_t clock) {
    timespec t{};
    if (clock_gettime(clock, &t) != 0) throw std::runtime_error("clock_gettime failed");
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

// Accept only the same canonical 44-byte header as Hex and reject truncation.
std::vector<float> samples(const std::string& id) {
    if (id.empty() || id.size() > 240 || id.find_first_of("/\\") != std::string::npos)
        throw std::runtime_error("Invalid WAV id");
    std::ifstream in("wavs/" + id + ".wav", std::ios::binary);
    unsigned char h[44]{};
    in.read(reinterpret_cast<char*>(h), sizeof h);
    uint32_t bytes = 0;
    std::memcpy(&bytes, h + 40, sizeof bytes);
    if (!in || std::memcmp(h, "RIFF", 4) || std::memcmp(h+8, "WAVEfmt ", 8) ||
        std::memcmp(h+16, "\x10\0\0\0\1\0\1\0\x80\x3e\0\0", 12) ||
        std::memcmp(h+32, "\2\0\x10\0data", 8) ||
        !bytes || bytes % 2 || bytes > 60 * 16000 * 2)
        throw std::runtime_error("Expected 16 kHz mono PCM16 WAV up to 60s: " + id);
    std::vector<int16_t> pcm(bytes / 2);
    if (!in.read(reinterpret_cast<char*>(pcm.data()), bytes))
        throw std::runtime_error("Short audio: " + id);
    std::vector<float> clip(pcm.size());
    std::transform(pcm.begin(), pcm.end(), clip.begin(), [](int16_t x) { return x / 32768.f; });
    return clip;
}

const BackendSpec* proofSpec(const std::string& id) {
    // The proof has no production registry entry. Keep loading restricted to
    // this exact library, ABI, entry points and Hex transcribe.cpp revision.
    static constexpr auto pin = "60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19";
    static constexpr auto lib = "libhearth_match_parakeet.so";
    static constexpr BackendSpec entries[] = {
        {"parakeet_110m", lib, "hearth_speech_backend_v1", pin},
        {"parakeet_unified_en", lib, "hearth_parakeet_unified_backend_v1", pin},
        {"nemotron_hex", lib, "hearth_nemotron_hex_backend_v1", pin},
    };
    for (const auto& entry : entries) if (entry.id == id) return &entry;
    return nullptr;
}

const HearthSpeechBackend& proofBackend(const BackendSpec& proof) {
    void* lib = dlopen(proof.library, RTLD_NOW | RTLD_LOCAL);
    if (!lib) throw std::runtime_error(dlerror());
    auto entry = reinterpret_cast<HearthSpeechEntry>(dlsym(lib, proof.symbol));
    auto* api = entry ? entry() : nullptr;
    if (!proof.accepts(api)) throw std::runtime_error("Parakeet proof ABI or revision mismatch");
    return *api;
}

std::string decode(SpeechNativeSession& session, const std::vector<float>& clip) {
    std::string text;
    auto collect = [&](const std::string& json) {
        J reply; std::string error;
        if (!JsonUtils::parse(json, reply, &error) || !reply.find("events"))
            throw std::runtime_error("Bad speech reply: " + error);
        for (const auto& event : reply.find("events")->arrayItems()) {
            bool final = false; std::string part;
            if (!event.find("final") || !event.find("final")->asBool(final) ||
                !event.find("text") || !event.find("text")->asString(part))
                throw std::runtime_error("Bad speech event");
            if (final && !part.empty()) {
                if (!text.empty()) text += ' ';
                text += part;
            }
        }
    };
    for (size_t at = 0; at < clip.size(); at += 1600)
        collect(session.push(clip.data() + at, std::min<size_t>(1600, clip.size() - at), at));
    collect(session.finish());
    session.reset();
    return text;
}

template<class Decoder>
void measure(const std::vector<std::string>& ids, double load, Decoder decodeClip) {
    for (const auto& key : ids) {
        auto clip = samples(key);
        const auto wall = ms(CLOCK_MONOTONIC), cpu = ms(CLOCK_PROCESS_CPUTIME_ID);
        auto text = decodeClip(clip);
        for (auto& c : text) if (c == '\t' || c == '\r' || c == '\n') c = ' ';
        rusage usage{};
        if (getrusage(RUSAGE_SELF, &usage)) throw std::runtime_error("getrusage failed");
        std::printf("%s\t%.1f\t%.1f\t%.1f\t%ld\t%s\n", key.c_str(),
            ms(CLOCK_MONOTONIC) - wall, ms(CLOCK_PROCESS_CPUTIME_ID) - cpu, load, usage.ru_maxrss, text.c_str());
        std::fflush(stdout);
    }
}

// Only the explicitly selected window test hashes the model. This verification
// happens before either load or decode timing and never infers a model by name.
std::string modelDigest(std::ifstream& file) {
    Sha256 sha;
    std::array<char, 65536> bytes{};
    while (file.read(bytes.data(), bytes.size()) || file.gcount())
        sha.update(bytes.data(), file.gcount());
    if (!file.eof()) throw std::runtime_error("Cannot read Whisper model");
    file.clear();
    file.seekg(0);
    std::string hash;
    constexpr char hex[] = "0123456789abcdef";
    for (const auto byte : sha.digest()) {
        hash += hex[byte >> 4];
        hash += hex[byte & 15];
    }
    return hash;
}

// Use the app's accelerated DSO and the same decoder settings as Hearth Bench.
void whisper(const char* model, int threads, const std::string& language,
             const std::vector<std::string>& ids, bool windowTest) {
    if (!deviceRunsArmV82DotProduct()) throw std::runtime_error("Whisper needs ARMv8.2 dot product");
    void* lib = dlopen("libhearth_whisper_dotprod.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) throw std::runtime_error(dlerror());
    auto entry = reinterpret_cast<const HearthWhisperApi* (*)()>(dlsym(lib, "hearth_whisper_dotprod_api_v1"));
    auto* api = entry ? entry() : nullptr;
    if (!hearthWhisperApiValid(api)) throw std::runtime_error("Whisper API or revision mismatch");
    api->whisper_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
    std::ifstream file(model, std::ios::binary);
    if (!file) throw std::runtime_error("Cannot open Whisper model");
    const auto hash = windowTest ? modelDigest(file) : std::string{};
    if (windowTest) std::fprintf(stderr, "Whisper window test sha256=%s\n", hash.c_str());
    whisper_model_loader loader{&file, [](void* f, void* out, size_t n) {
        auto& in = *static_cast<std::ifstream*>(f);
        in.read(static_cast<char*>(out), static_cast<std::streamsize>(n));
        return static_cast<size_t>(in.gcount());
    }, [](void* f) { return static_cast<std::ifstream*>(f)->eof(); },
       [](void* f) { static_cast<std::ifstream*>(f)->close(); }};
    auto params = api->whisper_context_default_params();
    params.use_gpu = false;
    const auto start = ms(CLOCK_MONOTONIC);
    std::unique_ptr<whisper_context, decltype(api->whisper_free)> ctx(
        api->whisper_init_with_params(&loader, params), api->whisper_free);
    const auto load = ms(CLOCK_MONOTONIC) - start;
    if (!ctx) throw std::runtime_error("Cannot load Whisper model");
    std::fprintf(stderr, "backend=whisper revision=%s execution=%s language=%s threads_requested=%d\n",
        api->revision, api->deviceDescription(), language.c_str(), threads);
    measure(ids, load, [&](const std::vector<float>& clip) {
        auto p = api->whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        if (windowTest) p.audio_ctx = stt::whisper::englishSmallContext(hash, language, static_cast<int>(clip.size()));
        p.n_threads = threads;
        p.language = language.c_str();
        p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
        p.no_context = true;
        if (api->whisper_full(ctx.get(), p, clip.data(), static_cast<int>(clip.size())))
            throw std::runtime_error("whisper_full failed");
        std::string text;
        for (int i=0; i<api->whisper_full_n_segments(ctx.get()); ++i)
            text += api->whisper_full_get_segment_text(ctx.get(), i);
        return text;
    });
}

int run(int argc, char** argv) {
    if (argc < 5 || argc > 9)
        throw std::runtime_error("hearthbench BACKEND MODEL THREADS LIST [FRONTEND [ENCODER [DECODER [TOKENIZER]]]]");
    const std::string id(argv[1]);
    const auto* proof = proofSpec(id);
    const int threads = std::stoi(argv[3]);
    if (threads < 1 || threads > 8) throw std::runtime_error("Expected 1..8 threads");
    const int window = std::getenv("HEARTH_WINDOW_MS") ? std::stoi(std::getenv("HEARTH_WINDOW_MS")) : 4000;
    std::ifstream list(argv[4]);
    if (!list) throw std::runtime_error("Cannot open clip list");
    std::string line, language;
    std::vector<std::string> ids;
    while (std::getline(list, line)) {
        std::istringstream fields(line);
        std::string key, lang;
        if (!(fields >> key)) continue;
        if (!(fields >> lang)) throw std::runtime_error("Missing language for " + key);
        if (!language.empty() && lang != language) throw std::runtime_error("Run one language per session");
        language = lang;
        ids.push_back(key);
    }
    if (ids.empty()) throw std::runtime_error("Empty list");
    if (std::getenv("HEARTH_LANGUAGE")) language = std::getenv("HEARTH_LANGUAGE");
    else if (id == "nemotron_3_5" && language == "en") language = "en-US";
    if (proof && language != "en") throw std::runtime_error("This comparison bridge is English only");
    if (id == "whisper" || id == "whisper-window") {
        whisper(argv[2], threads, language, ids, id == "whisper-window");
        return 0;
    }
    auto arg = [&](int i) { return i < argc ? argv[i] : ""; };
    std::unique_ptr<SpeechConfig> parsed;
    if (!proof) {
        parsed = std::make_unique<SpeechConfig>(JsonUtils::stringify(J::object({
            {"backend", id}, {"acceleration", "cpu"}, {"model", argv[2]},
            {"frontend", arg(5)}, {"encoder", arg(6)}, {"decoder", arg(7)}, {"tokenizer", arg(8)},
            {"language", language}, {"numThreads", threads}, {"rightContext", 3},
            {"maxUtteranceMs", window}, {"silenceMs", 600}, {"silenceThresholdDb", -45}
        })));
    }
    const HearthSpeechConfig whole{sizeof(HearthSpeechConfig), argv[2], "", "", "", "", "en",
        threads, 3, 15000, 600, -45.f, "cpu", ""};
    const auto& backend = proof ? proofBackend(*proof) : loadBackend(id, "cpu");
    const auto start = ms(CLOCK_MONOTONIC);
    // Benchmark-only control. The candidate uses normal production dispatch,
    // and a fallback is never counted as an I8MM measurement.
    const auto mode = std::getenv("HEARTH_I8MM_MODE");
    if (mode && std::strcmp(mode, "control") && std::strcmp(mode, "require"))
        throw std::runtime_error("Invalid HEARTH_I8MM_MODE");
    const bool control = mode && !std::strcmp(mode, "control");
    SpeechNativeSession session(backend, proof ? whole : parsed->value, !control);
    const auto load = ms(CLOCK_MONOTONIC) - start;
    std::fprintf(stderr, "backend=%s revision=%s execution=%s language=%s threads_requested=%d window_ms=%d\n",
        backend.id, backend.revision, session.executionInfo().c_str(), language.c_str(), threads, proof ? 0 : window);
    const auto info = session.executionInfo();
    if (mode && (control == (info.find("I8MM") != std::string::npos) ||
                 (control && info.find("dot product") == std::string::npos)))
        throw std::runtime_error("Expected CPU implementation unavailable");
    measure(ids, load, [&](const std::vector<float>& clip) { return decode(session, clip); });
    return 0;
}
}

int main(int argc, char** argv) {
    try { return run(argc, argv); }
    catch (const std::exception& e) { std::fprintf(stderr, "hearthbench: %s\n", e.what()); return 1; }
}
