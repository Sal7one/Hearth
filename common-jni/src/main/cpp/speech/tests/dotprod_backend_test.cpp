#include "../backend_registry.h"
#include "../speech_session.h"
#include <cstdlib>
#include <iostream>
#include <unistd.h>

// The script builds libhearth_nemotron with a matching _dotprod copy, libhearth_audar
// with one from another revision and libhearth_owsm with none.
int main(int argc, char** argv) {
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
    check(info("nemotron_3_5", false) == "CPU · fixture"); // baseline bypasses previously cached dotprod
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
    const bool fast = argc == 2 && std::string(argv[1]) == "packed";
    const std::string standard = "CPU · fixture · ARMv8.2 dot product";
    const std::string packed = "CPU · packed fixture · ARM I8MM packed Q8";
    for (const auto id : {"cohere_v2", "nemotron_3_5"}) {
        char path[] = "/tmp/hearth-model-XXXXXX";
        int fd = ::mkstemp(path);
        if (fd < 0) return 1;
        const auto size = std::string(id) == "cohere_v2" ? 527797280 : 741548352;
        const auto& api = loadBackend(id, "cpu", true);
        HearthSpeechConfig cfg{};
        cfg.size = sizeof(cfg);
        cfg.model = path;
        cfg.acceleration = "cpu";
        cfg.num_threads = 4;
        auto selected = [&] { return SpeechNativeSession(api, cfg, true).executionInfo(); };
        check(selected() == standard); // empty or unrecognized checkpoint
        check(::ftruncate(fd, size) == 0); // sparse stand-in for Android and Quest model names
        check(selected() == (fast ? packed : standard));
        // A same-size custom import has no catalog approval, even after a verified session.
        check(SpeechNativeSession(api, cfg, false).executionInfo() == standard);
        check(SpeechNativeSession(api, cfg).executionInfo() == standard);
        check(SpeechNativeSession(loadBackend(id, "cpu", false), cfg, true).executionInfo() == "CPU · fixture");
        cfg.encoder = "paired-speakers.gguf";
        check(selected() == standard);
        cfg.encoder = "";
        cfg.acceleration = "vulkan";
        check(selected() == standard);
        cfg.acceleration = "cpu";
        cfg.num_threads = 8;
        check(selected() == standard); // rejected packed initialization
        cfg.num_threads = 4;
        check(selected() == (fast ? packed : standard)); // no failed-create cache or poisoned baseline
        check(::ftruncate(fd, size - 1) == 0);
        check(selected() == standard); // loading a packed plugin doesn't alter other sessions
        check(::close(fd) == 0);
        check(::unlink(path) == 0);
    }
    if (failures) return 1;
    std::cout << "dotprod_backend_test: " << (argc == 2 ? argv[1] : "baseline") << " " << checks << " checks PASS\n";
    return 0;
}
