package com.sal7one.hearth.bench

import com.sal7one.transiber.models.SpeechDownloads
import com.sal7one.hearth.core.models.GgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.common_jni.speech.SpeechAcceleration
import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.common_jni.translation.TranslationModelSpec

/** One way to build an engine. [features] are the names Linux lists in /proc/cpuinfo. */
enum class Variant(val id: String, val label: String, val features: Set<String> = emptySet()) {
    SHIPPED("shipped", "Hearth 0.30.6"),
    BASELINE("baseline", "ARMv8.0"),
    DOTPROD("dotprod", "Dot product", dotProduct),
    DOTPROD_REPACK("dotprod_repack", "Dot product, repacked weights", dotProduct),
    I8MM("i8mm", "Matrix multiply", dotProduct + "i8mm"),
    I8MM_REPACK("i8mm_repack", "Matrix multiply, repacked weights", dotProduct + "i8mm"),
    VULKAN("vulkan", "GPU, Vulkan"),
    OPENCL("opencl", "GPU, OpenCL");

    val gpu get() = this == VULKAN || this == OPENCL
}
private val dotProduct = setOf("crc32", "atomics", "asimdrdm", "asimddp")

data class Config(val variant: Variant, val threads: Int?) {
    val id get() = variant.id + (threads?.let { "-t$it" } ?: "")
    val label get() = variant.label + (threads?.takeUnless { variant.gpu }?.let { " · $it threads" } ?: "")
}

data class ModelFile(val role: String, val name: String, val url: String, val bytes: Long, val sha256: String)
enum class Kind { SPEECH, WHISPER, TRANSLATION, VOSK }

/** Keep distinct exports and runtimes separate even when they share a model family. */
data class EngineIdentity(val implementation: String, val sha256: Map<String, String>)

/** One pinned export. */
data class BenchModel(
    val id: String, val label: String, val kind: Kind, val files: List<ModelFile>,
    val library: String, val language: String = "en",
    val profile: SpeechProfile? = null, val translation: TranslationModelSpec? = null,
    /** Reference thread count. Null when the engine manages its own workers. */
    val threads: Int?,
) {
    val bytes get() = files.sumOf { it.bytes }
    val archive get() = files.singleOrNull { it.role == "archive" }
    val onnx get() = library == "libhearth_qwen"
    val tstt get() = profile?.backend == SpeechBackend.TSTT
    val identity get() = EngineIdentity(profile?.backend?.id ?: library, files.associate { it.name to it.sha256 })
    val cpuThreadsOnly get() = tstt || onnx || library == "libhearth_tinyasr" || library == "libhearth_parakeet"

    /** Speedups always compare with this implementation's first entry and the same files. */
    fun plan(cpu: Set<String>, cores: Int = Runtime.getRuntime().availableProcessors()): List<Config> {
        // A single CPU library still allows comparisons across thread counts.
        if (kind == Kind.VOSK) return listOf(Config(Variant.BASELINE, null))
        if (cpuThreadsOnly) return listOf(threads, 2, 3, 6, 8).distinct()
            .filter { it == threads || it != null && it <= cores }.map { Config(Variant.BASELINE, it) }
        val runs = { variant: Variant -> cpu.containsAll(variant.features) }
        val cpuBuilds = listOf(Variant.BASELINE, Variant.DOTPROD, Variant.DOTPROD_REPACK, Variant.I8MM, Variant.I8MM_REPACK)
            // Whisper's GGML is older and has no repacking for these quantizations.
            .filter { kind != Kind.WHISPER || (it != Variant.DOTPROD_REPACK && it != Variant.I8MM_REPACK) }
            .filter(runs)
        val gpu = when (kind) {
            Kind.VOSK -> emptyList()
            Kind.WHISPER -> listOf(Variant.VULKAN)
            Kind.TRANSLATION -> listOf(Variant.VULKAN, Variant.OPENCL)
            Kind.SPEECH -> buildList {
                if (profile!!.backend.supports(SpeechAcceleration.VULKAN)) add(Variant.VULKAN)
                if (profile.backend.supports(SpeechAcceleration.OPENCL)) add(Variant.OPENCL)
            }
        }
        val fastest = if (runs(Variant.DOTPROD)) Variant.DOTPROD else Variant.BASELINE
        val otherThreads = if (threads == null) emptyList() else (listOf(2, 3, 4, 6, 8) - threads).filter { it <= cores }
        return buildList {
            if (kind == Kind.TRANSLATION) add(Config(Variant.SHIPPED, threads))
            cpuBuilds.forEach { add(Config(it, threads)) }
            otherThreads.forEach { add(Config(fastest, it)) }
            gpu.forEach { add(Config(it, threads)) }
        }
    }
}

enum class RunMode { QUICK, CPU, FULL }

