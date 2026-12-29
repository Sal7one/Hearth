// Android-only native comparator. Match the six hearthbench columns, with one
// utterance per transcribe_run and one resident model per process.
#include "recognizer.h"
#include "wav.h"
#include <cstdio>
#include <cstring>
#include <ctime>
#include <fstream>
#include <stdexcept>
#include <string>
#include <sys/resource.h>
#include <vector>

namespace {
double ms(clockid_t clock) {
    timespec t{};
    if (clock_gettime(clock, &t) != 0) throw std::runtime_error("Clock unavailable");
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

void run(const char* path, int threads, const char* order) {
    std::string lang, line;
    std::vector<std::string> keys;
    std::ifstream rows(order);
    while (std::getline(rows, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        const auto tab = line.find('\t');
        if (tab == std::string::npos || !tab || tab > 240)
            throw std::runtime_error("Invalid order.tsv row");
        if (line.find('\0') != std::string::npos) throw std::invalid_argument("Invalid order.tsv field");
        if (keys.empty()) lang = line.substr(tab + 1);
        if (lang != line.substr(tab + 1)) throw std::runtime_error("Use one language per process");
        keys.emplace_back(line.substr(0, tab));
    }
    if (!rows.eof() || keys.empty()) throw std::runtime_error("Cannot read a non-empty order.tsv");

    gigacanary::initialize();
    const double begin = ms(CLOCK_MONOTONIC);
    gigacanary::Recognizer engine(path, lang.c_str(), threads);
    const double load_ms = ms(CLOCK_MONOTONIC) - begin;
    std::fprintf(stderr, "backend=%s variant=%s revision=%s execution=CPU dotprod=%d language=%s threads_requested=%d\n",
                 engine.family.c_str(), engine.variant.c_str(), TCPP_PIN, DOTPROD, lang.c_str(), threads);
    for (const auto& key : keys) {
        auto samples = wav(key);
        const double wall = ms(CLOCK_MONOTONIC), cpu = ms(CLOCK_PROCESS_CPUTIME_ID);
        auto text = engine.decode(samples);
        for (auto& c : text) if (c == '\t' || c == '\r' || c == '\n') c = ' ';
        rusage usage{};
        if (getrusage(RUSAGE_SELF, &usage)) throw std::runtime_error("getrusage failed");
        std::printf("%s\t%.1f\t%.1f\t%.1f\t%ld\t%s\n", key.c_str(), ms(CLOCK_MONOTONIC) - wall,
                    ms(CLOCK_PROCESS_CPUTIME_ID) - cpu, load_ms, usage.ru_maxrss, text.c_str());
        std::fflush(stdout);
    }
}
} // namespace

int main(int argc, char** argv) {
    try {
        if (argc != 4 || std::strlen(argv[2]) != 1 || *argv[2] < '1' || *argv[2] > '8')
            throw std::invalid_argument("Usage: gigabench MODEL.gguf THREADS(1..8) order.tsv");
        run(argv[1], *argv[2] - '0', argv[3]);
        return 0;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "gigabench: %s\n", e.what());
        return 1;
    }
}
