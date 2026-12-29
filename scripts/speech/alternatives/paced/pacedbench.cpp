// Replay a microphone clock against the native session. No rendering or UI clock.
#include "speech/backend_registry.h"
#include "speech/speech_session.h"
#include "speech/tstt/versions.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fstream>
#include <sstream>
#include <thread>

namespace {
using namespace stt::speech;
using J = stt::JsonValue;
using stt::JsonUtils;
using Clock = std::chrono::steady_clock;
using Ms = std::chrono::duration<double, std::milli>;
constexpr int frame = 320; // 20 ms at 16 kHz

int number(const std::string& arg) {
    size_t count;
    int value = std::stoi(arg, &count);
    if (count != arg.size()) throw std::runtime_error("Invalid integer argument");
    return value;
}

std::vector<float> readClip(const std::string& id) {
    if (id.empty() || id.size() > 240 || id.find_first_not_of(
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_.") != std::string::npos)
        throw std::runtime_error("Invalid clip ID");
    std::ifstream input("wavs/" + id + ".wav", std::ios::binary);
    char head[44]{};
    input.read(head, sizeof head);
    uint32_t count = 0, riff = 0;
    std::memcpy(&count, head + 40, 4);
    std::memcpy(&riff, head + 4, 4);
    if (!input || !count || count > 60 * 32000 || count % 2 || riff != count + 36 ||
        std::memcmp(head, "RIFF", 4) || std::memcmp(head + 8, "WAVEfmt ", 8) ||
        std::memcmp(head + 16, "\x10\0\0\0\1\0\1\0\x80\x3e\0\0\0\x7d\0\0\2\0\x10\0data", 24))
        throw std::runtime_error("Expected canonical mono 16 kHz PCM16 WAV up to 60 s: " + id);
    std::vector<int16_t> pcm(count / 2);
    if (!input.read(reinterpret_cast<char*>(pcm.data()), count) || input.peek() != EOF)
        throw std::runtime_error("WAV data size mismatch: " + id);
    std::vector<float> samples(pcm.size());
    std::transform(pcm.begin(), pcm.end(), samples.begin(), [](int16_t v) { return v / 32768.f; });
    return samples;
}

// Keep the test-only adapter out of the production registry.
const HearthSpeechBackend& backend(const std::string& id) {
    if (id != "tstt") return loadBackend(id, "cpu");
    constexpr BackendSpec spec{"tstt", "libhearth_tstt.so", "hearth_speech_backend_v1", HEARTH_TSTT_REVISION};
    void* lib = dlopen(spec.library, RTLD_LOCAL | RTLD_NOW);
    if (!lib) throw std::runtime_error(dlerror());
    auto entry = reinterpret_cast<HearthSpeechEntry>(dlsym(lib, spec.symbol));
    auto* api = entry ? entry() : nullptr;
    if (!spec.accepts(api)) throw std::runtime_error("tstt ABI or revision mismatch");
    return *api;
}

struct Capture {
    J::Array events;
    J firstEvent, firstText, firstTextLag, firstFinal, firstFinalLag, lastFinal, lastFinalLag;
    std::string transcript;

    void collect(const std::string& reply, double now, bool finishing) {
        if (reply.empty()) return;
        J parsed;
        std::string error;
        if (!JsonUtils::parse(reply, parsed, &error) || !parsed.find("events") || !parsed.find("events")->isArray())
            throw std::runtime_error("Malformed native reply: " + error);
        for (const auto& event : parsed.find("events")->arrayItems()) {
            std::string text;
            bool final = false;
            int64_t end = 0;
            if (!event.find("text") || !event.find("text")->asString(text) ||
                !event.find("final") || !event.find("final")->asBool(final) ||
                !event.find("audioEndSamples") || !event.find("audioEndSamples")->asInt64(end))
                throw std::runtime_error("Malformed native event");
            const double lag = now - end / 16.0;
            if (firstEvent.isNull()) firstEvent = now;
            if (text.find_first_not_of(" \r\n\t") != std::string::npos) {
                if (firstText.isNull()) { firstText = now; firstTextLag = lag; }
                if (final) {
                    if (firstFinal.isNull()) { firstFinal = now; firstFinalLag = lag; }
                    lastFinal = now;
                    lastFinalLag = lag;
                    if (!transcript.empty()) transcript += ' ';
                    transcript += text;
                }
            }
            events.push_back(J::object({{"at_ms", now}, {"lag_ms", lag}, {"on_finish", finishing},
                                        {"audio_end_samples", end}, {"final", final}, {"text", text}}));
        }
    }
};

void replay(SpeechNativeSession& session, const HearthSpeechBackend& api, const HearthSpeechConfig& cfg,
            const std::string& id, int tailMs, int index, double loadMs) {
    auto audio = readClip(id);
    const double duration = audio.size() / 16.0;
    audio.resize(audio.size() + tailMs * 16, 0.f);
    Capture output;
    double backlog = 0, longest = 0;
    int late = 0;
    const auto origin = Clock::now();
    for (size_t offset = 0; offset < audio.size(); offset += frame) {
        const size_t count = std::min<size_t>(frame, audio.size() - offset);
        // A frame becomes available at its end. Sleeping on an absolute sample
        // clock lets slow decoders catch up without silently dropping audio.
        const auto due = origin + std::chrono::nanoseconds((offset + count) * 62500);
        std::this_thread::sleep_until(due);
        const auto start = Clock::now();
        const double behind = Ms(start - due).count();
        backlog = std::max(backlog, behind);
        if (behind >= 20) ++late;
        const auto reply = session.push(audio.data() + offset, count, offset);
        const auto done = Clock::now();
        longest = std::max(longest, Ms(done - start).count());
        output.collect(reply, Ms(done - origin).count(), false);
    }
    const auto finishStart = Clock::now();
    const auto reply = session.finish();
    const auto done = Clock::now();
    output.collect(reply, Ms(done - origin).count(), true);
    session.reset();
    const auto row = JsonUtils::stringify(J::object({
        {"id", id}, {"index", index}, {"engine", api.id}, {"revision", api.revision},
        {"execution", session.executionInfo()}, {"language", cfg.language}, {"threads", cfg.num_threads},
        {"window_ms", cfg.max_utterance_ms}, {"tail_ms", tailMs}, {"audio_ms", duration}, {"load_ms", loadMs},
        {"first_event_ms", output.firstEvent}, {"first_text_ms", output.firstText},
        {"first_text_lag_ms", output.firstTextLag}, {"first_final_ms", output.firstFinal},
        {"first_final_lag_ms", output.firstFinalLag}, {"last_final_ms", output.lastFinal},
        {"last_final_lag_ms", output.lastFinalLag}, {"max_backlog_ms", backlog},
        {"late_frames", late}, {"max_push_ms", longest}, {"finish_ms", Ms(done - finishStart).count()},
        {"elapsed_ms", Ms(done - origin).count()}, {"text", output.transcript},
        {"events", J::array(std::move(output.events))}
    }));
    if (std::puts(row.c_str()) < 0 || std::fflush(stdout)) throw std::runtime_error("Output write failed");
}
}

int main(int argc, char** argv) {
    try {
        if (argc != 7)
            throw std::runtime_error("pacedbench BACKEND MODEL THREADS ORDER.tsv WINDOW_MS TAIL_MS");
        const std::string engine(argv[1]);
        const int threads = number(argv[3]), window = number(argv[5]), tail = number(argv[6]);
        if (threads < 1 || threads > 8 || (window != 4000 && window != 12000) ||
            tail < 0 || tail > 2000 || tail % 20 != 0) throw std::runtime_error("Invalid threads, window or tail");
        std::ifstream order(argv[4]);
        std::string language, line;
        std::vector<std::string> ids;
        while (std::getline(order, line)) {
            std::istringstream fields(line);
            std::string id, lang, extra;
            if (!(fields >> id >> lang) || fields >> extra || (!language.empty() && lang != language))
                throw std::runtime_error("Expected clip ID and one language per order file");
            language = lang;
            ids.push_back(id);
        }
        if (!order.eof() || ids.empty()) throw std::runtime_error("Unreadable or empty clip order");
        if (engine == "nemotron_3_5" && language == "en") language = "en-US";
        // Validate the common fields and language via the production parser.
        // tstt's largest supported language set is exactly Cohere's.
        const SpeechConfig cfg(JsonUtils::stringify(J::object({
            {"backend", engine == "tstt" ? "cohere_v2" : engine}, {"acceleration", "cpu"},
            {"model", argv[2]}, {"frontend", ""}, {"encoder", ""}, {"decoder", ""}, {"tokenizer", ""},
            {"language", language}, {"numThreads", threads}, {"rightContext", 3},
            {"maxUtteranceMs", window}, {"silenceMs", 600}, {"silenceThresholdDb", -45}
        })));
        const auto& api = backend(engine);
        const auto start = Clock::now();
        SpeechNativeSession session(api, cfg.value);
        const double load = Ms(Clock::now() - start).count();
        int index = 0;
        for (const auto& id : ids) replay(session, api, cfg.value, id, tail, ++index, load);
    } catch (const std::exception& ex) {
        std::fprintf(stderr, "pacedbench: %s\n", ex.what());
        return 1;
    }
}
