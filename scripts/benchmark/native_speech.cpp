#include "common/audio_utils.h"
#include "common/verified_model_file.h"
#include "speech/speech_session.h"
#include <algorithm>
#include <chrono>
#include <iostream>
#include <stdexcept>
#include <vector>

#if __has_include("common/pcm_validation.h")
#include "common/pcm_validation.h"
#define HEARTH_PCM16_PUSH
#endif

namespace {
using Clock = std::chrono::steady_clock;
volatile uint64_t sink = 0;

template<class F>
void measure(const char* label, size_t iterations, F operation) {
    std::vector<double> times;
    for (int pass = 0; pass < 8; ++pass) {
        const auto start = Clock::now();
        for (size_t i = 0; i < iterations; ++i) sink += operation();
        const auto elapsed = std::chrono::duration<double, std::nano>(Clock::now() - start);
        if (pass > 0) times.push_back(elapsed.count() / iterations);
    }
    std::sort(times.begin(), times.end());
    std::cout << label << " " << times[times.size() / 2] << " ns/call (median)\n";
}

// The backend consumes one sample and emits nothing. This isolates C++ staging from inference.
HearthSpeechBackend quiet{
    HEARTH_SPEECH_ABI_VERSION, sizeof(HearthSpeechBackend), "fixture", "test",
    [](const HearthSpeechConfig*, void** p) { *p = &quiet; return 0; },
    [](void*) {},
    [](void*, const float* block, size_t n) { sink += block[n / 2] > 0; return 0; },
    [](void*, HearthSpeechResult*, int* available) { *available = 0; return 0; },
    [](void*) { return 0; }, [](void*) { return 0; },
    [] { return ""; }, [](void*) { return "CPU"; }
};

void measurePush(size_t count) {
    std::vector<uint8_t> pcm(count * 2);
    for (size_t i = 0; i < pcm.size(); ++i) pcm[i] = static_cast<uint8_t>(i * 73);
    stt::speech::SpeechNativeSession session(quiet, {});
    int64_t offset = 0;
    std::cout << count << " samples ";
    measure("no-event push", 40000, [&] {
#ifdef HEARTH_PCM16_PUSH
        const auto result = session.pushPcm16(pcm.data(), count, offset);
#else
        // Reproduce the PCM conversion in speech_jni.cpp on the pre-optimization checkout.
        std::vector<float> samples(count);
        for (size_t i = 0; i < count; ++i) {
            const int v = pcm[2 * i] | (pcm[2 * i + 1] << 8);
            samples[i] = static_cast<float>(v >= 32768 ? v - 65536 : v) / 32768.f;
        }
        const auto result = session.push(samples.data(), count, offset);
#endif
        offset += count;
        return result.size();
    });
}
}

int main(int argc, char** argv) {
    if (argc != 1 && argc != 3) {
        std::cerr << "Usage: native_speech [model-file expected-sha256]\n";
        return 2;
    }
    for (size_t count : {320, 1600, 16000}) measurePush(count);
    std::vector<float> samples(64000, 0.3f);
    measure("4 s finite check", 4000, [&] {
        samples[sink % samples.size()] = 0.45f;
        return stt::AudioUtils::validateFinitePcm(samples.data(), samples.size()) == stt::AudioStatus::OK;
    });
    if (argc == 3) {
        measure("verified file open", 1, [&] {
            stt::VerifiedModelFile file;
            if (!file.open(argv[1], argv[2])) throw std::runtime_error("Model verification failed");
            return file.observedSha256()[0];
        });
    }
}
