package com.sal7one.hearth.core.live

import com.sal7one.hearth.core.CaptionSegment
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

data class ReplayState(
    val presentation: LivePresentation = LivePresentation("demo"),
    val running: Boolean = false,
    val paused: Boolean = false,
    val finished: Boolean = false,
    val suggestion: LiveUpdate.Label? = null,
    val error: String? = null,
)

/** Offline demo only. Load and decode the asset off the UI thread, then wake only at event times. */
class LiveReplay internal constructor(
    private val scope: CoroutineScope,
    private val load: () -> List<String>,
    private val io: CoroutineDispatcher,
    private val nowMs: () -> Long,
) {
    constructor(scope: CoroutineScope, load: () -> List<String>) :
        this(scope, load, Dispatchers.IO, { System.nanoTime() / 1_000_000 })

    private val mutable = MutableStateFlow(ReplayState())
    val state: StateFlow<ReplayState> = mutable.asStateFlow()
    private var player: Job? = null
    private var trace: List<TimedLiveEvent>? = null
    private var index = 0
    private var origin = 0L
    private var elapsed = 0L

    @Synchronized fun start() {
        stop()
        play()
    }

    @Synchronized fun pause() {
        if (!state.value.running) return
        player?.cancel()
        if (trace != null) elapsed = nowMs() - origin
        mutable.value = state.value.copy(running = false, paused = true)
    }

    @Synchronized fun resume() {
        if (state.value.paused) play()
    }

    @Synchronized fun stop() {
        player?.cancel()
        player = null
        trace = null
        index = 0
        elapsed = 0
        mutable.value = ReplayState()
    }

    private fun play() {
        val cached = trace
        val first = index
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val rows = cached ?: withContext(io) {
                    load().map(::parseLiveTraceLine).also {
                        require(it.firstOrNull()?.event?.update is LiveUpdate.Ready)
                    }
                }
                val start = synchronized(this@LiveReplay) {
                    ensureActive()
                    trace = rows
                    origin = nowMs() - elapsed
                    origin
                }
                for (i in first..rows.lastIndex) {
                    val (atMs, event) = rows[i]
                    delay(atMs - (nowMs() - start))
                    synchronized(this@LiveReplay) {
                        ensureActive()
                        val previous = state.value
                        val current = if (i == 0) {
                            // Local pointing action in the demo. A later word-2 response is unsolicited.
                            LivePresentation(event.session).select(LiveSelection("word-1", 1))
                        } else previous.presentation
                        require(event.session == current.session && (i == 0 || atMs >= rows[i - 1].atMs))
                        val result = current.reduce(event, atMs)
                        require(result.replayAfter == null)
                        val last = i == rows.lastIndex
                        if (last) require(result.state.closedReason != null)
                        index = i + 1
                        mutable.value = ReplayState(
                            presentation = result.state, running = !last, finished = last,
                            suggestion = result.state.label ?: previous.suggestion,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                synchronized(this@LiveReplay) {
                    ensureActive()
                    mutable.value = ReplayState(error = if (failure is IOException) "Could not read the caption demo."
                        else "The caption demo is incomplete or invalid.")
                }
            }
        }
        player = job
        mutable.value = state.value.copy(running = true, paused = false)
        job.start()
    }
}

internal data class TimedLiveEvent(val atMs: Long, val event: LiveEvent)

internal fun parseLiveTraceLine(line: String): TimedLiveEvent {
    val row = Json.parseToJsonElement(line).jsonObject
    fun field(name: String) = row.getValue(name).jsonPrimitive
    fun text(name: String) = field(name).content
    fun optional(name: String) = row[name]?.jsonPrimitive?.contentOrNull
    fun flag(name: String) = row[name]?.jsonPrimitive?.boolean ?: false
    val update = when (text("type")) {
        "ready" -> LiveUpdate.Ready(text("route"), text("source"), optional("target"),
            flag("partials"), flag("diarization"), flag("textTranslation"), flag("voice"))
        "caption" -> LiveUpdate.Caption(
            CaptionSegment(text("turn"), text("original"), optional("translation"), field("final").boolean,
                field("startMs").long, field("endMs").long, optional("speaker")?.toInt()),
            field("revision").long, field("settled").boolean,
        )
        "label" -> LiveUpdate.Label(LiveSelection(text("request"), field("selectionRevision").long),
            text("kind"), text("original"), text("translation"))
        "voice" -> LiveUpdate.Voice(text("turn"), field("revision").long, when (text("state")) {
            "playing" -> true
            "ended" -> false
            else -> error("Unknown demo voice state")
        })
        "error" -> LiveUpdate.Error(text("operation"), text("code"), text("reason"), field("recoverable").boolean, optional("turn"))
        "closed" -> LiveUpdate.Closed(text("reason"), optional("acceptedThrough")?.toInt())
        else -> error("Unknown demo event")
    }
    val atMs = field("atMs").long
    require(atMs >= 0)
    return TimedLiveEvent(atMs, LiveEvent(text("session"), field("event").long, update))
}
