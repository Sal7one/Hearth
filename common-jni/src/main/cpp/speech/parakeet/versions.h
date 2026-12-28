#pragma once
// Each plugin statically owns its transcribe.cpp runtime. The ABI exposed to
// Hearth is shared, but the engine revision must match the platform bundle.
#define HEARTH_PARAKEET_ANDROID_REVISION "60bed89dab84f7c1fddc3a17ad7fa8a27ddfba19"
#define HEARTH_PARAKEET_DESKTOP_REVISION "e5570b1e4584eacfb075d245366dc22a940e0f6e"
#if defined(_WIN32) || defined(__APPLE__)
#define HEARTH_PARAKEET_REVISION HEARTH_PARAKEET_DESKTOP_REVISION
#else
#define HEARTH_PARAKEET_REVISION HEARTH_PARAKEET_ANDROID_REVISION
#endif
