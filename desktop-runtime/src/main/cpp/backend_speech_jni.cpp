#include "pcm_validation.h"
#include "desktop_jni.h"
#include "lease_registry.h"
#include "backend_abi.h"
#include "tinyasr/versions.h"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#ifdef _WIN32
#define NOMINMAX
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <dlfcn.h>
#endif

namespace {
#ifdef _WIN32
// The verified absolute UTF-8 path is loaded as given; its dependencies resolve beside it.
void* openLibrary(const std::string& path, std::string& error) {
    const int size = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path.data(), static_cast<int>(path.size()), nullptr, 0);
    if (size <= 0) { error = "the path is not valid UTF-8"; return nullptr; }
    std::wstring wide(static_cast<size_t>(size), L'\0');
    MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, path.data(), static_cast<int>(path.size()), wide.data(), size);
    const HMODULE module = LoadLibraryExW(wide.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (!module) error = "Windows error " + std::to_string(GetLastError());
    return module;
}
void* findSymbol(void* library, const char* name) { return reinterpret_cast<void*>(GetProcAddress(static_cast<HMODULE>(library), name)); }
void closeLibrary(void* library) { FreeLibrary(static_cast<HMODULE>(library)); }
#else
void* openLibrary(const std::string& path, std::string& error) {
    void* library = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) { const char* reason = dlerror(); error = reason ? reason : "unknown dlopen error"; }
    return library;
}
void* findSymbol(void* library, const char* name) { return dlsym(library, name); }
void closeLibrary(void* library) { dlclose(library); }
#endif

using HearthEntry = const HearthSpeechBackend* (*)();
// A backend library that can run on GPUs lists them here: 0 with a JSON array in the buffer,
// 1 with the reason there instead, 2 when the buffer is too small. It loads no model.
using HearthGpuInventory = int (*)(char*, size_t);
constexpr size_t kInventoryBytes = 64 * 1024;

bool validAcceleration(const std::string& value) {
    if (value == "cpu" || value == "cuda") return true;
    return value.rfind("cuda:", 0) == 0 && value.size() > 5 && value.size() <= 8 &&
        value.find_first_not_of("0123456789", 5) == std::string::npos;
}

constexpr size_t kSliceSamples = 16000;
constexpr size_t kMaximumSamples = 30 * 16000;

struct Backend {
    void* library = nullptr;
    const HearthSpeechBackend* api = nullptr;
    void* session = nullptr;
    std::mutex inference;
    std::vector<float> window;
    std::atomic<bool> cancelled{false};
    std::string executionInfo;
    std::string lastLanguage;

