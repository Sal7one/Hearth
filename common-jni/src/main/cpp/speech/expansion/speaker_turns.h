#pragma once

#include "transcribe/diarize.h"
#include "transcribe/nemotron3_diar.h"
#include <algorithm>
#include <cctype>
#include <string>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <vector>

namespace stt::speech::expansion {

// One diarizer follows the whole recording. Only the unprocessed tail and the
// current speaker's audio are retained here. A reset starts a new speaker map.
class SpeakerTurns {
    using Model = std::unique_ptr<transcribe_model, decltype(&transcribe_model_free)>;
    using Stream = std::unique_ptr<transcribe_diarize_session, decltype(&transcribe_diarize_session_free)>;
    Model model{nullptr, transcribe_model_free};
    Stream stream{nullptr, transcribe_diarize_session_free};
    std::vector<float> pending, turn;
    std::vector<uint8_t> activity;
    int64_t consumed = 0;
    size_t maxSamples, silenceSamples, quiet = 0;
    int speaker = 0;
    const bool offline;
    bool ended = false;

    static void requireOk(transcribe_status status) {
        if (status != TRANSCRIBE_OK) {
            const auto* reason = transcribe_status_string(status);
            throw std::runtime_error(std::string("Nemotron diarization: ") + (reason ? reason : "unknown status"));
        }
    }
    transcribe_speaker_segment segment(int i) const {
        transcribe_speaker_segment s;
        transcribe_speaker_segment_init(&s);
        requireOk(transcribe_diarize_get_segment(stream.get(), i, &s));
        if (s.speaker_id < 1 || s.speaker_id > 8 || s.t0_ms < 0 || s.t1_ms < s.t0_ms)
            throw std::runtime_error("Invalid Nemotron speaker segment");
        return s;
    }

    // The upstream result is cumulative and sorted by speaker, then time.
    // Seek within each lane so a long meeting never replays its entire history.
    void readActivity(size_t count) {
        activity.assign((count + 159) / 160, 0);
        const auto startMs = consumed / 16;
        const auto endMs = (consumed + static_cast<int64_t>(count) + 15) / 16;
        const int total = transcribe_diarize_n_segments(stream.get());
        if (total < 0) throw std::runtime_error("Invalid Nemotron speaker count");
        for (int id = 1; id <= 8; ++id) {
            int lo = 0, hi = total;
            while (lo < hi) {
                const int mid = lo + (hi - lo) / 2;
                const auto s = segment(mid);
                if (s.speaker_id < id || (s.speaker_id == id && s.t1_ms <= startMs)) lo = mid + 1;
                else hi = mid;
            }
            for (; lo < total; ++lo) {
                const auto s = segment(lo);
                if (s.speaker_id != id || s.t0_ms >= endMs) break;
                const auto first = (std::max(startMs, s.t0_ms) - startMs) / 10;
                const auto last = (std::min(endMs, s.t1_ms) - startMs + 9) / 10;
                for (auto i = first; i < last; ++i) activity[i] |= uint8_t(1u << (id - 1));
            }
        }
    }

