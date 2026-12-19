package com.sal7one.transiber.caption

import android.content.Context
import android.util.Log
import com.sal7one.common_jni.speech.SpeechLanguage
import com.sal7one.common_jni.engine.SttEngine
import com.sal7one.common_jni.translation.CancellableTextTranslator
import com.sal7one.common_jni.translation.TranslationTiming
import com.sal7one.common_jni.engine.SttPcmInput
import com.sal7one.transiber.byok.ApiKeyStore
import com.sal7one.transiber.byok.SpeechEndpoint
import com.sal7one.transiber.byok.ByokPolicy
import com.sal7one.transiber.byok.RemoteWhisperEngine
import com.sal7one.common_jni.engine.vosk.VoskEngine
import com.sal7one.common_jni.engine.whisper.WhisperEngine
import com.sal7one.common_jni.model.LanguageConfig
import com.sal7one.common_jni.model.SttConfig
import com.sal7one.transiber.models.ModelEngineType
import com.sal7one.transiber.models.ModelRegistry
import com.sal7one.transiber.model.VoskAssetModelProvider
import com.sal7one.transiber.ui.state.ScreenState
import com.sal7one.transiber.ui.state.stateInScreen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * One finalized caption utterance: what was heard, and (when a translation
 * target is active and served) its translation.
 */
data class CaptionLine(
    val original: String,
    val translation: String? = null,
    /** Stable identity so a queued translation attaches to the exact line. */
    val id: Long = 0L,
    /** What the speech engine's primary text represents; the raw text stays intact. */
    val primaryRole: CaptionTextRole = CaptionTextRole.SOURCE,
    val speaker: Int? = null,
    val speakerName: String? = null,
    /** Display only. Never persisted or read aloud while the final translation is pending. */
    val previewTranslation: String? = null,
    val sourceLanguage: String? = null,
    /** Explicit target language tag for [translation], used to avoid showing stale translations after a target change. */
    val translationTarget: String? = null,
)

/** Grace after a Whisper voice-end (partial cleared) before promoting. */
const val VOICE_END_GRACE_MS = 700L

/** Fixed fallback for engines that never clear their partial at voice end. */
const val SILENCE_PROMOTE_MS = 5_000L

/** How long a partial must stay unchanged before opportunistic translation. */
const val STABLE_PARTIAL_MS = 1_200L

/**
 * Character budget for the live partial. Engines that never endpoint under
 * continuous audio (Vosk over music/talk is the classic case) keep extending
 * their partial without bound — the overlay then gained a line of height per
 * new text instead of scrolling. Past this budget the head is promoted into
 * history and only the recent tail stays live.
 */
const val PARTIAL_MAX_CHARS = 200

/** What the poller should do for one observed partial. */
sealed interface PromotionDecision {
    data object Hold : PromotionDecision

    /** Promote [text] — the last partial — because the utterance ended. */
    data class Promote(val text: String) : PromotionDecision

    /** Promote [promote] (non-prefix change), then track [track] as the new partial. */
    data class PromoteAndTrack(val promote: String, val track: String) : PromotionDecision

    /** Track [text] as the live partial. */
    data class Track(val text: String) : PromotionDecision

    /**
     * In-window rewrite (non-extension): promote nothing, publish nothing —
     * the stable-display lock holds the shown line and [text] only updates
     * the internal [lastPartial] so the endpoint promotes the settled text.
     */
    data class TrackStable(val text: String) : PromotionDecision
}

/**
 * Stable-display gate: within one utterance window the visible live line may
 * only be replaced by a STRICT extension of what is already shown. Anything
 * shorter, equal-length-but-different, or a non-prefix rewrite is held —
 * this is what stops whisper's A/B hypothesis oscillation from flickering
 * the overlay.
 */
fun stableLiveText(candidate: String, displayed: String): String =
    if (displayed.isNotEmpty() &&
        !(candidate.length > displayed.length && candidate.startsWith(displayed))
    ) displayed else candidate

/**
 * Pure, side-effect-free promotion decision (unit-testable).
 *
 * When [trustVoiceEnd] is true (Whisper clears its published partial at the
 * utterance boundary), an empty partial after text promotes after
 * [VOICE_END_GRACE_MS]. Otherwise the fixed [SILENCE_PROMOTE_MS] clock from
 * the last non-empty partial is the fallback. An empty [lastPartial] never
 * promotes, so a fresh session/restart cannot flush stale text.
 */
fun decidePromotion(
    partial: String,
    lastPartial: String,
    lastPartialAtMs: Long,
    emptySinceMs: Long?,
    now: Long,
    trustVoiceEnd: Boolean,
): PromotionDecision {
    if (partial.isEmpty()) {
        if (lastPartial.isEmpty()) return PromotionDecision.Hold
        val promoteNow = if (trustVoiceEnd) {
            now - (emptySinceMs ?: now) >= VOICE_END_GRACE_MS
        } else {
            now - lastPartialAtMs >= SILENCE_PROMOTE_MS
        }
        return if (promoteNow) PromotionDecision.Promote(lastPartial) else PromotionDecision.Hold
    }
    if (lastPartial.isNotEmpty() && !partial.startsWith(lastPartial)) {
        // In-window rewrite: do NOT promote (that flooded history with
        // A,B,A,B alternates and flickered the live line). Track the latest
        // hypothesis privately; the stable-display lock holds the shown text.
        return PromotionDecision.TrackStable(partial)
    }
    if (partial.length > PARTIAL_MAX_CHARS) {
        // Length safety net: roll the head of an over-long partial into
        // history so the live text (and the bubble) stays bounded even when
        // the engine never endpoints.
        val cut = partialSplitIndex(partial)
        return PromotionDecision.PromoteAndTrack(
            promote = partial.substring(0, cut).trim(),
            track = partial.substring(cut).trim(),
        )
    }
    return PromotionDecision.Track(partial)
}

/**
 * Index to split an over-long partial at: the last space when there is one,
 * else a few characters from the end (CJK has no spaces), never inside a
 * surrogate pair.
 */
private fun partialSplitIndex(partial: String): Int {
    val space = partial.lastIndexOf(' ')
    if (space > 0) return space
    var cut = partial.length - 2
    if (cut > 0 && Character.isHighSurrogate(partial[cut])) cut--
    return cut.coerceAtLeast(1)
}

/**
 * Strips the already-promoted prefix from a live partial so the UI never
 * repeats finalized text (the whisper tail-window re-decodes the promoted
 * region). Word-boundary aware: only complete words are cut; a partial that
 * merely starts with a suffix of [promoted] mid-word is returned untouched.
 */
fun stripPromotedPrefix(partial: String, promoted: String?): String {
    if (promoted.isNullOrBlank() || partial.isBlank()) return partial
    val rest = partial.removePrefix(promoted)
    if (rest != partial) {
        if (rest.isEmpty()) return ""
        return if (rest.first().isWhitespace() || promoted.last().isWhitespace()) {
            rest.trimStart()
        } else {
            partial
        }
    }
    // Tail-echo case: the partial re-emits the end of the promoted line.
    for (cut in promoted.indices) {
        val suffix = promoted.substring(cut)
        if (partial.startsWith(suffix)) {
            val tail = partial.removePrefix(suffix)
            if (tail.isEmpty()) return ""
            if (tail.first().isWhitespace() || suffix.last().isWhitespace()) return tail.trimStart()
            return partial
        }
    }
    return partial
}

/** Attaches [translated] to the exact line identified by [lineId]. */
fun attachTranslationById(
    history: List<CaptionLine>,
    lineId: Long,
    translated: String,
    targetLanguage: String? = null,
): List<CaptionLine> = history.map { line ->
    if (line.id == lineId && line.translation == null)
        line.copy(translation = translated, translationTarget = targetLanguage ?: line.translationTarget)
    else line
}

/**
 * Owns the streaming STT engine behind the live caption overlay.
 *
 * Audio arrives as 16-bit mono PCM from the capture service and is streamed
 * through the engine's zero-copy direct path. Ordering is guaranteed by a
 * single-consumer dispatcher: `scope.launch` on a parallel dispatcher would
 * race consecutive chunks and corrupt the transcript stream.
 *
 * Translation architecture:
 * - ENGLISH target: Whisper's built-in translate task does the work during
 *   transcription (one pass, no second model).
 * - Other targets (Arabic): the engine captions in the original language and
 *   finalized utterances are translated by [TranslationLayer] on a background
 *   dispatcher. Until an MT model + runtime are active, translation fails
 *   closed with an actionable notice while original captions keep flowing.
 */