    Backend(const std::string& libraryPath, const std::string& expectedId, const std::string& entrySymbol,
            const std::string& model, const std::string& encoder, const std::string& decoder, const std::string& tokenizer,
            const std::string& convFrontend, const std::string& language, int threads, int rightContext, int maximumMs, int silenceMs, float thresholdDb,
            const std::string& acceleration) {
        try {
        if (threads < 1 || threads > 32) throw std::invalid_argument("Speech threads must be 1–32");
        if (!validAcceleration(acceleration)) throw std::invalid_argument("Speech acceleration must be cpu, cuda or cuda:<device>");
        if (language.size() > 32) throw std::invalid_argument("Speech language is too long");
        if (entrySymbol.empty() || entrySymbol.size() > 128) throw std::invalid_argument("Speech backend entry symbol is invalid");
        std::string loadError;
        library = openLibrary(libraryPath, loadError);
        if (!library) throw std::runtime_error("Could not load speech backend " + libraryPath + ": " + loadError);
        const auto entry = reinterpret_cast<HearthEntry>(findSymbol(library, entrySymbol.c_str()));
        if (!entry) throw std::runtime_error("Speech backend does not export " + entrySymbol + ": " + libraryPath);
        api = entry();
        if (!api || api->abi_version != HEARTH_SPEECH_ABI_VERSION || api->size != sizeof(HearthSpeechBackend)) {
            throw std::runtime_error("Speech backend ABI mismatch: " + libraryPath);
        }
        if (!api->id || expectedId != api->id) {
            throw std::runtime_error("Speech backend id mismatch: expected " + expectedId + ", found " + (api->id ? api->id : "null"));
        }
        if (expectedId == "tinyasr" && (!api->revision || std::strcmp(api->revision, HEARTH_TINYASR_REVISION) != 0))
            throw std::runtime_error("TinyASR runtime revision mismatch. Rebuild the desktop speech bundle.");
        if (!api->create || !api->destroy || !api->push || !api->next || !api->finish || !api->reset || !api->last_error || !api->execution_info) {
            throw std::runtime_error("Speech backend is missing required ABI operations");
        }
        HearthSpeechConfig config{};
        config.size = sizeof(config);
        config.model = model.c_str();
        config.conv_frontend = convFrontend.c_str();
        config.encoder = encoder.c_str();
        config.decoder = decoder.c_str();
        config.tokenizer = tokenizer.c_str();
        config.language = language.c_str();
        config.num_threads = threads;
        config.right_context = rightContext;
        config.max_utterance_ms = maximumMs;
        config.silence_ms = silenceMs;
        config.silence_threshold_db = thresholdDb;
        // The backend runs on exactly this or fails; a library built for another device refuses it.
        config.acceleration = acceleration.c_str();
        config.gpu_cache_directory = "";
        if (api->create(&config, &session) != 0 || !session) {
            throw std::runtime_error(api->last_error() ? api->last_error() : "Speech backend creation failed");
        }
        const char* info = api->execution_info(session);
        executionInfo = info ? info : "CPU";
        lastLanguage = language == "auto" ? "" : language;
        } catch (...) {
            // A throwing constructor does not run ~Backend(); release dlopen/create here.
            if (api && session) { api->destroy(session); session = nullptr; }
            if (library) { closeLibrary(library); library = nullptr; }
            throw;
        }
    }

    ~Backend() {
        if (api && session) api->destroy(session);
        if (library) closeLibrary(library);
    }

    // A stream may span many JNI calls. Windowed engines still reset on both
    // sides of transcribeLocked. In either mode drain after every bounded push.
    template<class Emit>
    void feedLocked(const std::vector<float>& samples, bool finish, Emit emit, bool includePartials = false) {
        if (!samples.empty() && !stt::pcm::normalized(samples.data(), samples.size()))
            throw std::invalid_argument("Speech received an invalid PCM sample");
        auto checkCancelled = [&] {
            if (cancelled.load()) throw std::runtime_error("Speech recognition cancelled");
        };
        auto drain = [&] {
            while (true) {
                checkCancelled();
                HearthSpeechResult result{};
                result.size = sizeof(result);
                int available = 0;
                if (api->next(session, &result, &available) != 0) throw std::runtime_error(api->last_error());
                if (!available) return;
                // TinyASR may withdraw a visible draft with an empty update.
                if (result.text && (includePartials || (result.is_final && *result.text))) emit(result);
                if (result.language && *result.language) lastLanguage = result.language;
            }
        };
        for (size_t offset = 0; offset < samples.size(); offset += kSliceSamples) {
            checkCancelled();
            const size_t count = std::min(kSliceSamples, samples.size() - offset);
            if (api->push(session, samples.data() + offset, count) != 0) throw std::runtime_error(api->last_error());
            drain();
        }
        if (finish) {
            checkCancelled();
            if (api->finish(session) != 0) throw std::runtime_error(api->last_error());
            drain();
        }
    }

    std::string transcribeLocked(const std::vector<float>& samples) {
        if (cancelled.load()) throw std::runtime_error("Speech recognition cancelled");
        if (api->reset(session) != 0) throw std::runtime_error(api->last_error());
        std::string text;
        feedLocked(samples, true, [&](const HearthSpeechResult& result) {
            if (!text.empty()) text += ' ';
            text += result.text;
        });
        if (api->reset(session) != 0) throw std::runtime_error(api->last_error());
        return text;
    }

    void cancel() { cancelled.store(true); }

    std::string language() {
        std::lock_guard<std::mutex> lock(inference);
        return lastLanguage;
    }
};

stt::concurrency::LeaseRegistry<Backend> backends;
}

extern "C" JNIEXPORT jint JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_protocolVersion(JNIEnv*, jobject) { return 1; }

