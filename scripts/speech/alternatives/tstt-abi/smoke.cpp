// Host smoke test using actual .tstt weights and Hearth's public FLEURS sample.
#include "speech/backend_abi.h"
#include "speech/tstt/versions.h"
#include "tstt.h"
#include <algorithm>
#include <cassert>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <string>
#include <vector>

extern "C" const HearthSpeechBackend* hearth_speech_backend_v1();

int main(int argc, char** argv) {
    assert(argc == 3 && "usage: smoke MODEL.tstt FLEURS-EN-1994.wav");
    const auto& api = *hearth_speech_backend_v1();
    assert(api.abi_version == HEARTH_SPEECH_ABI_VERSION && api.size == sizeof(api));
    assert(!strcmp(api.id, "tstt") && !strcmp(api.revision, HEARTH_TSTT_REVISION));
    float* audio = nullptr;
    int samples = 0;
    assert(tstt_read_wav(argv[2], &audio, &samples) == 0 && samples > 16000);
    // Match Hearth Bench's peak normalization. The bundled sample is quieter
    // than the speech gate before this step.
    double peak = 0;
    for (int i = 0; i < samples; ++i) peak = std::max(peak, std::abs(double(audio[i])));
    if (peak >= 0.0001 && peak <= 0.5)
        for (int i = 0; i < samples; ++i)
            audio[i] = static_cast<int>(audio[i] * 32768.0 * 0.9 / peak) / 32768.f;
    HearthSpeechConfig config{sizeof(config), argv[1], "", "", "", "", "en",
                              2, 3, 12000, 600, -45.f, "cpu", ""};
    auto reject = [&](const HearthSpeechConfig& bad) {
        void* instance = nullptr;
        assert(api.create(&bad, &instance) && !instance && *api.last_error());
    };
    auto bad = config;
    bad.acceleration = "vulkan";
    reject(bad);
    bad = config;
    bad.model = argv[2]; // a real file, wrong format
    reject(bad);
    bad = config;
    bad.language = "zz";
    reject(bad);
    bad = config;
    bad.num_threads = 0;
    reject(bad);

    void* instance = nullptr;
    assert(!api.create(&config, &instance));
    assert(instance && strstr(api.execution_info(instance), "kernels="));
    std::printf("%s\n", api.execution_info(instance));
    const float invalid = std::numeric_limits<float>::quiet_NaN();
    assert(api.push(instance, &invalid, 1));
    assert(!api.reset(instance));
    std::vector<float> quiet(16000);
    HearthSpeechResult result{};
    int available = -1;
    auto empty = [&] { assert(!api.next(instance, &result, &available) && !available); };
    assert(!api.push(instance, quiet.data(), quiet.size()));
    assert(!api.finish(instance));
    empty();

    // Each path must deliver exactly one final. Exercise frame splits, the
    // source clock after reset, and the final emitted before explicit finish.
    for (bool silence : {false, true}) {
        assert(!api.reset(instance));
        const int step = silence ? 617 : 1600;
        for (int offset = 0; offset < samples; offset += step)
            assert(!api.push(instance, audio + offset, std::min(step, samples - offset)));
        if (silence) assert(!api.push(instance, quiet.data(), quiet.size()));
        else assert(!api.finish(instance));
        assert(!api.next(instance, &result, &available) && available);
        assert(result.size == sizeof(result) && result.is_final == 1);
        assert(!strcmp(result.language, "en") && result.text);
        std::string words;
        for (const unsigned char c : std::string(result.text)) {
            if (std::isalpha(c)) words += static_cast<char>(std::tolower(c));
            else if (std::isspace(c)) words += ' ';
        }
        assert(words == "needless to say if you know a romance language it will be easier for you to learn portuguese");
        assert(result.audio_end_samples > 0 &&
               result.audio_end_samples <= samples + (silence ? 16000 : 0));
        std::printf("%s %lld %s\n", silence ? "pause" : "finish",
                    static_cast<long long>(result.audio_end_samples), result.text);
        empty();
        if (silence) assert(!api.finish(instance));
        empty();
        assert(api.finish(instance) && api.push(instance, audio, 320));
    }
    api.destroy(instance);
    std::free(audio);
}
