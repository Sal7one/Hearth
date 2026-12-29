package com.sal7one.transiber.setup

import com.sal7one.common_jni.speech.SpeechProfile
import com.sal7one.common_jni.translation.Ct2Catalog
import com.sal7one.common_jni.translation.TranslationCatalog
import com.sal7one.hearth.core.models.TinyAsrCatalog
import com.sal7one.transiber.caption.SpeechTuning
import com.sal7one.transiber.caption.sentenceContextLanguages
import com.sal7one.transiber.models.SpeechArtifact
import com.sal7one.transiber.models.SpeechArtifactCatalog
import com.sal7one.transiber.translation.MarianPackage

/** An explicit Auto choice clears a saved override. Cards without a timing leave it untouched. */
internal enum class LocalBundleTiming(val savedOverride: SpeechTuning?) {
    AUTO(null), FASTER(SpeechTuning.STANDARD),
}

internal enum class LocalBundleKind(
    val translates: Boolean,
    val speechProfile: SpeechProfile? = null,
    val timing: LocalBundleTiming? = null,
) {
    PARAKEET_ACCURACY(false, SpeechProfile.PARAKEET_110M, LocalBundleTiming.AUTO),
    PARAKEET_FAST(false, SpeechProfile.PARAKEET_110M, LocalBundleTiming.FASTER),
    PARAKEET_UNIFIED(false, SpeechProfile.PARAKEET_UNIFIED_EN, LocalBundleTiming.AUTO),
    SHORT_CAPTIONS(false), PHONON_CAPTIONS(false), STREAMING_CAPTIONS(false), COMPACT_CAPTIONS(false), TINYASR_CAPTIONS(false),
    COHERE_NANO_Q8(false, SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8),
    PARAKEET_ACCURACY_TRANSLATION(true, SpeechProfile.PARAKEET_110M, LocalBundleTiming.AUTO),
    PARAKEET_FAST_TRANSLATION(true, SpeechProfile.PARAKEET_110M, LocalBundleTiming.FASTER),
    PARAKEET_MULTILINGUAL_TRANSLATION(true, SpeechProfile.PARAKEET_110M, LocalBundleTiming.AUTO),
    STREAMING_TRANSLATION(true),
    BALANCED_TRANSLATION(true), SPEAKER_TRANSLATION(true),
    SENTENCE_TRANSLATION(true),
    PARAKEET_UNIFIED_TRANSLATION(true, SpeechProfile.PARAKEET_UNIFIED_EN, LocalBundleTiming.AUTO),
    MULTILINGUAL_TRANSLATION(true),
    COHERE_NANO_Q8_TRANSLATION(true, SpeechProfile.COHERE_TRANSCRIBE_2_NANO_Q8),
    QUICKMT_TRANSLATION(true), FAST_TRANSLATION(true), BROAD_TRANSLATION(true);

    // This configures the overlay. A phrase translator can still show live source drafts.
    val live get() = timing == LocalBundleTiming.AUTO ||
        this == STREAMING_CAPTIONS || this == STREAMING_TRANSLATION || this == SENTENCE_TRANSLATION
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

    // A suggested card or an imported recipe must never erase a per-model override.
    suspend fun apply(
        preferred: LocalBundleKind?,
        applySetup: suspend (PortableSetup) -> Unit,
        saveTiming: suspend (String, SpeechTuning?) -> Unit,
    ) {
        applySetup(setup)
        if (preferred == kind) kind.timing?.let { saveTiming(checkNotNull(speech?.profile).id, it.savedOverride) }
    }
}

internal object LocalBundlePresets {
    const val BROAD_TRANSLATOR = "index-translate-2b-q4"
    const val LIVE_TRANSLATOR = "ct2-small100-int8"
    val liveLanguages get() = sentenceContextLanguages

    // Auto is a speech setting, never a language sent to the translator.
    fun supportsAutoTranslation(target: String): Boolean {
        val spec = Ct2Catalog.find(LIVE_TRANSLATOR) ?: return false
        return spec.downloadEnabled && target in spec.targets && liveLanguages.all { lang ->
            SpeechProfile.NEMOTRON_3_5_ASR_0_6B.acceptsSource(lang) && (lang == target || spec.supports(lang, target))
        }
    }
    private val shortSpeech = listOf(
        SpeechProfile.MOONSHINE_TINY_EN, SpeechProfile.MOONSHINE_BASE_AR,
        SpeechProfile.MOONSHINE_BASE_ES, SpeechProfile.MOONSHINE_TINY_JA,
        SpeechProfile.MOONSHINE_TINY_KO, SpeechProfile.MOONSHINE_BASE_UK,
        SpeechProfile.MOONSHINE_BASE_VI, SpeechProfile.MOONSHINE_BASE_ZH,
    ).associateBy { checkNotNull(it.fixedSourceLanguage) }

    private val quickMtIds = setOf("ct2-quickmt-en-ar", "ct2-quickmt-ar-en", "ct2-quickmt-ja-en-v2")

