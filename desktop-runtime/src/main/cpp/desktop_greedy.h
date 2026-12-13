#pragma once

#include <cmath>
#include <cstdint>
#include <stdexcept>
#if defined(__aarch64__) && defined(__ARM_NEON)
#include <arm_neon.h>
#endif

namespace hearth {
// These contexts expose full vocabulary logits with no sampling filters.
// Match llama.cpp's greedy sampler, including the first token on a tie.
inline int32_t greedyToken(const float* scores, int32_t count) {
    if (!scores || count <= 0) throw std::runtime_error("Translation decoder returned no logits");
    int32_t best = 0;
    int32_t i = 1;
#if defined(__aarch64__) && defined(__ARM_NEON)
    if (count >= 16 && !std::isnan(scores[0])) {
        const int32_t end = count - count % 16;
        auto a = vdupq_n_f32(scores[0]), b = a, c = a, d = a;
        for (i = 0; i < end; i += 16) {
            a = vmaxnmq_f32(a, vld1q_f32(scores + i));
            b = vmaxnmq_f32(b, vld1q_f32(scores + i + 4));
            c = vmaxnmq_f32(c, vld1q_f32(scores + i + 8));
            d = vmaxnmq_f32(d, vld1q_f32(scores + i + 12));
        }
        const float maximum = vmaxvq_f32(vmaxq_f32(vmaxq_f32(a, b), vmaxq_f32(c, d)));
        const auto target = vdupq_n_f32(maximum);
        for (int32_t j = 0; j < end; j += 4) {
            if (vmaxvq_u32(vceqq_f32(vld1q_f32(scores + j), target))) {
                best = j;
                while (best < j + 3 && scores[best] != maximum) ++best;
                break;
            }
        }
    }
#endif
    for (; i < count; ++i) if (scores[i] > scores[best]) best = i;
    return best;
}
}
