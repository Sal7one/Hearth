// Whole-clip CPU comparison with the same six TSV columns as hearthbench.
#ifdef HEARTH_XASR
#include "xasr.h"
#else
#include "parakeet.h"
#endif

#include <algorithm>
#include <array>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <fstream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>
#include <sys/resource.h>
#include <vector>

namespace {
double millis(clockid_t id) {
    timespec result{};
    if (clock_gettime(id, &result)) throw std::runtime_error("clock_gettime failed");
    return result.tv_sec * 1000.0 + result.tv_nsec * 1e-6;
}

// Canonical, little-endian WAV files produced by hex-compare/fixtures.py.
std::vector<float> read_wav(const std::string &id) {
    if (id.empty() || id.size() > 240 ||
        id.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.-")
            != std::string::npos)
        throw std::runtime_error("Invalid clip id");
    std::ifstream file("wavs/" + id + ".wav", std::ios::binary);
    std::array<char, 44> header{};
    file.read(header.data(), header.size());
    uint32_t bytes = 0, riff_size = 0;
    std::memcpy(&bytes, header.data() + 40, 4);
    std::memcpy(&riff_size, header.data() + 4, 4);
    if (!file || std::memcmp(header.data(), "RIFF", 4) ||
        std::memcmp(header.data() + 8, "WAVEfmt \x10\0\0\0\1\0\1\0\x80\x3e\0\0\0\x7d\0\0\2\0\x10\0data", 32) ||
        !bytes || bytes % 2 || bytes > 16000 * 2 * 60 || riff_size != bytes + 36)
        throw std::runtime_error("Expected 16 kHz mono PCM16 WAV up to 60 s: " + id);
    std::vector<int16_t> pcm(bytes / 2);
    if (!file.read(reinterpret_cast<char *>(pcm.data()), bytes) || file.peek() != EOF)
        throw std::runtime_error("Incorrect WAV length: " + id);
    std::vector<float> samples(pcm.size());
    std::transform(pcm.begin(), pcm.end(), samples.begin(), [](int16_t v) { return v / 32768.f; });
    return samples;
}
} // namespace

int main(int argc, char **argv) try {
#ifdef HEARTH_XASR
    if (argc != 4 && argc != 5)
        throw std::runtime_error("usage: crispasr-xbench MODEL.gguf THREADS order.tsv [160|480|960|1920]");
    const std::string decoder = argc == 5 ? argv[4] : "480";
    if (decoder != "160" && decoder != "480" && decoder != "960" && decoder != "1920")
        throw std::runtime_error("Unknown X-ASR chunk size");
    auto params = xasr_context_default_params();
    params.chunk_ms = std::stoi(decoder);
    using Context = xasr_context;
    const auto init = xasr_init_from_file;
    const auto release = xasr_free;
    const auto decode = xasr_transcribe;
    constexpr bool bilingual = true;
#else
    if (argc != 4 && argc != 5)
        throw std::runtime_error("usage: crispasr-bench MODEL.gguf THREADS order.tsv [tdt|ctc]");
    const std::string decoder = argc == 5 ? argv[4] : "tdt";
    if (decoder != "tdt" && decoder != "ctc") throw std::runtime_error("Unknown decoder");
    auto params = parakeet_context_default_params();
    using Context = parakeet_context;
    const auto init = parakeet_init_from_file;
    const auto release = parakeet_free;
    const auto decode = parakeet_transcribe;
    constexpr bool bilingual = false;
#endif
    std::size_t end = 0;
    const int threads = std::stoi(argv[2], &end);
    if (end != std::strlen(argv[2]) || threads < 1 || threads > 16)
        throw std::runtime_error("Expected 1..16 threads");
    std::ifstream order(argv[3]);
    std::vector<std::string> ids;
    std::string first_language;
    for (std::string line; std::getline(order, line);) {
        std::istringstream fields(line);
        std::string id, language, extra;
        if (!(fields >> id)) continue;
        if (!(fields >> language) || (language != "en" && !(bilingual && language == "zh")) || (fields >> extra))
            throw std::runtime_error("Expected clip ID and supported language on each line");
        if (first_language.empty()) first_language = language;
        if (language != first_language) throw std::runtime_error("Use one language per process");
        ids.push_back(id);
    }
    if (!order.eof() || ids.empty()) throw std::runtime_error("Missing or empty order file");
    params.n_threads = threads;
    params.verbosity = 0;
    params.use_gpu = false;
    const double start = millis(CLOCK_MONOTONIC);
    std::unique_ptr<Context, decltype(release)> model(init(argv[1], params), release);
    if (!model) throw std::runtime_error("CrispASR model load failed");
#ifndef HEARTH_XASR
    if (decoder == "ctc" && !parakeet_has_ctc(model.get()))
        throw std::runtime_error("The selected model has no CTC head");
    parakeet_set_ctc_mode(model.get(), decoder == "ctc");
#endif
    const double load = millis(CLOCK_MONOTONIC) - start;
    std::fprintf(stderr, "CrispASR CPU threads=%d decoder=%s mode=whole-clip\n", threads, decoder.c_str());
    for (const auto &id : ids) {
        const auto clip = read_wav(id);
        const double wall = millis(CLOCK_MONOTONIC);
        const double cpu = millis(CLOCK_PROCESS_CPUTIME_ID);
        std::unique_ptr<char, decltype(&std::free)> result(
            decode(model.get(), clip.data(), static_cast<int>(clip.size())), std::free);
        if (!result) throw std::runtime_error("CrispASR decode failed: " + id);
        const double elapsed = millis(CLOCK_MONOTONIC) - wall;
        const double process = millis(CLOCK_PROCESS_CPUTIME_ID) - cpu;
        std::string text(result.get());
        for (char &c : text) if (c == '\t' || c == '\n' || c == '\r') c = ' ';
        rusage usage{};
        if (getrusage(RUSAGE_SELF, &usage)) throw std::runtime_error("getrusage failed");
        std::printf("%s\t%.1f\t%.1f\t%.1f\t%ld\t%s\n", id.c_str(), elapsed, process, load,
                    usage.ru_maxrss, text.c_str());
        std::fflush(stdout);
    }
    return 0;
} catch (const std::exception &error) {
    std::fprintf(stderr, "%s\n", error.what());
    return 1;
}
