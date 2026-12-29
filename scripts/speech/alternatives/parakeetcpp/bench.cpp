#include "bench.hpp"

namespace {
int run(int argc, char** argv) {
    if (argc != 4 && argc != 5)
        throw std::runtime_error("parakeetcpp-bench MODEL THREADS order.tsv [tdt|ctc|stream]");
    int threads = 0;
    const char* end = argv[2] + std::strlen(argv[2]);
    const auto parsed = std::from_chars(argv[2], end, threads);
    if (parsed.ec != std::errc{} || parsed.ptr != end || threads < 1 || threads > 8)
        throw std::runtime_error("Expected 1..8 threads");
    const std::string mode = argc == 5 ? argv[4] : "tdt";
    if (mode != "tdt" && mode != "ctc" && mode != "stream") throw std::runtime_error("Unknown decoder");
#if defined(__ANDROID__) && defined(__aarch64__)
    if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) throw std::runtime_error("Requires ARMv8.2 dot product");
#endif
    std::ifstream list(argv[3]);
    if (!list) throw std::runtime_error("Cannot open order.tsv");
    if (setenv("PARAKEET_DEVICE", "cpu", 1)) throw std::runtime_error("Failed to select CPU");
    pk::set_num_threads(threads);
    const double start = ms(CLOCK_MONOTONIC);
    std::unique_ptr<parakeet_ctx, decltype(&parakeet_capi_free)> ctx(parakeet_capi_load(argv[1]), parakeet_capi_free);
    if (!ctx) throw std::runtime_error(parakeet_capi_load_error());
    std::unique_ptr<parakeet_stream, decltype(&parakeet_capi_stream_free)> stream(nullptr, parakeet_capi_stream_free);
    if (mode == "stream") {
        if (parakeet_capi_stream_kind(ctx.get()) != PARAKEET_STREAM_KIND_CACHE_AWARE)
            throw std::runtime_error("Expected a cache-aware streaming model");
        stream.reset(parakeet_capi_stream_begin(ctx.get()));
        if (!stream) throw std::runtime_error(parakeet_capi_last_error(ctx.get()));
    }
    const double load = ms(CLOCK_MONOTONIC) - start;
    std::fprintf(stderr, "backend=parakeet.cpp cpu threads=%d mode=%s\n", pk::effective_threads(), mode.c_str());
    bool ran = false;
    std::string line;
    while (std::getline(list, line)) {
        std::istringstream row(line);
        std::string id, lang, extra;
        if (!(row >> id)) continue;
        if (!(row >> lang) || lang != "en" || row >> extra) throw std::runtime_error("Expected ID and en");
        const auto audio = readWav(id);
        const auto wall = ms(CLOCK_MONOTONIC), cpu = ms(CLOCK_PROCESS_CPUTIME_ID);
        std::string text;
        if (stream) {
            // 100 ms input blocks, unpaced. Keep the transducer state within each clip.
            for (size_t offset = 0; offset < audio.size(); offset += 1600) {
                const int n = static_cast<int>(std::min<size_t>(1600, audio.size() - offset));
                int events = 0;
                text += consume(ctx.get(), parakeet_capi_stream_feed(stream.get(), audio.data() + offset, n, &events));
            }
            text += consume(ctx.get(), parakeet_capi_stream_finalize(stream.get()));
            if (parakeet_capi_stream_reset(stream.get())) throw std::runtime_error(parakeet_capi_last_error(ctx.get()));
        } else {
            text = consume(ctx.get(), parakeet_capi_transcribe_pcm(ctx.get(), audio.data(),
                static_cast<int>(audio.size()), 16000, mode == "ctc" ? 1 : 2));
        }
        const auto elapsed = ms(CLOCK_MONOTONIC) - wall, used = ms(CLOCK_PROCESS_CPUTIME_ID) - cpu;
        for (char& ch : text) if (ch == '\t' || ch == '\r' || ch == '\n') ch = ' ';
        rusage usage{};
        if (getrusage(RUSAGE_SELF, &usage)) throw std::runtime_error("RSS unavailable");
        std::printf("%s\t%.1f\t%.1f\t%.1f\t%ld\t%s\n", id.c_str(), elapsed, used, load, usage.ru_maxrss, text.c_str());
        std::fflush(stdout);
        ran = true;
    }
    if (!ran || !list.eof()) throw std::runtime_error("Empty or unreadable clip order");
    return 0;
}
} // namespace

int main(int argc, char** argv) {
    try { return run(argc, argv); }
    catch (const std::exception& e) {
        std::fprintf(stderr, "parakeetcpp-bench: %s\n", e.what());
        return 1;
    }
}
