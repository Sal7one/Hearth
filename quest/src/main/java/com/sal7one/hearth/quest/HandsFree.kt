package com.sal7one.hearth.quest

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.engineRegistry
import com.sal7one.hearth.core.live.LiveConversation
import com.sal7one.hearth.core.live.LivePresentation
import com.sal7one.hearth.core.live.LiveTranslationFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal data class LiveReading(
    val line: ShortCaption? = null,
    val partial: String? = null,
    val pending: Boolean = false,
    val notice: String? = null,
    val turn: String? = null,
)

/** A newly acquired face must never inherit earlier words or a late translation of them. */
internal class LiveFaceCaptions {
    private var excluded: Set<String>? = null
    var line by mutableStateOf<ShortCaption?>(null)
        private set

    fun tracking(state: FaceState, current: LivePresentation?) {
        line = null
        excluded = if (state == FaceState.FOLLOWING) current?.turns?.keys?.toSet() else null
    }

    fun discarded(current: LivePresentation) {
        // LiveConversation reuses the discarded draft's ID for the next utterance.
        excluded = excluded?.intersect(current.turns.keys)
    }

    fun update(reading: LiveReading) {
        val turn = reading.turn
        line = if (turn != null && excluded?.contains(turn) == false) reading.line else null
    }
}

private const val LINGER_MS = 7_000L

// Vosk's raw lowercase words stay on screen. Give the sentence-trained model a punctuated copy.
private val likelyQuestion = Regex(
    "^(?:(?:what|where|why|when|how|who) )?(?:can|could|would|will|did|do|does|are|is|have|has|should) (?:you|we|i|he|she|they|it|this|that) ",
)

internal fun forTranslation(text: String): String {
    if (text.isBlank() || text.last() in ".!?") return text
    val ending = if (likelyQuestion.containsMatchIn(text)) "?" else "."
    return text.replaceFirstChar { it.uppercaseChar() } + ending
}

/** Pair a translation only with its own source. Keep it readable while the next turn is arriving. */
internal fun LivePresentation.reading(now: Long): LiveReading {
    val last = turns.values.lastOrNull()
    val draft = last?.caption?.segment?.takeUnless { it.final }
    val recent = turns.values.filter {
        it.finalAtMs != null && now - (it.translatedAtMs ?: it.finalAtMs ?: 0) < LINGER_MS
    }
    val final = recent.lastOrNull()
    val translated = recent.lastOrNull { it.caption.segment.translation != null }
    val selected = if (final?.caption?.settled == false) translated ?: final else final
    val segment = selected?.caption?.segment ?: draft
    return LiveReading(
        line = segment?.let { ShortCaption(it.original, it.translation) },
        partial = draft?.original ?: final?.caption?.segment?.original?.takeIf { final != selected },
        pending = final?.caption?.settled == false,
        notice = lastError?.reason,
        turn = segment?.id,
    )
}

/** Owned by QuestDesk. All state and speech callbacks run on main, independent of Compose lifetimes. */
internal class HandsFree(
    private val scope: CoroutineScope,
    private val room: RoomControls,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    var follow by mutableStateOf(true)
    var useMeta by mutableStateOf(false)
    var provider by mutableStateOf<SpeechProvider?>(null)
    var headset by mutableStateOf(HeadsetSpeech.Vosk)
    val sourceLabel get() = provider?.name ?: if (useMeta) "Meta" else headset.title
    var useService by mutableStateOf(false)
    var active by mutableStateOf(false)
        private set
    var microphone by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var reading by mutableStateOf(LiveReading())
        private set
    private var session: Job? = null
    private var source: LiveInput? = null
    private var stream: LiveConversation? = null
    private val face = LiveFaceCaptions()
    val faceLine get() = face.line

    fun onFaceState(state: FaceState) {
        face.tracking(state, stream?.state?.value)
    }

    fun start(
        input: LiveInput, target: String, service: LabelTranslator?,
        openLocal: suspend () -> LiveModel,
    ) {
        if (active) return
        active = true
        status = when {
            service != null -> "Preparing speech…"
            input is LocalLiveInput -> "Preparing offline speech and translation…"
            else -> "Preparing offline translation…"
        }
        room.liveLayout(true)
        val task = scope.launch(start = CoroutineStart.LAZY) {
            var model: LiveModel? = null
            val owner = coroutineContext[Job]
            val onFatal = { message: String -> if (session === owner) stop(message) }
            try {
                if (input is LocalLiveInput) {
                    source = input
                    input.prepare(this, onFatal)
                    ensureActive()
                }
                if (service == null) model = openLocal()
                ensureActive()
                val engine = service ?: checkNotNull(model)
                val selection = EngineSelection(engine.descriptor.id)
                val stages = engineRegistry(allowCloud = service != null) {
                    translate(engine.descriptor, engine)
                }
                val normalize = service == null && input is LocalLiveInput && headset == HeadsetSpeech.Vosk
                val conversation = LiveConversation(this, target, clock) { text ->
                    stages.translate(if (normalize) forTranslation(text) else text, selection, "en", target)
                }
                stream = conversation
                source = input
                status = "Starting microphone…"
                input.start(conversation::partial, conversation::finish, {
                    conversation.discardPartial()
                    if (stream === conversation) face.discarded(conversation.state.value)
                },
                    { if (stream === conversation) status = it },
                    onFatal,
                    { if (stream === conversation) microphone = true })
                conversation.state.collectLatest { presentation ->
                    reading = presentation.reading(clock())
                    face.update(reading)
                    // Clear old text in silence. A later revision cancels this timer.
                    delay(LINGER_MS)
                    reading = LiveReading()
                    face.update(reading)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                onFatal((failure as? LiveTranslationFailure)?.message ?: "Live stopped. Check offline models and permissions.")
            } finally {
                model?.close()
            }
        }
        session = task
        task.start()
    }

    fun stop(message: String = "") {
        if (!active) return
        active = false
        microphone = false
        val conversation = stream
        stream = null
        val input = source
        source = null
        input?.stop()
        conversation?.stop()
        session?.cancel()
        session = null
        room.camera(false, false)
        room.liveLayout(false)
        reading = LiveReading()
        onFaceState(FaceState.OFF)
        status = message
        useService = false
        provider = null
    }
}
