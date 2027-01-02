#pragma once
#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <deque>
#include <functional>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <utility>
#include <vector>
namespace stt::speech {
// 16 s of 16 kHz audio. One full 15 s utterance therefore always fits, and the
// oldest completed utterances are discarded before that bound is exceeded. The
// packaged Kotlin tuning mirrors this number in SpeechTuning.SPEECH_BACKLOG_MS;
// change both together (the config ABI has no field to carry it).
inline constexpr size_t kUtteranceBacklogSamples = 16 * 16000;
struct DecodeJob {
    std::vector<float> audio;
    int64_t end = 0;         // audio position of the utterance end
    uint64_t generation = 0; // results from a reset timeline are discarded
    int speaker = 0;         // 1..8 for diarized turns, 0 when no speaker label applies
};
struct DecodeBacklogStats {
    int64_t pending_samples = 0, dropped_samples = 0, decoded_samples = 0, inference_nanos = 0, decode_failures = 0;
    std::string last_error;
};
// A single offline decode lane. Capture only appends a finished utterance; this
// worker is the only caller of the model. When the backlog is full the oldest
// utterances are dropped so the newest audio keeps being transcribed; the
// session is never failed for being behind. A decode failure is counted and
// reported, then the next utterance is attempted.
class UtteranceDecodeQueue {
public:
    using Decode = std::function<void(const DecodeJob &)>;
    UtteranceDecodeQueue(size_t capacitySamples, Decode decode)
        : capacity_(capacitySamples), decode_(std::move(decode)) {
        if (capacitySamples == 0) throw std::invalid_argument("Speech decode backlog must be positive");
        if (!decode_) throw std::invalid_argument("Speech decode backlog needs a decoder");
        worker_ = std::thread([this] { run(); });
    }
    ~UtteranceDecodeQueue() { close(); }
    UtteranceDecodeQueue(const UtteranceDecodeQueue &) = delete;
    UtteranceDecodeQueue &operator=(const UtteranceDecodeQueue &) = delete;

    void submit(std::vector<float> audio, int64_t end, uint64_t generation, int speaker = 0) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!accepting_) throw std::logic_error("Speech decode queue is already finished");
        // Drop whole oldest utterances, never a partial one: the newest audio
        // survives and the model still receives a complete utterance.
        while (!pending_.empty() && pending_samples_ + static_cast<int64_t>(audio.size()) > static_cast<int64_t>(capacity_)) {
            const int64_t dropped = static_cast<int64_t>(pending_.front().audio.size());
            pending_samples_ -= dropped;
            dropped_samples_ += dropped;
            pending_.pop_front();
        }
        pending_samples_ += static_cast<int64_t>(audio.size());
        pending_.push_back(DecodeJob{std::move(audio), end, generation, speaker});
        ready_.notify_one();
    }
    /** Forget queued work. An in-flight decode still completes and its result
     *  is discarded by the backend's generation check. */
    void discard() {
        std::lock_guard<std::mutex> lock(mutex_);
        pending_.clear();
        pending_samples_ = 0;
        idle_.notify_all();
    }
    /** Discard queued work but let an already-running decode finish. */
    void discardAndWait() {
        std::unique_lock<std::mutex> lock(mutex_);
        pending_.clear();
        pending_samples_ = 0;
        idle_.notify_all();
        idle_.wait(lock, [this] { return !busy_; });
    }
    /** Stop accepting, then wait for every queued utterance to be decoded. */
    void finishAndWait() {
        std::unique_lock<std::mutex> lock(mutex_);
        accepting_ = false;
        idle_.wait(lock, [this] { return pending_.empty() && !busy_; });
    }
    /** Start a new timeline after an explicit reset. */
    void reopen() {
        std::lock_guard<std::mutex> lock(mutex_);
        if (stopping_) throw std::logic_error("Speech decode queue is closed");
        accepting_ = true;
    }
    DecodeBacklogStats stats() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return {pending_samples_, dropped_samples_, decoded_samples_, inference_nanos_, decode_failures_, last_error_};
    }
    void close() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stopping_ = true;
            pending_.clear();
            pending_samples_ = 0;
        }
        ready_.notify_all();
        idle_.notify_all();
        if (worker_.joinable() && worker_.get_id() != std::this_thread::get_id()) worker_.join();
    }
private:
    void run() {
        for (;;) {
            DecodeJob job;
            {
                std::unique_lock<std::mutex> lock(mutex_);
                ready_.wait(lock, [this] { return stopping_ || !pending_.empty(); });
                if (stopping_) return;
                job = std::move(pending_.front());
                pending_.pop_front();
                pending_samples_ -= static_cast<int64_t>(job.audio.size());
                busy_ = true;
            }
            const auto started = std::chrono::steady_clock::now();
            std::string failure;
            try {
                decode_(job);
            } catch (const std::exception &e) {
                failure.assign(e.what(), std::min<size_t>(std::strlen(e.what()), 4096));
            } catch (...) {
                failure = "Unknown speech decode failure";
            }
            const auto elapsed = std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now() - started).count();
            {
                std::lock_guard<std::mutex> lock(mutex_);
                inference_nanos_ += elapsed;
                decoded_samples_ += static_cast<int64_t>(job.audio.size());
                if (!failure.empty()) { ++decode_failures_; last_error_ = std::move(failure); }
                busy_ = false;
                idle_.notify_all();
            }
        }
    }
    const size_t capacity_;
    const Decode decode_;
    mutable std::mutex mutex_;
    std::condition_variable ready_, idle_;
    std::deque<DecodeJob> pending_;
    std::thread worker_;
    int64_t pending_samples_ = 0, dropped_samples_ = 0, decoded_samples_ = 0, inference_nanos_ = 0, decode_failures_ = 0;
    std::string last_error_;
    bool accepting_ = true, stopping_ = false, busy_ = false;
};
}
