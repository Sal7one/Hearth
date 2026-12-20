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

/** Bounded, final-only second stage. It never blocks ASR, guesses a missing language, or publishes stale work. */
class CaptionTranslationBridge(
    scope: CoroutineScope,
    private val target: String,
    private val open: suspend () -> CancellableTextTranslator,
    private val result: (Long, String, TranslationTiming) -> Unit,
    private val notice: (String?) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    capacity: Int = 3,
    private val maxAgeMs: Long = 20_000,
    private val progress: (String) -> Unit = {},
    reuseLocalTranslations: Boolean = false,
) : AutoCloseable {
    private val recent = if (reuseLocalTranslations) CaptionTranslations() else null
    private data class Request(
        val id: Long, val text: String, val source: String?, val at: Long, val generation: Long,
        val valid: () -> Boolean,
        val deliver: (Long, String, TranslationTiming) -> Unit,
    )
    private val lock = Any()
    private var networkRequest: Job? = null
    private var generation = 0L
    private var pending = 0
    /** Current timeline's queued and in-flight work, including requests waiting for model load. */
    val hasPendingWork: Boolean get() = synchronized(lock) { !closed.get() && pending > 0 }
    private val closed = AtomicBoolean(false)
    private val queue = Channel<Request>(capacity)
    @Volatile private var translator: CancellableTextTranslator? = null
    private val job = scope.launch(Dispatchers.IO) {
        try {
            // Prepare once, before the first final, instead of repeatedly hashing/loading
            // large weights on the critical path of each failed caption.
            progress("Preparing translator · CC continues")
            val to = TranslationLanguages.normalize(target)
            val active: CancellableTextTranslator
            val directions: Set<TranslationDirection>
            try {
                active = withContext(NonCancellable) { open() }
                translator = active
                if (closed.get() || !isActive) return@launch
                directions = active.captionDirections(to)
                progress("Translator ready · waiting for a completed caption")
            } catch (e: CancellationException) { throw e }
            catch (e: LinkageError) { if (!closed.get()) notice(e.toString()); return@launch }
            catch (e: Exception) { if (!closed.get()) notice(e.message ?: e.toString()); return@launch }
            val preparedAt = clock()
            val network = active is NetworkCaptionTranslator
            val budgetMs = if (network) minOf(maxAgeMs, NETWORK_CAPTION_BUDGET_MS) else maxAgeMs
            for (request in queue) {
                if (closed.get()) break
                var completed = false
                try {
                    if (!isCurrent(request)) continue
                    // Only a local model gets a separate startup allowance.
                    val since = if (network) request.at else maxOf(request.at, preparedAt)
                    check(clock() - since < budgetMs) { "Translation queue is behind. This line stays CC only." }
                    val source = TranslationSourceEvidence.resolve(request.source, request.text, to, directions)
                    check(source != null) {
                        "Source language is unknown or mixed. Choose the spoken language to enable local translation; CC continues"
                    }
                    if (source == to) { publish(request) { notice(null) }; continue }
                    if (closed.get() || !isActive) break
                    val direction = TranslationDirection(source, to)
                    check(direction in directions) { "${active.id} does not support $source → $to; CC continues" }
                    if (!isCurrent(request)) continue
                    if (active.id.startsWith("ct2-jisr-")) {
                        check(!TranslationSourceEvidence.outsideJisrScripts(request.text)) {
                            "Jisr supports English and Arabic. This line uses another script. See original captions."
                        }
                    }
                    val startedAt = clock()
                    val cached = synchronized(lock) {
                        if (closed.get() || request.generation != generation) null else recent?.lookup(request.text, source)
                    }
                    if (!isCurrent(request)) continue
                    if (cached == null) publish(request) { progress("Translating ${source} → $to · CC continues") }
                    val text = cached ?: if (network) {
                        translateNetwork(active, request, direction, budgetMs - (clock() - since))
                    } else active.translate(request.text, direction)
                    check(text.isNotBlank()) { "${active.id} returned empty translation" }
                    check(clock() - since < budgetMs) { "Translation arrived too late. This line stays CC only." }
                    if (isActive) publish(request) {
                        val stages = TranslationTiming(
                            preparationMs = (preparedAt - request.at).coerceAtLeast(0),
                            queueMs = (startedAt - maxOf(request.at, preparedAt)).coerceAtLeast(0),
                            inferenceMs = (clock() - startedAt).coerceAtLeast(0),
                        )
                        if (cached == null) recent?.remember(request.text, source, text)
                        request.deliver(request.id, text, stages)
                        notice(null)
                        completed = true
                    }
                } catch (e: CancellationException) {
                    if (!network) throw e
                    ensureActive()
                    publish(request) { notice("${active.id} translation cancelled. This line stays CC only.") }
                }
                catch (e: LinkageError) { publish(request) { notice(e.toString()) } }
                catch (e: Exception) { publish(request) { notice(e.message ?: e.toString()) } }
                finally {
                    // Keep the completed line's stage timing visible; only a
                    // failed request needs its transient progress cleared.
                    if (!completed) publish(request) { progress("Translator ready") }
                    synchronized(lock) { if (!closed.get() && request.generation == generation) pending-- }
                }
            }
        } finally {
            synchronized(lock) { closed.set(true); pending = 0; recent?.clear(); queue.cancel() }
            withContext(NonCancellable) { translator?.close(); translator = null }
        }
    }
    private suspend fun translateNetwork(
        active: CancellableTextTranslator, request: Request, direction: TranslationDirection, remainingMs: Long,
    ): String = withTimeoutOrNull(remainingMs) {
        // The timeout owns a child job. Register it before starting HTTP so reset cannot miss it.
        synchronized(lock) {
            if (!isCurrent(request)) return@withTimeoutOrNull null
            networkRequest = coroutineContext.job
        }
        try {
            ensureActive()
            active.translate(request.text, direction)
        } finally {
            synchronized(lock) { networkRequest = null }
        }
    } ?: error("${active.id} translation timed out. This line stays CC only.")

    fun offer(id: Long, text: String, source: String?): Boolean = offer(id, text, source, { true }, result)

    // A superseded fragment must not consume a queued decode or overwrite the completed sentence.
    fun offer(
        id: Long, text: String, source: String?,
        valid: () -> Boolean,
        deliver: (Long, String, TranslationTiming) -> Unit,
    ): Boolean = synchronized(lock) {
        if (closed.get() || text.isBlank()) return false
        if (text.length > 2000) { notice("Caption exceeds 2000 characters; this line stays CC only"); return false }
        queue.trySend(Request(id, text, source, clock(), generation, valid, deliver)).isSuccess.also {
            if (it) pending++
            else if (!closed.get()) notice("Translation queue is full. This line stays CC only.")
        }
    }

    /**
     * Clear the caption timeline without hashing/reloading the translator. An already-running
     * native call may finish, but its result and notices are discarded. cancel() permanently
     * retires the current native session, so it is reserved for close().
     */
    fun reset() {
        val obsolete = synchronized(lock) {
            if (closed.get()) return
            generation++
            recent?.clear()
            while (queue.tryReceive().isSuccess) { }
            pending = 0
            notice(null)
            networkRequest
        }
        obsolete?.cancel()
    }

    private fun isCurrent(request: Request) = synchronized(lock) {
        !closed.get() && request.generation == generation && request.valid()
    }
    private inline fun publish(request: Request, block: () -> Unit) = synchronized(lock) {
        if (!closed.get() && request.generation == generation && request.valid()) block()
    }

    override fun close() {
        synchronized(lock) {
            if (!closed.compareAndSet(false, true)) return
            pending = 0
            recent?.clear()
            queue.cancel(); job.cancel()
        }
        translator?.cancel()
    }
    suspend fun awaitClosed() { job.join() }
}
