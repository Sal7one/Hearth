package com.sal7one.hearth.core.models

/** Immutable download and import identity shared by the clients and the desktop catalog generator. */
@ConsistentCopyVisibility
data class GgufSpeechModel internal constructor(
    val id: String,
    val label: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val publisherUrl: String,
    val license: String,
    val languages: Set<String>,
) {
    val filename: String get() = url.substringAfterLast('/')
    val revision: String get() = url.substringAfter("/resolve/").substringBefore('/')
    val quantization: String get() = "Q8_0"
}

/** Weight files stay on the publisher's host. Replacing a pin requires verifying the matching runtime. */
object GgufSpeechCatalog {
    val all: List<GgufSpeechModel> = listOf(
        GgufSpeechModel(
            id = "parakeet-tdt-ctc-110m",
            label = "Parakeet TDT-CTC 110M Q8",
            url = "https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf/resolve/1c3f0d5378fdd358905cc410a93ed9e64f52d170/parakeet-tdt_ctc-110m-Q8_0.gguf",
            bytes = 135373280L,
            sha256 = "7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296",
            publisherUrl = "https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf",
            license = "CC-BY-4.0",
            languages = setOf("en"),
        ),
        GgufSpeechModel(
            id = "parakeet-unified-en-0.6b",
            label = "Parakeet Unified English 0.6B Q8",
            url = "https://huggingface.co/handy-computer/parakeet-unified-en-0.6b-gguf/resolve/7e948f21b7bdbac698d3318db9d350f1096f3b6c/parakeet-unified-en-0.6b-Q8_0.gguf",
            bytes = 731357568L,
            sha256 = "4b50b6dd862bf6e346929aaf4f5eaacec003bfa3f56462d6c874b41ef2f38795",
            publisherUrl = "https://huggingface.co/handy-computer/parakeet-unified-en-0.6b-gguf",
            license = "NVIDIA Open Model License",
            languages = setOf("en"),
        ),
        GgufSpeechModel(
            id = "cohere-transcribe-2.0-nano-q8",
            label = "Cohere Transcribe 2.0 Nano Q8",
            url = "https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q8_0.gguf",
            bytes = 527797280L,
            sha256 = "2afb16bce03e75f2c25aefc3dbc0eaba8734a98a6ddb3bba50147d6b6fcbcd89",
            publisherUrl = "https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf",
            license = "Apache-2.0",
            languages = setOf("en", "fr", "de", "it", "es", "pt", "el", "nl", "pl", "zh", "ja", "ko", "vi", "ar"),
        ),
    )

    fun find(id: String): GgufSpeechModel? = all.firstOrNull { it.id == id }
}
