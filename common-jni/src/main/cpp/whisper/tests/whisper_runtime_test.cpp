#include "../whisper_runtime.h"
#include <iostream>
#include <string>

// Usage: whisper_runtime_test MATCHING_LIBRARY OTHER_REVISION_LIBRARY
int main(int argc, char** argv) {
    if (argc != 3) return 2;
    int checks = 0, failures = 0;
    auto check = [&](bool condition) {
        ++checks;
        if (!condition) { ++failures; std::cerr << "FAIL check " << checks << '\n'; }
    };
    const char* symbol = "hearth_whisper_dotprod_api_v1";
    const auto* api = stt::WhisperRuntime::openCpuVariant(argv[1], symbol);
    check(api && std::string(api->deviceDescription()) == "fixture");
    // Each of these must leave the caller on the portable build.
    check(!stt::WhisperRuntime::openCpuVariant(argv[2], symbol));
    check(!stt::WhisperRuntime::openCpuVariant(argv[1], "hearth_whisper_missing_v1"));
    check(!stt::WhisperRuntime::openCpuVariant("libhearth_whisper_absent.so", symbol));
    if (failures) return 1;
    std::cout << "whisper_runtime_test: " << checks << " checks PASS\n";
    return 0;
}
