#include "../vosk_api.h"
#include "../vosk_engine.h"
#include "json_utils.h"
#include "model_integrity.h"
#include <cassert>
#include <iostream>

int main(int argc, char** argv) {
    using namespace stt;
    assert(argc == 3);
    setVoskLibraryPath(argv[1]);
    EngineConfig config;
    config.modelPath = argv[2];
    config.modelSha256 = digestPath(config.modelPath).digestHex();
    VoskEngine engine;
    assert(engine.initialize(config));

    auto snapshot = [&](bool finish, const char* expected) {
        assert(engine.takeCaptionSnapshot(finish) == expected);
    };
    constexpr auto empty = R"({"finals":[],"partial":""})";
    int16_t draft[] = {0}, endpoint[] = {1}, reject[] = {-1};
    float floatEnd[] = {1.f};
    snapshot(false, empty);
    assert(engine.pushAudio(draft, 1) == 0);
    snapshot(false, R"({"finals":[],"partial":"draft"})");
    assert(engine.pushAudio(endpoint, 1) == 0);
    snapshot(false, R"({"finals":["hello"],"partial":""})");
    snapshot(false, empty);
    snapshot(true, empty);

    engine.reset();
    assert(engine.pushAudio(endpoint, 1) == 0);
    assert(engine.pushAudioFloat(floatEnd, 1) == 0);
    assert(engine.pushAudio(draft, 1) == 0);
    snapshot(false, R"({"finals":["hello","hello"],"partial":"draft"})");
    snapshot(true, R"({"finals":["tail"],"partial":""})");
    snapshot(true, empty);

    engine.reset();
    assert(engine.pushAudio(endpoint, 1) == 0);
    assert(engine.pushAudio(draft, 1) == 0);
    snapshot(true, R"({"finals":["hello","tail"],"partial":""})");
    engine.reset();
    assert(engine.pushAudio(endpoint, 1) == 0);
    engine.reset();
    snapshot(true, empty);
    assert(engine.pushAudio(reject, 1) < 0);
    assert(!engine.getLastError().empty());

    engine.reset();
    snapshot(false, empty);
    for (int i = 0; i < 64; ++i) assert(engine.pushAudio(endpoint, 1) == 0);
    assert(engine.pushAudio(endpoint, 1) < 0);
    assert(engine.getLastError().find("cannot keep up") != std::string::npos);

    // Legacy callers still receive a cumulative transcript.
    engine.reset();
    assert(engine.pushAudio(endpoint, 1) == 0);
    assert(engine.pushAudio(draft, 1) == 0);
    assert(JsonUtils::getString(engine.getPartial(), "partial", "") == "hello draft");
    assert(JsonUtils::getString(engine.finalize(), "text", "") == "hello tail");
    std::cout << "Vosk caption endpoints, final tail, reset and legacy transcript PASS\n";
}
