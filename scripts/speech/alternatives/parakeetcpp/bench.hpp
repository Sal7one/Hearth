#pragma once
#include "parakeet_capi.h"
#include "ggml_graph.hpp"

#include <algorithm>
#include <charconv>
#include <cstdint>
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
#if defined(__ANDROID__) && defined(__aarch64__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

namespace {
double ms(clockid_t clock) {
    timespec t{};
    if (clock_gettime(clock, &t)) throw std::runtime_error("clock_gettime failed");
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

// Same 16 kHz mono PCM16 input contract as Hearth's Android comparator.
std::vector<float> readWav(const std::string& id) {
    if (id.empty() || id.size() > 240 ||
        id.find_first_not_of("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz._-") != std::string::npos)
        throw std::runtime_error("Invalid clip ID");
    std::ifstream in("wavs/" + id + ".wav", std::ios::binary);
    char h[44]{};
    in.read(h, sizeof h);
    uint32_t bytes = 0;
    std::memcpy(&bytes, h + 40, sizeof bytes);
    if (!in || std::memcmp(h, "RIFF", 4) || std::memcmp(h+8, "WAVEfmt ", 8) ||
        std::memcmp(h+16, "\x10\0\0\0\1\0\1\0\x80\x3e\0\0", 12) ||
        std::memcmp(h+32, "\2\0\x10\0data", 8) || !bytes || bytes % 2 || bytes > 60 * 16000 * 2)
        throw std::runtime_error("Expected canonical mono 16 kHz PCM16 WAV up to 60s for " + id);
    std::vector<int16_t> pcm(bytes / 2);
    if (!in.read(reinterpret_cast<char*>(pcm.data()), bytes)) throw std::runtime_error("Truncated WAV for " + id);
    std::vector<float> audio(pcm.size());
    std::transform(pcm.begin(), pcm.end(), audio.begin(), [](int16_t v) { return v / 32768.f; });
    return audio;
}

std::string consume(parakeet_ctx* ctx, char* value) {
    if (!value) throw std::runtime_error(parakeet_capi_last_error(ctx));
    std::unique_ptr<char, decltype(&parakeet_capi_free_string)> guard(value, parakeet_capi_free_string);
    return std::string(value);
}

} // namespace
