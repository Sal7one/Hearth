#include "speech_session.h"
#include "../common/arm_cpu_features.h"
#include "../common/logging.h"
#include "../common/model_integrity.h"
#include "../common/pcm_validation.h"
#include "backend_registry.h"
#include "parakeet/live_config.h"
#include "qwen_language.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <dlfcn.h>
#include <fstream>
#include <map>
#include <limits>
#include <set>

namespace stt::speech {
namespace {
bool cohereV2Language(const std::string& language) {
    constexpr std::string_view supported = " en fr de it es pt el nl pl zh ja ko vi ar ";
    return language.size() == 2 && supported.find(" " + language + " ") != std::string_view::npos;
}

// Bench can receive .tstt files over USB, outside the app's verified package
// directory. A marker next to a file cannot authorize the native model parser.
void verifyTsttModel(const HearthSpeechConfig& cfg) {
    struct Pin { std::string_view file; uint64_t bytes; std::string_view sha; bool multilingual; };
    // Keep these native entry-point guards in sync with TsttCatalog.kt.
    static constexpr Pin pins[] = {
        {"accurate.q8.tstt", 116518407, "2a817b96d9c9e134d413fbab0d6815bc95dd320a9bafb75f8d03434f04bfbc70", false},
        {"tiny.q8.tstt", 13939686, "780722eb868f312ee1725bcd627de8b97627b54db12c932839c42935a83ad3fb", false},
        {"cohere_nano.q8.tstt", 445565308, "f0a4de440b240bf4703122749826814f3f21194d1568dac0f14887fcc48762fe", true},
    };
    const std::string_view path(cfg.model ? cfg.model : "");
    const auto filename = path.substr(path.find_last_of('/') + 1);
    for (const auto& pin : pins) {
        if (filename != pin.file) continue;
        if (!cfg.language || (pin.multilingual ? !cohereV2Language(cfg.language) : std::string_view(cfg.language) != "en"))
            throw std::invalid_argument("Unsupported language for this tstt model");
        struct stat file {};
        if (::lstat(cfg.model, &file) != 0 || !S_ISREG(file.st_mode) || file.st_size <= 0 ||
            static_cast<uint64_t>(file.st_size) != pin.bytes)
            throw std::invalid_argument("Missing or wrong size tstt model");
        const auto digest = digestPath(cfg.model, pin.sha);
        if (!digest || digest.kind != ModelPathKind::REGULAR_FILE || digest.aggregateBytes != pin.bytes)
            throw std::invalid_argument("tstt model SHA-256 verification failed");
        return;
    }
    throw std::invalid_argument("Unknown tstt model file");
}

std::string stringField(const JsonValue& j, const char* key, bool required = true) {
    std::string s;
    const auto* v = j.find(key);
    if ((!v || !v->asString(s)) && required) throw std::invalid_argument(std::string("Missing speech field: ") + key);
    if (s.find('\0') != std::string::npos || s.size() > 4096) throw std::invalid_argument(std::string("Invalid speech field: ") + key);
    return s;
}
int intField(const JsonValue& j, const char* key, int lo, int hi) {
    int64_t n = 0; const auto* v = j.find(key);
    if (!v || !v->asInt64(n) || n < lo || n > hi) throw std::invalid_argument(std::string("Invalid speech field: ") + key);
    return static_cast<int>(n);
}
}
SpeechConfig::SpeechConfig(const std::string& json) {
    JsonValue j; std::string error;
    if (!JsonUtils::parse(json, j, &error) || !j.isObject()) throw std::invalid_argument("Speech config: " + error);
    if (!JsonUtils::validateObjectKeys(j, {"backend", "acceleration", "allowI8mm", "parakeetDrafts", "gpuCacheDirectory", "model", "frontend", "encoder", "decoder", "tokenizer", "language", "numThreads", "rightContext", "maxUtteranceMs", "silenceMs", "silenceThresholdDb"}, &error)) throw std::invalid_argument(error);
    if (const auto* option = j.find("allowI8mm"); option && !option->asBool(allowI8mm))
        throw std::invalid_argument("Invalid speech field: allowI8mm");
    backend = stringField(j, "backend");
    if (const auto* option = j.find("parakeetDrafts"); option &&
        (!option->asBool(parakeetDrafts) || (parakeetDrafts && backend != "parakeet")))
        throw std::invalid_argument("Invalid speech field: parakeetDrafts");
    acceleration = j.find("acceleration") ? stringField(j, "acceleration") : "cpu";
    backendSpec(backend, acceleration);
    const char* names[] = {"model", "frontend", "encoder", "decoder", "tokenizer", "language"};
    for (size_t i = 0; i < 6; ++i) paths[i] = stringField(j, names[i]);
    paths[6] = stringField(j, "gpuCacheDirectory", false);
    value = {sizeof(value), paths[0].c_str(), paths[1].c_str(), paths[2].c_str(), paths[3].c_str(), paths[4].c_str(), paths[5].c_str(),
        intField(j, "numThreads", 1, 8), intField(j, "rightContext", 0, 13),
        intField(j, "maxUtteranceMs", 1000, 15000), intField(j, "silenceMs", 200, 2000), -45, acceleration.c_str(), paths[6].c_str()};
    if (value.max_utterance_ms % 20 || value.silence_ms % 20) throw std::invalid_argument("Speech segmentation must use 20ms frames");
    double db = 0; const auto* threshold = j.find("silenceThresholdDb");
    if (!threshold || !threshold->asDouble(db) || !std::isfinite(db) || db < -100 || db > -10) throw std::invalid_argument("Invalid speech silenceThresholdDb");
    value.silence_threshold_db = static_cast<float>(db);
    if (backend == "tinyasr") {
        if (paths[0].empty() || paths[1].empty() || paths[0] == paths[1])
            throw std::invalid_argument("TinyASR requires a recognition pack and Silero VAD");
        // The backend checks this exact tag against the loaded TZF language table.
        if (paths[5].empty() || paths[5] == "auto" || paths[5].size() > 32 ||
            paths[5].find_first_not_of("abcdefghijklmnopqrstuvwxyz-") != std::string::npos)
            throw std::invalid_argument("TinyASR requires one explicit language");
    } else if (backend == "tstt") {
        if (paths[0].size() <= 5 || paths[0].compare(paths[0].size() - 5, 5, ".tstt") != 0 ||
            !paths[1].empty() || !paths[2].empty() || !paths[3].empty() || !paths[4].empty())
            throw std::invalid_argument("tstt requires one .tstt model path");
        if (!cohereV2Language(paths[5]))
            throw std::invalid_argument("Unsupported tstt source declaration. Select the spoken language.");
    } else if (backend == "parakeet") {
        if (paths[0].empty()) throw std::invalid_argument("Parakeet requires a GGUF model path");
        if (paths[5] != "en") throw std::invalid_argument("Parakeet requires English (en)");
    } else if (backend == "moonshine") {
        if (paths[0].empty() || paths[2].empty() || paths[3].empty())
            throw std::invalid_argument("Moonshine requires tokens, encoder and merged decoder paths");
        if (paths[5] != "auto" && paths[5] != "en" && paths[5] != "ar" && paths[5] != "es" &&
            paths[5] != "ja" && paths[5] != "ko" && paths[5] != "uk" && paths[5] != "vi" && paths[5] != "zh")
            throw std::invalid_argument("Unsupported Moonshine source declaration: " + paths[5]);
    } else if (backend == "qwen3_asr") {
        for (int i = 1; i <= 4; ++i) if (paths[i].empty()) throw std::invalid_argument("Qwen requires frontend, encoder, decoder and tokenizer paths");
        qwenLanguageName(paths[5]); // Validate before loading the backend.
    } else if (backend == "omnilingual_ctc") {
        if (paths[0].empty() || paths[4].empty()) throw std::invalid_argument("Omnilingual CTC requires ONNX model and tokens paths");
        if (paths[5] != "auto" && paths[5] != "en" && paths[5] != "ar" && paths[5] != "ru" && paths[5] != "zh")
            throw std::invalid_argument("Unsupported Omnilingual source declaration: " + paths[5]);
    } else if (backend == "phonon") {
        for (int i = 0; i <= 3; ++i) if (paths[i].empty())
            throw std::invalid_argument("Phonon requires tokens, joiner, encoder and decoder paths");
        const std::string supported = " auto en es fr de it pt nl pl ru uk ro cs sk bg hr sv da fi et lv lt hu sl mt el ";
        if (paths[5].find_first_of(" \t\r\n") != std::string::npos ||
            supported.find(" " + paths[5] + " ") == std::string::npos)
            throw std::invalid_argument("Unsupported Phonon source declaration: " + paths[5]);
    } else if (backend == "transcribepsy") {
        if (paths[0].empty()) throw std::invalid_argument("TranscribePsy requires a GGUF model path");
        if (paths[5] != "auto" && paths[5] != "en" && paths[5] != "nl" && paths[5] != "fr" &&
            paths[5] != "de" && paths[5] != "it" && paths[5] != "pl" && paths[5] != "pt" && paths[5] != "es")
            throw std::invalid_argument("Unsupported TranscribePsy source declaration: " + paths[5]);
    } else if (backend == "cohere_asr" || backend == "cohere_v2" || backend == "funasr_mlt_nano" || backend == "voxtral_realtime") {
        if (paths[0].empty()) throw std::invalid_argument("Native multilingual speech requires a GGUF model path");
        if (backend == "cohere_asr" && paths[5] != "ar" && paths[5] != "en")
            throw std::invalid_argument("Cohere Arabic requires ar or en; Auto is unavailable");
        if (backend == "cohere_v2" && !cohereV2Language(paths[5]))
            throw std::invalid_argument("Unsupported Cohere Transcribe 2 source declaration. Select the spoken language.");
        if (backend == "voxtral_realtime") {
            const std::string supported = " auto ar en fr es de ru zh ja it pt nl hi ko ";
            if (supported.find(" " + paths[5] + " ") == std::string::npos) throw std::invalid_argument("Unsupported Voxtral source declaration");
        }
        if (backend == "funasr_mlt_nano") {
            const std::string supported = " auto ar en zh yue ja ko vi id th ms fil hi bg hr cs da nl et fi el hu ga lv lt mt pl pt ro sk sl sv ";
            if (supported.find(" " + paths[5] + " ") == std::string::npos) throw std::invalid_argument("Unsupported Fun-ASR MLT source language");
        }
    } else if (backend == "owsm" || backend == "audar_mtmd") {
        if (paths[0].empty() || (backend == "audar_mtmd" && paths[2].empty()))
            throw std::invalid_argument("OWSM/Audar requires its complete GGUF package");
        if (paths[5] != "auto" && paths[5] != "ar" && paths[5] != "en")
            throw std::invalid_argument("OWSM/Audar source language must be Auto, Arabic or English");
    } else if (backend == "nemotron_3_5") {
        if (paths[0].empty() || paths[5].empty()) throw std::invalid_argument("Nemotron requires a model path and source language");
        const int r = value.right_context;
        if (r != 0 && r != 1 && r != 3 && r != 6 && r != 13) throw std::invalid_argument("Nemotron right context must be 0, 1, 3, 6 or 13");
    } else throw std::invalid_argument("Unknown speech backend: " + backend);
}

namespace {
std::mutex backendGate;
std::set<const HearthSpeechBackend*> dotProductBuilds;
bool isDotProductBuild(const HearthSpeechBackend& api) {
    std::lock_guard<std::mutex> lock(backendGate);
    return dotProductBuilds.count(&api) != 0;
}

LoadedBackend openBackend(const BackendSpec& spec, const std::string& suffix, std::string& error) {
#ifdef __APPLE__
    const std::string name = spec.library + suffix + ".dylib";
#else
    const std::string name = spec.library + suffix + ".so";
#endif
    void* library = dlopen(name.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        const char* e = dlerror();
        error = e ? e : "dlopen failed without an error string";
        return {};
    }
    auto entry = reinterpret_cast<HearthSpeechEntry>(dlsym(library, spec.symbol));
    const auto* api = entry ? entry() : nullptr;
    if (spec.accepts(api)) {
        // Optional sideband symbol; absence means the plugin predates the
        // asynchronous utterance lane or keeps its synchronous streaming lane.
        auto stats = reinterpret_cast<HearthSpeechBacklogStatsFn>(dlsym(library, "hearth_speech_backlog_stats_v1"));
        return LoadedBackend{api, stats};
    }
    dlclose(library);
    error = std::string("Speech backend ABI/revision mismatch: ") + spec.id;
    return {};
}

// Repacking needs private RAM. Require enough headroom for the model plus
// 256 MiB of processing space. Retain the current loader if this is unknown.
uint64_t availableRamKiB() {
#if defined(HEARTH_TEST_I8MM_CAPABILITIES) && !defined(__ANDROID__)
    return HEARTH_TEST_I8MM_CAPABILITIES;
#else
    std::ifstream input("/proc/meminfo");
    std::string key;
    while (input >> key) {
        if (key == "MemAvailable:") {
            uint64_t kib;
            std::string unit;
            return (input >> kib >> unit) && unit == "kB" ? kib : 0;
        }
        input.ignore(std::numeric_limits<std::streamsize>::max(), '\n');
    }
    return 0;
#endif
}

bool canPackQ8(const char* backend, const HearthSpeechConfig& config) {
    if (!config.acceleration || std::string_view(config.acceleration) != "cpu" || !config.model ||
        (config.encoder && *config.encoder) || (config.decoder && *config.decoder) ||
        (config.conv_frontend && *config.conv_frontend) || (config.tokenizer && *config.tokenizer)) return false;
    // Downloaders check the catalog digest. Imported models may use a custom
    // manifest, and Quest renames the file. Size only filters likely candidates.
    // The optimized plugins also reject incompatible layouts at model load.
    const std::string_view id(backend);
    const auto bytes = id == "cohere_v2" ? 527797280 : id == "nemotron_3_5" ? 741548352 : 0;
    if (!bytes) return false;
#if !defined(HEARTH_TEST_I8MM_CAPABILITIES) || defined(__ANDROID__)
    if (!deviceRunsArmV82I8mm()) return false;
#endif
    struct stat info {};
    return ::lstat(config.model, &info) == 0 && S_ISREG(info.st_mode) && info.st_size == bytes &&
           availableRamKiB() >= (bytes + 1023u) / 1024u + 256u * 1024u;
}

const HearthSpeechBackend* packedQ8Backend(const char* id) {
    static std::map<std::string, const HearthSpeechBackend*> loaded;
    std::lock_guard<std::mutex> lock(backendGate);
    if (auto it = loaded.find(id); it != loaded.end()) return it->second;
    std::string error;
    const auto* api = openBackend(backendSpec(id, "cpu"), "_i8mm_q8", error).api;
    if (!api) LOG_W("Speech", "Using standard CPU build for %s: %s", id, error.c_str());
    loaded.emplace(id, api);
    return api;
}
}

const LoadedBackend& loadBackendExImpl(const std::string& id, const std::string& acceleration, bool dotProductCpu) {
    const auto& spec = backendSpec(id, acceleration);
    // Like System.loadLibrary: successful runtimes stay loaded for process life.
    // Avoid unloading ORT/GGML while their thread-local destructors still exist.
    static std::map<std::string, LoadedBackend> loaded;
    std::lock_guard<std::mutex> lock(backendGate);
    const bool tryDotProduct = acceleration == "cpu" && dotProductCpu && spec.hasDotProductBuild();
    const auto key = id + ":" + acceleration + (tryDotProduct ? ":dotprod" : "");
    if (auto it = loaded.find(key); it != loaded.end()) return it->second;
    std::string error;
    LoadedBackend found;
    if (tryDotProduct) {
        found = openBackend(spec, "_dotprod", error);
        // Same pinned source, so losing it costs speed only. The user's choice of engine still holds.
        if (found.api) dotProductBuilds.insert(found.api);
        else LOG_W("Speech", "Using the portable build of %s: %s", spec.id, error.c_str());
    }
    if (!found.api) found = openBackend(spec, acceleration == "cpu" ? "" : "_" + acceleration, error);
    if (!found.api) throw std::runtime_error(error);
    return loaded.emplace(key, found).first->second;
}

const LoadedBackend& loadBackendEx(const std::string& id, const std::string& acceleration) {
    return loadBackendExImpl(id, acceleration, deviceRunsArmV82DotProduct());
}

const HearthSpeechBackend& loadBackend(const std::string& id, const std::string& acceleration) {
    return *loadBackendEx(id, acceleration).api;
}

const HearthSpeechBackend& loadBackend(const std::string& id, const std::string& acceleration, bool dotProductCpu) {
    return *loadBackendExImpl(id, acceleration, dotProductCpu).api;
}

SpeechNativeSession::SpeechNativeSession(const HearthSpeechBackend& api, const HearthSpeechConfig& config,
                                         bool allowI8mm, bool parakeetDrafts)
    : SpeechNativeSession(api, config, nullptr, allowI8mm, parakeetDrafts) {}

SpeechNativeSession::SpeechNativeSession(const HearthSpeechBackend& api, const HearthSpeechConfig& config,
                                         HearthSpeechBacklogStatsFn stats, bool allowI8mm, bool parakeetDrafts)
    : api_(&api), dotProductBuild_(isDotProductBuild(api)), stats_(stats) {
    if (api.id && std::string_view(api.id) == "tstt") verifyTsttModel(config);
    // Only switch an automatically selected CPU build. Explicit Bench libraries,
    // GPU paths and the portable build keep their original ABI and timing.
    if (allowI8mm && dotProductBuild_ && canPackQ8(api.id, config)) {
        if (const auto* fast = packedQ8Backend(api.id)) {
            if (!fast->create(&config, &instance_) && instance_) {
                api_ = fast;
                packedQ8_ = true;
                stats_ = nullptr;
                return;
            }
            if (instance_) fast->destroy(instance_);
            instance_ = nullptr;
            LOG_W("Speech", "Packed Q8 model initialization failed for %s, retrying standard CPU build", api.id);
        }
    }
    const bool live = parakeetDrafts && api.id && std::string_view(api.id) == "parakeet" &&
        config.acceleration && std::string_view(config.acceleration) == "cpu";
    parakeet::LiveConfig extended{config, &allowDraft_};
    extended.base.size = sizeof(extended);
    const int code = api.create(live ? &extended.base : &config, &instance_);
    if (code || !instance_) {
        const std::string error = api.last_error();
        if (instance_) api.destroy(instance_);
        instance_ = nullptr;
        throw std::runtime_error(error.empty() ? "Speech backend create returned no instance" : error);
    }
}
SpeechNativeSession::~SpeechNativeSession() { if (instance_) api_->destroy(instance_); }
std::string SpeechNativeSession::executionInfo() const {
    const char* info = api_->execution_info(instance_);
    if (!info || !*info || std::strlen(info) > 4096) throw std::runtime_error("Speech backend returned invalid execution information");
    if (packedQ8_) return std::string(info) + " · ARM I8MM packed Q8";
    return dotProductBuild_ ? std::string(info) + " · ARMv8.2 dot product" : info;
}
void SpeechNativeSession::check(int code) {
    if (code) {
        failure_ = api_->last_error();
        if (failure_.empty()) failure_ = "Speech backend returned status " + std::to_string(code);
        throw std::runtime_error(failure_);
    }
}
void SpeechNativeSession::validatePush(const void* samples, size_t count, int64_t offset) const {
    if (!failure_.empty()) throw std::runtime_error(failure_);
    if (finished_) throw std::logic_error("Speech input is already finished");
    if (offset != accepted_) throw std::invalid_argument("Speech audio discontinuity: expected sample " + std::to_string(accepted_) + ", received " + std::to_string(offset));
    if (!samples || count == 0 || count > 16000) throw std::invalid_argument("Speech push requires 1..16000 mono samples");
    if (accepted_ > std::numeric_limits<int64_t>::max() - static_cast<int64_t>(count)) throw std::overflow_error("Speech sample counter overflow");
}

std::string SpeechNativeSession::pushPcm16(const std::uint8_t* bytes, size_t count, int64_t offset, bool allowDraft) {
    validatePush(bytes, count, offset);
    if (pcm_.size() < count) pcm_.resize(count);
    // Slices may be unaligned. Every PCM16 value maps exactly into [-1, 1).
    for (size_t i = 0; i < count; ++i) {
        const auto value = bytes[i * 2] | (bytes[i * 2 + 1] << 8);
        pcm_[i] = static_cast<float>((value ^ 0x8000) - 0x8000) / 32768.0f;
    }
    allowDraft_ = allowDraft;
    check(api_->push(instance_, pcm_.data(), count));
    accepted_ += static_cast<int64_t>(count);
    return drain(true);
}

std::string SpeechNativeSession::push(const float* samples, size_t count, int64_t offset) {
    validatePush(samples, count, offset);
    if (!pcm::normalized(samples, count)) throw std::invalid_argument("Speech samples must be finite and normalized");
    allowDraft_ = true;
    check(api_->push(instance_, samples, count));
    accepted_ += static_cast<int64_t>(count);
    return drain();
}
std::string SpeechNativeSession::finish() {
    if (!failure_.empty()) throw std::runtime_error(failure_);
    if (finished_) throw std::logic_error("Speech input is already finished");
    check(api_->finish(instance_)); finished_ = true; return drain();
}
void SpeechNativeSession::reset() {
    // Reset is an explicit discontinuity and may recover a failed request.
    check(api_->reset(instance_)); accepted_ = 0; ++utterance_; revision_ = 0; finished_ = false; failure_.clear(); lastPartialText_.clear(); lastPartialLanguage_.clear();
}
void SpeechNativeSession::skip(int64_t samples) {
    if (samples < 0 || samples > 16'000'000) throw std::invalid_argument("Invalid skipped sample count");
    if (samples == 0) return;
    if (!failure_.empty()) throw std::runtime_error(failure_);
    if (finished_) throw std::logic_error("Speech input is already finished");
    if (accepted_ > std::numeric_limits<int64_t>::max() - samples) throw std::overflow_error("Speech sample counter overflow");
    // The audio was dropped before the backend saw it; advancing the host clock
    // keeps the next push contiguous without touching the model.
    accepted_ += samples;
}
bool SpeechNativeSession::backlog(HearthSpeechBacklogStats& out) const {
    if (!stats_) return false;
    out = {};
    out.size = sizeof(out);
    return stats_(instance_, &out) == 0;
}
std::string SpeechNativeSession::drain(bool omitEmpty) {
    JsonValue::Array events;
    for (int i = 0; i <= 64; ++i) {
        HearthSpeechResult result{}; result.size = sizeof(result); int available = 0;
        check(api_->next(instance_, &result, &available));
        if (!available) {
            HearthSpeechBacklogStats stats{};
            const bool hasStats = backlog(stats);
            if (omitEmpty && events.empty() && !hasStats) return {};
            JsonValue::Object document{{"events", JsonValue::array(std::move(events))}, {"acceptedSamples", accepted_}};
            // Async utterance backends report their own bounded backlog here.
            if (hasStats) {
                const std::string error = stats.last_error ? std::string(stats.last_error, std::min<size_t>(std::strlen(stats.last_error), 4096)) : "";
                document.emplace_back("backlogPendingSamples", std::max<int64_t>(0, stats.pending_samples));
                document.emplace_back("backlogDroppedSamples", std::max<int64_t>(0, stats.dropped_samples));
                document.emplace_back("backlogDecodedSamples", std::max<int64_t>(0, stats.decoded_samples));
                document.emplace_back("backlogInferenceNanos", std::max<int64_t>(0, stats.inference_nanos));
                document.emplace_back("decodeFailures", std::max<int64_t>(0, stats.decode_failures));
                document.emplace_back("lastDecodeError", error);
            }
            return JsonUtils::stringify(JsonValue::object(std::move(document)));
        }
        if (i == 64 || result.size != sizeof(result) || !result.text || !result.language || result.audio_end_samples < 0 || result.audio_end_samples - accepted_ > 16000) {
            failure_ = "Invalid or unbounded result from speech backend"; throw std::runtime_error(failure_);
        }
        if (std::strlen(result.text) > 32768 || std::strlen(result.language) > 128) { failure_ = "Speech backend transcript exceeds limit"; throw std::runtime_error(failure_); }
        if (!result.is_final && lastPartialText_ == result.text && lastPartialLanguage_ == result.language) continue;
        lastPartialText_ = result.is_final ? "" : result.text;
        lastPartialLanguage_ = result.is_final ? "" : result.language;
        events.push_back(JsonValue::object({{"text", result.text}, {"language", result.language},
            {"final", result.is_final != 0}, {"utteranceId", utterance_}, {"revision", ++revision_},
            {"audioEndSamples", result.audio_end_samples}}));
        if (result.is_final) { ++utterance_; revision_ = 0; }
    }
    throw std::logic_error("Unreachable speech drain state");
}
}
