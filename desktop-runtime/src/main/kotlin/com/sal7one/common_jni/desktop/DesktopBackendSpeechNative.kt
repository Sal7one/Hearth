package com.sal7one.common_jni.desktop

import com.sal7one.hearth.desktop.runtime.DesktopNativeLibraries

/**
 * Generic bridge over a pinned Hearth speech backend dylib.
 *
 * The backend library is loaded and hash-verified by DesktopNativeLibraries first; this
 * JNI surface dlopens the same absolute path and calls the backend's C ABI.
 */
internal object DesktopBackendSpeechNative {
    init { DesktopNativeLibraries.load("hearth_desktop_backend_speech") }
    external fun protocolVersion(): Int
    external fun create(
        library: ByteArray, backendId: ByteArray, entrySymbol: ByteArray, model: ByteArray,
        encoder: ByteArray, decoder: ByteArray, tokenizer: ByteArray, convFrontend: ByteArray, language: ByteArray,
        threads: Int, rightContext: Int, maximumMs: Int, silenceMs: Int, thresholdDb: Float,
    ): Long
    /** The same session on a named device, "cuda" or "cuda:N". Only a bundle that carries a GPU backend library has this entry. */
    external fun createAccelerated(
        library: ByteArray, backendId: ByteArray, entrySymbol: ByteArray, model: ByteArray,
        encoder: ByteArray, decoder: ByteArray, tokenizer: ByteArray, convFrontend: ByteArray, language: ByteArray,
        threads: Int, rightContext: Int, maximumMs: Int, silenceMs: Int, thresholdDb: Float, acceleration: ByteArray,
    ): Long
    /** The GPUs a backend library can run on, as the JSON array `decodeGpuDevices` reads. Loads no model. */
    external fun gpuDevices(library: ByteArray): ByteArray
    external fun parakeetVulkanReady(library: ByteArray): Boolean
    external fun transcribe(handle: Long, pcm: FloatArray): ByteArray
    external fun feed(handle: Long, pcm: FloatArray, finish: Boolean): Array<ByteArray>
    external fun language(handle: Long): ByteArray
    external fun executionInfo(handle: Long): ByteArray
    external fun cancel(handle: Long)
    external fun destroy(handle: Long)
}
