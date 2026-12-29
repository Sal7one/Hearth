#ifndef HEARTH_ARM_CPU_FEATURES_H
#define HEARTH_ARM_CPU_FEATURES_H

#if defined(__linux__) && defined(__aarch64__)
#include <sys/auxv.h>
#endif

namespace stt {

// Linux arm64 AT_HWCAP bits (asm/hwcap.h), named here so host tests can check them.
// The kernel only reports a feature that every core of a big.LITTLE chip has.
namespace arm_hwcap {
inline constexpr unsigned long kCrc32 = 1ul << 7;
inline constexpr unsigned long kAtomics = 1ul << 8;
inline constexpr unsigned long kRoundingDoubleMultiply = 1ul << 12;
inline constexpr unsigned long kDotProduct = 1ul << 20;
// AT_HWCAP2, not AT_HWCAP. The same bit in AT_HWCAP denotes something else.
inline constexpr unsigned long kHwcap2I8mm = 1ul << 13;
}

// Everything the compiler may emit for -march=armv8.2-a+dotprod. Checking
// the dot product alone would still let another 8.2 instruction crash the app.
inline constexpr unsigned long kArmV82DotProduct =
    arm_hwcap::kCrc32 | arm_hwcap::kAtomics | arm_hwcap::kRoundingDoubleMultiply |
    arm_hwcap::kDotProduct;

inline constexpr bool runsArmV82DotProduct(unsigned long hwcap) {
    return (hwcap & kArmV82DotProduct) == kArmV82DotProduct;
}

inline constexpr bool runsArmV82I8mm(unsigned long hwcap, unsigned long hwcap2) {
    return runsArmV82DotProduct(hwcap) && (hwcap2 & arm_hwcap::kHwcap2I8mm);
}

inline bool deviceRunsArmV82I8mm() {
#if defined(__linux__) && defined(__aarch64__)
    return runsArmV82I8mm(getauxval(AT_HWCAP), getauxval(AT_HWCAP2));
#else
    return false;
#endif
}

inline bool deviceRunsArmV82DotProduct() {
#if defined(__linux__) && defined(__aarch64__)
    return runsArmV82DotProduct(getauxval(AT_HWCAP));
#else
    return false;
#endif
}

} // namespace stt

#endif // HEARTH_ARM_CPU_FEATURES_H