namespace {
// `acceleration` is null for the CPU entry point, which older callers and every CPU backend use.
jlong createBackend(JNIEnv* env, jbyteArray library, jbyteArray backendId, jbyteArray entrySymbol, jbyteArray model,
    jbyteArray encoder, jbyteArray decoder, jbyteArray tokenizer, jbyteArray convFrontend, jbyteArray language,
    jint threads, jint rightContext, jint maximumMs, jint silenceMs, jfloat thresholdDb, jbyteArray acceleration) {
    try {
        const auto handle = backends.insert(std::make_unique<Backend>(
            desktopUtf8(env, library, 4096), desktopUtf8(env, backendId, 64), desktopUtf8(env, entrySymbol, 128),
            desktopUtf8(env, model, 4096), desktopUtf8(env, encoder, 4096), desktopUtf8(env, decoder, 4096),
            desktopUtf8(env, tokenizer, 4096), desktopUtf8(env, convFrontend, 4096), desktopUtf8(env, language, 32),
            threads, rightContext, maximumMs, silenceMs, thresholdDb,
            acceleration ? desktopUtf8(env, acceleration, 16) : std::string("cpu")));
        if (!handle) throw std::runtime_error("Speech backend handle registry exhausted");
        return handle;
    } catch (const std::exception& e) { desktopFail(env, e.what()); return 0; }
    catch (...) { desktopFail(env, "Unknown speech backend initialization failure"); return 0; }
}
}

extern "C" JNIEXPORT jlong JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_create(
    JNIEnv* env, jobject, jbyteArray library, jbyteArray backendId, jbyteArray entrySymbol, jbyteArray model,
    jbyteArray encoder, jbyteArray decoder, jbyteArray tokenizer, jbyteArray convFrontend, jbyteArray language,
    jint threads, jint rightContext, jint maximumMs, jint silenceMs, jfloat thresholdDb) {
    return createBackend(env, library, backendId, entrySymbol, model, encoder, decoder, tokenizer, convFrontend, language,
        threads, rightContext, maximumMs, silenceMs, thresholdDb, nullptr);
}

