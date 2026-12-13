#include "audio_utils.h"

#include <array>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <limits>

int main() {
    using stt::AudioStatus;
    using stt::AudioUtils;

    const float finite[] = {-1.0f, 0.0f, 0.5f, 1.0f};
    assert(AudioUtils::validateFinitePcm(finite, 4) == AudioStatus::OK);
    assert(AudioUtils::validateFinitePcm(nullptr, 0) == AudioStatus::OK);
    assert(AudioUtils::validateFinitePcm(nullptr, 1) == AudioStatus::INVALID_ARGUMENT);

    const float nanFrame[] = {0.1f, std::numeric_limits<float>::quiet_NaN(), 0.2f};
    const float infFrame[] = {0.1f, std::numeric_limits<float>::infinity(), 0.2f};
    assert(AudioUtils::validateFinitePcm(nanFrame, 3) == AudioStatus::NON_FINITE);
    assert(AudioUtils::validateFinitePcm(infFrame, 3) == AudioStatus::NON_FINITE);
    assert(AudioUtils::validateFinitePcm(finite, 4) == AudioStatus::OK);

    std::array<float, 67> samples{};
    const float tooLarge = std::nextafter(1.f, 2.f);
    for (const auto value : {0.f, -0.f, 1.f, -1.f, tooLarge, -tooLarge, std::numeric_limits<float>::max(),
                             std::numeric_limits<float>::denorm_min(), std::numeric_limits<float>::infinity(),
                             -std::numeric_limits<float>::infinity(), std::numeric_limits<float>::quiet_NaN()}) {
        for (std::size_t i = 1; i < samples.size(); ++i) {
            samples[i] = value;
            assert(stt::pcm::finite(samples.data() + 1, 66) == std::isfinite(value));
            assert(stt::pcm::normalized(samples.data() + 1, 66) == (std::isfinite(value) && std::abs(value) <= 1.f));
            samples[i] = 0.f;
        }
    }
    std::puts("audio_utils_ingress: PASS");
}
