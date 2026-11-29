#pragma once

#include "ocr_geometry.h"
#include <array>

namespace hearth::ocr {

/** Scratch space for an OCR session's sequence of detector and recognizer inputs. */
class PaddleInput {
public:
    float* prepare(const uint32_t* pixels, int width, int height, const Box& box,
                   int tensorWidth, int tensorHeight, int contentWidth, bool detector) {
        const auto planeSize = static_cast<size_t>(tensorWidth) * tensorHeight;
        if (values.size() < 3 * planeSize) values.resize(3 * planeSize);

        columns.resize(contentWidth);
        for (int x = 0; x < contentWidth; ++x) {
            columns[x] = sample(x, box.x, box.width, contentWidth, width);
        }

        for (int y = 0; y < tensorHeight; ++y) {
            const auto row = sample(y, box.y, box.height, tensorHeight, height);
            const auto* top = pixels + row.lower * width;
            const auto* bottom = pixels + row.upper * width;
            auto* output = values.data() + static_cast<size_t>(y) * tensorWidth;
            for (int x = 0; x < contentWidth; ++x) {
                const auto& col = columns[x];
                const uint32_t tl = top[col.lower], tr = top[col.upper];
                const uint32_t bl = bottom[col.lower], br = bottom[col.upper];
                // Publisher DecodeImage uses BGR for both stages.
                for (int channel = 0; channel < 3; ++channel) {
                    const int shift = channel * 8;
                    const float v = (unit[(tl >> shift) & 255] * col.lowerWeight +
                                     unit[(tr >> shift) & 255] * col.upperWeight) * row.lowerWeight +
                                    (unit[(bl >> shift) & 255] * col.lowerWeight +
                                     unit[(br >> shift) & 255] * col.upperWeight) * row.upperWeight;
                    output[static_cast<size_t>(channel) * planeSize + x] =
                        detector ? (v - mean[channel]) / deviation[channel] : (v - .5f) * 2;
                }
            }
            for (int channel = 0; channel < 3; ++channel) {
                const auto start = output + static_cast<size_t>(channel) * planeSize + contentWidth;
                std::fill_n(start, tensorWidth - contentWidth, 0.f);
            }
        }
        return values.data();
    }

private:
    struct Sample {
        int lower, upper;
        float lowerWeight, upperWeight;
    };

    static Sample sample(int index, int offset, int extent, int output, int input) {
        const float position = std::clamp(offset + (index + .5f) * extent / output - .5f,
                                          0.f, static_cast<float>(input - 1));
        const int lower = static_cast<int>(position);
        const float fraction = position - lower;
        return {lower, std::min(lower + 1, input - 1), 1.f - fraction, fraction};
    }

    inline static constexpr auto unit = [] {
        std::array<float, 256> table{};
        for (size_t i = 0; i < table.size(); ++i) table[i] = static_cast<float>(i) / 255.f;
        return table;
    }();
    inline static constexpr float mean[]{.485f, .456f, .406f};
    inline static constexpr float deviation[]{.229f, .224f, .225f};
    std::vector<Sample> columns;
    std::vector<float> values;
};

}
