#include "arm_cpu_features.h"
#include <iostream>

int main() {
    using namespace stt;
    int checks = 0, failures = 0;
    auto check = [&](bool condition) {
        ++checks;
        if (!condition) { ++failures; std::cerr << "FAIL check " << checks << '\n'; }
    };
    // AT_HWCAP as QEMU 10.2 reports it: Cortex-A53, A57 and A72 on the first
    // line, Cortex-A55 and A76 on the second. The faster build crashes on an A53.
    check(!runsArmV82DotProduct(0x8fbul));
    check(runsArmV82DotProduct(0x119ffbul));
    check(!runsArmV82DotProduct(0));
    check(runsArmV82DotProduct(~0ul));
    check(runsArmV82I8mm(kArmV82DotProduct, 1ul << 13));
    check(!runsArmV82I8mm(~0ul, 0));
    check(!runsArmV82I8mm(~0ul, ~(1ul << 13)));
    check(!runsArmV82I8mm(0, ~0ul));
    // Each required bit matters: losing any one selects the portable build.
    int required = 0;
    for (unsigned bit = 0; bit < 32; ++bit) {
        const unsigned long one = 1ul << bit;
        if (!(kArmV82DotProduct & one)) continue;
        ++required;
        check(!runsArmV82DotProduct(~0ul & ~one));
        check(!runsArmV82I8mm(~0ul & ~one, ~0ul));
    }
    check(required == 4);
#if !defined(__aarch64__)
    check(!deviceRunsArmV82DotProduct());
    check(!deviceRunsArmV82I8mm());
#endif
    if (failures) return 1;
    std::cout << "arm_cpu_features_test: " << checks << " checks PASS\n";
    return 0;
}
