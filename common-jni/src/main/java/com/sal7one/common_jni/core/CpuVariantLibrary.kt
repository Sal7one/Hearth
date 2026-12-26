package com.sal7one.common_jni.core

import android.util.Log
import java.io.File

/**
 * Loads a native library's ARMv8.2 dot-product build when this CPU can run it, otherwise the
 * baseline beside it. Both hold the same pinned source, so falling back costs speed only.
 * Libraries opened from C++ use the matching check in `arm_cpu_features.h`.
 */
internal object CpuVariantLibrary {
    const val SUFFIX = "_dotprod"

    /** Everything the compiler may emit for `-march=armv8.2-a+dotprod`, as `/proc/cpuinfo` spells it. */
    private val required = setOf("crc32", "atomics", "asimdrdm", "asimddp")

    /** Missing or unreadable CPU information selects the baseline: the faster build crashes on older CPUs. */
    fun runsDotProductBuild(cpuInfo: String?): Boolean {
        val cores = cpuInfo.orEmpty().lineSequence()
            .filter { it.substringBefore(':').trim() == "Features" }
            .map { it.substringAfter(':', "").trim().split(Regex("\\s+")).toSet() }
            .toList()
        return cores.isNotEmpty() && cores.all { it.containsAll(required) }
    }

    /** Returns the name that loaded. Only the baseline's own failure reaches the caller. */
    fun load(
        baseline: String,
        cpuInfo: String? = runCatching { File("/proc/cpuinfo").readText() }.getOrNull(),
        warn: (String) -> Unit = { Log.w("CpuVariantLibrary", it) },
        loadLibrary: (String) -> Unit = System::loadLibrary,
    ): String {
        if (runsDotProductBuild(cpuInfo)) {
            val faster = baseline + SUFFIX
            try {
                loadLibrary(faster)
                return faster
            } catch (e: UnsatisfiedLinkError) {
                warn("Using the portable build of $baseline: ${e.message}")
            }
        }
        loadLibrary(baseline)
        return baseline
    }
}
