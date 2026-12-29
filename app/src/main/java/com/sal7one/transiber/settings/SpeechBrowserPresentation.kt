package com.sal7one.transiber.settings

import com.sal7one.transiber.models.SpeechArtifact
import com.sal7one.transiber.models.SpeechArtifactKind
import com.sal7one.transiber.models.ModelSearch
import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.speech.SpeechStreamingKind
import com.sal7one.hearth.core.models.TinyAsrCatalog

internal enum class SpeechDecodeMode { STREAMING_PARTIALS, WINDOWED_PARTIALS, UTTERANCE_FINALS }

/** Describes the adapter used by Hearth, independently of publisher speed claims. */
internal fun speechDecodeMode(item: SpeechArtifact): SpeechDecodeMode = when (item.kind) {
    SpeechArtifactKind.WHISPER -> SpeechDecodeMode.WINDOWED_PARTIALS
    SpeechArtifactKind.VOSK -> SpeechDecodeMode.STREAMING_PARTIALS
    SpeechArtifactKind.PUBLISHER, SpeechArtifactKind.COMPONENTS -> checkNotNull(item.profile).capabilities.let { capabilities ->
        when {
            capabilities.partialResults && capabilities.streaming == SpeechStreamingKind.CACHE_AWARE -> SpeechDecodeMode.STREAMING_PARTIALS
            capabilities.partialResults -> SpeechDecodeMode.WINDOWED_PARTIALS
            else -> SpeechDecodeMode.UTTERANCE_FINALS
        }
    }
}

internal fun speechFamilyTitle(id: String): String = when (id) {
    "audar" -> "Audar-ASR Flash"
    "owsm" -> "OWSM v4"
    "cohere" -> "Cohere Transcribe Arabic"
    "cohere-v2" -> "Cohere Transcribe 2"
    "funasr-mlt" -> "Fun-ASR MLT Nano"
    "voxtral-realtime" -> "Voxtral Realtime"
    "nemotron" -> "Nemotron"
    "qwen3-asr" -> "Qwen3-ASR"
    "omnilingual" -> "Omnilingual CTC"
    "whisper" -> "Whisper"
    "moonshine" -> "Moonshine"
    "tinyasr" -> "TinyASR"
    "parakeet" -> "NVIDIA Parakeet"
    "tstt" -> "SPE Labs tstt"
    "phonon" -> "Phonon"
    "vosk" -> "Vosk"
    "transcribepsy" -> "TranscribePsy"
    else -> id
}

/** A precision is an option of one checkpoint, not another model card. */
internal fun speechCheckpointTitle(item: SpeechArtifact): String = when (item.family) {
    "cohere" -> "Cohere Transcribe Arabic 07-2026"
    "cohere-v2" -> if (item.checkpoint == SpeechProfile.COHERE_TRANSCRIBE_2_NANO.id)
        "Cohere Transcribe 2 Nano" else item.label.substringBefore(" · Q4_K_M").substringBefore(" · Q8_0")
    "parakeet" -> item.label.removeSuffix(" Q8")
    "funasr-mlt" -> "Fun-ASR MLT Nano 2512"
    "voxtral-realtime" -> "Voxtral Mini Realtime 2602"
    "whisper" -> "Whisper " + item.checkpoint.removeSuffix(".en").split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    else -> item.label.substringBefore(" · INT8").substringBefore(" · Q8_0").substringBefore(" · F16")
}

internal fun preferredSpeechVariant(variants: List<SpeechArtifact>, installedIds: Set<String>, currentId: String,
    query: String = ""): SpeechArtifact {
    val matching = variants.filter { speechArtifactMatches(it, query) }.ifEmpty { variants }
    return matching.firstOrNull { it.id == currentId }
        ?: matching.firstOrNull { it.id in installedIds }
        ?: matching.minBy { it.bytes }
}

internal fun speechArtifactMatches(item: SpeechArtifact, query: String): Boolean = ModelSearch.matches(query,
    item.label, item.family, speechFamilyTitle(item.family), item.checkpoint, item.quant, item.license,
    speechDecodeMode(item).name, ModelSearch.languageTerms(item.languages),
    com.sal7one.transiber.models.speechGpuPaths(item).let { if (it.isEmpty()) "CPU only" else "CPU GPU ${it.joinToString(" ")}" },
    if (item.languages == setOf("en")) "English only" else "")

internal fun speechCheckpointGroups(artifacts: List<SpeechArtifact>, family: String, language: String,
    query: String, installedOnly: Boolean, installedIds: Set<String>,
    hardware: com.sal7one.transiber.models.ModelHardwareFilter = com.sal7one.transiber.models.ModelHardwareFilter.ALL): List<List<SpeechArtifact>> = artifacts.asSequence()
    .filter { family.isBlank() || it.family == family }
    .filter { item -> language.isBlank() || language in item.languages ||
        (item.family == "tinyasr" && item.languages.any { TinyAsrCatalog.translationLanguage(it) == language }) }
    .filter { hardware.matches(com.sal7one.transiber.models.speechGpuPaths(it)) }
    .groupBy { it.family to it.checkpoint }.values
    .map { group -> if (installedOnly) group.filter { it.id in installedIds } else group }
    .filter { it.isNotEmpty() }
    .filter { group -> group.any { speechArtifactMatches(it, query) } }
    .sortedWith(compareByDescending<List<SpeechArtifact>> { group -> group.any { it.id in installedIds } }
        .thenByDescending { group -> group.mapNotNull { it.modelReleaseDate ?: it.artifactDate }.maxOrNull().orEmpty() }
        .thenBy { group -> group.minOf { it.bytes } })
