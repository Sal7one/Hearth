// Exercise the production ABI adapter and native session; fake only the external
// model API so ownership, failures and duplicate-final behavior need no weights.
// Capture (push) only enqueues; every result assertion drains through finish().
#include "../backends/transcribepsy_backend.cpp"
#include "../speech_session.h"
#include <cassert>
#include <iostream>
using namespace stt::speech;
namespace {
int checks = 0;
void check(bool value) { ++checks; if (!value) throw std::runtime_error("TranscribePsy adapter assertion failed at check " + std::to_string(checks)); }
int count(const std::string& text, const std::string& needle) {
    int total = 0;
    for (size_t at = text.find(needle); at != std::string::npos; at = text.find(needle, at + needle.size())) ++total;
    return total;
}
template<class F> void fails(F f, const std::string& expected) {
    try { f(); throw std::runtime_error("Expected error: " + expected); }
    catch (const std::exception& e) { check(std::string(e.what()).find(expected) != std::string::npos); }
}
HearthSpeechConfig config(const char* language = "auto") {
    return {sizeof(HearthSpeechConfig), "fixture.gguf", "", "", "", "", language, 2, 3, 1000, 200, -45, "cpu", ""};
}
HearthSpeechBacklogStats stats(const SpeechNativeSession& session) {
    HearthSpeechBacklogStats out{};
    check(session.backlog(out));
    return out;
}
}
int main() {
    const auto& backend = *hearth_speech_backend_v1();
    check(std::string(backend.id) == "transcribepsy");
    check(std::string(backend.revision) == HEARTH_TRANSCRIBEPSY_REVISION);
    std::vector<float> audio(16000, 0.25f);
    {
        SpeechNativeSession session(backend, config(), hearth_speech_backlog_stats_v1);
        check(parakeet::Engine::live == 1);
        check(parakeet::Engine::lastOptions.n_gpu_layers == 0);
        check(parakeet::Engine::lastOptions.n_threads == 2);
        check(session.executionInfo() == "TranscribePsy · mel: CPU · encoder: CPU · decoder: CPU");
        // Pushes return while the utterance decode happens on the worker.
        std::string events = session.push(audio.data(), audio.size(), 0);
        events += session.push(audio.data(), audio.size(), audio.size());
        events += session.finish();
        check(parakeet::Engine::calls == 2);
        check(count(events, "\"text\":\"Bonjour.\"") == 2);
        check(events.find("\"language\":\"\"") != std::string::npos);
        check(events.find("\"utteranceId\":1") != std::string::npos);
        check(events.find("\"utteranceId\":2") != std::string::npos);
        const auto drained = stats(session);
        check(drained.pending_samples == 0);
        check(drained.decoded_samples == 32000);
        check(drained.dropped_samples == 0);
        check(drained.decode_failures == 0);
        session.reset();
        check(session.push(audio.data(), 8000, 0).find("\"events\":[]") != std::string::npos);
        check(session.finish().find("Bonjour.") != std::string::npos);
    }
    check(parakeet::Engine::live == 0);
    {
        SpeechNativeSession session(backend, config("fr"), hearth_speech_backlog_stats_v1);
        session.push(audio.data(), audio.size(), 0);
        check(session.finish().find("\"language\":\"fr\"") != std::string::npos);
    }
    check(parakeet::Engine::live == 0);
    {
        // A decode failure is counted and skipped; the stream stays alive and a
        // later utterance still produces its final.
        SpeechNativeSession session(backend, config(), hearth_speech_backlog_stats_v1);
        parakeet::Engine::failDecode = true;
        session.push(audio.data(), audio.size(), 0);
        const auto afterFailure = session.finish();
        check(afterFailure.find("\"final\":true") == std::string::npos);
        const auto failed = stats(session);
        check(failed.decode_failures == 1);
        check(std::string(failed.last_error).find("fixture encoder error") != std::string::npos);
        parakeet::Engine::failDecode = false;
        session.reset();
        std::string recovered = session.push(audio.data(), audio.size(), 0);
        recovered += session.finish();
        check(recovered.find("Bonjour.") != std::string::npos);
        check(stats(session).decode_failures == 1); // cumulative, not reset by the timeline reset
    }
    check(parakeet::Engine::live == 0);
    {
        // Decode slower than real time: capture keeps enqueueing, the oldest
        // completed utterances are dropped, and the session stays alive.
        SpeechNativeSession session(backend, config(), hearth_speech_backlog_stats_v1);
        parakeet::Engine::decodeDelayMs = 500;
        const auto started = std::chrono::steady_clock::now();
        for (int i = 0; i < 20; ++i) session.push(audio.data(), audio.size(), static_cast<int64_t>(i) * 16000);
        const auto pushMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - started).count();
        check(pushMs < 1000); // capture never waited for a decode
        parakeet::Engine::decodeDelayMs = 0;
        const auto backlogged = stats(session);
        check(backlogged.dropped_samples >= 16000);
        check(backlogged.pending_samples <= static_cast<int64_t>(kUtteranceBacklogSamples));
        check(parakeet::Engine::live == 1);
        session.finish();
        check(stats(session).pending_samples == 0);
    }
    check(parakeet::Engine::live == 0);
    parakeet::Engine::failLoad = true;
    fails([&] { SpeechNativeSession session(backend, config()); }, "fixture GGUF load error");
    check(parakeet::Engine::live == 0);
    parakeet::Engine::failLoad = false;
    parakeet::Engine::type = "ctc";
    fails([&] { SpeechNativeSession session(backend, config()); }, "FastConformer TDT");
    check(parakeet::Engine::live == 0);
    parakeet::Engine::type = "tdt";
    {
        SpeechNativeSession session(backend, config(), hearth_speech_backlog_stats_v1);
        session.push(audio.data(), 8000, 0);
        session.reset();
        check(session.finish().find("\"events\":[]") != std::string::npos);
    }
    check(parakeet::Engine::live == 0);
    std::cout << "transcribepsy_backend_test: " << checks << " checks PASS\n";
}
