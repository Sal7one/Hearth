#include <iostream>
#include <cstdlib>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

#include "../../jni/jni_helper.h"

extern "C" {
jlong Java_com_sal7one_common_1jni_core_VadDetector_nativeCreate(
    JNIEnv*, jobject, jfloat, jfloat, jint, jint, jint, jint);
jstring Java_com_sal7one_common_1jni_core_VadDetector_nativeProcess(JNIEnv*, jobject, jlong, jshortArray, jint);
void Java_com_sal7one_common_1jni_core_VadDetector_nativePushAudio(JNIEnv*, jobject, jlong, jshortArray, jint);
void Java_com_sal7one_common_1jni_core_VadDetector_nativeDestroy(JNIEnv*, jobject, jlong);
}

static int failures = 0;
#define CHECK(condition) do { if (!(condition)) { \
    ++failures; std::cerr << "FAIL " << __LINE__ << ": " #condition "\n"; \
} } while (0)

static std::string takeException(JNIEnv* env) {
    jthrowable error = env->ExceptionOccurred();
    CHECK(error != nullptr);
    env->ExceptionClear();
    if (!error) return {};
    jclass type = env->GetObjectClass(error);
    jmethodID getMessage = env->GetMethodID(type, "getMessage", "()Ljava/lang/String;");
    jstring message = static_cast<jstring>(env->CallObjectMethod(error, getMessage));
    jni::JStringGuard text(env, message);
    CHECK(text.valid());
    const std::string result = text.str();
    env->DeleteLocalRef(message);
    env->DeleteLocalRef(type);
    env->DeleteLocalRef(error);
    return result;
}

static int throwFromMacro(JNIEnv* env) {
    JNI_TRY_CATCH_BEGIN
    throw std::runtime_error(u8"macro failed: 🧪");
    JNI_TRY_CATCH_END(env, -1)
}

// Linux's negative control proves the JVM-only LSan suppression cannot hide
// an allocation leaked by Hearth C++ code. The pointer leaves the live stack.
__attribute__((noinline)) static void nativeLeakProbe() {
    void* volatile allocation = std::malloc(32);
    if (!allocation) std::abort();
}

int main(int argc, char** argv) {
    if (argc == 2 && std::string(argv[1]) == "--native-leak-probe") {
        nativeLeakProbe();
        return 0;
    }
    JavaVMOption option{const_cast<char*>("-Xcheck:jni"), nullptr};
    JavaVMInitArgs args{};
    args.version = JNI_VERSION_1_8;
    args.nOptions = 1;
    args.options = &option;
    JavaVM* vm = nullptr;
    JNIEnv* env = nullptr;
    CHECK(JNI_CreateJavaVM(&vm, reinterpret_cast<void**>(&env), &args) == JNI_OK);
    if (!env) return 1;

    const auto detector = Java_com_sal7one_common_1jni_core_VadDetector_nativeCreate(
        env, nullptr, -30, -45, 80, 200, 20, 16000);
    CHECK(detector != 0);
    auto samples = env->NewShortArray(800);
    auto result = Java_com_sal7one_common_1jni_core_VadDetector_nativeProcess(env, nullptr, detector, samples, 800);
    CHECK(result != nullptr && !env->ExceptionCheck());
    CHECK(jni::JStringGuard(env, result).str() == "[]");
    env->DeleteLocalRef(result);
    Java_com_sal7one_common_1jni_core_VadDetector_nativePushAudio(env, nullptr, detector, samples, 0);
    CHECK(!env->ExceptionCheck());
    Java_com_sal7one_common_1jni_core_VadDetector_nativePushAudio(env, nullptr, detector, samples, 801);
    CHECK(takeException(env) == "Invalid VAD sample count");
    CHECK(!Java_com_sal7one_common_1jni_core_VadDetector_nativeProcess(env, nullptr, detector, nullptr, 1));
    CHECK(takeException(env) == "Invalid VAD sample count");
    Java_com_sal7one_common_1jni_core_VadDetector_nativeDestroy(env, nullptr, detector);
    CHECK(!Java_com_sal7one_common_1jni_core_VadDetector_nativeProcess(env, nullptr, detector, samples, 800));
    CHECK(takeException(env) == "VAD detector is closed");
    env->DeleteLocalRef(samples);

    jni::throwRuntimeException(env, u8"decode failed: 中文 😀");
    CHECK(takeException(env) == u8"decode failed: 中文 😀");

    jni::throwIllegalArgumentException(env, u8"wrong язык");
    CHECK(takeException(env) == u8"wrong язык");

    jni::throwIllegalStateException(env, "first exception");
    jni::throwRuntimeException(env, "must not replace the first exception");
    CHECK(takeException(env) == "first exception");

    CHECK(throwFromMacro(env) == -1);
    CHECK(takeException(env) == u8"macro failed: 🧪");

    jni::throwRuntimeException(env, "bad\xC0\xAF UTF-8");
    CHECK(takeException(env).find("UTF-8") != std::string::npos);

    CHECK(jni::getEnvForVm(vm) == env); // JVM-owned thread is not registered for detach.
    for (int i = 0; i < 16; ++i) {
        std::thread worker([&] {
            JNIEnv* first = jni::getEnvForVm(vm);
            CHECK(first != nullptr);
            CHECK(jni::getEnvForVm(vm) == first); // attach once per native thread
            CHECK(vm->GetEnv(reinterpret_cast<void**>(&first), JNI_VERSION_1_6) == JNI_OK);
        });
        worker.join(); // pthread-key destructor detaches before join returns.
    }

    CHECK(vm->DestroyJavaVM() == JNI_OK);
    if (failures) {
        std::cerr << "jni_helper_test: " << failures << " failures\n";
        return 1;
    }
    std::cout << "jni_helper_test: ALL PASS\n";
    return 0;
}
