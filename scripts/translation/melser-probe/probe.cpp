// Host probe for the same wrapper used by Android. No JNI, audio, or Kotlin UI.
#include "ct2_model.h"
#include <algorithm>
#include <chrono>
#include <iostream>

using Json = nlohmann::json;
using Clock = std::chrono::steady_clock;

static double elapsed(Clock::time_point start) {
    return std::chrono::duration<double, std::milli>(Clock::now() - start).count();
}

int main() try {
    Json rows;
    std::cin >> rows;
    auto start = Clock::now();
    hearth::Ct2Model model("model", 6);
    Json report = {{"open_ms", elapsed(start)}};
    const auto warmup = model.translate("Hello, how are you?", "es");

    // Inspect only the source pieces before the wrapper adds its final </s>.
    sentencepiece::SentencePieceProcessor source;
    if (!source.Load("model/src.spm.model").ok())
        throw std::runtime_error("Source tokenizer failed to open");
    for (auto& row : rows) {
        const auto text = row.at("text").get<std::string>();
        if (row.at("group") == "control") {
            std::vector<std::string> pieces;
            if (!source.Encode(text, &pieces).ok())
                throw std::runtime_error("Source tokenizer failed to encode");
            for (const auto* token : {"<s>", "</s>", "<unk>", "__es__"}) {
                if (std::find(pieces.begin(), pieces.end(), token) != pieces.end())
                    throw std::runtime_error("Literal control became a special piece");
            }
            row["source_before_eos"] = pieces;
        }
        start = Clock::now();
        const auto result = model.translate(text, "es");
        row["ms"] = elapsed(start);
        row["translation"] = result;
    }
    model.abortActive();
    if (model.translate("Hello, how are you?", "es") != warmup)
        throw std::runtime_error("Idle abort changed the next translation");
    model.retire();
    try {
        model.translate("Hello", "es");
        throw std::logic_error("Retired model accepted a new request");
    } catch (const std::runtime_error& error) {
        if (std::string(error.what()) != "CT2 translation cancelled") throw;
    }
    report["rows"] = std::move(rows);
    std::cout << report.dump() << '\n';
    return 0;
} catch (const std::exception& error) {
    std::cerr << error.what() << '\n';
    return 1;
}
