package com.sal7one.transiber.setup

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.models.SpeechArtifact
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.translation.MarianPackage

internal enum class LocalBundleKind(val translates: Boolean) {
    SHORT_CAPTIONS(false), PHONON_CAPTIONS(false), STREAMING_CAPTIONS(false), COMPACT_CAPTIONS(false), TINYASR_CAPTIONS(false),
    BALANCED_TRANSLATION(true), SPEAKER_TRANSLATION(true), MULTILINGUAL_TRANSLATION(true),
    QUICKMT_TRANSLATION(true), FAST_TRANSLATION(true), BROAD_TRANSLATION(true),
}

/** Bundles reference existing pinned catalogs; they never create another downloader. */
internal data class LocalBundlePreset(
    val kind: LocalBundleKind,
    val speech: SpeechArtifact?,
    val translatorId: String?,
    val downloadBytes: Long,
    val setup: PortableSetup,
) {
    val speechDownloadIds: List<String> get() = speech?.components?.parts?.map { it.id }
        ?: listOfNotNull(speech?.id)
}

internal object LocalBundlePresets {
    const val BROAD_TRANSLATOR = "index-translate-2b-q4"
    private val shortSpeech = listOf(
        SpeechProfile.MOONSHINE_TINY_EN, SpeechProfile.MOONSHINE_BASE_AR,
        SpeechProfile.MOONSHINE_BASE_ES, SpeechProfile.MOONSHINE_TINY_JA,
        SpeechProfile.MOONSHINE_TINY_KO, SpeechProfile.MOONSHINE_BASE_UK,
        SpeechProfile.MOONSHINE_BASE_VI, SpeechProfile.MOONSHINE_BASE_ZH,
    ).associateBy { checkNotNull(it.fixedSourceLanguage) }

    private val quickMtIds = setOf("ct2-quickmt-en-ar", "ct2-quickmt-ar-en", "ct2-quickmt-ja-en-v2")

    fun choices(translates: Boolean, source: String, target: String, translationOnly: Boolean, supportsCt2: Boolean) =
        LocalBundleKind.entries.filter { it.translates == translates }.mapNotNull {
            create(it, source, target, translationOnly, supportsCt2)
        }.let { available ->
            // Typed input has no speech model to distinguish two QuickMT bundles.
            if (translationOnly) available.sortedBy { it.kind != LocalBundleKind.QUICKMT_TRANSLATION } else available
        }

    fun translationBytes(id: String): Long =
        MarianPackage.find(id)?.downloadBytes
            ?: Ct2Catalog.find(id)?.let { it.archive?.bytes ?: it.bytes }
            ?: TranslationCatalog.find(id).bytes

    fun create(
        kind: LocalBundleKind,
        source: String,
        target: String,
        translationOnly: Boolean = false,
        supportsCt2: Boolean = false,
    ): LocalBundlePreset? {
        if (translationOnly && !kind.translates || kind.translates && source == target) return null
        val nano = SpeechProfile.COHERE_TRANSCRIBE_2_NANO
        val streaming = SpeechProfile.NEMOTRON_3_5_ASR_0_6B
        val direct = if (supportsCt2) Ct2Catalog.models.filter {
            it.downloadEnabled && it.supports(source, target)
        } else emptyList()
        val quick = direct.firstOrNull { it.id in quickMtIds }
        val translatorId = when (kind) {
            LocalBundleKind.BALANCED_TRANSLATION -> if (translationOnly) return null else quick?.id ?: return null
            LocalBundleKind.SPEAKER_TRANSLATION -> {
                if (translationOnly || source !in setOf("en", "ar") || target !in setOf("ar", "en")) return null
                quick?.id ?: return null
            }
            LocalBundleKind.MULTILINGUAL_TRANSLATION -> {
                if (quick != null) return null
                direct.firstOrNull { it.id == "ct2-small100-int8" }?.id ?: return null
            }
            LocalBundleKind.FAST_TRANSLATION -> MarianPackage.pairs
                .firstOrNull { it.source == source && it.target == target }?.id ?: return null
            LocalBundleKind.QUICKMT_TRANSLATION -> quick?.id ?: return null
            LocalBundleKind.BROAD_TRANSLATION -> TranslationCatalog.find(BROAD_TRANSLATOR)
                .takeIf { source in it.sourceLanguages && target in it.targetLanguages }?.id ?: return null
            else -> null
        }
        val tinyPack = if (kind == LocalBundleKind.TINYASR_CAPTIONS) {
            TinyAsrCatalog.packs.firstOrNull { source in it.languages }
                ?: TinyAsrCatalog.packs.firstOrNull { pack -> pack.languages.any { TinyAsrCatalog.translationLanguage(it) == source } }
                ?: return null
        } else null
        val spoken = tinyPack?.languages?.firstOrNull { it == source || TinyAsrCatalog.translationLanguage(it) == source } ?: source
        val artifact = if (translationOnly) null else {
            val short = shortSpeech[source]?.id
            val phonon = SpeechProfile.PHONON_2_5.takeIf { source in it.capabilities.sourceLanguages }?.id
            val speechId = when (kind) {
                LocalBundleKind.BALANCED_TRANSLATION -> nano.id
                LocalBundleKind.SPEAKER_TRANSLATION -> SpeechProfile.COHERE_NEMOTRON_SPEAKERS.id
                LocalBundleKind.MULTILINGUAL_TRANSLATION -> when {
                    nano.acceptsSource(source) -> nano.id
                    streaming.acceptsSource(source) -> streaming.id
                    else -> short ?: phonon ?: "whisper-base-q5_1"
                }
                LocalBundleKind.SHORT_CAPTIONS -> short
                LocalBundleKind.PHONON_CAPTIONS -> phonon
                LocalBundleKind.TINYASR_CAPTIONS -> tinyPack?.id
                LocalBundleKind.STREAMING_CAPTIONS, LocalBundleKind.BROAD_TRANSLATION -> SpeechProfile.NEMOTRON_3_5_ASR_0_6B.id
                LocalBundleKind.COMPACT_CAPTIONS -> "whisper-tiny-q5_1"
                LocalBundleKind.FAST_TRANSLATION, LocalBundleKind.QUICKMT_TRANSLATION ->
                    short ?: phonon ?: "whisper-base-q5_1"
            } ?: return null
            SpeechArtifactCatalog.find(speechId)?.takeIf {
                it.profile?.acceptsSource(spoken) ?: (spoken == "auto" || spoken in it.languages)
            } ?: return null
        }
        val setup = PortableSetup(name = kind.name.lowercase().replace('_', ' '),
            speech = artifact?.let { PortableSpeechStage(PortableModelRef(it.family, catalogId = it.id), spoken) },
            translation = translatorId?.let { PortableTranslationStage(it, source, target) })
        return LocalBundlePreset(kind, artifact, translatorId,
            (artifact?.bytes ?: 0) + (translatorId?.let(::translationBytes) ?: 0), setup)
    }
}
