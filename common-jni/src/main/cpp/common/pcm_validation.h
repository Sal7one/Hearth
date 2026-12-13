#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>

namespace stt::pcm {
namespace detail {
inline bool withinMagnitude(const float* samples, std::size_t count, std::uint32_t limit) noexcept {
    static_assert(sizeof(float) == 4 && std::numeric_limits<float>::is_iec559);
    // Absolute IEEE 754 bit patterns sort by magnitude, with infinity and NaNs above finite values.
    std::uint32_t invalid = 0;
    for (std::size_t i = 0; i < count; ++i) {
        std::uint32_t bits;
        std::memcpy(&bits, samples + i, sizeof(bits));
        invalid |= (bits & 0x7fffffffU) > limit;
    }
    return invalid == 0;
}
}

inline bool finite(const float* samples, std::size_t count) noexcept {
    return detail::withinMagnitude(samples, count, 0x7f7fffffU);
}

inline bool normalized(const float* samples, std::size_t count) noexcept {
    return detail::withinMagnitude(samples, count, 0x3f800000U);
}
}