    template<class Emit> void flush(Emit& emit) {
        if (speaker && !turn.empty()) {
            const size_t trim = quiet > 3200 ? quiet - 3200 : 0;
            turn.resize(turn.size() - trim);
            emit(turn, consumed, speaker);
        }
        turn.clear();
        quiet = 0;
        speaker = 0;
    }
    template<class Emit> void drain(bool final, Emit& emit) {
        transcribe_diarize_result result;
        transcribe_diarize_result_init(&result);
        requireOk(transcribe_diarize_get_result(stream.get(), &result));
        if (result.processed_ms < consumed / 16 || result.processed_ms > (consumed + int64_t(pending.size())) / 16 + 80)
            throw std::runtime_error("Invalid Nemotron stream clock");
        const auto count = final ? pending.size() :
            std::min(pending.size() / 160, size_t(result.processed_ms / 10 - consumed / 160)) * 160;
        if (count) readActivity(count);
        for (size_t pos = 0; pos < count; pos += 160) {
            const size_t n = std::min<size_t>(160, count - pos);
            const auto mask = activity[pos / 160];
            // On overlap, keep the active speaker. Never send the same audio twice to ASR.
            if (mask && (!speaker || !(mask & (1u << (speaker - 1))))) {
                if (speaker) flush(emit);
                speaker = 1;
                while (!(mask & (1u << (speaker - 1)))) ++speaker;
            }
            if (speaker) {
                turn.insert(turn.end(), pending.data() + pos, pending.data() + pos + n);
                quiet = mask ? 0 : quiet + n;
            }
            consumed += n;
            if (speaker && (turn.size() >= maxSamples || quiet >= silenceSamples)) flush(emit);
        }
        if (count) pending.erase(pending.begin(), pending.begin() + count);
        if (final) flush(emit);
        // Maximum lookahead plus a feed block. File mode processes 30.4 s at a time.
        if (pending.size() > (offline ? 32u : 2u) * 16000)
            throw std::runtime_error("Nemotron speaker tracking fell behind");
    }
public:
    SpeakerTurns(const char* path, const transcribe_model_load_params& load, int threads,
                 size_t maximum, size_t silence, const std::string& expectedBackend, bool fileMode)
        : maxSamples(maximum), silenceSamples(silence), offline(fileMode) {
        transcribe_model* raw = nullptr;
        const auto loaded = transcribe_model_load_file(path, &load, &raw);
        model.reset(raw);
        requireOk(loaded);
        if (!model) throw std::runtime_error("Nemotron returned no model");
        const char* arch = transcribe_model_arch_string(raw);
        const char* variant = transcribe_model_variant_string(raw);
        const char* backend = transcribe_model_backend(raw);
        if (!arch || std::string(arch) != "nemotron3_diar" || !variant || std::string(variant) != "Nemotron-3-Diarization")
            throw std::invalid_argument("Expected NVIDIA Nemotron 3 Diarization GGUF");
        std::string actual = backend ? backend : "";
        std::transform(actual.begin(), actual.end(), actual.begin(), [](unsigned char c) { return std::tolower(c); });
        if (actual != expectedBackend) throw std::runtime_error("Nemotron did not use the selected backend");
        transcribe_diarize_info info;
        transcribe_diarize_info_init(&info);
        requireOk(transcribe_diarize_get_info(raw, &info));
        if (!info.supports_streaming || info.max_speakers != 8 || info.sample_rate != 16000)
            throw std::invalid_argument("Nemotron requires streaming 16 kHz audio and eight speaker slots");
        transcribe_diarize_session_params params;
        transcribe_diarize_session_params_init(&params);
        params.n_threads = threads;
        transcribe_diarize_session* created = nullptr;
        const auto opened = transcribe_diarize_session_init(raw, &params, &created);
        stream.reset(created);
        requireOk(opened);
        if (!stream) throw std::runtime_error("Nemotron returned no session");
        turn.reserve(maxSamples);
        reset();
    }
    void reset() {
        transcribe_diarize_stream_reset(stream.get());
        transcribe_nemotron3_diar_diarize_ext ext;
        transcribe_nemotron3_diar_diarize_ext_init(&ext);
        ext.preset = offline ? TRANSCRIBE_NEMOTRON3_DIAR_PRESET_VERY_HIGH_LATENCY
                             : TRANSCRIBE_NEMOTRON3_DIAR_PRESET_LOW_LATENCY;
        transcribe_diarize_params params;
        transcribe_diarize_params_init(&params);
        params.family = &ext.ext;
        requireOk(transcribe_diarize_stream_begin(stream.get(), &params));
        pending.clear();
        turn.clear();
        consumed = 0;
        quiet = 0;
        speaker = 0;
        ended = false;
    }
    template<class Emit> void push(const float* pcm, size_t count, Emit emit) {
        if (ended || !pcm || !count || count > 16000) throw std::invalid_argument("Invalid Nemotron audio block");
        pending.insert(pending.end(), pcm, pcm + count);
        requireOk(transcribe_diarize_stream_feed(stream.get(), pcm, static_cast<int>(count)));
        drain(false, emit);
    }
    template<class Emit> void finish(Emit emit) {
        if (ended) return;
        ended = true;
        requireOk(transcribe_diarize_stream_flush(stream.get()));
        drain(true, emit);
    }
};
}