/** Keep the shipped reference first, including for translators with a separate new baseline. */
fun BenchModel.planFor(
    mode: RunMode,
    cpu: Set<String>,
    cores: Int = Runtime.getRuntime().availableProcessors(),
): List<Config> {
    val all = plan(cpu, cores)
    if (mode == RunMode.FULL) return all
    val portable = all.filterNot { it.variant.gpu }
    if (mode == RunMode.CPU) return portable

    val reference = portable.first()
    val candidate = portable.firstOrNull { it.variant == Variant.DOTPROD && it.threads == threads }
        ?: portable.firstOrNull { it.variant == Variant.BASELINE && it != reference && it.threads == threads }
        ?: portable.firstOrNull { it.threads == 4 && it != reference }
        ?: portable.getOrNull(1)
    return listOfNotNull(reference, candidate)
}

object Models {
    private const val HF = "https://huggingface.co"

    private fun speech(profile: SpeechProfile, label: String, library: String, path: String, bytes: Long, sha256: String,
        language: String = "en", threads: Int? = 4) = BenchModel(profile.id, label, Kind.SPEECH,
        listOf(ModelFile("model", path.substringAfterLast('/'), "$HF/$path", bytes, sha256)), library, language, profile, threads = threads)
    private fun whisper(name: String, label: String, bytes: Long, sha256: String) = BenchModel("whisper-$name", label, Kind.WHISPER,
        listOf(ModelFile("model", "ggml-$name.bin",
            "$HF/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-$name.bin", bytes, sha256)),
        "libhearth_whisper", threads = 8)

    // The same pins as SpeechDownloads, SpeechComponents and WhisperDownloads in the app; ModelsTest compares them.
    private fun onnx(profile: SpeechProfile, label: String): BenchModel {
        val source = checkNotNull(SpeechDownloads.find(profile.id))
        require(source.archiveRoot != null)
        return BenchModel(profile.id, label, Kind.SPEECH,
            listOf(ModelFile("archive", source.fileName, source.url, source.bytes, source.sha256)),
            "libhearth_qwen", profile = profile, threads = 4)
    }

    private fun tinyAsr(profile: SpeechProfile): BenchModel {
        val pack = checkNotNull(TinyAsrCatalog.find(profile.id))
        require("en" in pack.languages)
        val files = listOf("model" to pack.model, "frontend" to TinyAsrCatalog.vad).map { (role, part) ->
            ModelFile(role, part.filename, part.url, part.bytes, part.sha256)
        }
        return BenchModel(pack.id, "TinyASR · ${pack.slug.uppercase()} INT4", Kind.SPEECH, files,
            "libhearth_tinyasr", profile = profile, threads = 4)
    }

    private fun gguf(profile: SpeechProfile, library: String): BenchModel {
        val model = checkNotNull(GgufSpeechCatalog.find(profile.id))
        require("en" in model.languages)
        val part = ModelFile("model", model.filename, model.url, model.bytes, model.sha256)
        return BenchModel(model.id, model.label, Kind.SPEECH, listOf(part), library, profile = profile, threads = 4)
    }

    private val tstt = TsttCatalog.models.filter { "en" in it.languages }.map { model ->
        val part = ModelFile("model", model.filename, model.url, model.bytes, model.sha256)
        BenchModel(model.id, "tstt · ${model.label}", Kind.SPEECH, listOf(part),
            "libhearth_tstt", profile = model.profile, threads = 4)
    }

