package com.sal7one.hearth.desktop.ui.screens.presets

import com.sal7one.hearth.core.models.TinyAsrEnglishArabic
import com.sal7one.hearth.desktop.data.DesktopModelCard

internal object BuiltInPresets {
    private const val NANO = "cohere-transcribe-2.0-nano"
    private const val STREAMING = "nemotron-3.5-asr-0.6b"

    private val nanoPresets = definitions(NANO)
    private val streamingPresets = definitions(STREAMING)

    fun forCatalog(catalog: List<DesktopModelCard>, sourceLanguage: String = "en"): List<PresetDefinition> {
        val presets = if (catalog.any { it.id == NANO }) nanoPresets else streamingPresets
        if (sourceLanguage == "ar" || sourceLanguage !in TinyAsrEnglishArabic.arabic.languages) return presets
        return presets.map { preset ->
            val other = preset.alternateSpeech
            if (other?.modelId == TinyAsrEnglishArabic.arabic.id)
                preset.copy(alternateSpeech = other.copy(language = sourceLanguage)) else preset
        }
    }

    private fun definitions(speech: String) = listOf(
        PresetDefinition(
            id = "parakeet-fast",
            title = "English · Fast",
            description = "Try Parakeet 110M for quick local transcription. It was the faster of the two Parakeet models in our English test.",
            speechId = "parakeet-tdt-ctc-110m",
            sourceLanguage = "en",
            featured = true,
        ),
        PresetDefinition(
            id = "tinyasr-english-arabic",
            title = "TinyASR · English + Arabic",
            description = "Download both offline packs together. Pick one spoken language at a time. Switch languages or choose an Arabic dialect from Home before starting captions.",
            speechId = TinyAsrEnglishArabic.english.id,
            sourceLanguage = "en",
            alternateSpeech = PresetSpeech("ar", TinyAsrEnglishArabic.arabic.id),
            featured = true,
        ),
        PresetDefinition(
            id = "cohere-nano-q8",
            title = "English · Accuracy",
            description = "Try Cohere Nano Q8 for names and terms. It made fewer word errors than either Parakeet model on our seven Windows test clips.",
            speechId = "cohere-transcribe-2.0-nano-q8",
            sourceLanguage = "en",
        ),
        PresetDefinition(
            id = "parakeet-unified",
            title = "English · Parakeet Unified",
            description = "The larger English model took longer and made two fewer word errors than 110M on our seven test clips.",
            speechId = "parakeet-unified-en-0.6b",
            sourceLanguage = "en",
        ),
        PresetDefinition(
            id = "english-captions",
            title = "English captions",
            description = "A small download for English videos, calls and podcasts.",
            speechId = "moonshine-tiny-en-v2",
            sourceLanguage = "en",
            featured = true,
        ),
        PresetDefinition(
            id = "phonon-captions",
            title = "25-language captions",
            description = "Original captions in supported European languages, including English and Russian.",
            speechId = "phonon-2.5",
            sourceLanguage = "auto",
            featured = true,
        ),
        PresetDefinition(
            id = "tinyasr-spanish",
            title = "Spanish captions",
            description = "Follow spoken Spanish offline with TinyASR. The same pack also supports English, Italian and Portuguese.",
            speechId = "tinyasr-en-es-it-pt",
            sourceLanguage = "es",
        ),
        translated(speech, "en", "ar", "English → Arabic"),
        translated(speech, "ar", "en", "Arabic → English"),
        PresetDefinition(
            id = "japanese-to-english",
            title = "Japanese → English",
            description = "QuickMT translates each finished line directly into English.",
            speechId = speech,
            translationId = "ct2-quickmt-ja-en-v2",
            sourceLanguage = "ja",
            targetLanguage = "en",
        ),
        PresetDefinition(
            id = "russian-to-arabic",
            title = "Russian → Arabic",
            description = "Nemotron recognizes Russian speech. SMaLL-100 translates directly into Arabic.",
            speechId = STREAMING,
            translationId = "ct2-small100-int8",
            sourceLanguage = "ru",
            targetLanguage = "ar",
        ),
        PresetDefinition(
            id = "english-to-arabic",
            title = "English → Arabic captions",
            description = "Translate English speech with Moonshine and QuickMT.",
            speechId = "moonshine-tiny-en-v2",
            translationId = "ct2-quickmt-en-ar",
            sourceLanguage = "en",
            targetLanguage = "ar",
        ),
        PresetDefinition(
            id = "arabic-to-english",
            title = "Arabic → English captions",
            description = "Translate Arabic speech with Moonshine and QuickMT.",
            speechId = "moonshine-base-ar-v2",
            translationId = "ct2-quickmt-ar-en",
            sourceLanguage = "ar",
            targetLanguage = "en",
        ),
        PresetDefinition(
            id = "arabic-readback",
            title = "English → Arabic with voice",
            description = "Translate English speech and read the Arabic captions aloud.",
            speechId = "moonshine-tiny-en-v2",
            translationId = "ct2-quickmt-en-ar",
            voiceId = "supertonic-3",
            voiceStyle = "F1",
            sourceLanguage = "en",
            targetLanguage = "ar",
        ),
        PresetDefinition(
            id = "portable-captions",
            title = "Multilingual captions",
            description = "Original captions with a compact Whisper model for supported desktop builds.",
            speechId = "whisper-base-q5_1",
            sourceLanguage = "auto",
            featured = true,
            fallback = true,
        ),
        PresetDefinition(
            id = "portable-arabic",
            title = "Arabic → English captions",
            description = "Local Arabic speech and English captions using Whisper and EuroLLM.",
            speechId = "whisper-base-q5_1",
            translationId = "eurollm-17b-q4",
            sourceLanguage = "ar",
            targetLanguage = "en",
            fallback = true,
        ),
    )

    private fun translated(speech: String, source: String, target: String, pair: String): PresetDefinition {
        val direction = "$source-$target"
        return PresetDefinition(
            id = "balanced-$direction",
            title = "$pair · Balanced",
            description = "QuickMT uses a dedicated model for this language pair.",
            speechId = speech,
            translationId = "ct2-quickmt-$direction",
            sourceLanguage = source,
            targetLanguage = target,
        )
    }
}
