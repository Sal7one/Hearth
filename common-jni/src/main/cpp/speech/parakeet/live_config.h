#pragma once
#include "../backend_abi.h"

namespace stt::speech::parakeet {
// Optional Parakeet-only extension of the size-tagged ABI. The original config
// layout and all function signatures remain unchanged for every other plugin.
// The owner session keeps the flag alive for the full lifetime of the instance
// and changes it only inside its serialized push, never from a capture thread.
struct LiveConfig {
    HearthSpeechConfig base;
    const bool* allowDraft;
};
}