    private val speech = listOf(
        gguf(SpeechProfile.PARAKEET_110M, "libhearth_parakeet"),
        gguf(SpeechProfile.PARAKEET_UNIFIED_EN, "libhearth_parakeet"),
        gguf(SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8, "libhearth_transcribe_cpp"),
        tinyAsr(SpeechProfile.TINYASR_EN_ES_IT_PT),
        tinyAsr(SpeechProfile.TINYASR_EN_RU_UK),
        whisper("tiny-q5_1", "Whisper tiny Q5_1", 32152673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"),
        whisper("small-q5_1", "Whisper Small Q5_1", 190085487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
        whisper("large-v3-turbo-q5_0", "Whisper large-v3-turbo Q5_0", 574041195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"),
        speech(SpeechProfile.NEMOTRON_3_5_ASR_0_6B, "Nemotron 3.5 ASR 0.6B Q8", "libhearth_nemotron",
            "nvidia/nemotron-3.5-asr-streaming-0.6b/resolve/1c8deaecc64b91f034d73e08dd8b64625eb3395d/nemotron-3.5-asr-streaming-0.6b.q8_0.gguf",
            741548352, "a5c435f294eea8f88ce68dd27b8c3bfea7f777cb2fbba04fcd30eaa555f429ae", language = "en-US", threads = null),
        speech(SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB, "TranscribePsy 250M Q8", "libhearth_transcribepsy",
            "qvac/TranscribePsy-250M-EU-sub-gguf/resolve/92460e0a8e7dc20f2fb126198bdd9eebb9ba2dc7/transcribepsy-250m-eu-sub.gguf",
            304879584, "a93ef324d38e410b5e49389db95d06364eddbb890b74a69f311e482d2fda6f4b"),
        speech(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, "Cohere Transcribe 2 Nano Q4", "libhearth_transcribe_cpp",
            "handy-computer/cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/cohere-transcribe-2.0-nano-Q4_K_M.gguf",
            334728224, "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81"),
        speech(SpeechProfile.FUNASR_MLT_NANO_2512, "Fun-ASR MLT Nano Q8", "libhearth_transcribe_cpp",
            "handy-computer/Fun-ASR-MLT-Nano-2512-gguf/resolve/5db7c5bcebbc70d6c372e825399c3019f6089af7/Fun-ASR-MLT-Nano-2512-Q8_0.gguf",
            891271232, "d12476d8d9f2baa0ebf738fa955fa05ed33a654f1567289033a810c45d9d9002"),
        speech(SpeechProfile.VOXTRAL_MINI_REALTIME_2602, "Voxtral Mini 4B Realtime Q4", "libhearth_transcribe_cpp",
            "handy-computer/Voxtral-Mini-4B-Realtime-2602-gguf/resolve/7fd3d424fc558edca2c53808578b0541ef52a81a/Voxtral-Mini-4B-Realtime-2602-Q4_K_M.gguf",
            2830493984, "39dc1f65539373a406edea7490505822d77c12edff521744678717eef4da4723"),
        speech(SpeechProfile.OWSM_V4_BASE_102M, "OWSM v4 base Q8", "libhearth_owsm",
            "audio-cpp/audio.cpp-gguf/resolve/661a224e9d9adbd49c01626f85e426f5f425d771/OWSM-GGUF/owsm-v4-base-102m-q8_0.gguf",
            118204672, "7d4efb7188ca85f3bc85c8411cd97d1d667adb22fbb8084142eeb812e83461bc"),
        run {
            val base = "$HF/audarai/Audar-ASR-V1-Flash/resolve/54274d39245beba38f30048128e231d4176bd91d"
            BenchModel(SpeechProfile.AUDAR_ASR_V1_FLASH.id, "Audar V1 Flash Q4", Kind.SPEECH, listOf(
                ModelFile("model", "Audar-ASR-V1-Flash-Q4_K_M.gguf", "$base/Audar-ASR-V1-Flash-Q4_K_M.gguf", 396700512,
                    "8b0008ada2f47aaf7c82c10a115f6f964a70ebad71062d491db8c2f6ec8054ed"),
                ModelFile("encoder", "mmproj-Audar-ASR-V1-Flash.gguf", "$base/mmproj-Audar-ASR-V1-Flash.gguf", 378575424,
                    "73f06fc82a009b4a9d6c825782a3676cb553402b3a5ecc27ae77a92caa6b7fa9")),
                "libhearth_audar", profile = SpeechProfile.AUDAR_ASR_V1_FLASH, threads = 4)
        },
    )
    private val moreSpeech = listOf(
        speech(SpeechProfile.COHERE_ARABIC_07_2026, "Cohere Transcribe Arabic Q4", "libhearth_transcribe_cpp",
            "handy-computer/cohere-transcribe-arabic-07-2026-gguf/resolve/11a54d6895f94cce78d0ece142b8e552e7822539/cohere-transcribe-arabic-07-2026-Q4_K_M.gguf",
            1558162848L, "4671080cd10ffc6166e1e1b36216f9b51e1455f170d55c59cff7b81332ad4621"),
        onnx(SpeechProfile.PHONON_2, "Phonon 2 INT8"),
        onnx(SpeechProfile.PHONON_2_5, "Phonon 2.5 INT8"),
        onnx(SpeechProfile.MOONSHINE_TINY_EN, "Moonshine Tiny EN INT8"),
        onnx(SpeechProfile.OMNILINGUAL_CTC_300M_V2, "Omnilingual CTC 300M v2 INT8"),
        onnx(SpeechProfile.QWEN3_ASR_0_6B, "Qwen3-ASR 0.6B INT8"),
        BenchModel("vosk-small-en-us-0.15", "Vosk Small US English 0.15", Kind.VOSK,
            listOf(ModelFile("archive", "vosk-model-small-en-us-0.15.zip",
                "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
                41205931L, "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498")),
            "libvosk", threads = null),
    )

    // One quantization per translator: each model runs different code, the sizes mostly do not.
    private val translation = listOf("hy-mt2-q4", "index-translate-2b-q4", "milmmt-46-1b-q4", "translategemma-4b-q4", "eurollm-17b-q4").map { id ->
        val spec = TranslationCatalog.models.single { it.id == id }
        BenchModel(spec.id, spec.label.substringBefore(" · ") + " Q4", Kind.TRANSLATION,
            listOf(ModelFile("model", spec.fileName, spec.url, spec.bytes, spec.sha256)), "libtransiber_translation", translation = spec, threads = 2)
    }
    private val featured = listOf("cohere-transcribe-2.0-nano", "nemotron-3.5-asr-0.6b", "phonon-2.5", "phonon-2")
    val all = (tstt + speech + moreSpeech).sortedBy { model ->
        featured.indexOf(model.id).takeIf { it >= 0 } ?: if (model.kind == Kind.WHISPER) 100 else 50
    } + translation
}
