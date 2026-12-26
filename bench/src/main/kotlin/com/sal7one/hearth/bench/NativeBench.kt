package com.sal7one.hearth.bench

/** Takes and returns UTF-8 JSON. Only [RunService] calls it, once per process. */
internal object NativeBench {
    init { System.loadLibrary("hearth_bench") }
    external fun run(request: ByteArray): ByteArray
}
