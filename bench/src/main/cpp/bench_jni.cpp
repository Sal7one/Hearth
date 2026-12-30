// Opens one engine library, times one model on it and reports what really ran.
// The app gives every call a fresh process, so no library, cache or memory peak carries over.
#include "speech/backend_registry.h"
#include "speech/speech_session.h"
#include "translation_bench.h"
#include "whisper_runtime_api.h"
#include "whisper_context_window.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <dlfcn.h>
#include <fstream>
#include <functional>
#include <jni.h>
#include <memory>

namespace {
using J = stt::JsonValue;
using Clock = std::chrono::steady_clock;
double since(Clock::time_point start) { return std::chrono::duration<double, std::milli>(Clock::now() - start).count(); }

std::string text(const J& job, const char* key) {
    std::string value;
    if (const auto* item = job.find(key)) item->asString(value);
    return value;
}
int number(const J& job, const char* key, int fallback) {
    int64_t value = fallback;
    if (const auto* item = job.find(key)) item->asInt64(value);
    return static_cast<int>(value);
}
void* open(const std::string& name) {
    void* library = dlopen(name.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) throw std::runtime_error(std::string("Cannot open ") + name + ": " + dlerror());
    return library;
}
void* symbol(void* library, const std::string& name) {
    void* address = dlsym(library, name.c_str());
    if (!address) throw std::runtime_error("Missing symbol " + name);
    return address;
}
std::vector<float> audio(const std::string& path) { // mono 16 kHz PCM16, already normalized by the app
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    if (!file) throw std::runtime_error("Cannot open " + path);
    std::vector<int16_t> pcm(static_cast<size_t>(file.tellg()) / 2);
    file.seekg(0);
    file.read(reinterpret_cast<char*>(pcm.data()), static_cast<std::streamsize>(pcm.size() * 2));
    std::vector<float> samples(pcm.size());
    std::transform(pcm.begin(), pcm.end(), samples.begin(), [](int16_t v) { return static_cast<float>(v) / 32768.0f; });
    return samples;
}
std::string status(const std::string& key) {
    std::ifstream file("/proc/self/status");
    for (std::string line; std::getline(file, line);)
        if (line.rfind(key + ":", 0) == 0) return line.substr(line.find_first_not_of(" \t", key.size() + 1));
    return "";
}

// One warm-up on the first item, then every item in every round. Returns the timings and texts.
J::Object measure(const J& job, const std::vector<std::string>& items, const std::function<std::string(size_t)>& work) {
    work(0);
    J::Array rounds; std::vector<std::string> texts(items.size()); bool stable = true;
    for (int round = 0; round < number(job, "rounds", 2); ++round) {
        J::Array times;
        for (size_t i = 0; i < items.size(); ++i) {
            const auto start = Clock::now();
            const std::string result = work(i);
            times.emplace_back(since(start));
            if (round && result != texts[i]) stable = false;
            texts[i] = result;
        }
        rounds.push_back(J::array(std::move(times)));
    }
    J::Array out(texts.begin(), texts.end());
    return {{"milliseconds", J::array(std::move(rounds))}, {"texts", J::array(std::move(out))}, {"stable", stable}};
}

J::Object speech(const J& job, const std::vector<std::string>& items) {
    using namespace stt::speech;
    J::Object config{{"backend", text(job, "backend")}, {"language", text(job, "language")}, {"acceleration", text(job, "acceleration")},
        {"model", text(job, "model")}, {"frontend", text(job, "frontend")}, {"encoder", text(job, "encoder")},
        {"decoder", text(job, "decoder")}, {"tokenizer", text(job, "tokenizer")},
        {"numThreads", number(job, "threads", 4)}, {"rightContext", 3}, {"maxUtteranceMs", 4000}, {"silenceMs", 600}, {"silenceThresholdDb", -45}};
    if (text(job, "acceleration") == "opencl") config.emplace_back("gpuCacheDirectory", text(job, "cache"));
    SpeechConfig parsed(stt::JsonUtils::stringify(J::object(std::move(config))));
    const auto& spec = backendSpec(parsed.backend, parsed.acceleration);
    const auto* api = reinterpret_cast<HearthSpeechEntry>(symbol(open(text(job, "library")), spec.symbol))();
    if (!spec.accepts(api)) throw std::runtime_error("The library is not the pinned " + parsed.backend);
    const auto start = Clock::now();
    SpeechNativeSession session(*api, parsed.value);
    const double load = since(start);
    std::vector<std::vector<float>> clips;
    for (const auto& path : items) clips.push_back(audio(path));
    auto result = measure(job, items, [&](size_t index) {
        std::string transcript;
        auto collect = [&](const std::string& json) {
            J value; std::string error;
            if (!stt::JsonUtils::parse(json, value, &error)) throw std::runtime_error(error);
            for (const auto& event : value.find("events")->arrayItems()) {
                bool final = false; event.find("final")->asBool(final);
                const std::string part = text(event, "text");
                if (final && !part.empty()) transcript += (transcript.empty() ? "" : " ") + part;
            }
        };
        const auto& clip = clips[index];
        for (size_t at = 0; at < clip.size(); at += 1600)
            collect(session.push(clip.data() + at, std::min<size_t>(1600, clip.size() - at), static_cast<int64_t>(at)));
        collect(session.finish());
        session.reset();
        return transcript;
    });
    std::string info = session.executionInfo();
    const std::string library = text(job, "library");
    if (library.size() >= 11 && library.compare(library.size() - 11, 11, "_i8mm_q8.so") == 0) info += " · ARM I8MM packed Q8";
    result.emplace_back("info", info);
    result.emplace_back("loadMs", load);
    return result;
}

J::Object whisper(const J& job, const std::vector<std::string>& items) {
    static const HearthWhisperApi baseline = hearthWhisperCpuApi();
    const HearthWhisperApi* api = &baseline;
    if (const auto library = text(job, "library"); !library.empty())
        api = reinterpret_cast<const HearthWhisperApi* (*)()>(symbol(open(library), text(job, "symbol")))();
    if (!hearthWhisperApiValid(api)) throw std::runtime_error("The library is not the pinned Whisper");
    const std::string info = api->deviceDescription();
    api->whisper_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
    std::ifstream file(text(job, "model"), std::ios::binary);
    if (!file) throw std::runtime_error("Cannot open the Whisper model");
    whisper_model_loader loader{&file,
        [](void* f, void* out, size_t size) { auto& in = *static_cast<std::ifstream*>(f); in.read(static_cast<char*>(out), static_cast<std::streamsize>(size)); return static_cast<size_t>(in.gcount()); },
        [](void* f) { return static_cast<std::ifstream*>(f)->eof(); }, [](void* f) { static_cast<std::ifstream*>(f)->close(); }};
    auto params = api->whisper_context_default_params();
    params.use_gpu = text(job, "acceleration") == "vulkan";
    const auto start = Clock::now();
    std::unique_ptr<whisper_context, void (*)(whisper_context*)> context(api->whisper_init_with_params(&loader, params), api->whisper_free);
    const double load = since(start);
    if (!context) throw std::runtime_error("Whisper could not load the model");
    std::vector<std::vector<float>> clips;
    for (const auto& path : items) clips.push_back(audio(path));
    const std::string language = text(job, "language");
    const std::string verifiedSha = text(job, "modelSha256");
    auto result = measure(job, items, [&](size_t index) {
        auto p = api->whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.n_threads = number(job, "threads", 4);
        p.language = language.c_str();
        if (!params.use_gpu) p.audio_ctx = stt::whisper::englishSmallContext(
            verifiedSha, language, static_cast<int>(clips[index].size()));
        p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
        p.no_context = true;
        if (const int code = api->whisper_full(context.get(), p, clips[index].data(), static_cast<int>(clips[index].size())))
            throw std::runtime_error("whisper_full failed: " + std::to_string(code));
        std::string transcript;
        for (int i = 0; i < api->whisper_full_n_segments(context.get()); ++i) transcript += api->whisper_full_get_segment_text(context.get(), i);
        return transcript;
    });
    result.emplace_back("info", info);
    result.emplace_back("loadMs", load);
    return result;
}

J::Object translation(const J& job, const std::vector<std::string>& items) {
    const auto* api = reinterpret_cast<HearthBenchTranslationEntry>(symbol(open(text(job, "library")), "hearth_bench_translation_v1"))();
    char error[4096]{};
    const auto start = Clock::now();
    std::unique_ptr<void, void (*)(void*)> model(api->open(text(job, "model").c_str(), number(job, "threads", 2),
        number(job, "promptMode", 0), error, sizeof(error)), api->close);
    const double load = since(start);
    if (!model) throw std::runtime_error(error);
    std::vector<char> out(16384);
    auto result = measure(job, items, [&](size_t index) {
        if (api->translate(model.get(), items[index].c_str(), out.data(), static_cast<int>(out.size()))) throw std::runtime_error(out.data());
        return std::string(out.data());
    });
    result.emplace_back("info", "CPU · llama.cpp");
    result.emplace_back("loadMs", load);
    return result;
}

// The libraries Hearth ships export only JNI functions, so call those as the app's Kotlin would.
J::Object shippedTranslation(JNIEnv* env, const J& job, const std::vector<std::string>& items) {
    void* library = open(text(job, "library"));
    const std::string prefix = "Java_com_sal7one_common_1jni_translation_" + text(job, "symbol") + "_";
    auto rethrow = [&] {
        jthrowable thrown = env->ExceptionOccurred();
        if (!thrown) return;
        env->ExceptionClear();
        auto message = static_cast<jstring>(env->CallObjectMethod(thrown, env->GetMethodID(env->GetObjectClass(thrown), "toString", "()Ljava/lang/String;")));
        const char* chars = env->GetStringUTFChars(message, nullptr);
        const std::string copy = chars;
        env->ReleaseStringUTFChars(message, chars);
        throw std::runtime_error(copy);
    };
    auto bytes = [&](const std::string& value) {
        jbyteArray array = env->NewByteArray(static_cast<jsize>(value.size()));
        env->SetByteArrayRegion(array, 0, static_cast<jsize>(value.size()), reinterpret_cast<const jbyte*>(value.data()));
        return array;
    };
    auto string = [&](jbyteArray array) {
        rethrow();
        std::string value(static_cast<size_t>(env->GetArrayLength(array)), '\0');
        env->GetByteArrayRegion(array, 0, static_cast<jsize>(value.size()), reinterpret_cast<jbyte*>(value.data()));
        env->DeleteLocalRef(array);
        return value;
    };
    if (reinterpret_cast<jint (*)(JNIEnv*, jobject)>(symbol(library, prefix + "promptProtocolVersion"))(env, nullptr) != 3)
        throw std::runtime_error("Unexpected translation library version");
    if (text(job, "acceleration") == "opencl") {
        reinterpret_cast<void (*)(JNIEnv*, jobject, jbyteArray)>(symbol(library, prefix + "configureCache"))(env, nullptr, bytes(text(job, "cache")));
        rethrow();
    }
    const auto create = reinterpret_cast<jlong (*)(JNIEnv*, jobject, jbyteArray, jint)>(symbol(library, prefix + "create"));
    const auto run = reinterpret_cast<jbyteArray (*)(JNIEnv*, jobject, jlong, jbyteArray)>(symbol(library, prefix + "translate"));
    const auto start = Clock::now();
    const jlong handle = create(env, nullptr, bytes(text(job, "model")), number(job, "promptMode", 0));
    const double load = since(start);
    rethrow();
    auto result = measure(job, items, [&](size_t index) {
        jbyteArray prompt = bytes(items[index]);
        auto out = string(run(env, nullptr, handle, prompt));
        env->DeleteLocalRef(prompt);
        return out;
    });
    std::string info = "CPU · llama.cpp";
    if (text(job, "acceleration") != "cpu")
        info = string(reinterpret_cast<jbyteArray (*)(JNIEnv*, jobject, jlong)>(symbol(library, prefix + "executionInfo"))(env, nullptr, handle));
    result.emplace_back("info", info);
    result.emplace_back("loadMs", load);
    return result;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sal7one_hearth_bench_NativeBench_run(JNIEnv* env, jobject, jbyteArray request) {
    J::Object result;
    try {
        std::string json(static_cast<size_t>(env->GetArrayLength(request)), '\0');
        env->GetByteArrayRegion(request, 0, static_cast<jsize>(json.size()), reinterpret_cast<jbyte*>(json.data()));
        J job; std::string error;
        if (!stt::JsonUtils::parse(json, job, &error)) throw std::runtime_error(error);
        std::vector<std::string> items;
        for (const auto& item : job.find("items")->arrayItems()) { items.emplace_back(); item.asString(items.back()); }
        if (items.empty()) throw std::runtime_error("Nothing to measure");
        const std::string kind = text(job, "kind");
        result = kind == "speech" ? speech(job, items) : kind == "whisper" ? whisper(job, items) :
            kind == "translation" ? translation(job, items) : shippedTranslation(env, job, items);
    } catch (const std::exception& e) { result = {{"error", e.what()}}; }
    catch (...) { result = {{"error", "Unknown native failure"}}; }
    result.emplace_back("peakMemory", status("VmHWM"));
    result.emplace_back("privateMemory", status("RssAnon"));
    result.emplace_back("cores", status("Cpus_allowed_list"));
    const std::string out = stt::JsonUtils::stringify(J::object(std::move(result)));
    jbyteArray array = env->NewByteArray(static_cast<jsize>(out.size()));
    if (array) env->SetByteArrayRegion(array, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
    return array;
}
