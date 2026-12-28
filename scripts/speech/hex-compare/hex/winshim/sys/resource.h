#pragma once
// POSIX clock and peak RSS shim for Hex's unchanged Android benchmark on Windows.
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <psapi.h>
#include <ctime>
#include <cstdlib>

using clockid_t = int;
constexpr int CLOCK_MONOTONIC = 0;
constexpr int CLOCK_PROCESS_CPUTIME_ID = 1;
constexpr int RUSAGE_SELF = 0;
struct rusage { long ru_maxrss; };

inline unsigned long long hex_ticks(FILETIME value) {
    return (static_cast<unsigned long long>(value.dwHighDateTime) << 32) | value.dwLowDateTime;
}
static inline int clock_gettime(clockid_t id, timespec *out) {
    if (id == CLOCK_PROCESS_CPUTIME_ID) {
        FILETIME start, stop, kernel, user;
        if (!GetProcessTimes(GetCurrentProcess(), &start, &stop, &kernel, &user)) std::abort();
        auto ticks = hex_ticks(kernel) + hex_ticks(user);
        out->tv_sec = static_cast<time_t>(ticks / 10000000ULL);
        out->tv_nsec = static_cast<long>((ticks % 10000000ULL) * 100ULL);
    } else {
        LARGE_INTEGER freq, counter;
        if (!QueryPerformanceFrequency(&freq) || !QueryPerformanceCounter(&counter)) std::abort();
        out->tv_sec = static_cast<time_t>(counter.QuadPart / freq.QuadPart);
        out->tv_nsec = static_cast<long>((counter.QuadPart % freq.QuadPart) * 1000000000LL / freq.QuadPart);
    }
    return 0;
}
static inline int getrusage(int, struct rusage *out) {
    PROCESS_MEMORY_COUNTERS counters{};
    if (!GetProcessMemoryInfo(GetCurrentProcess(), &counters, sizeof(counters))) std::abort();
    out->ru_maxrss = static_cast<long>(counters.PeakWorkingSetSize / 1024);
    return 0;
}
