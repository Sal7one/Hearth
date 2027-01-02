#ifndef HEARTH_SPEECH_BACKEND_ABI_H
#define HEARTH_SPEECH_BACKEND_ABI_H
#include <stddef.h>
#include <stdint.h>

// In-process ABI. No C++ objects or allocations cross the DSO boundary.
// All operations on one instance are serialized by SpeechNativeSession.
// Audio is borrowed for push only. Result strings are borrowed until next/reset/destroy.
// 0 = success, nonzero = failure; copy last_error immediately, on the same thread.
#ifdef __cplusplus
extern "C" {
#endif
#define HEARTH_SPEECH_ABI_VERSION 2
struct HearthSpeechConfig {
    uint32_t size;
    const char *model, *conv_frontend, *encoder, *decoder, *tokenizer, *language;
    int32_t num_threads, right_context, max_utterance_ms, silence_ms;
    float silence_threshold_db;
    const char *acceleration; // cpu, vulkan, or opencl; never an implicit fallback request
    const char *gpu_cache_directory; // app-private OpenCL program cache; empty disables disk caching
};
struct HearthSpeechResult {
    uint32_t size;
    const char *text, *language;
    int32_t is_final;
    int64_t audio_end_samples; // audio position, NOT word-alignment timestamps
};
// Optional sideband for backends that decode utterances on their own worker
// thread. Kept outside HearthSpeechBackend so the structure size (and therefore
// ABI compatibility with an already packaged runtime) does not change: a host
// looks the exported hearth_speech_backlog_stats_v1 symbol up on the plugin.
// Returns 0 when the stats are meaningful, nonzero when this instance has no
// asynchronous decode lane (for example the synchronous Voxtral stream).
struct HearthSpeechBacklogStats {
    uint32_t size;
    int64_t pending_samples;   // queued for decode, not counting the in-flight decode
    int64_t dropped_samples;   // discarded because the bounded backlog was full
    int64_t decoded_samples;   // audio attempted by the decode worker
    int64_t inference_nanos;   // cumulative wall time spent in the decode worker
    int64_t decode_failures;   // failed decodes; the stream continues
    const char *last_error;    // borrowed; may be null
};
typedef int (*HearthSpeechBacklogStatsFn)(void *, struct HearthSpeechBacklogStats *);
struct HearthSpeechBackend {
    uint32_t abi_version, size;
    const char *id, *revision;
    int (*create)(const struct HearthSpeechConfig *, void **);
    void (*destroy)(void *);
    int (*push)(void *, const float *, size_t);
    int (*next)(void *, struct HearthSpeechResult *, int *available);
    int (*finish)(void *);
    int (*reset)(void *);
    const char *(*last_error)(void);
    const char *(*execution_info)(void *); // borrowed until reset/destroy; resolved after model load
};
typedef const struct HearthSpeechBackend *(*HearthSpeechEntry)(void);
#ifdef __cplusplus
}
#endif
#endif