    /** A tap overrides the current configuration. The recommendation is only the fallback. */
    fun selected(
        choices: List<LocalBundlePreset>, preferred: LocalBundleKind?,
        activeProfile: SpeechProfile?, activeTiming: SpeechTuning?, activeTranslator: String?,
    ): LocalBundlePreset? {
        choices.firstOrNull { it.kind == preferred }?.let { return it }
        if (activeProfile != null) {
            val sameModel = choices.filter { it.speech?.profile == activeProfile }
            val matches = sameModel.filter { it.kind.timing == null || it.kind.timing.savedOverride == activeTiming }
                .ifEmpty { sameModel }
            matches.firstOrNull { it.translatorId == activeTranslator }?.let { return it }
            matches.firstOrNull()?.let { return it }
        }
        return choices.firstOrNull()
    }

    fun choices(translates: Boolean, source: String, target: String, translationOnly: Boolean, supportsCt2: Boolean,
                supportsArm64Speech: Boolean = false) =
        LocalBundleKind.entries.filter { it.translates == translates }.mapNotNull {
            create(it, source, target, translationOnly, supportsCt2, supportsArm64Speech)
        }.let { available ->
            // Typed input has no speech model to distinguish two QuickMT bundles.
            if (translationOnly) available.sortedBy { it.kind != LocalBundleKind.QUICKMT_TRANSLATION }
            else if (!translates && source in liveLanguages && (source != "en" || !supportsArm64Speech))
                available.sortedBy { it.kind != LocalBundleKind.STREAMING_CAPTIONS }
            else available.distinctBy { Triple(it.speech?.id, it.translatorId, it.kind.timing) }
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
        supportsArm64Speech: Boolean = false,
    ): LocalBundlePreset? {
        if (translationOnly && !kind.translates || kind.translates && source == target) return null
        if (source == "auto" && kind != LocalBundleKind.STREAMING_CAPTIONS &&
            kind != LocalBundleKind.STREAMING_TRANSLATION) return null
        kind.speechProfile?.let { profile ->
            if (translationOnly || !supportsArm64Speech || source !in profile.capabilities.sourceLanguages) return null
        }
        val nano = SpeechProfile.COHERE_TRANSCRIBE_2_NANO
        val streaming = SpeechProfile.NEMOTRON_3_5_ASR_0_6B
        val direct = if (supportsCt2) Ct2Catalog.models.filter {
            it.downloadEnabled && it.supports(source, target)
        } else emptyList()
        val quick = direct.firstOrNull { it.id in quickMtIds }
        val multilingual = direct.firstOrNull { it.id == LIVE_TRANSLATOR }
        val translatorId = when (kind) {
            LocalBundleKind.PARAKEET_MULTILINGUAL_TRANSLATION -> {
                // Other pairs already use this translator with the regular Parakeet card.
                if (quick == null) return null
                multilingual?.id ?: return null
            }
            LocalBundleKind.STREAMING_TRANSLATION -> {
                if (translationOnly || !supportsCt2 || (source != "auto" && source !in liveLanguages)) return null
                if (source == "auto") LIVE_TRANSLATOR.takeIf { supportsAutoTranslation(target) } ?: return null
                else multilingual?.id ?: return null
            }
            LocalBundleKind.SENTENCE_TRANSLATION -> {
                if (translationOnly || source !in liveLanguages || target !in liveLanguages) return null
                EasySetupPreset.broadTranslator.takeIf { it.supports(source, target) }?.id ?: return null
            }
            LocalBundleKind.PARAKEET_FAST_TRANSLATION, LocalBundleKind.PARAKEET_ACCURACY_TRANSLATION,
            LocalBundleKind.PARAKEET_UNIFIED_TRANSLATION, LocalBundleKind.COHERE_NANO_Q8_TRANSLATION ->
                (quick ?: multilingual)?.id ?: return null
            LocalBundleKind.BALANCED_TRANSLATION -> if (translationOnly) return null else quick?.id ?: return null
            LocalBundleKind.SPEAKER_TRANSLATION -> {
                if (translationOnly || source !in setOf("en", "ar") || target !in setOf("ar", "en")) return null
                quick?.id ?: return null
            }
            LocalBundleKind.MULTILINGUAL_TRANSLATION -> {
                if (quick != null) return null
                multilingual?.id ?: return null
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
                LocalBundleKind.STREAMING_CAPTIONS, LocalBundleKind.STREAMING_TRANSLATION,
                LocalBundleKind.SENTENCE_TRANSLATION, LocalBundleKind.BROAD_TRANSLATION -> streaming.id
                LocalBundleKind.COMPACT_CAPTIONS -> "whisper-tiny-q5_1"
                LocalBundleKind.FAST_TRANSLATION, LocalBundleKind.QUICKMT_TRANSLATION ->
                    short ?: phonon ?: "whisper-base-q5_1"
                else -> kind.speechProfile?.id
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
