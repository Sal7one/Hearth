package com.sal7one.hearth.core.models

/** Phone and headset share the NVIDIA export. Desktop keeps its own Nemotron package. */
object AndroidGgufSpeechCatalog {
    private val nemotron = GgufSpeechModel(
        id = "nemotron-3.5-asr-0.6b",
        label = "Nemotron 3.5 ASR 0.6B Q8",
        url = "https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b/resolve/1c8deaecc64b91f034d73e08dd8b64625eb3395d/nemotron-3.5-asr-streaming-0.6b.q8_0.gguf",
        bytes = 741548352L,
        sha256 = "a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae",
        publisherUrl = "https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b",
        license = "OpenMDW-1.1",
        languages = "en es fr it pt nl de tr ru ar hi ja ko vi uk pl sv cs nb da bg fi hr sk zh hu ro et".split(' ').toSet(),
    )

    fun find(id: String): GgufSpeechModel? = if (id == nemotron.id) nemotron else GgufSpeechCatalog.find(id)
}