// Protocol 1 addition: the same session on a named device. Bundles built before it lack this
// symbol and are never asked for it, because they carry no GPU backend library either.
extern "C" JNIEXPORT jlong JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_createAccelerated(
    JNIEnv* env, jobject, jbyteArray library, jbyteArray backendId, jbyteArray entrySymbol, jbyteArray model,
    jbyteArray encoder, jbyteArray decoder, jbyteArray tokenizer, jbyteArray convFrontend, jbyteArray language,
    jint threads, jint rightContext, jint maximumMs, jint silenceMs, jfloat thresholdDb, jbyteArray acceleration) {
    if (!acceleration) { desktopFail(env, "Speech acceleration is required"); return 0; }
    return createBackend(env, library, backendId, entrySymbol, model, encoder, decoder, tokenizer, convFrontend, language,
        threads, rightContext, maximumMs, silenceMs, thresholdDb, acceleration);
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_gpuDevices(
    JNIEnv* env, jobject, jbyteArray library) {
    try {
        const std::string path = desktopUtf8(env, library, 4096);
        std::string loadError;
        void* handle = openLibrary(path, loadError);
        if (!handle) throw std::runtime_error("Could not load speech backend " + path + ": " + loadError);
        struct Closer { void* library; ~Closer() { closeLibrary(library); } } closer{handle};
        const auto inventory = reinterpret_cast<HearthGpuInventory>(findSymbol(handle, "hearth_speech_gpu_devices_v1"));
        if (!inventory) throw std::runtime_error("Speech backend lists no GPU devices: " + path);
        std::vector<char> buffer(kInventoryBytes);
        const int status = inventory(buffer.data(), buffer.size());
        buffer.back() = '\0';
        if (status == 2) throw std::runtime_error("Speech backend GPU inventory exceeds its limit");
        if (status != 0) throw std::runtime_error(buffer.data());
        return desktopBytes(env, std::string(buffer.data()));
    } catch (const std::exception& e) { desktopFail(env, e.what()); return nullptr; }
    catch (...) { desktopFail(env, "Unknown speech GPU inventory failure"); return nullptr; }
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_transcribe(
    JNIEnv* env, jobject, jlong handle, jfloatArray pcm) {
    try {
        auto model = backends.acquire(handle);
        if (!model) throw std::invalid_argument("Speech backend is closed or invalid");
        if (!pcm) throw std::invalid_argument("Speech requires a PCM buffer");
        const auto count = env->GetArrayLength(pcm);
        if (count <= 0) throw std::invalid_argument("Speech requires non-empty 16 kHz audio");
        if (static_cast<size_t>(count) > kMaximumSamples) throw std::invalid_argument("Speech accepts at most 30 seconds per window");
        std::lock_guard<std::mutex> lock(model->inference);
        auto& samples = model->window;
        samples.resize(static_cast<size_t>(count));
        env->GetFloatArrayRegion(pcm, 0, count, samples.data());
        if (env->ExceptionCheck()) return nullptr;
        return desktopBytes(env, model->transcribeLocked(samples));
    } catch (const std::exception& e) { desktopFail(env, e.what()); return nullptr; }
    catch (...) { desktopFail(env, "Unknown speech backend inference failure"); return nullptr; }
}

// Finals keep the original decimal end sample, newline and UTF-8 text.
// Only TinyASR live drafts carry a 'P' prefix. One-shot transcription remains finals-only.
extern "C" JNIEXPORT jobjectArray JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_feed(
    JNIEnv* env, jobject, jlong handle, jfloatArray pcm, jboolean finish) {
    try {
        auto model = backends.acquire(handle);
        if (!model) throw std::invalid_argument("Speech backend is closed or invalid");
        if (!pcm) throw std::invalid_argument("Speech requires a PCM buffer");
        const auto count = env->GetArrayLength(pcm);
        if ((!count && !finish) || static_cast<size_t>(count) > kSliceSamples)
            throw std::invalid_argument("Speech streaming accepts up to one second per call");
        std::vector<std::string> events;
        {
            std::lock_guard<std::mutex> lock(model->inference);
            auto& samples = model->window;
            samples.resize(static_cast<size_t>(count));
            if (count) env->GetFloatArrayRegion(pcm, 0, count, samples.data());
            if (env->ExceptionCheck()) return nullptr;
            model->feedLocked(samples, finish, [&](const HearthSpeechResult& r) {
                if (events.size() >= 64 || r.audio_end_samples < 0)
                    throw std::runtime_error("Invalid speech stream output");
                events.push_back((r.is_final ? "" : "P") + std::to_string(r.audio_end_samples) + "\n" + r.text);
            }, std::strcmp(model->api->id, "tinyasr") == 0);
        }
        jclass bytes = env->FindClass("[B");
        if (!bytes) return nullptr;
        auto out = env->NewObjectArray(static_cast<jsize>(events.size()), bytes, nullptr);
        env->DeleteLocalRef(bytes);
        if (!out) return nullptr;
        for (size_t i = 0; i < events.size(); ++i) {
            auto event = desktopBytes(env, events[i]);
            if (!event) return nullptr;
            env->SetObjectArrayElement(out, static_cast<jsize>(i), event);
            env->DeleteLocalRef(event);
            if (env->ExceptionCheck()) return nullptr;
        }
        return out;
    } catch (const std::exception& e) { desktopFail(env, e.what()); return nullptr; }
    catch (...) { desktopFail(env, "Unknown speech streaming failure"); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_cancel(
    JNIEnv*, jobject, jlong handle) {
    auto model = backends.acquire(handle);
    if (model) model->cancel();
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_language(
    JNIEnv* env, jobject, jlong handle) {
    try {
        auto model = backends.acquire(handle);
        if (!model) throw std::invalid_argument("Speech backend is closed or invalid");
        return desktopBytes(env, model->language());
    } catch (const std::exception& e) { desktopFail(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_executionInfo(
    JNIEnv* env, jobject, jlong handle) {
    try {
        auto model = backends.acquire(handle);
        if (!model) throw std::invalid_argument("Speech backend is closed or invalid");
        return desktopBytes(env, model->executionInfo);
    } catch (const std::exception& e) { desktopFail(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL Java_com_sal7one_common_1jni_desktop_DesktopBackendSpeechNative_destroy(
    JNIEnv*, jobject, jlong handle) {
    auto retired = backends.retire(handle);
    if (auto* model = retired.signalTarget()) model->cancel();
    auto owner = std::move(retired).lockExclusive();
}
