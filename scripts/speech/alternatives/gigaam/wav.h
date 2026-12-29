#pragma once
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

inline std::vector<float> wav(const std::string& key) {
    if (key.empty() || key.size() > 240 ||
        key.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-") != std::string::npos)
        throw std::invalid_argument("Invalid WAV id");
    std::ifstream in("wavs/" + key + ".wav", std::ios::binary);
    unsigned char header[44]{};
    in.read(reinterpret_cast<char*>(header), sizeof header);
    uint32_t bytes = 0, riff = 0;
    std::memcpy(&bytes, header + 40, 4);
    std::memcpy(&riff, header + 4, 4);
    if (!in || std::memcmp(header, "RIFF", 4) || std::memcmp(header+8, "WAVEfmt ", 8) ||
        std::memcmp(header+16, "\x10\0\0\0\1\0\1\0\x80\x3e\0\0\0\x7d\0\0", 16) ||
        std::memcmp(header+32, "\2\0\x10\0data", 8) ||
        !bytes || bytes % 2 || bytes > 60 * 32000 || riff != bytes + 36)
        throw std::runtime_error("Expected 16 kHz mono PCM16 WAV up to 60s: " + key);
    std::vector<int16_t> pcm(bytes / 2);
    if (!in.read(reinterpret_cast<char*>(pcm.data()), bytes) || in.peek() != EOF)
        throw std::runtime_error("WAV size mismatch: " + key);
    std::vector<float> values(pcm.size());
    std::transform(pcm.begin(), pcm.end(), values.begin(), [](int16_t x) { return x / 32768.f; });
    return values;
}
