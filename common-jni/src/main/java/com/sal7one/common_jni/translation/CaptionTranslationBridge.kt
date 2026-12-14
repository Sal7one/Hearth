package com.sal7one.common_jni.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.hearth.core.CaptionTranslations
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean

/** Monotonic stage timings for one published translation, including model preparation. */
data class TranslationTiming(val preparationMs: Long, val queueMs: Long, val inferenceMs: Long) {
    val totalMs: Long get() = preparationMs + queueMs + inferenceMs
}

/** Cancelling one translation coroutine must abort its request and leave the connection reusable. */
interface NetworkCaptionTranslator : CancellableTextTranslator

private const val NETWORK_CAPTION_BUDGET_MS = 4_000L
private const val DRAFT_ID = Long.MIN_VALUE

/**
 * Bounded second stage. Final captions take precedence over opportunistic local drafts.
 * It never blocks ASR, guesses a missing language, or publishes stale work; an auto-source
 * provider may detect the missing language itself while local routes still require an explicit source.
 */
class CaptionTranslationBridge(
    scope: CoroutineScope,
    private val target: String,
    private val open: suspend () -> CancellableTextTranslator,
    private val result: (Long, String, TranslationTiming) -> Unit,
    private val notice: (String?) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val capacity: Int = 3,
    private val maxAgeMs: Long = 20_000,
    private val progress: (String) -> Unit = {},
    reuseLocalTranslations: Boolean = false,
    workerDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AutoCloseable {
    private val recent = if (reuseLocalTranslations) CaptionTranslations() else null
    private class Request(
        var id: Long, val text: String, val source: String?, val at: Long,
        var valid: () -> Boolean,
        var onFailure: () -> Unit,
        var deliver: (Long, String, TranslationTiming) -> Unit,
        val unidentifiedDraft: Boolean = false,
        var failed: Boolean = false,
    )
    private val lock = Any()
    private var networkRequest: Job? = null
    // Keep the running line at the head until its latest revision completes. Replacing
    // an entry keeps its FIFO position even when every waiting slot is occupied.
    private val pending = linkedMapOf<Long, Request>()
    private var running: Request? = null
    private var draftWorkerIdle = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** Only final lines can prolong the end-of-audio drain. */
    val hasPendingWork: Boolean get() = synchronized(lock) { pending.isNotEmpty() && DRAFT_ID !in pending }
    private val closed = AtomicBoolean(false)
    init { require(capacity > 0) }
    /** Last published notice: consecutive identical failures must not re-notify the overlay. */
    private var lastNotice: String? = null
    @Volatile private var translator: CancellableTextTranslator? = null
    private val job = scope.launch(workerDispatcher) {
        try {
            // Prepare once, before the first final, instead of repeatedly hashing/loading
            // large weights on the critical path of each failed caption.
            progress("Preparing translator · CC continues")
            val to = TranslationLanguages.normalize(target)
            val active: CancellableTextTranslator
            val directions: Set<TranslationDirection>
            val canDraft: Boolean
            try {
                active = withContext(NonCancellable) { open() }
                translator = active
                if (closed.get() || !isActive) return@launch
                directions = active.captionDirections(to)
                canDraft = active !is NetworkCaptionTranslator && active.id.startsWith("ct2-")
                synchronized(lock) { draftWorkerIdle = canDraft }
                progress("Translator ready · waiting for a completed caption")
            } catch (e: CancellationException) { throw e }
            catch (e: LinkageError) { if (!closed.get()) notify(e.toString()); return@launch }
            catch (e: Exception) { if (!closed.get()) notify(e.message ?: e.toString()); return@launch }
            val preparedAt = clock()
            val network = active is NetworkCaptionTranslator
            val budgetMs = if (network) minOf(maxAgeMs, NETWORK_CAPTION_BUDGET_MS) else maxAgeMs
            while (isActive && !closed.get()) {
                val request = synchronized(lock) {
                    pending.values.firstOrNull()?.also {
                        running = it
                        // A reset drops the timeline while the native call can still be busy.
                        draftWorkerIdle = false
                    }
                }
                if (request == null) {
                    wake.receive()
                    continue
                }
                val startedAsDraft = request.id == DRAFT_ID
                try {
                    if (!isCurrent(request)) continue
                    // Only a local model gets a separate startup allowance.
                    val since = if (network) request.at else maxOf(request.at, preparedAt)
                    check(clock() - since < budgetMs) { "Translation queue is behind. This line stays CC only." }
                    // The recognizer can emit the source tag near the end of the sentence.
                    // Never promote guesses, cache them as confirmed or bypass final validation.
                    if (request.unidentifiedDraft) {
                        check(!network && active is Ct2TranslationSession && request.id == DRAFT_ID)
                        val startedAt = clock()
                        val text = active.translateUnidentifiedDraft(request.text, to)
                        if (isActive && text.isNotBlank()) publish(request) {
                            pending.remove(DRAFT_ID)
                            running = null
                            request.deliver(DRAFT_ID, text, TranslationTiming(
                                (preparedAt - request.at).coerceAtLeast(0),
                                (startedAt - maxOf(request.at, preparedAt)).coerceAtLeast(0),
                                (clock() - startedAt).coerceAtLeast(0)))
                        }
                        continue
                    }
                    val source = TranslationSourceEvidence.resolve(request.source, request.text, to, directions)
                    check(source != null || active.supportsAutoSource) {
                        "Source language is unknown or mixed. Choose the spoken language to enable local translation; CC continues"
                    }
                    if (source == to) {
                        // Explicit same-language pass-through: remove under lock so cleanup
                        // never treats this line as a failed inference.
                        publish(request) {
                            pending.remove(request.id)
                            running = null
                            if (request.id != DRAFT_ID) {
                                notify(null)
                                progress("Translator ready · waiting for a completed caption")
                            }
                        }
                        continue
                    }
                    if (closed.get() || !isActive) break
                    val direction = source?.let {
                        TranslationDirection(it, to).also { direction ->
                            check(direction in directions) { "${active.id} does not support $it → $to; CC continues" }
                        }
                    }
                    if (!isCurrent(request)) continue
                    if (active.id.startsWith("ct2-jisr-")) {
                        check(!TranslationSourceEvidence.outsideJisrScripts(request.text)) {
                            "Jisr supports English and Arabic. This line uses another script. See original captions."
                        }
                    }
                    val startedAt = clock()
                    // An auto-source provider has no source code to key a cache on; only local routes use it.
                    val cached = synchronized(lock) {
                        if (isCurrent(request) && source != null) recent?.lookup(request.text, source) else null
                    }
                    if (!isCurrent(request)) continue
                    if (cached == null) publishStatus(request) { progress("Translating ${source ?: "auto"} → $to · CC continues") }
                    val text = cached ?: if (network) {
                        translateNetwork(active, request, direction, budgetMs - (clock() - since))
                    } else if (direction == null) active.translateAuto(request.text, to)
                        else active.translate(request.text, direction)
                    check(text.isNotBlank()) { "${active.id} returned empty translation" }
                    check(clock() - since < budgetMs) { "Translation arrived too late. This line stays CC only." }
                    if (isActive) publish(request) {
                        val stages = TranslationTiming(
                            preparationMs = (preparedAt - request.at).coerceAtLeast(0),
                            queueMs = (startedAt - maxOf(request.at, preparedAt)).coerceAtLeast(0),
                            inferenceMs = (clock() - startedAt).coerceAtLeast(0),
                        )
                        // A confirmed line may exactly match the draft already on screen.
                        // This bounded cache belongs to one local model, target and timeline.
                        if (!network && cached == null && source != null) recent?.remember(request.text, source, text)
                        pending.remove(request.id)
                        running = null
                        request.deliver(request.id, text, stages)
                        if (request.id != DRAFT_ID) notify(null)
                    }
                } catch (e: CancellationException) {
                    if (!network) throw e
                    ensureActive()
                    handleFailure(request, startedAsDraft, "${active.id} translation cancelled. This line stays CC only.")
                }
                catch (e: LinkageError) { handleFailure(request, startedAsDraft, e.toString()) }
                catch (e: Exception) { handleFailure(request, startedAsDraft, e.message ?: e.toString()) }
                finally {
                    // Keep the completed line's stage timing visible; only a
                    // failed request needs its transient progress cleared.
                    synchronized(lock) {
                        running = null
                        draftWorkerIdle = canDraft
                        if (pending[request.id] === request) {
                            pending.remove(request.id)
                            if (isActive && request.id != DRAFT_ID && request.valid()) {
                                progress("Translator ready")
                                request.onFailure()
                            }
                        }
                    }
                }
            }
        } finally {
            val abandoned = synchronized(lock) {
                closed.set(true)
                val requests = pending.values.toList()
                pending.clear()
                running = null
                recent?.clear()
                wake.cancel()
                requests
            }
            try {
                if (isActive) abandoned.forEach { if (it.valid()) it.onFailure() }
            } finally {
                withContext(NonCancellable) { translator?.close(); translator = null }
            }
        }
    }
    private suspend fun translateNetwork(
        active: CancellableTextTranslator, request: Request, direction: TranslationDirection?, remainingMs: Long,
    ): String = withTimeoutOrNull(remainingMs) {
        // The timeout owns a child job. Register it before starting HTTP so reset cannot miss it.
        synchronized(lock) {
            if (!isCurrent(request)) return@withTimeoutOrNull null
            networkRequest = coroutineContext.job
        }
        try {
            ensureActive()
            if (direction == null) active.translateAuto(request.text, target) else active.translate(request.text, direction)
        } finally {
            synchronized(lock) { networkRequest = null }
        }
    } ?: error("${active.id} translation timed out. This line stays CC only.")

    /**
     * Display-only speculative translation. Never queue behind a line, send drafts
     * over the network, or prolong the caption drain. valid is read across threads.
     */
    fun offerDraft(
        text: String, source: String?, valid: () -> Boolean,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean = queueDraft(text, source, false, valid, deliver)

    fun offerUnidentifiedDraft(
        text: String, valid: () -> Boolean,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean = queueDraft(text, null, true, valid, deliver)

    private fun queueDraft(
        text: String, source: String?, unidentified: Boolean, valid: () -> Boolean,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean = synchronized(lock) {
        if (!draftWorkerIdle || closed.get() || pending.isNotEmpty() ||
            text.isBlank() || text.length > 320 || !valid()) return false
        val model = translator
        if (unidentified && (text.length > 240 || model !is Ct2TranslationSession || model.id != "ct2-small100-int8")) return false
        pending[DRAFT_ID] = Request(DRAFT_ID, text, source, clock(), valid, {}, deliver, unidentified)
        wake.trySend(Unit)
        true
    }

    fun offer(id: Long, text: String, source: String?): Boolean = offer(id, text, source, { true }, {}, result)

    fun offer(id: Long, text: String, source: String?, onFailure: () -> Unit): Boolean =
        offer(id, text, source, { true }, onFailure, result)

    // A superseded fragment must not consume a queued decode or overwrite the completed sentence.
    fun offer(
        id: Long, text: String, source: String?,
        valid: () -> Boolean,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean = offer(id, text, source, valid, {}, deliver)

    /**
     * One slot per caption line, including its tentative sentence revisions. An accepted
     * revision supersedes earlier results and errors. Rejected offers leave the old
     * request intact. onFailure is for accepted, still-current work with no translation.
     */
    fun offer(
        id: Long, text: String, source: String?,
        valid: () -> Boolean,
        onFailure: () -> Unit,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean {
        val obsolete = synchronized(lock) {
            if (closed.get() || id == DRAFT_ID || text.isBlank()) return false
            if (text.length > 2000) { notify("Caption exceeds 2000 characters; this line stays CC only"); return false }
            // A draft can only be admitted into an idle bridge. Drop it for any
            // final, or promote its running decode when the exact text is confirmed.
            val previous = pending.remove(DRAFT_ID) ?: pending[id]
            if (previous != null && !previous.failed && !previous.unidentifiedDraft && previous.text == text &&
                previous.source == source && previous.valid()) {
                // A tentative translation became final with the same input. Keep the
                // original queue time, deadline and inference, replacing only its sink.
                previous.id = id
                previous.valid = valid
                previous.onFailure = onFailure
                previous.deliver = deliver
                pending[id] = previous
                return true
            }
            if (previous == null && queueFull()) {
                pending.values.removeAll { it.id != running?.id && !it.valid() }
                if (queueFull()) {
                    notify("Translation queue is full. This line stays CC only.")
                    return false
                }
            }
            pending[id] = Request(id, text, source, clock(), valid, onFailure, deliver)
            wake.trySend(Unit)
            if (previous != null && previous === running) networkRequest else null
        }
        obsolete?.cancel()
        return true
    }

    private fun handleFailure(request: Request, startedAsDraft: Boolean, message: String) {
        synchronized(lock) {
            request.failed = true
            // If an identical final promoted this draft while the draft was failing,
            // enqueue a fresh attempt for the confirmed final rather than silently dropping it.
            if (startedAsDraft && request.id != DRAFT_ID && pending[request.id] === request && request.valid()) {
                pending[request.id] = Request(
                    request.id, request.text, request.source, request.at,
                    request.valid, request.onFailure, request.deliver,
                )
                wake.trySend(Unit)
                return
            }
            if (isCurrent(request) && request.id != DRAFT_ID) notify(message)
        }
    }

    private fun queueFull(): Boolean {
        val head = running
        return pending.size - (if (head != null && pending[head.id] === head) 1 else 0) >= capacity
    }

    /**
     * Clear the caption timeline without hashing/reloading the translator. An already-running
     * native call may finish, but its result and notices are discarded. cancel() permanently
     * retires the current native session, so it is reserved for close().
     */
    fun reset() {
        val obsolete = synchronized(lock) {
            if (closed.get()) return
            recent?.clear()
            pending.clear()
            running = null
            notify(null)
            networkRequest
        }
        obsolete?.cancel()
    }

    private fun isCurrent(request: Request) = synchronized(lock) {
        pending[request.id] === request && request.valid()
    }
    /** Publish only a changed notice: a repeated identical failure must not re-render the overlay. */
    private fun notify(message: String?) {
        synchronized(lock) {
            if (message == lastNotice) return
            lastNotice = message
            notice(message)
        }
    }
    private inline fun publish(request: Request, block: () -> Unit) = synchronized(lock) {
        if (isCurrent(request)) block()
    }
    private inline fun publishStatus(request: Request, block: () -> Unit) = publish(request) {
        if (request.id != DRAFT_ID) block()
    }

    override fun close() {
        synchronized(lock) {
            if (!closed.compareAndSet(false, true)) return
            pending.clear()
            running = null
            recent?.clear()
            wake.cancel(); job.cancel()
        }
        translator?.cancel()
    }
    suspend fun awaitClosed() { job.join() }
}
