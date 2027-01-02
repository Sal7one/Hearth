#pragma once
#include "backend_abi.h"
#include "../common/json_utils.h"
#include <array>
#include <cstdint>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

namespace stt::speech {
struct SpeechConfig {
    std::string backend;
    std::string acceleration;
    // A comparison may opt out. Nothing in a request can bypass CPU capability checks.
    // Only a caller that verified the catalog digest may opt into repacking.
    bool allowI8mm = false;
    bool parakeetDrafts = false;
    std::array<std::string, 7> paths; // model, frontend, encoder, decoder, tokenizer, language, reserved
    HearthSpeechConfig value{};
    explicit SpeechConfig(const std::string& json);
    SpeechConfig(const SpeechConfig&) = delete;
    SpeechConfig& operator=(const SpeechConfig&) = delete;
};
struct LoadedBackend {
    const HearthSpeechBackend* api = nullptr;
    // Optional: only plugins built with the asynchronous utterance lane export it.
    HearthSpeechBacklogStatsFn stats = nullptr;
};
const LoadedBackend& loadBackendEx(const std::string& id, const std::string& acceleration = "cpu");
const HearthSpeechBackend& loadBackend(const std::string& id, const std::string& acceleration = "cpu");
// Tests pass the CPU check's answer; the overload above asks this device.
const HearthSpeechBackend& loadBackend(const std::string& id, const std::string& acceleration, bool dotProductCpu);

class SpeechNativeSession {
public:
    SpeechNativeSession(const HearthSpeechBackend& api, const HearthSpeechConfig& config,
                        HearthSpeechBacklogStatsFn stats = nullptr, bool allowI8mm = false,
                        bool parakeetDrafts = false);
    SpeechNativeSession(const HearthSpeechBackend& api, const HearthSpeechConfig& config, bool allowI8mm,
                        bool parakeetDrafts = false);
    ~SpeechNativeSession();
    std::string push(const float* samples, size_t count, int64_t offset);
    std::string pushPcm16(const std::uint8_t* bytes, size_t count, int64_t offset, bool allowDraft = true);
    std::string finish();
    void reset();
    /** Advance the host timeline past audio the caller deliberately dropped.
     *  The backend never saw it, so its internal position stays behind; this keeps
     *  subsequent push() offsets contiguous. */
    void skip(int64_t samples);
    /** Async decode backlog, when the plugin supports it. */
    bool backlog(HearthSpeechBacklogStats& out) const;
    std::string executionInfo() const;
    std::mutex mutex; // JNI calls hold both a lifetime lease and this operation lock.
private:
    void check(int code);
    void validatePush(const void* samples, size_t count, int64_t offset) const;
    std::string drain(bool omitEmpty = false);
    std::vector<float> pcm_;
    const HearthSpeechBackend* api_;
    const bool dotProductBuild_;
    bool packedQ8_ = false;
    bool allowDraft_ = true;
    HearthSpeechBacklogStatsFn stats_ = nullptr;
    void* instance_ = nullptr;
    bool finished_ = false;
    std::string failure_, lastPartialText_, lastPartialLanguage_;
    int64_t accepted_ = 0, utterance_ = 1, revision_ = 0;
};
}
