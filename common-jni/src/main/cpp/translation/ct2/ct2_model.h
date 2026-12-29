#pragma once
#include <ctranslate2/translator.h>
#include <sentencepiece_processor.h>
#include "byte_bpe.h"
#include <atomic>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

namespace hearth {
class Ct2Model {
    // Mode 6 retains source/target SentencePiece tokenizers with INT8_FLOAT32 compute
    // (QuickMT on-load INT8 quantization and stored-INT8 models such as Melser v67).
    static constexpr int quickMtInt8 = 6;
    bool small;
    int mode;
    std::unique_ptr<ByteBpe> bpe;
    sentencepiece::SentencePieceProcessor source, target;
    ctranslate2::Translator translator;
    std::mutex mutex;
    static ctranslate2::ComputeType computeTypeForMode(int mode) {
        if (mode < 0 || mode > quickMtInt8) throw std::invalid_argument("Unsupported CT2 tokenizer mode");
        return ((mode >= 1 && mode <= 3) || mode == quickMtInt8)
            ? ctranslate2::ComputeType::INT8_FLOAT32
            : ctranslate2::ComputeType::FLOAT32;
    }
    static ctranslate2::ReplicaPoolConfig pool() {
        ctranslate2::ReplicaPoolConfig config;
        config.num_threads_per_replica = 2;
        config.max_queued_batches = 1;
        return config;
    }
public:
    std::atomic<uint64_t> cancelEpoch{0};
    std::atomic<bool> retired{false};
    void abortActive() noexcept { cancelEpoch.fetch_add(1, std::memory_order_acq_rel); }
    void retire() noexcept {
        retired.store(true, std::memory_order_release);
        cancelEpoch.fetch_add(1, std::memory_order_acq_rel);
    }
    Ct2Model(const std::string& directory, int mode) : small(mode == 1), mode(mode),
        translator(directory, ctranslate2::Device::CPU, computeTypeForMode(mode), {0}, false, pool()) {
        if (mode >= 2 && mode <= 5) {
            bpe = std::make_unique<ByteBpe>(directory + "/tokenizer.json");
            return;
        }
        auto status = source.Load(directory + (small ? "/sentencepiece.bpe.model" : "/src.spm.model"));
        if (!status.ok()) throw std::runtime_error("CT2 source tokenizer: " + status.ToString());
        status = target.Load(directory + (small ? "/sentencepiece.bpe.model" : "/tgt.spm.model"));
        if (!status.ok()) throw std::runtime_error("CT2 target tokenizer: " + status.ToString());
    }
    std::string translate(const std::string& text, const std::string& language) {
        std::lock_guard<std::mutex> lock(mutex);
        if (retired.load(std::memory_order_acquire)) throw std::runtime_error("CT2 translation cancelled");
        const uint64_t requestEpoch = cancelEpoch.load(std::memory_order_acquire);
        auto aborted = [this, requestEpoch]() {
            return retired.load(std::memory_order_relaxed) ||
                cancelEpoch.load(std::memory_order_relaxed) != requestEpoch;
        };
        if (text.empty() || text.size() > 12000) throw std::invalid_argument("CT2 input must contain 1–12000 UTF-8 bytes");
        std::vector<std::string> pieces;
        if (bpe) {
            static const std::vector<std::pair<std::string, std::string>> tags = {
                {"ar", "ara"}, {"arz", "arz"}, {"ary", "ary"}, {"arq", "arq"},
                {"aeb", "aeb"}, {"ayl", "ayl"}, {"apc", "apc"}, {"ajp", "ajp"},
                {"ajp-ps", "ajp-ps"}, {"ars", "ars"}, {"afb", "afb"},
                {"apd", "apd"}, {"acq", "acq"}, {"acm", "acm"}
            };
            std::string tag;
            if ((mode == 3 || mode == 5) && language == "en") tag = "eng";
            if (mode == 2 || mode == 4) for (const auto& entry : tags) if (entry.first == language) tag = entry.second;
            if (tag.empty()) throw std::invalid_argument("Unsupported Jisr target language or dialect");
            pieces = bpe->encode(">>" + tag + "<< " + text);
        } else {
            const auto status = source.Encode(text, &pieces);
            if (!status.ok()) throw std::runtime_error("CT2 encode failed: " + status.ToString());
        }
        if (pieces.empty() || pieces.size() > 1022) throw std::invalid_argument("CT2 input exceeds 1022 tokens; split the text first");
        if (small) {
            if (language.size() < 2 || language.size() > 3 || language.find_first_not_of("abcdefghijklmnopqrstuvwxyz") != std::string::npos)
                throw std::invalid_argument("Invalid CT2 target language");
            pieces.insert(pieces.begin(), "__" + language + "__");
        }
        // Both publisher tokenizers append EOS themselves; add_source_eos=false
        // in QuickMT's CT2 config means the runtime must not append a second EOS.
        if (!bpe) pieces.push_back("</s>");
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(20);
        ctranslate2::TranslationOptions options;
        options.beam_size = 1;
        options.max_input_length = 0;
        options.max_decoding_length = bpe ? 255 : 384;
        options.disable_unk = !small && !bpe;
        if (bpe) {
            options.no_repeat_ngram_size = 3;
        }
        options.callback = [aborted, deadline](ctranslate2::GenerationStepResult) {
            return aborted() || std::chrono::steady_clock::now() >= deadline;
        };
        const auto result = translator.translate_batch({pieces}, options);
        if (aborted()) throw std::runtime_error("CT2 translation cancelled");
        if (std::chrono::steady_clock::now() >= deadline) throw std::runtime_error("CT2 translation exceeded 20 seconds");
        if (result.size() != 1 || result[0].hypotheses.size() != 1 || result[0].hypotheses[0].empty())
            throw std::runtime_error("CT2 returned no translation");
        // A length-limited hypothesis is not a complete translation.
        if (result[0].hypotheses[0].size() >= options.max_decoding_length)
            throw std::runtime_error("CT2 translation exceeded its output token limit; incomplete text was not published");
        std::string output;
        if (bpe) output = bpe->decode(result[0].hypotheses[0]);
        else {
            const auto status = target.Decode(result[0].hypotheses[0], &output);
            if (!status.ok()) throw std::runtime_error("CT2 decode failed: " + status.ToString());
        }
        if (output.find_first_not_of(" \r\n\t") == std::string::npos) throw std::runtime_error("CT2 returned empty text");
        return output;
    }
};
}
