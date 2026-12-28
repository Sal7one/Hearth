#pragma once

#include <string_view>

namespace stt::whisper {

// Only the pinned, multilingual Small Q5_1 model has been evaluated with
// these windows. In particular, short windows made Tiny repeat words.
inline constexpr bool isEnglishSmall(std::string_view verifiedSha256, std::string_view language) {
    return verifiedSha256 == "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb" &&
           language == "en";
}

// Android batch/final passes. Return Whisper's default (0) for other
// models, language detection and clips outside the measured range.
inline constexpr int englishSmallContext(std::string_view verifiedSha256,
                                         std::string_view language, int samples) {
    if (!isEnglishSmall(verifiedSha256, language) || samples < 2 * 16000 || samples > 16 * 16000) return 0;

    // At 16 kHz each encoder frame spans 320 samples. Preserve all audio
    // plus a silence margin, rounded up to a 64-frame block. Longer utterances
    // need more padding. See Hex's Android benchmark, "Long clips and the
    // encoder window" (anomalyco/hex, 02da46d).
    const int frames = (samples + 319) / 320;
    const int margin = samples <= 8 * 16000 ? 192 : 640;
    const int padded = ((frames + margin + 63) / 64) * 64;
    return samples <= 8 * 16000 && padded > 512 ? 512 : padded;
}

} // namespace stt::whisper
