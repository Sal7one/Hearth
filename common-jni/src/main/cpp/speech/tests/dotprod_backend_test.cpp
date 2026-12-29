#include "../backend_registry.h"
#include "../speech_session.h"
#include <iostream>

// The script builds libhearth_nemotron with a matching _dotprod copy, libhearth_audar
// with one from another revision and libhearth_owsm with none.
int main() {
    using namespace stt::speech;
    int checks = 0, failures = 0;
    auto check = [&](bool condition) {
        ++checks;
        if (!condition) { ++failures; std::cerr << "FAIL check " << checks << '\n'; }
    };
    auto info = [](const char* id, bool dotProductCpu) {
        HearthSpeechConfig config{};
        return SpeechNativeSession(loadBackend(id, "cpu", dotProductCpu), config).executionInfo();
    };
    check(info("nemotron_3_5", true) == "CPU · fixture · ARMv8.2 dot product");
    check(info("nemotron_3_5", true) == "CPU · fixture · ARMv8.2 dot product"); // already loaded
    check(info("audar_mtmd", true) == "CPU · fixture");
    check(info("owsm", false) == "CPU · fixture");
    // With no usable library at all, the error names the baseline.
    try { info("transcribepsy", true); check(false); }
    catch (const std::runtime_error& error) { check(std::string(error.what()).find("_dotprod") == std::string::npos); }
    // Only these packaged runtimes lack a separate CPU dot-product build.
    for (const auto& spec : speechBackends)
        check(spec.hasDotProductBuild() == (std::string(spec.library) != "libhearth_qwen" &&
                                         std::string(spec.library) != "libhearth_tinyasr" &&
                                         std::string(spec.library) != "libhearth_parakeet" &&
                                         std::string(spec.library) != "libhearth_tstt"));
    if (failures) return 1;
    std::cout << "dotprod_backend_test: " << checks << " checks PASS\n";
    return 0;
}