class CaptionEngineController(
    private val context: Context,
    private val externalScope: CoroutineScope? = null,
) {
    enum class Status { IDLE, LOADING_MODEL, RUNNING, CAPTURE_SILENT, STOPPED, ERROR }

    /** A selectable speech model of the running engine type. */
    data class ModelOption(val id: String, val name: String)

    data class State(
        val status: Status = Status.IDLE,
        val history: List<CaptionLine> = emptyList(),
        val partial: String = "",
        val partialTranslation: String? = null,
        val translationNotice: String? = null,
        val historyError: String? = null,
        val error: String? = null,
        val modelName: String? = null,
        val engineLabel: String = "",
        val supportsSpeakerLabels: Boolean = false,
        val localSpeechMetrics: String? = null,
        val localTranslationMetrics: String? = null,
        // All valid imported models of the running engine type (for the
        // picker: Arabic vs English Vosk, tiny vs base Whisper, ...).
        val availableModels: List<ModelOption> = emptyList(),
        val partialRole: CaptionTextRole = CaptionTextRole.SOURCE,
        val partialLanguage: String? = null,
        /** Recent translations for this partial only, newest first. A corrected ending
         * can still share a shorter, already translated beginning. */
        val translatedPrefixes: List<Pair<String, String>> = emptyList(),
    )

    private val scope = externalScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Single-consumer dispatcher: chunk order in, chunk order out. */
    private val audioDispatcher: CoroutineDispatcher =
        Dispatchers.Default.limitedParallelism(1)
    private val translationDispatcher: CoroutineDispatcher =
        Dispatchers.Default.limitedParallelism(1)

    internal var historyRecorder: com.sal7one.transiber.caption.history.CaptionHistoryRecorder? = null
    internal fun reportHistoryError(message: String) { _state.update { it.copy(historyError = message) } }

    private val cloudCaptionIds = linkedMapOf<Long, Pair<Long, Long>>()
    private var localTranslationBridge: com.sal7one.common_jni.translation.CaptionTranslationBridge? = null
    private var sentenceContext: CaptionSentenceContext? = null
    private val draftTranslation = CaptionDraftTranslation(scope) { text, translation ->
        _state.update { state ->
            if (state.status != Status.ERROR && CaptionDraftTranslation.compatible(text, state.partial))
                state.copy(partialTranslation = translation,
                    translatedPrefixes = listOf(text to translation) + state.translatedPrefixes.take(2))
            else state
        }
    }
    internal var draftObserver by draftTranslation::observer
    private var firstVisibleLineId = 0L
    private var translationCleanup: Job? = null
    private var translationGeneration = 0L
    private val translationTimeline = AtomicLong()

    private var translationScope = CoroutineScope(SupervisorJob() + translationDispatcher)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Derived live-session shell state ([ScreenState] via [stateInScreen]),
     * folded purely by [captionScreenState]. Additive view of [state] — the
     * engine loop, poller and window logic are untouched.
     */
    val screenState: StateFlow<ScreenState<CaptionSessionContent>> =
        _state.map { captionScreenState(it) }
            .stateInScreen(scope)

    /** Live config source so the poller respects runtime setting changes. */
    @Volatile
    var currentConfig: CaptionOverlayConfig = CaptionOverlayConfig()
        private set

    /**
     * Second-stage on-device translation backend. The model directory
     * provider reads the registry live, so importing (or deleting) a
     * translation model takes effect on the next availability check.
     */
    private val onnxTranslator = OnnxMarianTranslator(
        modelDirectoryProvider = {
            com.sal7one.transiber.translation.MarianPackage.find(
                com.sal7one.transiber.translation.TranslationOptions.MARIAN_EN_AR)?.let { pair ->
                com.sal7one.transiber.translation.MarianPackage.installed(context, pair)?.let { java.io.File(it.path) }
            }
        },
    )

    private val translationLayer = TranslationLayer(
        backends = listOf(onnxTranslator),
    )

    @Volatile private var engine: SttEngine? = null
    private var engineCleanup: Job? = null
    @Volatile private var localSpeech: com.sal7one.common_jni.speech.LiveSpeechProcessor? = null

    private data class LoadedCaptionEngine(
        val legacy: SttEngine? = null,
        val speech: com.sal7one.common_jni.speech.LiveSpeechProcessor? = null,
    ) {
        suspend fun release() { legacy?.release(); speech?.close() }
    }


    /** Timestamp of the last visible caption activity (final promoted or
     * interim shown) — the source-stop drain waits for this to go quiet. */
    private val speakerNames = CaptionSpeakerNames()
    @Volatile private var lastActivityMs = 0L
    @Volatile private var stopping = false
    @Volatile private var clearingTranscript = false
    private var clearJob: Job? = null
    @Volatile private var sessionGeneration = 0L
    private val loadMutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** True when the STT engine itself emits TARGET-language text (the
     * OpenAI realtime translation session) — the second-stage Marian
     * translator must stay out of the way, or it would translate the
     * already-translated output a second time. */
    @Volatile private var engineTranslatesToTarget = false

    @Volatile private var resolvedSpokenLanguage = "auto"
    @Volatile private var activeRoute = CaptionTranslationRoute.ORIGINAL

    private fun primaryTextRole() = captionPrimaryRole(activeRoute, engineTranslatesToTarget)

    private fun needsSecondStage(config: CaptionOverlayConfig): Boolean =
        config.mode == CaptionMode.TRANSLATE && activeRoute.secondStage

    private var pollJob: Job? = null
    @Volatile private var finishVosk = false
    private var legacyPreviewJob: Job? = null
    private var audioJob: Job? = null
    @Volatile private var audioQueue = CaptionAudioQueue()

    private var lastPartial: String = ""
    /** Text currently shown as the live line (stable-display anchor). */
    private var displayedPartial: String = ""
    private var lastPartialAtMs: Long = 0L

    /** When the partial first went empty after having text (voice-end clock). */
    private var emptySinceMs: Long? = null

    /** When the current partial first appeared (stability clock). */
    private var partialSinceMs: Long? = null

    /** Stable identity for promoted lines, safe across threads. */
    private val nextLineId = AtomicLong(0L)

    /** Last partial we opportunistically translated, plus its result. */
    @Volatile
    private var opportunisticText: String? = null

    @Volatile
    private var opportunisticTranslation: String? = null

    @Volatile private var shutDown = false

    fun start(config: CaptionOverlayConfig, onComplete: (Boolean) -> Unit) {
        if (shutDown) { onComplete(false); return }
        scope.launch {
            clearJob?.cancel()
            clearingTranscript = false
            sentenceContext?.finish(readAloud = false)
            currentConfig = config
            historyRecorder?.setEnabled(config.saveCaptionHistory)
            historyRecorder?.boundary()
            stopping = false
            val generation = ++sessionGeneration
            lastActivityMs = System.currentTimeMillis()
            stopInternal()
            translationScope = CoroutineScope(SupervisorJob() + translationDispatcher)
            audioQueue.cancel()
            audioQueue = CaptionAudioQueue()
            cloudCaptionIds.clear()
            _state.value = State(status = Status.LOADING_MODEL, historyError = historyRecorder?.error)
            if (config.paused) return@launch
            loadMutex.withLock {
                // Don't load another large model while the previous native inference is releasing.
                engineCleanup?.join()
                if (generation != sessionGeneration) return@withLock
                try {
                    // Initialization owns native handles until it can hand them back;
                    // cancellation must not discard a newly allocated engine.
                    var preparingTranslation = false
                    val loaded = withContext(NonCancellable) {
                        loadEngine(config) {
                            if (generation == sessionGeneration && scope.isActive) {
                                configureLocalTranslation(config)
                                preparingTranslation = true
                            }
                        }
                    }
                    if (generation != sessionGeneration || !isActive) {
                        engineCleanup = cleanupScope.launch { loaded.release() }
                        return@withLock
                    }
                    engine = loaded.legacy
                    localSpeech = loaded.speech
                    // A live preference may have changed while weights were being loaded.
                    localSpeech?.setParakeetDraftsEnabled(currentConfig.showPartial)
                    if (preparingTranslation) {
                        // Preserve a preparation error if the translator failed before ASR finished.
                        _state.update { it.copy(status = Status.RUNNING) }
                    } else {
                        configureLocalTranslation(config)
                        val notice = withContext(Dispatchers.IO) { translationNoticeFor(config) }
                        if (generation != sessionGeneration) return@withLock
                        _state.update { it.copy(status = Status.RUNNING, translationNotice = notice ?: it.translationNotice) }
                    }
                    startAudioConsumer()
                    startPolling()
                    onComplete(true)
                } catch (e: CancellationException) { throw e }
                catch (e: LinkageError) {
                    if (generation == sessionGeneration) {
                        stopInternal()
                        reportError(e.toString())
                        onComplete(false)
                    }
                }
                catch (e: Exception) {
                    if (generation == sessionGeneration) {
                        stopInternal()
                        reportError(e.message ?: e.javaClass.simpleName)
                        onComplete(false)
                    }
                }
            }
        }
    }

    private fun State.withoutPreviews(clearPartial: Boolean = false) = copy(
        history = if (history.none { it.previewTranslation != null }) history else history.map {
            if (it.previewTranslation == null) it else it.copy(previewTranslation = null)
        },
        partial = if (clearPartial) "" else partial,
        partialLanguage = if (clearPartial) null else partialLanguage,
        partialTranslation = null,
        translatedPrefixes = emptyList(),
    )

    fun reportError(message: String) {
        _state.update { it.withoutPreviews().copy(status = Status.ERROR, error = message) }
    }

    /** Stop processing immediately; the service retains consent for Resume. */
    fun pauseProcessing() {
        ++sessionGeneration
        stopping = true
        audioQueue.cancel()
        stopInternal()
    }

    /** Config mutations that do not need an engine restart apply live. */
    fun updateRuntimeConfig(config: CaptionOverlayConfig) {
        historyRecorder?.setEnabled(config.saveCaptionHistory)
        if (!config.saveCaptionHistory) _state.update { it.copy(historyError = null) }
        // A failed capture has released projection/recorder. Only a fresh
        // service start can reacquire them; styling must not restart STT alone.
        if (_state.value.status == Status.ERROR) return
        val previous = currentConfig
        if (previous.useSentenceContext != config.useSentenceContext ||
            previous.saveCaptionHistory != config.saveCaptionHistory || previous.source != config.source ||
            previous.speakCaptions != config.speakCaptions) {
            sentenceContext?.finish(readAloud = previous.speakCaptions && config.speakCaptions && !config.paused)
        }
        currentConfig = config
        val changedSource = previous.streamLanguage != config.streamLanguage || previous.source != config.source
        if (config.paused || !config.showPartial || previous.useSentenceContext != config.useSentenceContext ||
            previous.display != config.display || previous.target != config.target || changedSource) {
            draftTranslation.reset()
            resetOpportunistic()
            _state.update { it.withoutPreviews(clearPartial = config.paused || !config.showPartial || changedSource) }
        }
        if (previous.inferSpeakerNames && !config.inferSpeakerNames) {
            speakerNames.clear()
            _state.update { state -> state.copy(history = state.history.map { it.copy(speakerName = null) }) }
        }
        if (!config.speakCaptions || previous.speakerChoice != config.speakerChoice ||
            previous.mode != config.mode || previous.target != config.target ||
            previous.textTranslationProviderId != config.textTranslationProviderId ||
            previous.localTranslationModelId != config.localTranslationModelId) releaseSpeaker()
        if (previous.showPartial != config.showPartial) {
            localSpeech?.setParakeetDraftsEnabled(config.showPartial)
        }
        val localOnlyChange = previous.effectiveEngine.speechBackend != null &&
            previous.speechSelectionRevision == config.speechSelectionRevision &&
            previous.effectiveEngine == config.effectiveEngine && previous.modelId == config.modelId &&
            previous.streamLanguage == config.streamLanguage && previous.paused == config.paused
        if (localOnlyChange && !config.paused && localSpeech != null) {
            if (previous.mode != config.mode || previous.target != config.target ||
                previous.localTranslationEnabled != config.localTranslationEnabled || previous.textTranslationProviderId != config.textTranslationProviderId || previous.localTranslationModelId != config.localTranslationModelId) {
                activeRoute = captionTranslationRoute(config, com.sal7one.transiber.byok.CloudConfigStore.SttMode.BATCH)
                configureLocalTranslation(config)
            }
            return
        }
        val engineRelevant =
            previous.speechSelectionRevision != config.speechSelectionRevision ||
            previous.mode != config.mode ||
                previous.target != config.target ||
                previous.effectiveEngine != config.effectiveEngine ||
                previous.modelId != config.modelId ||
                previous.localTranslationEnabled != config.localTranslationEnabled ||
                previous.textTranslationProviderId != config.textTranslationProviderId || previous.localTranslationModelId != config.localTranslationModelId ||
                // A newly pinned stream language only takes effect at engine
                // initialize — without this the overlay's language chips are
                // inert mid-session.
                previous.streamLanguage != config.streamLanguage
        if (config.paused) {
            pauseProcessing()
        } else if (previous.paused || engineRelevant) {
            start(config) { }
        }
    }

    internal fun configureLocalTranslation(
        config: CaptionOverlayConfig,
        openTranslator: (() -> CancellableTextTranslator)? = null,
    ) {
        draftTranslation.reset()
        sentenceContext?.finish(readAloud = false, flushUnoffered = false)
        sentenceContext = null
        val previous = localTranslationBridge
        localTranslationBridge = null
        previous?.close()
        val cleanup = translationCleanup
        translationCleanup = cleanupScope.launch { cleanup?.join(); previous?.awaitClosed() }
        val generation = ++translationGeneration
        val activeTarget = config.target.languageTag
        val preserveSameTarget = activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR
        _state.update { state ->
            state.copy(translationNotice = null, localTranslationMetrics = null, partialTranslation = null,
                translatedPrefixes = emptyList(), history = state.history.map { line ->
                    val keep = preserveSameTarget && line.translation != null && line.translationTarget == activeTarget
                    val nextTranslation = if (keep) line.translation else null
                    val nextTarget = if (keep) line.translationTarget else null
                    if (line.translation == nextTranslation && line.translationTarget == nextTarget &&
                        line.previewTranslation == null) line
                    else line.copy(translation = nextTranslation, translationTarget = nextTarget, previewTranslation = null)
                })
        }
        if (activeRoute != CaptionTranslationRoute.TEXT_TRANSLATOR) return
        if (config.localTranslationModelId.isBlank() && config.textTranslationProviderId in setOf("", "local")) {
            _state.update { it.copy(translationNotice = "Import and select a local translation model in Models to translate captions.") }
            return
        }
        val pendingCleanup = translationCleanup
        // Freeze provider, credentials and language capabilities for this bridge generation.
        val snapshot = try {
            com.sal7one.transiber.translation.ConversationTranslationSettings.snapshot(context,
                config.localTranslationModelId, config.textTranslationProviderId.ifBlank { "local" })
        } catch (e: Exception) {
            _state.update { it.copy(translationNotice = e.message ?: e.toString()) }; return
        }
        // The bridge can call progress on IO before its constructor returns. Capture the
        // controller's timeline here instead of reading a partially initialized bridge.
        fun postTranslation(block: () -> Unit) {
            val timeline = translationTimeline.get()
            scope.launch {
                if (generation == translationGeneration && timeline == translationTimeline.get()) block()
            }
        }
        fun showTranslation(id: Long, text: String, stages: TranslationTiming, preview: Boolean) {
            if (generation != translationGeneration || id < firstVisibleLineId ||
                activeRoute != CaptionTranslationRoute.TEXT_TRANSLATOR) return
            if (!preview) historyRecorder?.translation(id, text, config.target.languageTag)
            if (_state.value.history.none { it.id == id }) return
            lastActivityMs = System.currentTimeMillis()
            // The target of a sentence in progress may be replaced under its original ID.
            _state.update { it.copy(history = it.history.map { line ->
                if (line.id == id) line.copy(
                    translation = text,
                    translationTarget = config.target.languageTag,
                    previewTranslation = null,
                ) else line
            },
                translationNotice = null, localTranslationMetrics =
                    "${snapshot.label} · load ${stages.preparationMs} ms · queue ${stages.queueMs} ms · infer ${stages.inferenceMs} ms") }
            if (!preview) speakLine(currentConfig, text)
        }
        val bridge = com.sal7one.common_jni.translation.CaptionTranslationBridge(
            scope = scope, target = config.target.languageTag,
            reuseLocalTranslations = snapshot.cloud == null,
            open = {
                pendingCleanup?.join()
                CaptionDiagnostics.record(context, "${snapshot.label}: preparing text translation")
                (openTranslator?.invoke() ?: snapshot.open(context)).also { opened ->
                    opened.executionInfo?.let { CaptionDiagnostics.record(context, "${snapshot.label}: $it") }
                }
            },
            result = { id, text, stages ->
                postTranslation { showTranslation(id, text, stages, false) }
            },
            progress = { message ->
                postTranslation { _state.update { it.copy(localTranslationMetrics = message) } }
            },
            notice = { message ->
                postTranslation { _state.update { it.copy(translationNotice = message) } }
            },
        )
        localTranslationBridge = bridge
        if (snapshot.cloud == null && config.effectiveEngine.speechBackend != null) {
            sentenceContext = CaptionSentenceContext(scope, bridge, ::showTranslation,
                isCurrent = { generation == translationGeneration && activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR },
                onFailedRevision = { id ->
                    _state.update { state -> state.copy(history = state.history.map { line ->
                        if (line.id == id) line.copy(translation = null, translationTarget = null, previewTranslation = null) else line
                    }) }
                },
                speculativePreview = CaptionDraftTranslation.supportsSpeculativeDrafts(config),
            ) { id, text, readAloud ->
                if (generation == translationGeneration && id >= firstVisibleLineId) {
                    historyRecorder?.translation(id, text, config.target.languageTag)
                    if (readAloud) speakLine(currentConfig, text)
                }
            }
        }
    }

    private fun enqueueLocalTranslation(lineId: Long, text: String, sourceLanguage: String?) {
        if (activeRoute != CaptionTranslationRoute.TEXT_TRANSLATOR) return
        // Explicit user source overrides uncertain/mixed recognition metadata; never use target as source.
        val source = captionTranslationSource(resolvedSpokenLanguage, sourceLanguage)
        val bridge = localTranslationBridge
        if (_state.value.history.lastOrNull()?.let { it.id == lineId && it.previewTranslation != null } != true) {
            bridge?.offer(lineId, text, source)
            return
        }
        // A speculative prefix must disappear even if the bridge is closing or the queue is full.
        val generation = translationGeneration
        fun dropPreview() {
            if (generation == translationGeneration) _state.update { state ->
                state.copy(history = state.history.map { line ->
                    if (line.id == lineId) line.copy(previewTranslation = null) else line
                })
            }
        }
        if (bridge?.offer(lineId, text, source, onFailure = { scope.launch { dropPreview() } }) != true) dropPreview()
    }

    private fun translationNoticeFor(config: CaptionOverlayConfig): String? = when (activeRoute) {
        CaptionTranslationRoute.UNSUPPORTED -> "Translation is unavailable for this setup. Enable text translation and select a translation model to translate this speech."
        CaptionTranslationRoute.ENGLISH_PIVOT, CaptionTranslationRoute.ENGLISH_TEXT ->
            if (translationLayer.isAvailable(config.target)) null else translationLayer.unavailabilityReason(config.target) +
                " For live cloud translation without a local model, choose Live Arabic on the setup screen."
        else -> null
    }

    private suspend fun loadEngine(
        config: CaptionOverlayConfig,
        prepareLocalTranslation: () -> Unit,
    ): LoadedCaptionEngine = withContext(Dispatchers.IO) {
        if (config.effectiveEngine != CaptionEngineChoice.CLOUD)
            com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(context, "speech recognition")
        engineTranslatesToTarget = false
        val cloudMode = com.sal7one.transiber.byok.CloudConfigStore.sttMode(context)
        activeRoute = captionTranslationRoute(config, cloudMode)
        if (activeRoute in setOf(CaptionTranslationRoute.ENGLISH_PIVOT, CaptionTranslationRoute.ENGLISH_TEXT))
            com.sal7one.transiber.runtime.LocalModelPolicy.requireAllowed(context, "translation")
        val spokenLanguage = CaptionLanguages.effectiveSource(config, cloudMode, captionLanguageModel(context, config))
        resolvedSpokenLanguage = if (config.engine == CaptionEngineChoice.TINYASR)
            com.sal7one.hearth.core.models.TinyAsrCatalog.translationLanguage(spokenLanguage) else spokenLanguage
        if (config.effectiveEngine.speechBackend != null) {
            val models = LocalSpeechModels(java.io.File(context.filesDir, "speech-models"))
            val model = models.select(config.effectiveEngine, config.modelId)
            val installedLabel = model.installedLabel
            val modelOptions = models.list().filter { it.profile.backend == model.profile.backend }
                .map { ModelOption(it.id, it.installedLabel) }
            val runtime = com.sal7one.common_jni.speech.SpeechRuntime()
            CaptionDiagnostics.record(context, "$installedLabel: probing runtime")
            val acceleration = SpeechAccelerationStore.device(context, config.effectiveEngine)
            val availability = runtime.availability(model.profile, acceleration)
            check(availability.available) { availability.error ?: "$installedLabel runtime unavailable" }
            val tuning = SpeechTuningStore.current(context, model.profile.id)
            // A local CT2 worker can verify and open its own weights while ASR initializes.
            // Keep other providers and large generative translators on the serial startup path.
            if (activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR &&
                config.textTranslationProviderId in setOf("", "local") && config.localTranslationModelId.startsWith("ct2-")) {
                withContext(Dispatchers.Main.immediate) { prepareLocalTranslation() }
            }
            val session = runtime.open(
                model.root,
                com.sal7one.common_jni.speech.SpeechOptions(
                    sourceLanguage = spokenLanguage,
                    maxUtteranceMs = tuning.maxUtteranceMs,
                    silenceMs = tuning.silenceMs,
                    parakeetDrafts = SpeechDeliveryPolicy.output(model.profile, tuning) == SpeechDeliveryOutput.PREVIEWS,
                    acceleration = acceleration,
                    gpuCacheDirectory = java.io.File(context.cacheDir, "speech-opencl"),
                ),
                onStage = { stage -> CaptionDiagnostics.record(context, "$installedLabel: $stage") },
            )
            CaptionDiagnostics.record(context, "$installedLabel: ${session.executionInfo}")
            val processor = try {
                check(session.profile == model.profile) { "Speech package profile changed during load" }
                com.sal7one.common_jni.speech.LiveSpeechProcessor(
                    session,
                    maxQueuedSamples = speechQueueBudgetSamples(session.profile.capabilities.streaming, tuning.maxUtteranceMs),
                )
            } catch (e: Throwable) { session.close(); throw e }
            _state.update { it.copy(
                modelName = installedLabel,
                supportsSpeakerLabels = model.profile == com.sal7one.common_jni.speech.SpeechProfile.COHERE_NEMOTRON_SPEAKERS,
                engineLabel = installedLabel + when (acceleration.id) { "vulkan" -> " · Vulkan"; "opencl" -> " · OpenCL"; else -> "" },
                availableModels = modelOptions,
            ) }
            return@withContext LoadedCaptionEngine(speech = processor)
        }
        // ── NETWORK PATH (BYOK) ──────────────────────────────────────────
        // Cloud whisper with the user's own key — play distribution only.
        // In the FOSS build ByokPolicy.FEATURE_BYOK is false and we fall
        // through to the on-device engines (see byok/ByokPolicy.kt for the
        // offline-first contract).
        if (config.effectiveEngine == CaptionEngineChoice.CLOUD) {
            if (!ByokPolicy.cloudEngineAvailable()) {
                throw IllegalStateException(
                    "Cloud engine needs the play distribution and an API key — " +
                        "paste it on the Live captions screen under " +
                        "'Cloud engine · your API key'. Or pick Whisper/Vosk.",
                )
            }
            val cloudStore = com.sal7one.transiber.byok.CloudConfigStore
            val sttMode = cloudMode
            if (sttMode != com.sal7one.transiber.byok.CloudConfigStore.SttMode.BATCH) {
                // TRUE STREAMING: WebSocket interim results per provider.
                val client: com.sal7one.transiber.byok.StreamingSttClient = when (sttMode) {
                    com.sal7one.transiber.byok.CloudConfigStore.SttMode.STREAMING_SONIOX ->
                        com.sal7one.transiber.byok.SonioxStreamingClient(
                            ApiKeyStore.getSonioxKey(context).ifBlank { error("Soniox API key missing — add it in cloud settings") },
                            spokenLanguage, config.target.languageTag.takeIf { activeRoute == CaptionTranslationRoute.LIVE_TARGET })
                    com.sal7one.transiber.byok.CloudConfigStore.SttMode.STREAMING_ELEVENLABS ->
                        com.sal7one.transiber.byok.ElevenLabsStreamingClient(
                            ApiKeyStore.getElevenLabsKey(context).ifBlank { error("ElevenLabs API key missing — add it in cloud settings") },
                            spokenLanguage, cloudStore.scribeModel(context))
                    com.sal7one.transiber.byok.CloudConfigStore.SttMode.STREAMING_DEEPGRAM ->
                        com.sal7one.transiber.byok.DeepgramStreamingClient(
                            language = if (spokenLanguage == "auto") "multi" else spokenLanguage,
                            apiKey = ApiKeyStore.getDeepgramKey(context).ifBlank {
                                throw IllegalStateException(
                                    "Deepgram API key missing — add it in the cloud settings",
                                )
                            },
                        )
                    com.sal7one.transiber.byok.CloudConfigStore.SttMode.STREAMING_OPENAI ->
                        if (activeRoute == CaptionTranslationRoute.LIVE_TARGET) {
                            // Native live translation: ANY source language →
                            // target, from OpenAI's realtime translation
                            // session (live-verified 2026-08-24 — English
                            // audio streamed as Arabic deltas). The STT
                            // output IS the target language, so the Marian
                            // second stage stays off.
                            engineTranslatesToTarget = true
                            com.sal7one.transiber.byok.OpenAiTranslateClient(
                                apiKey = ApiKeyStore.speechKey(context, SpeechEndpoint.openAi).ifBlank {
                                    throw IllegalStateException(
                                        "OpenAI API key missing — add it in the cloud settings",
                                    )
                                },
                                targetLanguage = config.target.languageTag,
                            )
                        } else {
                            com.sal7one.transiber.byok.OpenAiRealtimeClient(
                                sourceLanguage = spokenLanguage,
                                apiKey = ApiKeyStore.speechKey(context, SpeechEndpoint.openAi).ifBlank {
                                    throw IllegalStateException(
                                        "OpenAI API key missing — add it in the cloud settings",
                                    )
                                },
                            )
                        }
                    com.sal7one.transiber.byok.CloudConfigStore.SttMode.STREAMING_ASSEMBLYAI ->
                        com.sal7one.transiber.byok.AssemblyAiStreamingClient(
                            apiKey = ApiKeyStore.getAssemblyAiKey(context).ifBlank {
                                throw IllegalStateException(
                                    "AssemblyAI API key missing — add it in the cloud settings",
                                )
                            },
                        )
                    else -> throw IllegalStateException("Unsupported streaming mode $sttMode")
                }
                val providerLabel = if (engineTranslatesToTarget) {
                    "Streaming · OpenAI Translate"
                } else {
                    sttMode.label
                }
                val streaming = com.sal7one.transiber.byok.StreamingCloudEngine(
                    client = client,
                    providerLabel = providerLabel,
                )
                streaming.initialize("", SttConfig.forStreaming()).getOrThrow()
                _state.value = _state.value.copy(
                    modelName = "stream:" + providerLabel,
                    engineLabel = providerLabel,
                    availableModels = emptyList(),
                )
                return@withContext LoadedCaptionEngine(legacy = streaming)
            }

            val batch = cloudStore.batchSpeech(context)
            require(batch.model.isNotBlank()) { "Choose a speech model." }
            if (activeRoute.sttToEnglish) batch.requireAudioTranslation()
            val key = ApiKeyStore.speechKey(context, batch.endpoint)
            check(!com.sal7one.transiber.byok.cloudSpeechKeyRequired(sttMode, batch.endpoint.provider) || key.isNotBlank()) {
                "Save an API key for this speech server in Cloud speech settings."
            }
            val remote = RemoteWhisperEngine(
                apiKey = key,
                baseUrl = batch.endpoint.root,
                model = batch.model,
            )
            remote.initialize(
                "",
                SttConfig.forStreaming().copy(
                    language = if (spokenLanguage.isNotBlank() &&
                        spokenLanguage != "auto"
                    ) {
                        LanguageConfig.Specific(spokenLanguage)
                    } else {
                        LanguageConfig.Auto
                    },
                    translateToEnglish = activeRoute.sttToEnglish,
                ),
            ).getOrThrow()
            _state.value = _state.value.copy(
                modelName = "cloud:" + remote.activeModelId,
                engineLabel = "Cloud speech · batch",
                availableModels = emptyList(),
            )
            return@withContext LoadedCaptionEngine(legacy = remote)
        }

        val registry = ModelRegistry.getInstance(context)
        val engineType = when (config.effectiveEngine) {
            CaptionEngineChoice.VOSK -> ModelEngineType.VOSK
            else -> ModelEngineType.WHISPER
        }
        val candidates = registry.getModelsForEngine(engineType)
        val model = selectCaptionSpeechModel(candidates, config.modelId)
            ?: throw IllegalStateException(
                if (config.modelId.isBlank()) "No ${engineType.displayName} model imported. Import one from the model catalogue first."
                else "Selected ${engineType.displayName} model is missing: ${config.modelId}. Import or select it in Models.",
            )

        val provider = registry.getProvider(model.id)
            ?: throw IllegalStateException("Model provider missing for ${model.id}")
        if (provider is VoskAssetModelProvider && !provider.prepareModel()) {
            throw IllegalStateException("Failed to prepare Vosk model ${model.id}")
        }
        val path = provider.getModelPath()
        val digest = provider.getModelDigest()
            ?: throw IllegalStateException("Model provider published no digest for ${model.id}")

        val isWhisper = engineType == ModelEngineType.WHISPER
        val sttConfig = SttConfig.forStreaming().copy(
            // Matrix-driven default (docs/benchmarks.md → "Matrix-driven defaults",
            // benchmarks/matrix-whisper.md): the leading live-caption model is
            // ggml-base-q5_1 (under-budget fallback ggml-tiny-q8_0), run at 8 threads.
            // Whisper's encoder scales across all 8 cores of the S22; the streaming
            // worker decouples inference from the audio path, so the extra threads make
            // partials faster without blocking captures (tuning log: push_max −81 % for
            // only ~17 % batch throughput).
            numThreads = if (isWhisper) 8 else 2,
            streamingChunkDurationMs = if (isWhisper) 200 else 50,
            // Pinned stream language skips detection (faster + more accurate;
            // auto detection is unreliable on short windows, whisper.cpp #445).
            language = if (spokenLanguage.isNotBlank() &&
                spokenLanguage != "auto"
            ) {
                LanguageConfig.Specific(spokenLanguage)
            } else {
                LanguageConfig.Auto
            },
            modelSha256 = digest.hex,
            // Arabic's local Marian model accepts English: Whisper supplies
            // the English pivot even when the source is Russian or Chinese.
            translateToEnglish = activeRoute.sttToEnglish,
            whisperAcceleration = if (isWhisper && SpeechAccelerationStore.current(context, CaptionEngineChoice.WHISPER) == "vulkan")
                com.sal7one.common_jni.engine.whisper.WhisperAcceleration.VULKAN
            else com.sal7one.common_jni.engine.whisper.WhisperAcceleration.CPU,
        )

        val created: SttEngine = if (isWhisper) WhisperEngine() else VoskEngine()
        val initialization = created.initialize(path, sttConfig)
        if (initialization.isFailure) {
            created.release()
            initialization.getOrThrow()
        }
        val executionInfo = (created as? WhisperEngine)?.runtimeDescription ?: created.engineType.displayName
        CaptionDiagnostics.record(context, "${model.name}: $executionInfo")
        _state.value = _state.value.copy(
            modelName = model.name,
            engineLabel = created.engineType.displayName + if (isWhisper && sttConfig.whisperAcceleration.id == "vulkan") " · Vulkan" else "",
            availableModels = candidates.map { ModelOption(it.id, it.name) },
        )
        LoadedCaptionEngine(legacy = created)
    }

    /**
     * Single ordered consumer: pulls staged buffers from the channel in the
     * exact order the capture thread produced them.
     */
    private fun startAudioConsumer() {
        audioJob?.cancel()
        val queue = audioQueue
        val activeEngine = engine ?: return
        val input = SttPcmInput(activeEngine, SAMPLE_RATE)
        val generation = sessionGeneration
        audioJob = scope.launch(audioDispatcher) {
            try {
                queue.consume { samples ->
                    if (generation != sessionGeneration || currentConfig.paused)
                        throw CancellationException("Caption audio generation ended")
                    val pushed = input.push(samples)
                    if (pushed.isFailure && activeEngine is com.sal7one.transiber.byok.StreamingCloudEngine) {
                        // Stop admission without racing the poller to publish a terminal error.
                        // A failed queue would let the next mic frame tear down pending finals.
                        activeEngine.failInput(checkNotNull(pushed.exceptionOrNull()))
                        throw CancellationException("Streaming audio admission stopped")
                    }
                    pushed.getOrThrow()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == sessionGeneration) reportError("Audio engine: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun recognizedLanguage(detected: String?) =
        knownCaptionHistoryLanguage(captionTranslationSource(resolvedSpokenLanguage, detected)?.let(SpeechLanguage::normalize))

    private fun State.prefixesFor(text: String, language: String?): List<Pair<String, String>> {
        if (translatedPrefixes.isEmpty() || partialLanguage != language ||
            partialRole != CaptionTextRole.SOURCE) return emptyList()
        return translatedPrefixes.filter { (prefix, _) -> CaptionDraftTranslation.compatible(prefix, text) }
    }

    /** Publish the source and its compatible translated prefix in a single frame. */
    private fun publishLocalDraft(text: String, detected: String?, metrics: String?, headroom: Boolean) {
        val live = currentConfig
        val shown = if (live.showPartial && !live.paused) text else ""
        val role = primaryTextRole()
        val language = if (shown.isNotBlank() && role == CaptionTextRole.SOURCE) recognizedLanguage(detected) else null
        // Only a missing language tag can use SMaLL-100 without a source.
        // A mixed-language result must drop any pending or visible guess.
        val mixed = language == null && detected == "mul"
        _state.update { state ->
            if (!mixed && state.partial == shown && state.partialRole == role && state.partialLanguage == language &&
                (metrics == null || metrics == state.localSpeechMetrics)) state
            else {
                val prefixes = if (mixed) emptyList() else state.prefixesFor(shown, language)
                state.copy(partial = shown, partialRole = role, partialLanguage = language,
                    partialTranslation = prefixes.firstOrNull()?.second,
                    translatedPrefixes = prefixes, localSpeechMetrics = metrics ?: state.localSpeechMetrics)
            }
        }
        if (live.mode == CaptionMode.TRANSLATE) {
            draftTranslation.update(shown, language, live, localTranslationBridge, headroom && !mixed)
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        finishVosk = false
        lastPartial = ""
        displayedPartial = ""
        lastPartialAtMs = System.currentTimeMillis()
        emptySinceMs = null
        partialSinceMs = null
        resetOpportunistic()
        pollJob = scope.launch {
            var localRevision = -1L
            var lastMetricsNanos: Long? = null
            var checkHeadroom = false
            var reportedDecodeFailures = 0L
            while (isActive) {
                val config = currentConfig
                val speech = localSpeech
                // Model events wake immediately. Catch-up alone doesn't signal a new transcript,
                // so recheck a draft briefly after a queue spike instead of waiting for metrics.
                val local = if (speech != null) {
                    withTimeoutOrNull(if (checkHeadroom) 80L else 500L) { speech.awaitChange(localRevision) }
                    // Drain outside the timeout: cancellation must never discard a delivered final.
                    speech.snapshot()
                } else {
                    // Wake on network data. A periodic refresh also covers a cancelled wait during reset.
                    // Drain outside the timeout so it can never cancel delivery of a final.
                    when (val remote = engine) {
                        is com.sal7one.transiber.byok.StreamingCloudEngine -> withTimeoutOrNull(1_000L) { remote.awaitChange() }
                        is RemoteWhisperEngine -> withTimeoutOrNull(1_000L) { remote.awaitChange() }
                        is VoskEngine -> delay(VoskEngine.CAPTION_POLL_MS)
                        else -> delay(100L)
                    }
                    null
                }
                if (local != null) {
                    val changed = localRevision != local.revision
                    localRevision = local.revision
                    // Earlier completed utterances survive a later terminal engine failure.
                    local.finals.forEach { promoteFinal(it.text, it.sourceLanguage, it.speaker, it.audioEndSamples) }
                    // No more fragments can join after EOF. Give the last confirmed phrase
                    // to a finals-only translator before the shorter Stop drain expires.
                    if (local.state == com.sal7one.common_jni.speech.SpeechProcessorState.Finished) {
                        sentenceContext?.finish()
                    }
                    val failure = local.state as? com.sal7one.common_jni.speech.SpeechProcessorState.Failed
                    if (failure != null) {
                        reportError(failure.error.message ?: failure.error.toString())
                        break
                    }
                    val text = local.partial?.text.orEmpty()
                    if (changed && text.isNotBlank()) lastActivityMs = System.currentTimeMillis()
                    if (local.decodeFailures > reportedDecodeFailures) {
                        reportedDecodeFailures = local.decodeFailures
                        Log.w(TAG, "Local speech decode failed ${local.decodeFailures} time(s); stream continues: " +
                            (local.lastDecodeError ?: "unknown error"))
                    }
                    val nowNanos = System.nanoTime()
                    val refresh = lastMetricsNanos?.let { nowNanos - it >= 500_000_000L } ?: true
                    val metrics = if (refresh) {
                        lastMetricsNanos = nowNanos
                        String.format(java.util.Locale.ROOT, "Audio queue %.1fs · compute/audio %s",
                            local.pendingSamples / 16000.0,
                            local.realTimeFactor?.let { String.format(java.util.Locale.ROOT, "%.2f×", it) } ?: "measuring…").let { base ->
                            val dropped = local.droppedSamples / 16000.0
                            when {
                                local.decodeFailures > 0 -> base + String.format(java.util.Locale.ROOT, " · dropped %.1fs · decode errors %d", dropped, local.decodeFailures)
                                dropped >= 0.05 -> base + String.format(java.util.Locale.ROOT, " · dropped %.1fs", dropped)
                                else -> base
                            }
                        }
                    } else null
                    val fastEnough = (local.realTimeFactor ?: 0.0) < 0.7
                    val waitingForHeadroom = local.pendingSamples > 3_200 || !fastEnough
                    val waitingForTranslator = activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR && localTranslationBridge == null
                    val wantsDraft = text.isNotBlank() && config.showPartial && !config.paused &&
                        config.mode == CaptionMode.TRANSLATE &&
                        CaptionDraftTranslation.supportsSpeculativeDrafts(config) &&
                        _state.value.partialTranslation == null
                    checkHeadroom = wantsDraft && (waitingForHeadroom || waitingForTranslator)
                    publishLocalDraft(text, local.partial?.sourceLanguage, metrics,
                        headroom = fastEnough && local.pendingSamples <= 3_200)
                    continue
                }
                val current = engine ?: break
                if (current is VoskEngine) {
                    // Drain actual recognizer endpoints, including consecutive identical sentences.
                    // An interim hypothesis is never a final, even if it sits unchanged.
                    val ending = finishVosk
                    val vosk = try { current.takeCaptionSnapshot(finish = ending) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { reportError("Transcription: ${e.message}"); break }
                    if (!isActive) break
                    vosk.finals.forEach { promoteFinal(it) }
                    val shown = if (currentConfig.showPartial && !currentConfig.paused) vosk.partial else ""
                    if (shown.isNotBlank() && shown != _state.value.partial) lastActivityMs = System.currentTimeMillis()
                    _state.update { it.copy(partial = shown, partialTranslation = null, partialRole = primaryTextRole()) }
                    if (ending) break
                    continue
                }
                val streaming = current as? com.sal7one.transiber.byok.StreamingCloudEngine
                val snapshot = streaming?.takeSnapshot()
                val partial = try { snapshot?.partial ?: current.getPartialTranscript()?.text?.trim().orEmpty() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { reportError("Transcription: ${e.message}"); break }
                val now = System.currentTimeMillis()
                if (partial.isNotEmpty()) lastActivityMs = now

                // Cloud/BYOK transient failures surface in the overlay so the
                // user knows why lines stopped (quota, network, bad key).
                (current as? RemoteWhisperEngine)?.takeLastErrorForUi()?.let { cloudError ->
                    Log.w(TAG, "Cloud STT failed; details available in UI")
                    _state.update { it.copy(translationNotice = cloudError) }
                }
                (current as? RemoteWhisperEngine)?.takeLastNoticeForUi()?.let { cloudNotice ->
                    Log.i(TAG, "Cloud STT notice available in UI")
                    _state.update { it.copy(translationNotice = cloudNotice) }
                }
                snapshot?.deliver(::updateCloudCaption, { promoteFinal(it) }) { cloudError ->
                    Log.w(TAG, "Streaming STT failed; details available in UI")
                    reportError(cloudError)
                }
                if (_state.value.status == Status.ERROR) break
                (current as? RemoteWhisperEngine)?.takeFinals()?.forEach { final -> promoteFinal(final) }

                if (streaming != null || current is RemoteWhisperEngine) {
                    // Streaming interims are DISPLAY-ONLY: history comes
                    // exclusively from takeFinals above. Routing them through
                    // the whisper promotion machinery produced BOTH reported
                    // artifacts — the stable-display lock held OLD text when
                    // a fresh utterance's interim was shorter than the last
                    // line, and promote+strip cycles tore single words off
                    // into history (word-by-word display). Providers emit
                    // the accumulated utterance (or replace it in place), so
                    // the raw interim is already safe to render as-is.
                    val live = currentConfig
                    _state.update { current ->
                        current.copy(
                            partial = if (live.showPartial && !live.paused) partial else "",
                            partialTranslation = snapshot?.translation?.takeIf { it.isNotBlank() && live.showPartial && !live.paused },
                            partialRole = primaryTextRole(),
                        )
                    }
                    continue
                }

                if (partial.isNotEmpty() && partial != lastPartial) {
                    Log.i(
                        TAG,
                        "Partial (${partial.length} chars, +${now - lastPartialAtMs}ms)",
                    )
                }

                // The first empty observation after text is the voice-end
                // signal for Whisper; freeze its timestamp for the grace clock.
                if (partial.isEmpty()) {
                    if (lastPartial.isNotEmpty() && emptySinceMs == null) emptySinceMs = now
                } else {
                    emptySinceMs = null
                    if (partial != lastPartial) partialSinceMs = now
                }

                when (
                    val decision = decidePromotion(
                        partial = partial,
                        lastPartial = lastPartial,
                        lastPartialAtMs = lastPartialAtMs,
                        emptySinceMs = emptySinceMs,
                        now = now,
                        trustVoiceEnd = config.effectiveEngine == CaptionEngineChoice.WHISPER,
                    )
                ) {
                    is PromotionDecision.Promote -> promotePartial()

                    is PromotionDecision.PromoteAndTrack -> {
                        // ATOMIC promote + track: the old flow promoted
                        // (clearing the partial) and published the new
                        // partial as two state updates, blanking the live
                        // line for a frame — the visible 'whole text
                        // flickers and comes back' during speech.
                        lastPartial = decision.promote
                        lastPartialAtMs = now
                        partialSinceMs = now
                        promoteAndTrackAtomic(decision.track, config)
                        lastPartial = decision.track
                        maybeTranslateStablePartial(decision.track, config, now)
                    }

                    is PromotionDecision.Track -> {
                        lastPartial = decision.text
                        lastPartialAtMs = now
                        publishPartial(decision.text, config)
                        maybeTranslateStablePartial(decision.text, config, now)
                    }

                    is PromotionDecision.TrackStable -> {
                        // In-window rewrite: update the tracked hypothesis,
                        // publish NOTHING (the stable-display lock holds the
                        // shown line until a strict extension arrives).
                        lastPartial = decision.text
                        lastPartialAtMs = now
                        partialSinceMs = now
                    }

                    PromotionDecision.Hold -> Unit
                }
            }
        }
    }

    private fun recordHistoryText(id: Long, text: String, created: Long, detected: String? = null) {
        historyRecorder?.observe(captionHistoryText(id, text, created, activeRoute, engineTranslatesToTarget,
            currentConfig.target.languageTag, detected ?: resolvedSpokenLanguage,
            _state.value.modelName ?: _state.value.engineLabel, currentConfig.source.name))
    }

    /** A final already in the target language needs neither queue space nor a second history entry. */
    private fun deliverFinal(config: CaptionOverlayConfig, lineId: Long, text: String, detected: String? = null) {
        if (activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR &&
            primaryTextRole() == CaptionTextRole.SOURCE && recognizedLanguage(detected) != config.target.languageTag) {
            enqueueLocalTranslation(lineId, text, detected)
        } else if (!needsSecondStage(config)) {
            speakLine(config, text, detected)
        }
    }

    private fun promotePartial() {
        val confirmed = lastPartial
        lastPartial = ""
        displayedPartial = ""  // promotion boundary: fresh utterance window
        emptySinceMs = null
        partialSinceMs = null
        if (confirmed.isEmpty()) return
        // The whisper tail-window partial can re-emit the just-promoted line
        // verbatim (publishPartial's live-feedback fallback shows it); promote
        // must never turn that echo into a duplicate history line.
        val lastLine = _state.value.history.lastOrNull()?.original
        if (confirmed == lastLine) {
            Log.i(TAG, "Promotion skipped: echo of the last history line")
            return
        }
        Log.i(TAG, "Caption committed (${confirmed.length} chars)")
        val config = currentConfig

        val lineId = nextLineId.getAndIncrement()
        val promotedAtMs = System.currentTimeMillis()
        val role = primaryTextRole()
        val language = if (role == CaptionTextRole.SOURCE) recognizedLanguage(null) else null

        _state.update { current ->
            current.copy(
                history = (current.history + CaptionLine(original = confirmed, id = lineId, primaryRole = role,
                    sourceLanguage = language))
                    .takeLast(MAX_HISTORY),
                partial = "",
                partialTranslation = null,
                partialLanguage = null,
                partialRole = CaptionTextRole.SOURCE,
            )
        }

        recordHistoryText(lineId, confirmed, promotedAtMs)

        deliverFinal(config, lineId, confirmed)

        // Second-stage translation for non-English targets.
        if (needsSecondStage(config)) {
            // Reuse an already-completed opportunistic translation of the same
            // text so the native model is not run twice for one utterance.
            val cached = if (confirmed == opportunisticText) opportunisticTranslation else null
            if (cached != null) {
                opportunisticText = null
                opportunisticTranslation = null
                attachTranslation(lineId, cached, promotedAtMs)
            } else {
                val target = config.target
                translationScope.launch {
                    translateAndAttach(lineId, confirmed, target, promotedAtMs)
                }
            }
        }
    }

    /** Revise structured cloud runs in place. Only their final revision can trigger speech. */
    private fun updateCloudCaption(update: com.sal7one.transiber.byok.CloudCaptionUpdate) {
        val known = cloudCaptionIds[update.id]
        if (known != null && update.revision <= known.second) return
        val lineId = known?.first ?: nextLineId.getAndIncrement()
        cloudCaptionIds[update.id] = lineId to update.revision
        while (cloudCaptionIds.size > MAX_HISTORY) cloudCaptionIds.remove(cloudCaptionIds.keys.first())
        val language = when {
            update.translated -> null
            activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR -> recognizedLanguage(update.language)
            else -> knownCaptionHistoryLanguage(update.language ?: resolvedSpokenLanguage)
        }
        val target = if (update.translated) knownCaptionHistoryLanguage(update.language) ?: currentConfig.target.languageTag else null
        _state.update { state ->
            val old = state.history.firstOrNull { it.id == lineId }
            val base = old ?: CaptionLine(original = "", id = lineId)
            val line = if (update.translated) base.copy(translation = update.text, translationTarget = target)
                else base.copy(original = update.text, sourceLanguage = language)
            state.copy(history = if (old == null) (state.history + line).takeLast(MAX_HISTORY)
                else state.history.map { if (it.id == lineId) line else it })
        }
        historyRecorder?.observe(com.sal7one.transiber.caption.history.SavedCaption(
            lineId, System.currentTimeMillis(), original = if (update.translated) "" else update.text,
            translation = if (update.translated) update.text else "",
            sourceLanguage = language, translationLanguage = target,
            engine = _state.value.modelName ?: _state.value.engineLabel, source = currentConfig.source.name), update.complete)
        lastActivityMs = System.currentTimeMillis()
        if (update.complete) {
            // Integrated providers emit separate source and target runs. Only their target speaks.
            if (update.translated) speakLine(currentConfig, update.text, update.language)
            else if (activeRoute == CaptionTranslationRoute.ORIGINAL || activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR) {
                deliverFinal(currentConfig, lineId, update.text, update.language)
            }
        }
    }

    private fun promoteFinal(finalText: String, sourceLanguage: String? = null, speaker: Int? = null, endSamples: Long = 0) {
        val text = finalText.trim()
        if (text.isEmpty()) return
        val config = currentConfig
        val promotedAtMs = System.currentTimeMillis()
        lastActivityMs = promotedAtMs
        val sentences = sentenceContext
        val source = captionTranslationSource(resolvedSpokenLanguage, sourceLanguage)
        val contextLanguage = if (sentences != null && config.useSentenceContext && endSamples > 0 &&
            config.canUseSentenceContext(resolvedSpokenLanguage) && _state.value.status != Status.CAPTURE_SILENT) {
            sentenceLanguage(source, sourceLanguage, config.target.languageTag)
        } else null
        val joined = sentences?.continueWith(text, contextLanguage, speaker, endSamples)
        val name = if (config.inferSpeakerNames && speaker != null) speakerNames.observe(speaker, text) else null
        if (joined != null) {
            val combined = joined.combinedWith(text)
            _state.update { state -> state.copy(partial = "", partialTranslation = null, partialLanguage = null,
                translatedPrefixes = emptyList(), history = state.history.map { line ->
                if (line.id != joined.id) line else line.copy(original = combined, speakerName = name)
            }) }
            val display = if (speaker == null) combined else "[S$speaker] $combined"
            recordHistoryText(joined.id, display, promotedAtMs, source)
            draftTranslation.reset()
            return
        }
        val display = if (speaker == null) text else "[S$speaker] $text"
        val lineId = nextLineId.getAndIncrement()
        val role = primaryTextRole()
        val language = if (role == CaptionTextRole.SOURCE) recognizedLanguage(sourceLanguage) else null
        _state.update { current ->
            val preview = if (speaker == null && language != null && language != config.target.languageTag)
                current.prefixesFor(text, language).firstOrNull()?.second else null
            current.copy(
                partial = "",
                partialTranslation = null,
                partialLanguage = null,
                translatedPrefixes = emptyList(),
                history = buildList(minOf(current.history.size + 1, MAX_HISTORY)) {
                    val start = (current.history.size + 1 - MAX_HISTORY).coerceAtLeast(0)
                    for (i in start until current.history.size) add(current.history[i])
                    add(CaptionLine(original = text, id = lineId, primaryRole = role,
                        speaker = speaker, speakerName = name, previewTranslation = preview, sourceLanguage = language))
                },
            )
        }
        recordHistoryText(lineId, display, promotedAtMs,
            if (activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR) source else sourceLanguage)
        if (contextLanguage != null && sentences != null && CaptionFragment.unfinished(text, contextLanguage)) {
            sentences.preview(lineId, text, contextLanguage, speaker, endSamples, config.speakCaptions)
        } else deliverFinal(config, lineId, text, sourceLanguage)
        // Offer first so the idle translator can reuse a matching in-flight draft.
        draftTranslation.reset()
        if (needsSecondStage(config)) {
            val target = config.target
            translationScope.launch {
                translateAndAttach(lineId, text, target, promotedAtMs)
            }
        }
    }

    /**
     * Single-state promote + new-partial publish: history gains the
     * confirmed line and the live partial becomes [newPartial] in ONE
     * update, so the live line never blanks between the two (the flicker
     * users saw while text was being typed). Mirrors promotePartial's
     * echo guard and translation kick-off.
     */
    private fun promoteAndTrackAtomic(newPartial: String, config: CaptionOverlayConfig) {
        val confirmed = lastPartial
        if (confirmed.isEmpty()) {
            publishPartial(newPartial, config)
            return
        }
        val lastLine = _state.value.history.lastOrNull()?.original
        val role = primaryTextRole()
        val language = if (role == CaptionTextRole.SOURCE) recognizedLanguage(null) else null
        val effectiveHistory = if (confirmed == lastLine) {
            _state.value.history  // echo guard: no duplicate line
        } else {
            (_state.value.history + CaptionLine(
                original = confirmed,
                id = nextLineId.getAndIncrement(),
                primaryRole = role,
                sourceLanguage = language,
            )).takeLast(MAX_HISTORY)
        }
        val promoted = confirmed != lastLine
        Log.i(TAG, if (promoted) "Caption committed and tracked" else "Caption tracked (echo guarded)")
        val promotedAtMs = System.currentTimeMillis()
        // With history HIDDEN the promoted portion is invisible, so stripping
        // it from the live line would leave only a lone-word tail on screen.
        // Keep the full growing utterance instead; strip only when the faded
        // history actually shows the promoted line.
        val stripped = if (config.historyLines > 0) {
            stripPromotedPrefix(newPartial, confirmed)
        } else {
            newPartial
        }
        val echoFallback = stripped.isBlank() && newPartial.isNotBlank()
        displayedPartial = ""  // promote+track is a window boundary
        val display = stableLiveText(if (echoFallback) newPartial else stripped, displayedPartial)
        displayedPartial = display

        _state.update { current ->
            current.copy(
                history = effectiveHistory,
                partial = if (config.showPartial && !config.paused) display else "",
                partialTranslation = null,
                partialRole = role,
                partialLanguage = language,
            )
        }

        if (promoted) {
            recordHistoryText(effectiveHistory.last().id, confirmed, promotedAtMs)
            deliverFinal(config, effectiveHistory.last().id, confirmed)
            if (needsSecondStage(config)) {
                val lineId = (effectiveHistory.lastOrNull() ?: return).id
                val cached = if (confirmed == opportunisticText) opportunisticTranslation else null
                if (cached != null) {
                    opportunisticText = null
                    opportunisticTranslation = null
                    attachTranslation(lineId, cached, promotedAtMs)
                } else {
                    val target = config.target
                    translationScope.launch {
                        translateAndAttach(lineId, confirmed, target, promotedAtMs)
                    }
                }
            }
        }
    }

    private fun translateAndAttach(
        lineId: Long,
        text: String,
        target: TranslationTarget,
        promotedAtMs: Long,
    ) {
        val generation = sessionGeneration
        val result = translationLayer.translate(text, target)
        if (generation != sessionGeneration) return
        when (result) {
            is TranslationResult.Translated -> attachTranslation(lineId, result.text, promotedAtMs)

            is TranslationResult.Unavailable -> {
                Log.w(TAG, "Translation unavailable; details available in UI")
                _state.update { it.copy(translationNotice = result.reason) }
            }
        }
    }

    private fun attachTranslation(lineId: Long, translated: String, promotedAtMs: Long) {
        historyRecorder?.translation(lineId, translated, currentConfig.target.languageTag)
        if (_state.value.history.none { it.id == lineId }) return
        val elapsedMs = System.currentTimeMillis() - promotedAtMs
        Log.i(TAG, "Translation attached in ${elapsedMs} ms for line #$lineId")
        _state.update { current ->
            current.copy(
                history = attachTranslationById(current.history, lineId, translated, currentConfig.target.languageTag),
                translationNotice = null,
            )
        }
        if (currentConfig.speakCaptions) {
            speakLine(currentConfig, translated)
        }
    }

    /**
     * Voice output for finalized lines (device / on-device neural / BYOK
     * cloud — see CaptionSpeaker). The speaker is rebuilt when the choice
     * changes; CLOUD and NATIVE are availability-gated at construction.
     */
    private var speaker: CaptionSpeaker? = null
    private var speakerChoice: CaptionSpeakerChoice? = null

    private fun speakLine(config: CaptionOverlayConfig, text: String, detectedLanguage: String? = null) {
        if (!config.speakCaptions || text.isBlank()) return
        val generation = sessionGeneration
        scope.launch(Dispatchers.Main.immediate) {
            if (generation != sessionGeneration || !currentConfig.speakCaptions || currentConfig.paused || stopping) return@launch
            val choice = config.speakerChoice
            if (choice != CaptionSpeakerChoice.CLOUD && !CaptionSpeakerFactory.isAvailable(context, choice, config.speakerGender)) {
                _state.update {
                    it.copy(translationNotice = "Voice unavailable (${choice.label}) — pick another in settings")
                }
                return@launch
            }
            try {
                val current = speaker?.takeIf { speakerChoice == choice }
                    ?: CaptionSpeakerFactory.create(context, choice) {message -> _state.update {it.copy(translationNotice=message)}}.also {
                        speaker?.release()
                        speaker = it
                        speakerChoice = choice
                    }
                val languageTag = if (config.mode == CaptionMode.TRANSLATE && activeRoute !in setOf(CaptionTranslationRoute.ORIGINAL, CaptionTranslationRoute.UNSUPPORTED)) {
                    config.target.languageTag
                } else if (config.engine.profileSpecificSource) {
                    // The session resolved the spoken language against the installed model.
                    resolvedSpokenLanguage
                } else {
                    detectedLanguage?.takeUnless {it == "auto" || it.isBlank()}
                        ?: CaptionLanguages.effectiveSource(config, com.sal7one.transiber.byok.CloudConfigStore.sttMode(context), captionLanguageModel(context,config)).takeUnless {it == "auto"}
                        ?: if (choice == CaptionSpeakerChoice.CLOUD) "und" else run {_state.update {it.copy(translationNotice="Read aloud needs a recognized language. Choose a spoken language supported by this model.")};return@launch}
                }
                Log.i(TAG, "Speaking line via ${choice.label} ($languageTag)")
                current.speak(text, languageTag, config.speakerGender, config.speakerVolume)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _state.update { it.copy(translationNotice = e.message ?: e.toString()) } }
        }
    }

    /** Stop the current utterance immediately (remote "silence voice"). */
    fun silenceSpeaker() {
        speaker?.stop()
    }

    private fun releaseSpeaker() {
        speaker?.release()
        speaker = null
        speakerChoice = null
    }

    private fun publishPartial(text: String, config: CaptionOverlayConfig) {
        if (config.showPartial && !config.paused) {
            // Never re-show words that already made it into history: the
            // whisper tail-window partial re-decodes the promoted region. If
            // stripping would blank the line entirely, keep the raw partial —
            // live feedback beats a momentary repetition (the engine-level
            // dedupe already prevents most overlaps).
            val promoted = _state.value.history.lastOrNull()?.original
            val stripped = stripPromotedPrefix(text, promoted)
            val echoFallback = stripped.isBlank() && text.isNotBlank()
            if (echoFallback) displayedPartial = ""  // tail echo re-opens the window
            val candidate = if (echoFallback) text else stripped
            // STABLE-DISPLAY LOCK: the visible line may only grow within one
            // utterance window. Held candidates emit NOTHING — no flicker.
            val display = stableLiveText(candidate, displayedPartial)
            if (display == displayedPartial && display.isNotEmpty() && candidate != display) {
                return
            }
            displayedPartial = display
            _state.update { it.copy(partial = display,
                partialTranslation = if (it.partial == display) it.partialTranslation else null,
                partialRole = primaryTextRole()) }
        }
    }

    /**
     * Opportunistically translate a partial that has stabilized (unchanged for
     * [STABLE_PARTIAL_MS]) so a translation can appear before the utterance is
     * promoted. Runs on the single-thread [translationDispatcher], so it never
     * blocks the poller and never races the native engine; history is only
     * ever written by [promotePartial], which reuses a matching result.
     */
    private fun maybeTranslateStablePartial(text: String, config: CaptionOverlayConfig, now: Long) {
        if (config.mode != CaptionMode.TRANSLATE) return
        if (!needsSecondStage(config)) return
        if (!config.showPartial || config.paused) return
        val since = partialSinceMs ?: return
        if (now - since < STABLE_PARTIAL_MS) return
        if (text == opportunisticText) return
        opportunisticText = text
        opportunisticTranslation = null
        val target = config.target
        val generation = sessionGeneration
        legacyPreviewJob?.cancel()
        legacyPreviewJob = translationScope.launch {
            val result = translationLayer.translate(text, target)
            if (!isActive || generation != sessionGeneration || opportunisticText != text) return@launch
            when (result) {
                is TranslationResult.Translated -> {
                    opportunisticTranslation = result.text
                    _state.update { current ->
                        if (current.partial == text) current.copy(partialTranslation = result.text) else current
                    }
                }

                is TranslationResult.Unavailable -> {
                    Log.w(TAG, "Partial translation unavailable; details available in UI")
                }
            }
        }
    }

    private fun resetOpportunistic() {
        legacyPreviewJob?.cancel()
        legacyPreviewJob = null
        opportunisticText = null
        opportunisticTranslation = null
    }

    /**
     * Stage captured PCM for the ordered consumer. Called from the capture
     * thread; never blocks on inference. Every accepted sample stays ordered;
     * overload fails visibly rather than omitting words or accumulating lag.
     */
    fun pushAudio(pcm: ShortArray, sampleCount: Int) {
        if (sampleCount <= 0 || sampleCount > pcm.size || stopping || clearingTranscript || currentConfig.paused ||
            _state.value.status == Status.ERROR) return
        val speech = localSpeech
        if (speech != null) {
            // The native speech worker owns its own bounded, sample-counted queue.
            speech.tryAccept(pcm, sampleCount)
        } else if (engine != null) {
            val queue = audioQueue
            val generation = sessionGeneration
            if (!queue.tryAccept(pcm, sampleCount)) queue.failure?.let { failure ->
                if (generation == sessionGeneration && queue === audioQueue)
                    reportError(failure.message ?: failure.toString())
            }
        }
    }

    fun markCaptureSilent(silent: Boolean) {
        if (silent && _state.value.status == Status.RUNNING) {
            val generation = sessionGeneration
            scope.launch { if (generation == sessionGeneration) sentenceContext?.finish() }
        }
        _state.update { current ->
            when {
                silent && current.status == Status.RUNNING -> current.copy(status = Status.CAPTURE_SILENT)
                !silent && current.status == Status.CAPTURE_SILENT -> current.copy(status = Status.RUNNING)
                else -> current
            }
        }
    }

    /** Playback pauses belong to the same audio session and must never reconnect it. */
    fun onCaptureResumed() { markCaptureSilent(false) }

    fun clearTranscript() {
        if (clearingTranscript) return
        (engine as? RemoteWhisperEngine)?.cancelInput()
        draftTranslation.reset()
        firstVisibleLineId = nextLineId.get()
        sentenceContext?.finish(readAloud = false, flushUnoffered = false)
        speakerNames.clear()
        historyRecorder?.boundary()
        displayedPartial = ""
        lastPartial = ""
        emptySinceMs = null
        partialSinceMs = null
        resetOpportunistic()
        releaseSpeaker()
        _state.update { it.copy(history = emptyList(), partial = "", partialTranslation = null, partialLanguage = null,
            translatedPrefixes = emptyList(),
            partialRole = CaptionTextRole.SOURCE, translationNotice = null, localTranslationMetrics = null) }
        // Cloud reset() only clears its UI queue: old server audio can still return.
        // A new connection/request worker is the reliable boundary between videos.
        if (!currentConfig.paused && !stopping && _state.value.status != Status.ERROR &&
            (_state.value.status == Status.LOADING_MODEL || engine is com.sal7one.transiber.byok.StreamingCloudEngine || engine is RemoteWhisperEngine)) {
            start(currentConfig) { }
            return
        }
        if (stopping) {
            pollJob?.cancel()
            translationScope.cancel()
            ++translationGeneration
            localTranslationBridge?.close()
            return // Preserve the generation awaited by the service's Stop drain.
        }
        val generation = ++sessionGeneration
        translationScope.cancel()
        translationScope = CoroutineScope(SupervisorJob() + translationDispatcher)
        if (activeRoute == CaptionTranslationRoute.TEXT_TRANSLATOR) localTranslationBridge?.reset()
        // reset synchronizes with worker publication. Invalidate already queued UI work
        // after that barrier so a callback racing Clear cannot acquire the new timeline.
        translationTimeline.incrementAndGet()
        if (currentConfig.paused || stopping || _state.value.status == Status.ERROR) return
        val speech = localSpeech
        val legacy = engine
        if (speech == null && legacy == null) return
        clearingTranscript = true
        val oldPoll = pollJob.also { it?.cancel() }
        val oldAudio = audioJob.also { it?.cancel() }
        audioQueue.cancel()
        _state.update { it.copy(status = Status.LOADING_MODEL) }
        clearJob = scope.launch {
            try {
                oldPoll?.join(); oldAudio?.join()
                if (speech != null) speech.reset() else legacy?.reset()?.getOrThrow()
                if (generation != sessionGeneration) return@launch
                audioQueue = CaptionAudioQueue()
                _state.update { it.copy(status = Status.RUNNING) }
                startAudioConsumer()
                startPolling()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == sessionGeneration) reportError("Clear captions: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                if (generation == sessionGeneration) clearingTranscript = false
            }
        }
    }

    fun stop(onDrained: (() -> Unit)? = null) {
        if (stopping) return
        stopping = true
        // DRAIN, don't drop: the audio source has ended, but the provider is
        // still processing the buffered tail. Keep the poller alive so the
        // trailing words keep landing, tell the engine the capture ended
        // (OpenAI commits its buffer, Deepgram sends CloseStream), and only
        // tear down once arrivals go quiet (or the hard cap hits).
        val gen = sessionGeneration
        val engineAtStop = engine
        audioQueue.finish()
        scope.launch {
            // Deliver the already captured tail before closing the recognizer input.
            audioJob?.join()
            if (gen != sessionGeneration) return@launch
            localSpeech?.finish()
            if (engineAtStop is VoskEngine) {
                // The poller owns the only endpoint cursor, including the final tail.
                finishVosk = true
                if (withTimeoutOrNull(DRAIN_MAX_MS) { pollJob?.join(); true } == null && gen == sessionGeneration)
                    reportError("Vosk timed out while finishing the last caption")
                if (gen != sessionGeneration) return@launch
            }
            val batchAtStop = engineAtStop as? RemoteWhisperEngine
            batchAtStop?.onCaptureEnded()
            val cloudAtStop = engineAtStop as? com.sal7one.transiber.byok.StreamingCloudEngine
            cloudAtStop?.onCaptureEnded()
            val started = System.currentTimeMillis()
            while (CaptionDrainPolicy.shouldWait(System.currentTimeMillis(), started, lastActivityMs,
                localSpeech?.state?.value == com.sal7one.common_jni.speech.SpeechProcessorState.Running ||
                    cloudAtStop?.awaitingEndOfAudio == true || batchAtStop?.awaitingEndOfAudio == true,
                localTranslationBridge?.hasPendingWork == true, DRAIN_QUIET_MS, DRAIN_MAX_MS)
            ) {
                delay(400)
            }
            if (gen != sessionGeneration) return@launch  // a new session took over
            if (cloudAtStop?.awaitingEndOfAudio == true || batchAtStop?.awaitingEndOfAudio == true)
                reportError("Cloud speech timed out while finishing the last caption")
            // Only the legacy Whisper adapter uses a hypothesis as its last endpoint.
            // Streaming interims must never enter settled captions or saved history.
            if (engineAtStop is WhisperEngine && lastPartial.isNotBlank()) {
                pollJob?.cancel()
                promotePartial()
                while (gen == sessionGeneration && System.currentTimeMillis() - started < DRAIN_MAX_MS &&
                    (localTranslationBridge?.hasPendingWork == true ||
                        translationScope.coroutineContext[Job]?.children?.any { it.isActive } == true)) delay(50)
                if (gen != sessionGeneration) return@launch
            }
            stopInternal()
            _state.update { if (it.status == Status.ERROR) it else it.copy(status = Status.STOPPED) }
            onDrained?.invoke()
        }
    }

    private fun stopInternal() {
        draftTranslation.reset()
        _state.update { it.withoutPreviews(clearPartial = true) }
        resetOpportunistic()
        sentenceContext?.finish(readAloud = false, flushUnoffered = false)
        sentenceContext = null
        speakerNames.clear()
        clearJob?.cancel()
        clearingTranscript = false
        ++translationGeneration
        val oldBridge = localTranslationBridge
        localTranslationBridge = null
        oldBridge?.close()
        val pendingCleanup = translationCleanup
        translationCleanup = cleanupScope.launch { pendingCleanup?.join(); oldBridge?.awaitClosed() }
        translationScope.cancel()
        pollJob?.cancel()
        pollJob = null
        audioJob?.cancel()
        audioJob = null
        audioQueue.cancel()
        val stale = engine
        (stale as? RemoteWhisperEngine)?.cancelInput()
        val staleSpeech = localSpeech
        engine = null
        localSpeech = null
        if (stale != null || staleSpeech != null) {
            engineCleanup = cleanupScope.launch { try { stale?.release() } finally { staleSpeech?.close() } }
        }
        // Queue release behind an in-flight Marian decode and before the next
        // session's work. The cancelled translationScope cannot own cleanup.
        cleanupScope.launch(translationDispatcher) { onnxTranslator.release() }
        releaseSpeaker()
    }

    fun shutdown() {
        shutDown = true
        ++sessionGeneration
        stopInternal()
        audioQueue.cancel()
        if (externalScope == null) scope.cancel()
    }

    /** Wait after shutdown before another page loads a large model. Includes canceled initialization. */
    suspend fun awaitReleased() = withContext(NonCancellable) {
        loadMutex.withLock { }
        engineCleanup?.join()
        translationCleanup?.join()
        cleanupScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
    }

    companion object {
        private const val TAG = "CaptionEngine"
        const val SAMPLE_RATE = 16_000
        private const val MAX_HISTORY = CaptionReading.MAX_HISTORY
        // Source-stop drain: keep the session alive until caption arrivals
        // are quiet for DRAIN_QUIET_MS (or the hard cap) so trailing
        // in-flight words from the provider are never dropped.
        private const val DRAIN_QUIET_MS = 3_000L
        private const val DRAIN_MAX_MS = 15_000L
    }
}

/**
 * The caption content a session shell renders once it has something to show:
 * finalized utterances plus the live partial. Status/error/engine plumbing
 * stays on [CaptionEngineController.State].
 */
data class CaptionSessionContent(
    val history: List<CaptionLine> = emptyList(),
    val partial: String = "",
)

/**
 * The one derived shell state (utils-bible: one convention) for the live
 * caption overlay session. Pure fold of [CaptionEngineController.State],
 * mapped conservatively, precedence:
 *
 * 1. Error: non-blank error field wins over everything (Status.ERROR always
 *    sets one at engine load failure; a blank/null message on an ERROR status
 *    still must not render as content — fallback reason supplied).
 * 2. Loading while actively listening/recording — RUNNING and CAPTURE_SILENT
 *    are one live session — plus LOADING_MODEL. The "Listening…" wording is
 *    label-available-separately (engineLabel/partial on State), since
 *    ScreenState.Loading carries none.
 * 3. Empty only when idle/stopped AND no transcript content remains.
 * 4. Ready otherwise: any residual content after STOPPED (drained tail)
 *    stays viewable instead of being hidden behind Loading/Empty.
 */
fun captionScreenState(state: CaptionEngineController.State): ScreenState<CaptionSessionContent> = when {
    state.status == CaptionEngineController.Status.ERROR || !state.error.isNullOrBlank() ->
        ScreenState.Error(
            state.error?.trim()?.takeIf { it.isNotEmpty() } ?: "Caption engine failed",
        )
    state.status == CaptionEngineController.Status.LOADING_MODEL ||
        state.status == CaptionEngineController.Status.RUNNING ||
        state.status == CaptionEngineController.Status.CAPTURE_SILENT -> ScreenState.Loading
    state.history.isEmpty() && state.partial.isBlank() -> ScreenState.Empty
    else -> ScreenState.Ready(
        CaptionSessionContent(history = state.history, partial = state.partial),
    )
}
