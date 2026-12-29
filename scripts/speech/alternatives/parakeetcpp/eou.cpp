// Real-time input replay, separate from the unpaced decoder timings.
#include "bench.hpp"
#include "common/json_utils.h"
#include <chrono>
#include <thread>

namespace {
using Clock = std::chrono::steady_clock;
using Ms = std::chrono::duration<double, std::milli>;
using J = stt::JsonValue;

void replay(parakeet_ctx* ctx, parakeet_stream* stream, const std::string& id,
            int index, int tailMs, double loadMs) {
    auto audio = readWav(id);
    const double duration = audio.size() / 16.0;
    audio.resize(audio.size() + tailMs * 16, 0.f);
    J firstText, firstEou, lastEou;
    J::Array events;
    std::string text;
    int late = 0;
    double backlog = 0, longest = 0;
    const auto start = Clock::now();
    auto collect = [&](char* delta, Clock::time_point done, bool finishing) {
        const std::string part = consume(ctx, delta);
        const double at = Ms(done - start).count();
        if (firstText.isNull() && part.find_first_not_of(" \t\r\n") != std::string::npos) firstText = at;
        text += part;
        parakeet_stream_event* raw = nullptr;
        const int n = parakeet_capi_stream_drain_events(stream, &raw);
        if (n < 0) throw std::runtime_error(parakeet_capi_last_error(ctx));
        std::unique_ptr<parakeet_stream_event, decltype(&parakeet_capi_free_events)> owner(
            raw, parakeet_capi_free_events);
        for (int i = 0; i < n; ++i) {
            if (!raw[i].is_eob) {
                if (firstEou.isNull()) firstEou = at;
                lastEou = at;
            }
            events.push_back(J::object({{"at_ms", at}, {"on_finish", finishing},
                {"kind", raw[i].is_eob ? "eob" : "eou"}, {"model_ms", 1000.0 * raw[i].time_sec}}));
        }
    };
    // Use absolute frame times to retain all PCM even if a push is late.
    for (size_t i = 0; i < audio.size(); i += 320) {
        const size_t count = std::min<size_t>(320, audio.size() - i);
        const auto due = start + std::chrono::nanoseconds((i + count) * 62500);
        std::this_thread::sleep_until(due);
        const auto before = Clock::now();
        const double behind = Ms(before - due).count();
        backlog = std::max(backlog, behind);
        if (behind >= 20) ++late;
        char* part = parakeet_capi_stream_feed(stream, audio.data() + i, static_cast<int>(count), nullptr);
        const auto done = Clock::now();
        longest = std::max(longest, Ms(done - before).count());
        collect(part, done, false);
    }
    const auto finish = Clock::now();
    char* last = parakeet_capi_stream_finalize(stream);
    const auto done = Clock::now();
    collect(last, done, true);
    if (parakeet_capi_stream_reset(stream)) throw std::runtime_error(parakeet_capi_last_error(ctx));
    const auto row = stt::JsonUtils::stringify(J::object({
        {"id", id}, {"index", index}, {"engine", "parakeetcpp-eou"}, {"execution", "cpu"},
        {"threads", pk::effective_threads()}, {"language", "en"}, {"audio_ms", duration}, {"tail_ms", tailMs},
        {"load_ms", loadMs}, {"first_text_ms", firstText}, {"first_eou_ms", firstEou}, {"last_eou_ms", lastEou},
        {"late_frames", late}, {"max_backlog_ms", backlog}, {"max_push_ms", longest},
        {"finish_ms", Ms(done - finish).count()}, {"elapsed_ms", Ms(done - start).count()},
        {"text", text}, {"events", J::array(std::move(events))}
    }));
    if (std::puts(row.c_str()) < 0 || std::fflush(stdout)) throw std::runtime_error("Output write failed");
}

int number(const std::string& arg) {
    int n = 0;
    const auto end = arg.data() + arg.size();
    const auto result = std::from_chars(arg.data(), end, n);
    if (result.ec != std::errc{} || result.ptr != end) throw std::runtime_error("Expected integer argument");
    return n;
}
} // namespace

int main(int argc, char** argv) {
    try {
        if (argc != 5) throw std::runtime_error("parakeetcpp-eou MODEL THREADS order.tsv TAIL_MS");
        const int threads = number(argv[2]), tail = number(argv[4]);
        if (threads < 1 || threads > 8 || tail < 0 || tail > 2000 || tail % 20)
            throw std::runtime_error("Expected 1..8 threads and a tail of 0..2000 ms in 20 ms steps");
#if defined(__ANDROID__) && defined(__aarch64__)
        if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) throw std::runtime_error("Requires ARMv8.2 dot product");
#endif
        std::ifstream list(argv[3]);
        if (!list) throw std::runtime_error("Cannot open order.tsv");
        if (setenv("PARAKEET_DEVICE", "cpu", 1)) throw std::runtime_error("Failed to select CPU");
        pk::set_num_threads(threads);
        const auto start = Clock::now();
        std::unique_ptr<parakeet_ctx, decltype(&parakeet_capi_free)> ctx(parakeet_capi_load(argv[1]), parakeet_capi_free);
        if (!ctx) throw std::runtime_error(parakeet_capi_load_error());
        if (parakeet_capi_stream_kind(ctx.get()) != PARAKEET_STREAM_KIND_CACHE_AWARE)
            throw std::runtime_error("Expected a cache-aware streaming model");
        std::unique_ptr<parakeet_stream, decltype(&parakeet_capi_stream_free)> stream(
            parakeet_capi_stream_begin(ctx.get()), parakeet_capi_stream_free);
        if (!stream) throw std::runtime_error(parakeet_capi_last_error(ctx.get()));
        const double load = Ms(Clock::now() - start).count();
        int index = 0;
        std::string line;
        while (std::getline(list, line)) {
            std::istringstream row(line);
            std::string id, lang, extra;
            if (!(row >> id)) continue;
            if (!(row >> lang) || lang != "en" || row >> extra) throw std::runtime_error("Expected ID and en");
            replay(ctx.get(), stream.get(), id, ++index, tail, load);
        }
        if (!index || !list.eof()) throw std::runtime_error("Empty or unreadable clip order");
        return 0;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "parakeetcpp-eou: %s\n", e.what());
        return 1;
    }
}
