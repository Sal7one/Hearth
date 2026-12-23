package com.sal7one.transiber.models

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog

/** Exact publisher artifacts understood by the on-phone installer. No extension-based guessing. */
internal data class SpeechDownload(
    val profile: SpeechProfile,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val archiveRoot: String?,
    val roles: Map<String, String>,
    /** Verified expanded tree size; the publisher TAR installer streams directly into that tree. */
    val expandedBytes: Long? = null,
    /** Catalog identity for a precision variant; the original precision keeps the profile ID. */
    val artifactId: String = profile.id,
    val quant: String? = null,
    val label: String? = null,
) {
    val fileName get() = url.substringAfterLast('/')
    val installationBytes: Long? get() = if (archiveRoot == null) bytes else expandedBytes
}

internal object SpeechDownloads {
    private const val sherpa = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
    private fun gguf(profile: SpeechProfile): SpeechDownload {
        val model = checkNotNull(AndroidGgufSpeechCatalog.find(profile.id))
        return SpeechDownload(profile, model.url, model.bytes, model.sha256, null, mapOf("model" to model.filename))
    }

    val all = listOf(
        SpeechDownload(SpeechProfile.OWSM_V4_BASE_102M,
            "https://huggingface.co/audio-cpp/audio.cpp-gguf/resolve/661a224e9d9adbd49c01626f85e426f5f425d771/OWSM-GGUF/owsm-v4-base-102m-q8_0.gguf", 118204672L,
            "7d4efb7188ca85f3bc85c8411cd97d1d667adb22fbb8084142eeb812e83461bc", null,
            mapOf("model" to "owsm-v4-base-102m-q8_0.gguf")),
        SpeechDownload(SpeechProfile.COHERE_TRANSCRIBE_2,
            "https://huggingface.co/handy-computer/cohere-transcribe-2.0-gguf/resolve/c5ee570b152bafdede71a08da15a10526d889209/cohere-transcribe-2.0-Q4_K_M.gguf", 1404711296L,
            "27ce7f9d9a69bf00353e8d69a17a4a79f070fad993a3e836ab76514589da8890", null,
            mapOf("model" to "cohere-transcribe-2.0-Q4_K_M.gguf"),
            label = "Cohere Transcribe 2 · 2B · Q4_K_M"),
        SpeechDownload(SpeechProfile.COHERE_TRANSCRIBE_2,
            "https://huggingface.co/handy-computer/cohere-transcribe-2.0-gguf/resolve/c5ee570b152bafdede71a08da15a10526d889209/cohere-transcribe-2.0-Q5_K_M.gguf", 1660023168L,
            "dc4636fdfaee6f073eedc9f596277571b0d8ae978d5cb350aea1b68f9b1d6c72", null,
            mapOf("model" to "cohere-transcribe-2.0-Q5_K_M.gguf"),
            artifactId = "cohere-transcribe-2.0-q5_k_m", quant = "Q5_K_M", label = "Cohere Transcribe 2 · 2B · Q5_K_M"),
        SpeechDownload(SpeechProfile.COHERE_ARABIC_07_2026,
            "https://huggingface.co/handy-computer/cohere-transcribe-arabic-07-2026-gguf/resolve/11a54d6895f94cce78d0ece142b8e552e7822539/cohere-transcribe-arabic-07-2026-Q4_K_M.gguf", 1558162848L,
            "4671080cd10ffc6166e1e1b36216f9b51e1455f170d55c59cff7b81332ad4621", null,
            mapOf("model" to "cohere-transcribe-arabic-07-2026-Q4_K_M.gguf")),
        SpeechDownload(SpeechProfile.COHERE_TRANSCRIBE_2_NANO,
            "https://huggingface.co/handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q4_K_M.gguf", 334728224L,
            "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81", null,
            mapOf("model" to "cohere-transcribe-2.0-nano-Q4_K_M.gguf")),
        gguf(SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8),
        gguf(SpeechProfile.PARAKEET_110M),
        gguf(SpeechProfile.PARAKEET_UNIFIED_EN),
        SpeechDownload(SpeechProfile.VOXTRAL_MINI_REALTIME_2602,
            "https://huggingface.co/handy-computer/Voxtral-Mini-4B-Realtime-2602-gguf/resolve/7fd3d424fc558edca2c53808578b0541ef52a81a/Voxtral-Mini-4B-Realtime-2602-Q4_K_M.gguf", 2830493984L,
            "39dc1f65539373a406edea7490505822d77c12edff521744678717eef4da4723", null,
            mapOf("model" to "Voxtral-Mini-4B-Realtime-2602-Q4_K_M.gguf")),
        SpeechDownload(SpeechProfile.FUNASR_MLT_NANO_2512,
            "https://huggingface.co/handy-computer/Fun-ASR-MLT-Nano-2512-gguf/resolve/5db7c5bcebbc70d6c372e825399c3019f6089af7/Fun-ASR-MLT-Nano-2512-Q8_0.gguf", 891271232L,
            "d12476d8d9f2baa0ebf738fa955fa05ed33a654f1567289033a810c45d9d9002", null,
            mapOf("model" to "Fun-ASR-MLT-Nano-2512-Q8_0.gguf")),
        SpeechDownload(SpeechProfile.MOONSHINE_TINY_EN,
            sherpa + "sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27.tar.bz2", 29858559,
            "9ec31b342d8fa3240c3b81b8f82e1cf7e3ac467c93ca5a999b741d5887164f8d",
            "sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 44441158L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_EN,
            sherpa + "sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2", 111266225,
            "43232c1d13013d37317163baec3135bd771a186a4356f28c889bab453bb0e891",
            "sherpa-onnx-moonshine-base-en-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 141498518L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_AR,
            sherpa + "sherpa-onnx-moonshine-base-ar-quantized-2026-02-27.tar.bz2", 119143068,
            "4d3f16fe354d8536d3323d3eaf4c12fafb1976b5dc0a12862ab25934da94285b",
            "sherpa-onnx-moonshine-base-ar-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 141523592L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_ES,
            sherpa + "sherpa-onnx-moonshine-base-es-quantized-2026-02-27.tar.bz2", 50846902,
            "850c3dcc5dfccc8b1feb10bb221b11d6039b6f5c626241729f46863771016383",
            "sherpa-onnx-moonshine-base-es-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 65357006L),
        SpeechDownload(SpeechProfile.MOONSHINE_TINY_JA,
            sherpa + "sherpa-onnx-moonshine-tiny-ja-quantized-2026-02-27.tar.bz2", 47889565,
            "880305c9a6c33572ab269ff9731977ea42ca34c8cffcdd5d99558a9ea2b47cc2",
            "sherpa-onnx-moonshine-tiny-ja-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 72848066L),
        SpeechDownload(SpeechProfile.MOONSHINE_TINY_KO,
            sherpa + "sherpa-onnx-moonshine-tiny-ko-quantized-2026-02-27.tar.bz2", 49153415,
            "d3b6c5390a7859c9ef20ff4f20b0766fcbad1dc06c0f509fe4840a3a302112dc",
            "sherpa-onnx-moonshine-tiny-ko-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 72433302L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_JA,
            sherpa + "sherpa-onnx-moonshine-base-ja-quantized-2026-02-27.tar.bz2", 104162109,
            "c66eb87d229a52d43bbe3b7c52a1d23f6208c0fd7c2e81802ecbda83b192798a",
            "sherpa-onnx-moonshine-base-ja-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 142033850L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_UK,
            sherpa + "sherpa-onnx-moonshine-base-uk-quantized-2026-02-27.tar.bz2", 111037143,
            "d8489b159afabf4cfb734002ae8a5361781ff8a381fa18d284d32d1eeb1c0376",
            "sherpa-onnx-moonshine-base-uk-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 141505978L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_VI,
            sherpa + "sherpa-onnx-moonshine-base-vi-quantized-2026-02-27.tar.bz2", 106719129,
            "97b53f5fb75a2a9dd6327440a34f45fc06c927ed2fa7217e5ebe54058e269416",
            "sherpa-onnx-moonshine-base-vi-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 141442654L),
        SpeechDownload(SpeechProfile.MOONSHINE_BASE_ZH,
            sherpa + "sherpa-onnx-moonshine-base-zh-quantized-2026-02-27.tar.bz2", 99905420,
            "6495d4240f66bcdd2bbbbfefaa687c463150d467854001270934e88940b733c1",
            "sherpa-onnx-moonshine-base-zh-quantized-2026-02-27",
            mapOf("model" to "tokens.txt", "encoder" to "encoder_model.ort", "decoder" to "decoder_model_merged.ort"), expandedBytes = 141542510L),
        SpeechDownload(SpeechProfile.QWEN3_ASR_0_6B,
            sherpa + "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2", 878702423,
            "393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96",
            "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            mapOf("frontend" to "conv_frontend.onnx", "encoder" to "encoder.int8.onnx", "decoder" to "decoder.int8.onnx", "tokenizer" to "tokenizer")),
        SpeechDownload(SpeechProfile.OMNILINGUAL_CTC_300M_V2,
            sherpa + "sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05.tar.bz2", 292313120,
            "951b32409aade32bd525310bb39e9666773ba3fc611a39e817f620936d76c631",
            "sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-v2-int8-2026-02-05",
            mapOf("model" to "model.int8.onnx", "tokenizer" to "tokens.txt")),
        SpeechDownload(SpeechProfile.PHONON_2,
            "https://github.com/Sal7one/Hearth/releases/download/v0.23.0/phonon-2-hearth-int8.tar.bz2", 339918748,
            "6b6cd464a3271f25f0bcbde0c12839516cd1e9b49f8292368da6a1931a2fa805", "phonon-2-hearth-int8",
            mapOf("model" to "tokens.txt", "frontend" to "joiner.int8.onnx", "encoder" to "encoder.int8.onnx", "decoder" to "decoder.int8.onnx")),
        SpeechDownload(SpeechProfile.PHONON_2_5,
            "https://github.com/Sal7one/Hearth/releases/download/v0.30.0-models.1/phonon-2.5-hearth-int8.tar.bz2", 339205640L,
            "d869c32887cb9eaa1c034216797f25a215344aaea0b3e1ef82fe8d3f086d737c", "phonon-2.5-hearth-int8",
            mapOf("model" to "tokens.txt", "frontend" to "joiner.int8.onnx", "encoder" to "encoder.int8.onnx", "decoder" to "decoder.int8.onnx"),
            expandedBytes = 629548381L),
        SpeechDownload(SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB,
            "https://huggingface.co/qvac/TranscribePsy-250M-EU-sub-gguf/resolve/92460e0a8e7dc20f2fb126198bdd9eebb9ba2dc7/transcribepsy-250m-eu-sub.gguf", 304879584,
            "a93ef324d38e410b5e49389db95d06364eddbb890b74a69f311e482d2fda6f4b", null,
            mapOf("model" to "transcribepsy-250m-eu-sub.gguf")),
        gguf(SpeechProfile.NEMOTRON_3_5_ASR_0_6B),
    ) + TsttCatalog.models.map { model ->
        SpeechDownload(model.profile, model.url, model.bytes, model.sha256, null, mapOf("model" to model.filename))
    }
    fun find(id: String) = all.firstOrNull { it.artifactId == id } ?: all.firstOrNull { it.profile.id == id }

    fun findByFileName(fileName: String) = all.firstOrNull { it.fileName == fileName }

    fun findDecoder(profile: SpeechProfile, bytes: Long, sha256: String) =
        all.firstOrNull { it.profile == profile && it.archiveRoot == null && it.bytes == bytes && it.sha256 == sha256 }
}
