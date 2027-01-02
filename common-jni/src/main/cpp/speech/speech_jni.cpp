#include "speech_session.h"
#include "backend_registry.h"
#include "../common/lease_registry.h"
#include "../common/pcm_buffer_range.h"
#include "../jni/jni_helper.h"
#include <cstring>

namespace {
stt::concurrency::LeaseRegistry<stt::speech::SpeechNativeSession> sessions;
using stt::JsonUtils;
using stt::JsonValue;
void throwSpeechError(JNIEnv* env, const char* text) {
    if (env->ExceptionCheck()) return;
    // ThrowNew expects modified UTF-8. Backend messages are standard UTF-8.
    const auto message = jni::utf8ToJString(env, text ? text : "Speech native error");
    if (!message) return;
    const auto cls = env->FindClass("java/lang/RuntimeException");
    if (!cls) { env->DeleteLocalRef(message); return; }
    const auto ctor = env->GetMethodID(cls, "<init>", "(Ljava/lang/String;)V");
    if (ctor) {
        const auto exception = static_cast<jthrowable>(env->NewObject(cls, ctor, message));
        if (exception) { env->Throw(exception); env->DeleteLocalRef(exception); }
    }
    env->DeleteLocalRef(cls); env->DeleteLocalRef(message);
}
}
extern "C" {
JNIEXPORT jstring JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_probeRuntime(
    JNIEnv* env, jobject, jstring backend, jstring acceleration) {
    JNI_TRY_CATCH_BEGIN
    jni::JStringGuard id(env, backend);
    if (!id.valid()) return nullptr;
    jni::JStringGuard device(env, acceleration);
    if (!device.valid()) return nullptr;
    try {
        const auto& api = stt::speech::loadBackend(id.str(), device.str());
        const auto& spec = stt::speech::backendSpec(id.str(), device.str());
        return jni::utf8ToJString(env, JsonUtils::stringify(JsonValue::object({
            {"available", true}, {"backend", api.id}, {"acceleration", device.str()},
            {"abiVersion", static_cast<int>(api.abi_version)}, {"revision", api.revision},
            {"speakerLabelLimit", spec.speakerLabelLimit},
        })));
    } catch (const std::exception& e) {
        return jni::utf8ToJString(env, JsonUtils::stringify(JsonValue::object({{"available", false}, {"revision", ""}, {"error", e.what()}})));
    }
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); return nullptr; }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); return nullptr; }
}
JNIEXPORT jlong JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_create(JNIEnv* env, jobject, jstring config) {
    JNI_TRY_CATCH_BEGIN
    jni::JStringGuard text(env, config);
    if (!text.valid()) return 0;
    stt::speech::SpeechConfig c(text.str());
    const auto& loaded = stt::speech::loadBackendEx(c.backend, c.acceleration);
    auto session = std::make_unique<stt::speech::SpeechNativeSession>(
        *loaded.api, c.value, loaded.stats, c.allowI8mm, c.parakeetDrafts);
    const auto handle = sessions.insert(std::move(session));
    if (!handle) throw std::runtime_error("Speech handle registry exhausted");
    return handle;
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); return 0; }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); return 0; }
}
static jstring pushSpeech(JNIEnv* env, jlong handle, jobject buffer, jint offset, jint bytes, jlong sampleOffset, bool allowDraft) {
    JNI_TRY_CATCH_BEGIN
    auto lease = sessions.acquire(handle);
    if (!lease) throw std::invalid_argument("Speech session is closed or invalid");
    if (!buffer) throw std::invalid_argument("Speech requires a direct PCM16 buffer");
    const auto capacity = env->GetDirectBufferCapacity(buffer);
    if (env->ExceptionCheck()) return nullptr;
    if (const char* e = stt::pcmBufferRangeError(capacity, offset, bytes, 16000)) throw std::invalid_argument(e);
    if (bytes > 32000) throw std::invalid_argument("Speech push exceeds one second of PCM16");
    auto* data = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (!data) throw std::invalid_argument("Speech requires a direct PCM16 buffer");
    std::lock_guard<std::mutex> lock(lease->mutex);
    auto events = lease->pushPcm16(data + offset, static_cast<size_t>(bytes / 2), sampleOffset, allowDraft);
    if (events.empty()) return nullptr;
    auto result = jni::utf8ToJString(env, events);
    if (!result && !env->ExceptionCheck()) throw std::runtime_error("Cannot encode speech results");
    return result;
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); return nullptr; }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); return nullptr; }
}
JNIEXPORT jstring JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_push(JNIEnv* env, jobject, jlong handle, jobject buffer, jint offset, jint bytes, jlong sampleOffset) {
    return pushSpeech(env, handle, buffer, offset, bytes, sampleOffset, true);
}
JNIEXPORT jstring JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_pushWithoutDraft(JNIEnv* env, jobject, jlong handle, jobject buffer, jint offset, jint bytes, jlong sampleOffset) {
    return pushSpeech(env, handle, buffer, offset, bytes, sampleOffset, false);
}
JNIEXPORT jstring JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_executionInfo(JNIEnv* env, jobject, jlong handle) {
    JNI_TRY_CATCH_BEGIN
    auto lease = sessions.acquire(handle);
    if (!lease) throw std::invalid_argument("Speech session is closed or invalid");
    std::lock_guard<std::mutex> lock(lease->mutex);
    return jni::utf8ToJString(env, lease->executionInfo());
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); return nullptr; }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); return nullptr; }
}
JNIEXPORT jstring JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_finish(JNIEnv* env, jobject, jlong handle) {
    JNI_TRY_CATCH_BEGIN
    auto lease = sessions.acquire(handle);
    if (!lease) throw std::invalid_argument("Speech session is closed or invalid");
    std::lock_guard<std::mutex> lock(lease->mutex);
    return jni::utf8ToJString(env, lease->finish());
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); return nullptr; }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); return nullptr; }
}
JNIEXPORT void JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_reset(JNIEnv* env, jobject, jlong handle) {
    JNI_TRY_CATCH_BEGIN
    auto lease = sessions.acquire(handle);
    if (!lease) throw std::invalid_argument("Speech session is closed or invalid");
    std::lock_guard<std::mutex> lock(lease->mutex); lease->reset();
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); }
}
JNIEXPORT void JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_skip(JNIEnv* env, jobject, jlong handle, jlong samples) {
    JNI_TRY_CATCH_BEGIN
    auto lease = sessions.acquire(handle);
    if (!lease) throw std::invalid_argument("Speech session is closed or invalid");
    std::lock_guard<std::mutex> lock(lease->mutex); lease->skip(samples);
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); }
}
JNIEXPORT void JNICALL Java_com_sal7one_common_1jni_speech_SpeechNative_destroy(JNIEnv* env, jobject, jlong handle) {
    JNI_TRY_CATCH_BEGIN
    auto retired = sessions.retire(handle);
    auto exclusive = std::move(retired).lockExclusive();
    } catch (const std::exception& e) { throwSpeechError(env, e.what()); }
    catch (...) { throwSpeechError(env, "Unknown speech native exception"); }
}
}
