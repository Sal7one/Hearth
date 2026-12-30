package com.sal7one.hearth.bench

import com.sal7one.common_jni.speech.SpeechAcceleration
import com.sal7one.common_jni.speech.SpeechBackend
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.TsttCatalog
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.Ct2ModelSpec
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.common_jni.translation.TranslationModelSpec
import com.sal7one.hearth.core.models.AndroidGgufSpeechCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.models.SpeechDownloads

/** One way to build an engine. [features] are the names Linux lists in /proc/cpuinfo. */
enum class Variant(val id: String, val label: String, val features: Set<String> = emptySet()) {
    SHIPPED("shipped", "Hearth shipped"),
    BASELINE("baseline", "ARMv8.0"),
    DOTPROD("dotprod", "Dot product", dotProduct),
    DOTPROD_REPACK("dotprod_repack", "Dot product, repacked weights", dotProduct),
    I8MM("i8mm", "Matrix multiply", dotProduct + "i8mm"),
    I8MM_REPACK("i8mm_repack", "Matrix multiply, repacked weights", dotProduct + "i8mm"),
    I8MM_Q8("i8mm_q8", "Hearth I8MM Q8", dotProduct + "i8mm"),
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
    val targetLanguage: String? = null,
    val ct2: Ct2ModelSpec? = null,
    val marian: Boolean = false,
    val treeSha256: String? = null,
) {
    val bytes get() = files.sumOf { it.bytes }
    val archive get() = files.singleOrNull { it.role == "archive" }
    val stagedDirectory get() = (ct2 != null && archive == null) || marian
    val onnx get() = library == "libhearth_qwen"
    val tstt get() = profile?.backend == SpeechBackend.TSTT
    val hasShippedI8mmQ8 get() = id == SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8.id || id == SpeechProfile.NEMOTRON_3_5_ASR_0_6B.id
    val identity get() = EngineIdentity(
        profile?.backend?.id ?: when {
            ct2 != null -> "ct2"
            marian -> "marian"
            else -> library
        },
        files.associate { it.name to it.sha256 },
    )
    val cpuThreadsOnly get() = tstt || onnx || marian || library == "libhearth_tinyasr" || library == "libhearth_parakeet"

    /** Speedups always compare with this implementation's first entry and the same files. */
    fun plan(cpu: Set<String>, cores: Int = Runtime.getRuntime().availableProcessors()): List<Config> {
        // A single CPU library still allows comparisons across thread counts.
        if (kind == Kind.VOSK) return listOf(Config(Variant.BASELINE, null))
        if (ct2 != null) return listOf(Config(Variant.SHIPPED, threads))
        if (cpuThreadsOnly) {
            val baseVariant = if (kind == Kind.TRANSLATION) Variant.SHIPPED else Variant.BASELINE
            return listOf(threads, 2, 3, 6, 8).distinct()
                .filter { it == threads || it != null && it <= cores }.map { Config(baseVariant, it) }
        }
        val runs = { variant: Variant -> cpu.containsAll(variant.features) }
        val cpuBuilds = buildList {
            add(Variant.BASELINE)
            add(Variant.DOTPROD)
            // Whisper's GGML is older and has no repacking for these quantizations.
            if (kind != Kind.WHISPER) add(Variant.DOTPROD_REPACK)
            add(Variant.I8MM)
            if (kind != Kind.WHISPER) add(Variant.I8MM_REPACK)
            if (hasShippedI8mmQ8) add(Variant.I8MM_Q8)
        }.filter(runs)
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
    val candidate = portable.firstOrNull { it.variant == Variant.I8MM_Q8 && it.threads == threads }
        ?: portable.firstOrNull { it.variant == Variant.DOTPROD && it.threads == threads }
        ?: portable.firstOrNull { it.variant == Variant.BASELINE && it != reference && it.threads == threads }
        ?: portable.firstOrNull { it.threads == 4 && it != reference }
        ?: portable.getOrNull(1)
    return listOfNotNull(reference, candidate)
}

object Models {
    private const val HF = "https://huggingface.co"

    // Reuse SpeechDownloads and AndroidGgufSpeechCatalog directly so Bench pins never drift from Hearth.
    private fun download(profile: SpeechProfile, label: String, library: String, language: String = "en", threads: Int? = 4): BenchModel {
        val source = checkNotNull(SpeechDownloads.find(profile.id)) { "Missing SpeechDownloads entry for ${profile.id}" }
        require(source.archiveRoot == null)
        return BenchModel(profile.id, label, Kind.SPEECH,
            listOf(ModelFile("model", source.fileName, source.url, source.bytes, source.sha256)),
            library, language, profile, threads = threads)
    }

    private fun whisper(name: String, label: String, bytes: Long, sha256: String) = BenchModel("whisper-$name", label, Kind.WHISPER,
        listOf(ModelFile("model", "ggml-$name.bin",
            "$HF/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-$name.bin", bytes, sha256)),
        "libhearth_whisper", threads = 8)

    private fun onnx(profile: SpeechProfile, label: String): BenchModel {
        val source = checkNotNull(SpeechDownloads.find(profile.id))
        require(source.archiveRoot != null)
        return BenchModel(profile.id, label, Kind.SPEECH,
            listOf(ModelFile("archive", source.fileName, source.url, source.bytes, source.sha256)),
            "libhearth_qwen", profile = profile, threads = 4)
    }

    private fun tinyAsr(packId: String): BenchModel {
        val pack = checkNotNull(TinyAsrCatalog.find(packId))
        require("en" in pack.languages)
        val profile = SpeechProfile.fromId(pack.id)
        val files = listOf("model" to pack.model, "frontend" to TinyAsrCatalog.vad).map { (role, part) ->
            ModelFile(role, part.filename, part.url, part.bytes, part.sha256)
        }
        return BenchModel(pack.id, "TinyASR · ${pack.slug.uppercase()} INT4", Kind.SPEECH, files,
            "libhearth_tinyasr", profile = profile, threads = 4)
    }

    private fun gguf(profile: SpeechProfile, library: String, language: String = "en", threads: Int? = 4): BenchModel {
        val model = checkNotNull(AndroidGgufSpeechCatalog.find(profile.id))
        require("en" in model.languages)
        val part = ModelFile("model", model.filename, model.url, model.bytes, model.sha256)
        return BenchModel(model.id, model.label, Kind.SPEECH, listOf(part), library, language, profile = profile, threads = threads)
    }

    private val tstt = TsttCatalog.models.filter { "en" in it.languages }.map { model ->
        val part = ModelFile("model", model.filename, model.url, model.bytes, model.sha256)
        BenchModel(model.id, "tstt · ${model.label}", Kind.SPEECH, listOf(part),
            "libhearth_tstt", profile = model.profile, threads = 4)
    }

    private val tinyAsrEnglish = TinyAsrCatalog.packs.filter { "en" in it.languages }.map { tinyAsr(it.id) }

    private val speech = listOf(
        gguf(SpeechProfile.PARAKEET_110M, "libhearth_parakeet"),
        gguf(SpeechProfile.PARAKEET_UNIFIED_EN, "libhearth_parakeet"),
        gguf(SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8, "libhearth_transcribe_cpp"),
        whisper("tiny-q5_1", "Whisper tiny Q5_1", 32152673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7"),
        whisper("small-q5_1", "Whisper Small Q5_1", 190085487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
        whisper("large-v3-turbo-q5_0", "Whisper large-v3-turbo Q5_0", 574041195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"),
        gguf(SpeechProfile.NEMOTRON_3_5_ASR_0_6B, "libhearth_nemotron", language = "en-US", threads = null),
        download(SpeechProfile.TRANSCRIBEPSY_250M_EU_SUB, "TranscribePsy 250M Q8", "libhearth_transcribepsy"),
        download(SpeechProfile.COHERE_TRANSCRIBE_2_NANO, "Cohere Transcribe 2 Nano Q4", "libhearth_transcribe_cpp"),
        download(SpeechProfile.COHERE_TRANSCRIBE_2, "Cohere Transcribe 2 · 2B Q4", "libhearth_transcribe_cpp"),
        download(SpeechProfile.FUNASR_MLT_NANO_2512, "Fun-ASR MLT Nano Q8", "libhearth_transcribe_cpp"),
        download(SpeechProfile.VOXTRAL_MINI_REALTIME_2602, "Voxtral Mini 4B Realtime Q4", "libhearth_transcribe_cpp"),
        download(SpeechProfile.OWSM_V4_BASE_102M, "OWSM v4 base Q8", "libhearth_owsm"),
        run {
            val base = "$HF/audarai/Audar-ASR-V1-Flash/resolve/54274d39245beba38f30048128e231d4176bd91d"
            BenchModel(SpeechProfile.AUDAR_ASR_V1_FLASH.id, "Audar V1 Flash Q4", Kind.SPEECH, listOf(
                ModelFile("model", "Audar-ASR-V1-Flash-Q4_K_M.gguf", "$base/Audar-ASR-V1-Flash-Q4_K_M.gguf", 396700512,
                    "8b0008ada2f47aaf7c82c10a115f6f964a70ebad71062d491db8c2f6ec8054ed"),
                ModelFile("encoder", "mmproj-Audar-ASR-V1-Flash.gguf", "$base/mmproj-Audar-ASR-V1-Flash.gguf", 378575424,
                    "73f06fc82a009b4a9d6c825782a3676cb553402b3a5ecc27ae77a92caa6b7fa9")),
                "libhearth_audar", profile = SpeechProfile.AUDAR_ASR_V1_FLASH, threads = 4)
        },
        run {
            val nano = checkNotNull(SpeechDownloads.find(SpeechProfile.COHERE_TRANSCRIBE_2_NANO.id))
            val diarRev = "dfb4385f5adcd8a108821404b787dbf3835b4590"
            val diarFile = "Nemotron-3-Diarization-Q8_0.gguf"
            BenchModel(SpeechProfile.COHERE_NEMOTRON_SPEAKERS.id, "Cohere Nano + Nemotron 3 Speakers", Kind.SPEECH, listOf(
                ModelFile("model", nano.fileName, nano.url, nano.bytes, nano.sha256),
                ModelFile("encoder", diarFile, "$HF/handy-computer/Nemotron-3-Diarization-gguf/resolve/$diarRev/$diarFile",
                    108664384L, "8bb6dbb3de10c94f2b413e83e0219f6a7c4a86e3a9be3074e2b46e17b9770028")),
                "libhearth_transcribe_cpp", profile = SpeechProfile.COHERE_NEMOTRON_SPEAKERS, threads = 4)
        },
    ) + tinyAsrEnglish

    private val moreSpeech = listOf(
        download(SpeechProfile.COHERE_ARABIC_07_2026, "Cohere Transcribe Arabic Q4", "libhearth_transcribe_cpp"),
        onnx(SpeechProfile.PHONON_2, "Phonon 2 INT8"),
        onnx(SpeechProfile.PHONON_2_5, "Phonon 2.5 INT8"),
        onnx(SpeechProfile.MOONSHINE_TINY_EN, "Moonshine Tiny EN INT8"),
        onnx(SpeechProfile.MOONSHINE_BASE_EN, "Moonshine Base EN INT8"),
        onnx(SpeechProfile.OMNILINGUAL_CTC_300M_V2, "Omnilingual CTC 300M v2 INT8"),
        onnx(SpeechProfile.QWEN3_ASR_0_6B, "Qwen3-ASR 0.6B INT8"),
        BenchModel("vosk-small-en-us-0.15", "Vosk Small US English 0.15", Kind.VOSK,
            listOf(ModelFile("archive", "vosk-model-small-en-us-0.15.zip",
                "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
                41205931L, "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498")),
            "libvosk", threads = null),
    )

    // One Q4 quantization per GGUF translation family in TranslationCatalog.
    private val ggufTranslation = listOf(
        "hy-mt2-q4", "hy-mt15-q4", "index-translate-2b-q4", "milmmt-46-1b-q4",
        "translategemma-4b-q4", "eurollm-17b-q4", "riva-translate-4b-v2-q4",
    ).map { id ->
        val spec = TranslationCatalog.models.single { it.id == id }
        BenchModel(spec.id, spec.label.substringBefore(" · ") + " Q4", Kind.TRANSLATION,
            listOf(ModelFile("model", spec.fileName, spec.url, spec.bytes, spec.sha256)),
            "libtransiber_translation", language = "en", translation = spec, threads = 2, targetLanguage = "ar")
    }

    // Every English- or Arabic-source CTranslate2 package in Ct2Catalog (using bundled FLEURS sentences).
    private val ct2Translation = Ct2Catalog.models.mapNotNull { spec ->
        val pair = when {
            spec.supports("en", "ar") -> "en" to "ar"
            spec.supports("en", "es") -> "en" to "es"
            spec.supports("ar", "en") -> "ar" to "en"
            else -> null
        } ?: return@mapNotNull null
        val files = spec.archive?.let { archive ->
            listOf(ModelFile("archive", archive.url.substringAfterLast('/'), archive.url, archive.bytes, archive.sha256))
        } ?: spec.files.map { file ->
            // Prefix with model ID so multi-file CT2 packages never collide in files/models/.
            ModelFile(file.name, "${spec.id}-${file.name}", file.url, file.bytes, file.sha256)
        }
        BenchModel(spec.id, spec.selectionLabel, Kind.TRANSLATION, files, "libtransiber_ct2",
            language = pair.first, threads = 2, targetLanguage = pair.second, ct2 = spec)
    }

    // Representative Marian ONNX pairs matching MarianPackage.kt (BenchTest verifies every pin).
    private fun marian(
        source: String, target: String, label: String, revision: String, treeSha256: String,
        spmBytes: Long, spmSha: String, tokBytes: Long, tokSha: String,
        encBytes: Long, encSha: String, decBytes: Long, decSha: String,
    ): BenchModel {
        val id = "marian-$source-$target"
        val base = "$HF/onnx-community/opus-mt-$source-$target/resolve/$revision"
        fun fileName(raw: String) = if (id == "marian-en-ar") raw else "$id-$raw"
        return BenchModel(id, label, Kind.TRANSLATION, listOf(
            ModelFile("source.spm", fileName("source.spm"), "$base/source.spm", spmBytes, spmSha),
            ModelFile("tokenizer.json", fileName("tokenizer.json"), "$base/tokenizer.json", tokBytes, tokSha),
            ModelFile("encoder_model_quantized.onnx", fileName("encoder_model_quantized.onnx"), "$base/onnx/encoder_model_quantized.onnx", encBytes, encSha),
            ModelFile("decoder_model_merged_quantized.onnx", fileName("decoder_model_merged_quantized.onnx"), "$base/onnx/decoder_model_merged_quantized.onnx", decBytes, decSha),
        ), "libcommon_jni", language = source, threads = 4, targetLanguage = target, marian = true, treeSha256 = treeSha256)
    }

    private val marianTranslation = listOf(
        marian("en", "ar", "Marian ONNX · English → Arabic", "d0118f36228ba00fb7ec2306ab5824fcd81e5c03",
            "95a719c4c037310789b44358a459cd4b10a2cd187944b21101d4531d290e225b",
            801074L, "81ac8f4d4ee271f4109eac67560a31f9c2d555463ba5eb95c32c6deee8ae819d",
            6748848L, "109bb62e1c598287f5960616c869e15be54785a3c2906903dafe044241d50b61",
            51749190L, "ebce26ed64f2d6efd09098f5752f283ae7bdf593114d8e2add769f51a395d91b",
            187651988L, "ae11f1426d824134ad3788bc44f09c7c8c42876c386bd7474cd181b262f82c89"),
        marian("ar", "en", "Marian ONNX · Arabic → English", "3302f1bd7f2c38f272c73a2b82345fae3bea35ce",
            "b9f5b17416e1735a66433311ab72b2c52910dbe14a44eb8b6f7ad6ed49416aa3",
            917407L, "484f7210e5f4466f7e5b99b660717c6ef2a6f90746196daba507795b69dc02a2",
            6734647L, "86c78b55d2428e4479e21ce4c27266f7c5e1d52bcabcadff29bfda77f6ad3200",
            51765574L, "7b8e80e9293d3debe958f16db24183b1f33ba442aae6fa7c9b0a595d7b6d8f72",
            187734036L, "b7639a1150df9e7a48eb5e04ea8ad4d7100d8e97c72d547d9a175f7d6e7d4aed"),
        marian("en", "es", "Marian ONNX · English → Spanish", "b5eba94a023a1954c90401b43537f479f962981d",
            "38367778c3b0bd8044ca54625efa602e3458c585ca240580bc0faa5d25c4a978",
            801636L, "4dd547c24816a335e7b0b2e63376a8f1b3cbfc671eda5ab808dd44fdadaa8791",
            6262682L, "285eb29e7155ee48851a77960797813f86a125f70d2c1a124f613f1fbd2b19c3",
            52875078L, "13ec84a3afebfe97cae004a5f39881ea38541308514ec26c18a0b807476d6fba",
            193290224L, "832c4e0c1630a401f3115f0fcb08922f473b7f4996a5371d02ff880dc55f9399"),
    )

    private val translation = ct2Translation + marianTranslation + ggufTranslation
    private val featured = listOf("cohere-transcribe-2.0-nano", "cohere-transcribe-2.0-nano-q8", "nemotron-3.5-asr-0.6b", "phonon-2.5", "phonon-2")
    val all = (tstt + speech + moreSpeech).sortedBy { model ->
        featured.indexOf(model.id).takeIf { it >= 0 } ?: if (model.kind == Kind.WHISPER) 100 else 50
    } + translation
}
