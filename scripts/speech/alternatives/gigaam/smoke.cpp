// Exercise the actual shared library and model, including speech ending by
// silence and by finish, without a microphone or a UI.
#include "speech/backend_abi.h"
#include "wav.h"
#include <cmath>
#include <limits>
#include <memory>
#include <string_view>
#if defined(_WIN32)
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#else
#include <dlfcn.h>
#endif

namespace {
void require(bool ok, const char* reason) {
    if (!ok) throw std::runtime_error(reason);
}

void test(const HearthSpeechBackend& api, const char* path, const char* lang, const char* id) {
    require(api.abi_version == HEARTH_SPEECH_ABI_VERSION && api.size == sizeof(api) &&
            std::string_view(api.id) == "gigacanary" && std::string_view(api.revision) == TCPP_PIN,
            "Unexpected backend or revision");
    HearthSpeechConfig cfg{sizeof(cfg), path, "", "", "", "", lang, 4, 0, 15000, 600, -45.f, "cpu", ""};
    void* raw = nullptr;
    auto bad = cfg;
    bad.acceleration = "vulkan";
    require(api.create(&bad, &raw) && !raw && *api.last_error(), "Unexpected GPU fallback");
    bad = cfg;
    bad.language = "zz";
    require(api.create(&bad, &raw) && !raw && *api.last_error(), "Unsupported language accepted");
    if (api.create(&cfg, &raw)) throw std::runtime_error(api.last_error());
    std::unique_ptr<void, decltype(api.destroy)> instance(raw, api.destroy);
    require(raw && api.execution_info(raw) && *api.execution_info(raw), "Missing backend detail");
    const float invalid = std::numeric_limits<float>::quiet_NaN();
    require(api.push(raw, &invalid, 1) && *api.last_error(), "NaN accepted");
    auto audio = wav(id);
    float peak = 0;
    for (const auto sample : audio) peak = std::max(peak, std::abs(sample));
    if (peak >= 0.0001f && peak <= 0.5f)
        for (auto& sample : audio) sample *= 0.9f / peak;
    std::vector<float> silence(16000);
    std::string reference;
    for (int pass = 0; pass < 4; ++pass) {
        require(!api.reset(raw), "Reset failed");
        int64_t accepted = 0, last = 0;
        std::string text;
        auto drain = [&] {
            HearthSpeechResult row{};
            int available = 0;
            while (true) {
                require(!api.next(raw, &row, &available), "Read failed");
                if (!available) break;
                require(row.is_final && row.text && *row.text && row.language &&
                        std::string_view(row.language) == lang && last < row.audio_end_samples &&
                        row.audio_end_samples <= accepted, "Duplicate or malformed result");
                last = row.audio_end_samples;
                if (!text.empty()) text += ' ';
                text += row.text;
            }
        };
        auto feed = [&](const std::vector<float>& samples) {
            for (size_t i = 0; i < samples.size(); i += 320) {
                const size_t size = std::min<size_t>(320, samples.size() - i);
                if (api.push(raw, samples.data() + i, size)) throw std::runtime_error(api.last_error());
                accepted += static_cast<int64_t>(size);
                drain();
            }
        };
        if (pass != 2) feed(audio);
        if (pass == 1 || pass == 2) feed(silence);
        if (pass == 1) require(!text.empty(), "No endpoint on silence");
        if (api.finish(raw)) throw std::runtime_error(api.last_error());
        drain();
        require(api.finish(raw) && api.push(raw, silence.data(), 320), "Accepted input after finish");
        if (pass == 0) reference = text;
        if (pass == 3) require(text == reference, "Same clip changed after reset");
        if (pass == 2) require(text.empty(), "Unexpected speech after reset");
        else require(!text.empty(), "Missing transcript");
        std::printf("pass=%d end=%lld text=%s\n", pass, static_cast<long long>(last), text.c_str());
    }
    std::printf("PASS %s\n", api.execution_info(raw));
}
} // namespace

int main(int argc, char** argv) {
    try {
        require(argc == 5, "Usage: gigasmoke ./LIB MODEL.gguf LANGUAGE ID");
#if defined(_WIN32)
        auto library = LoadLibraryA(argv[1]);
        require(library != nullptr, "Missing library");
        auto entry = reinterpret_cast<HearthSpeechEntry>(GetProcAddress(library, "hearth_speech_backend_v1"));
#else
        auto library = dlopen(argv[1], RTLD_LOCAL | RTLD_NOW);
        if (!library) throw std::runtime_error(dlerror());
        auto entry = reinterpret_cast<HearthSpeechEntry>(dlsym(library, "hearth_speech_backend_v1"));
#endif
        require(entry && entry(), "Missing entry point");
        test(*entry(), argv[2], argv[3], argv[4]);
        return 0;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "gigasmoke: %s\n", e.what());
        return 1;
    }
}
