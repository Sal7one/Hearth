// Android shell comparator for the speech.cpp C API. Keep the resident model,
// discard each request, and emit the six columns used by hex-compare/phone.py.
#include <speech.h>
#include <algorithm>
#include <charconv>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <fstream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>
#include <sys/resource.h>

#if defined(__ANDROID__) && defined(HEARTH_DOTPROD)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

namespace {
constexpr int rate = 16000;

void check(speech_status status) {
    if (status != SPEECH_OK)
        throw std::runtime_error("speech.cpp " + std::to_string(status) + ": " + speech_last_error());
}

template<class T, auto release, class Create>
auto makeHandle(Create create) {
    T* raw = nullptr;
    check(create(&raw));
    if (!raw) throw std::runtime_error("Missing speech.cpp handle");
    return std::unique_ptr<T, decltype(release)>(raw, release);
}

int number(const char* arg, int maximum) {
    int n = 0;
    const char* end = arg + std::strlen(arg);
    const auto r = std::from_chars(arg, end, n);
    if (r.ec != std::errc{} || r.ptr != end || n < 1 || n > maximum)
        throw std::runtime_error("Expected a positive integer up to " + std::to_string(maximum));
    return n;
}

double ms(clockid_t id = CLOCK_MONOTONIC) {
    timespec t{};
    if (clock_gettime(id, &t)) throw std::runtime_error("clock_gettime failed");
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

// The same canonical 44-byte-header PCM16 files as the Hearth and Hex runners.
std::vector<float> audio(const std::string& id) {
    if (id.empty() || id.size() > 240 || id.find_first_of("/\\") != std::string::npos ||
        id.find('\0') != std::string::npos)
        throw std::runtime_error("Invalid WAV id");
    std::ifstream in("wavs/" + id + ".wav", std::ios::binary);
    char header[44]{};
    in.read(header, sizeof header);
    uint32_t bytes = 0;
    std::memcpy(&bytes, header + 40, 4);
    if (!in || std::memcmp(header, "RIFF", 4) || std::memcmp(header + 8, "WAVEfmt ", 8) ||
        std::memcmp(header + 16, "\x10\0\0\0\1\0\1\0\x80\x3e\0\0", 12) ||
        std::memcmp(header + 32, "\2\0\x10\0data", 8) ||
        !bytes || bytes % 2 || bytes > 60 * rate * 2)
        throw std::runtime_error("Expected 16 kHz mono PCM16 up to 60s: " + id);
    std::vector<int16_t> pcm(bytes / 2);
    if (!in.read(reinterpret_cast<char*>(pcm.data()), bytes))
        throw std::runtime_error("Truncated WAV: " + id);
    std::vector<float> samples(pcm.size());
    std::transform(pcm.begin(), pcm.end(), samples.begin(), [](int16_t x) { return x / 32768.f; });
    return samples;
}

std::string text(const speech_result* result) {
    if (!result || speech_result_stop(result) != SPEECH_STOP_COMPLETE || !speech_result_text(result))
        throw std::runtime_error("Incomplete recognition");
    return speech_result_text(result);
}

std::string decode(speech_model* model, const std::vector<float>& samples, const std::string& language,
                   int chunkMs, bool verbatim) {
    auto request = makeHandle<speech_request, speech_request_free>(
        [&](auto** p) { return speech_request_new(model, p); });
    if (language != "auto")
        check(speech_request_set_string(request.get(), SPEECH_OPT_LANGUAGE, language.c_str()));
    if (verbatim)
        check(speech_request_set_string(request.get(), SPEECH_OPT_TRANSCRIPT_MODE, "verbatim"));
    if (!chunkMs) {
        check(speech_request_set_audio(request.get(), samples.data(), samples.size(), rate));
        check(speech_transcribe(request.get()));
        return text(speech_request_result(request.get()));
    }
    check(speech_request_set_int(request.get(), SPEECH_OPT_CHUNK_SIZE_MS, chunkMs));
    auto stream = makeHandle<speech_transcription, speech_transcription_free>(
        [&](auto** p) { return speech_transcription_start(request.get(), rate, p); });
    constexpr size_t block = rate / 10;
    for (size_t offset = 0; offset < samples.size(); offset += block)
        check(speech_transcription_push(stream.get(), samples.data() + offset,
                                        std::min(block, samples.size() - offset)));
    check(speech_transcription_end(stream.get()));
    return text(speech_transcription_result(stream.get()));
}

void run(int argc, char** argv) {
    if (argc != 4) throw std::runtime_error("speechcpp-bench MODEL.gguf THREADS order.tsv");
#if defined(__ANDROID__) && defined(HEARTH_DOTPROD)
    const auto features = getauxval(AT_HWCAP);
    if (!(features & HWCAP_ASIMDDP) || !(features & HWCAP_ASIMDHP) || !(features & HWCAP_FPHP))
        throw std::runtime_error("Rebuild for generic ARM64 without dot product and FP16");
#ifdef HEARTH_I8MM_REPACK
    if (!(getauxval(AT_HWCAP2) & HWCAP2_I8MM))
        throw std::runtime_error("This benchmark variant requires I8MM");
#endif
#endif
    const int threads = number(argv[2], 8);
    std::ifstream list(argv[3]);
    if (!list) throw std::runtime_error("Cannot read the order file");
    std::string line, language;
    std::vector<std::string> ids;
    while (std::getline(list, line)) {
        std::istringstream row(line);
        std::string id, lang, extra;
        if (!(row >> id)) continue;
        if (!(row >> lang) || (row >> extra) || (!language.empty() && lang != language))
            throw std::runtime_error("Expected ID and language, one language per process");
        language = lang;
        ids.push_back(id);
    }
    if (ids.empty() || list.bad()) throw std::runtime_error("Empty or unreadable clip list");
    auto params = makeHandle<speech_load_params, speech_load_params_free>(speech_load_params_new);
    check(speech_load_params_set_device(params.get(), "cpu"));
    check(speech_load_params_set_threads(params.get(), threads));
    const double start = ms();
    auto model = makeHandle<speech_model, speech_model_free>(
        [&](auto** p) { return speech_model_load(argv[1], params.get(), p); });
    const double load = ms() - start;
    auto info = makeHandle<speech_model_info, speech_model_info_free>(
        [&](auto** p) { return speech_model_get_info(model.get(), p); });
    if (speech_model_info_task(info.get()) != SPEECH_TASK_RECOGNITION)
        throw std::runtime_error("Expected a speech recognition model");
    const bool streaming = speech_model_info_takes(info.get(), SPEECH_OPT_CHUNK_SIZE_MS);
    const bool verbatim = speech_model_info_takes(info.get(), SPEECH_OPT_TRANSCRIPT_MODE);
    const char* setting = std::getenv("HEARTH_CHUNK_MS");
    if (setting && !streaming) throw std::runtime_error("This model cannot stream");
    const int chunkMs = streaming ? (setting ? number(setting, 1120) : 320) : 0;
    std::fprintf(stderr, "backend=speech.cpp revision=%s version=%s execution=%s model=%s language=%s "
        "threads_requested=%d threads=%d chunk_ms=%d verbatim=%d\n",
        HEARTH_SPEECHCPP_REV, speech_version(), speech_model_info_device(info.get()),
        speech_model_info_architecture(info.get()), language.c_str(), threads,
        speech_model_info_threads(info.get()), chunkMs, int(verbatim));
    for (const auto& id : ids) {
        const auto clip = audio(id);
        const double wall = ms(), cpu = ms(CLOCK_PROCESS_CPUTIME_ID);
        auto output = decode(model.get(), clip, language, chunkMs, verbatim);
        const double elapsed = ms() - wall, work = ms(CLOCK_PROCESS_CPUTIME_ID) - cpu;
        for (auto& c : output) if (c == '\r' || c == '\n' || c == '\t') c = ' ';
        rusage usage{};
        if (getrusage(RUSAGE_SELF, &usage)) throw std::runtime_error("getrusage failed");
        std::printf("%s\t%.1f\t%.1f\t%.1f\t%ld\t%s\n", id.c_str(), elapsed, work,
                    load, usage.ru_maxrss, output.c_str());
        std::fflush(stdout);
    }
}
}

int main(int argc, char** argv) {
    try {
        run(argc, argv);
        return 0;
    } catch (const std::exception& e) {
        std::fprintf(stderr, "speechcpp-bench: %s\n", e.what());
        return 1;
    }
}
