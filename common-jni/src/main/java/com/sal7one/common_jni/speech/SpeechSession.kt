package com.sal7one.common_jni.speech

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

internal interface SpeechDriver {
    fun probeRuntime(backend: String, acceleration: String): String
    fun create(config: String): Long
    // Null acknowledges the whole block with no new transcript. Native errors throw.
    fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String?
    fun pushWithoutDraft(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String? =
        push(handle, buffer, byteOffset, byteCount, sampleOffset)
    fun finish(handle: Long): String
    fun reset(handle: Long)
    fun destroy(handle: Long)
    /** Advance the host timeline past captured audio the processor dropped. */
    fun skip(handle: Long, samples: Long) {}
    fun executionInfo(handle: Long): String = "CPU"
}
internal object SpeechNative : SpeechDriver {
    init { System.loadLibrary("common_jni") }
    external override fun probeRuntime(backend: String, acceleration: String): String
    external override fun create(config: String): Long
    external override fun push(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String?
    external override fun pushWithoutDraft(handle: Long, buffer: ByteBuffer, byteOffset: Int, byteCount: Int, sampleOffset: Long): String?
    external override fun finish(handle: Long): String
    external override fun reset(handle: Long)
    external override fun destroy(handle: Long)
    external override fun skip(handle: Long, samples: Long)
    external override fun executionInfo(handle: Long): String
}

/** Local-only entry point. UI and downloaders supply a verified, app-private package directory. */
class SpeechRuntime internal constructor(private val driver: () -> SpeechDriver) {
    constructor() : this({ SpeechNative })
    fun availability(backend: SpeechBackend): SpeechAvailability = probe(backend, SpeechAcceleration.CPU, null)

    /** On a worker thread, link just this adapter and validate its ABI and pinned revision, without opening weights. */
    fun availability(profile: SpeechProfile, acceleration: SpeechAcceleration = SpeechAcceleration.CPU): SpeechAvailability =
        probe(profile.backend, acceleration, profile)

    private fun probe(backend: SpeechBackend, acceleration: SpeechAcceleration, profile: SpeechProfile?): SpeechAvailability {
        fun unavailable(message: String) = SpeechAvailability(backend, false, null, message, acceleration)
        if (!backend.supports(acceleration)) return unavailable("Unsupported speech backend acceleration")
        val response = try {
            JSONObject(driver().probeRuntime(backend.id, acceleration.id))
        } catch (e: LinkageError) {
            return unavailable(e.message ?: e.toString())
        } catch (_: org.json.JSONException) {
            return unavailable("Invalid native speech probe response")
        }
        if (response.opt("available") != true) {
            return unavailable((response.opt("error") as? String)?.takeIf { it.isNotBlank() } ?: "Speech adapter unavailable")
        }
        val revision = response.opt("revision") as? String
        val abi = response.opt("abiVersion") as? Int
        val limit = response.opt("speakerLabelLimit") as? Int
        if (response.opt("backend") != backend.id || response.opt("acceleration") != acceleration.id ||
            revision.isNullOrBlank() || abi == null || abi <= 0 || limit == null || limit !in 0..8) {
            return unavailable("Invalid native speech adapter metadata")
        }
        val paired = profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS
        if (paired && limit != 8) return unavailable("Speech adapter lacks eight-speaker support")
        return SpeechAvailability(backend, true, revision, null, acceleration, abi, if (paired) limit else 0)
    }

    suspend fun open(packageDirectory: File, options: SpeechOptions = SpeechOptions(), onStage: (String) -> Unit = {}): SpeechSession {
        var handle = 0L
        var native: SpeechDriver? = null
        try {
            return withContext(Dispatchers.IO) {
                onStage("verifying package files")
                val model = SpeechModelPackage.verify(packageDirectory)
                currentCoroutineContext().ensureActive()
                options.validate(model.profile)
                val gpuCache = if (options.acceleration == SpeechAcceleration.OPENCL) options.gpuCacheDirectory?.let {
                    require(it.isDirectory || it.mkdirs()) { "Cannot create the speech GPU cache directory" }
                    it.canonicalPath
                }.orEmpty() else ""
                native = driver()
                val c = JSONObject().put("backend", model.profile.backend.id).put("acceleration", options.acceleration.id)
                    .put("gpuCacheDirectory", gpuCache)
                    .put("allowI8mm", options.acceleration == SpeechAcceleration.CPU && model.allowI8mm)
                if (options.parakeetDrafts && model.profile.supportsParakeetDrafts(options.maxUtteranceMs))
                    c.put("parakeetDrafts", true)
                listOf("model", "frontend", "encoder", "decoder", "tokenizer").forEach { c.put(it, model.path(it)) }
                c.put("language", if (model.profile.backend == SpeechBackend.NEMOTRON_3_5) SpeechLanguage.nemoLocale(options.sourceLanguage) else model.profile.runtimeSourceLanguage(options.sourceLanguage))
                    .put("numThreads", options.numThreads ?: 4).put("rightContext", options.rightContext)
                    .put("maxUtteranceMs", options.maxUtteranceMs).put("silenceMs", options.silenceMs)
                    .put("silenceThresholdDb", options.silenceThresholdDb)
                onStage("creating native recognizer")
                handle = native!!.create(c.toString())
                check(handle != 0L) { "Speech backend returned an invalid handle" }
                onStage("native recognizer created")
                val executionInfo = native!!.executionInfo(handle).also { check(it.isNotBlank()) { "Speech backend returned empty execution information" } }
                SpeechSession(native!!, handle, model.profile, executionInfo)
            }
        } catch (e: Throwable) {
            // Includes cancellation on the IO -> caller dispatcher boundary after native allocation.
            if (handle != 0L) withContext(NonCancellable + Dispatchers.IO) { native!!.destroy(handle) }
            throw e
        }
    }
}

/**
 * One stream, with natural backpressure: accept() returns after inference.
 * Use LiveSpeechProcessor for a non-blocking recorder callback. Never call on the recorder thread.
 * PCM is mono 16kHz, little-endian signed 16-bit. Silence must be passed through.
 * Native decoding is not preemptible: close invalidates immediately and waits safely for an in-flight call.
 */
class SpeechSession internal constructor(
    private val driver: SpeechDriver,
    private var handle: Long,
    val profile: SpeechProfile,
    val executionInfo: String = "CPU",
) {
    private val mutex = Mutex()
    private val closing = AtomicBoolean(false)
    private var accepted = 0L
    private var finished = false
    private var failure: Throwable? = null
    private val pcm = ByteBuffer.allocateDirect(32000).order(ByteOrder.LITTLE_ENDIAN)
    private val pcmShorts = pcm.asShortBuffer()

    suspend fun accept(samples: ShortArray, sampleOffset: Long): SpeechUpdate =
        accept(samples, sampleOffset, allowDraft = true)

    internal suspend fun accept(samples: ShortArray, sampleOffset: Long, allowDraft: Boolean): SpeechUpdate = operation {
        require(samples.size in 1..16000) { "Speech accept requires 1..16000 samples" }
        require(sampleOffset == accepted) { "Speech audio discontinuity: expected sample $accepted, received $sampleOffset" }
        check(!finished) { "Speech input is already finished" }
        pcmShorts.clear()
        pcmShorts.put(samples)
        val expected = accepted + samples.size
        val start = System.nanoTime()
        val events = if (allowDraft || profile.backend != SpeechBackend.PARAKEET)
            driver.push(handle, pcm, 0, samples.size * 2, sampleOffset)
        else driver.pushWithoutDraft(handle, pcm, 0, samples.size * 2, sampleOffset)
        val elapsed = System.nanoTime() - start
        val update = if (events == null) SpeechUpdate(emptyList(), expected, elapsed) else parse(events, elapsed)
        check(update.acceptedSamples == expected) { "Speech backend accepted an unexpected sample count" }
        accepted = expected
        update
    }

    /** Flushes the remaining utterance. Explicit Stop should call close(), which discards the tail. */
    suspend fun finish(): SpeechUpdate = operation {
        check(!finished) { "Speech input is already finished" }
        val start = System.nanoTime()
        parse(driver.finish(handle), System.nanoTime() - start).also { finished = true }
    }

    /** New audio timeline starting at offset zero. Keep the loaded model. */
    suspend fun reset() {
        mutex.withLock {
            check(!closing.get()) { "Speech session is closed" }
            try {
                withContext(Dispatchers.IO) { driver.reset(handle) }
                accepted = 0; finished = false; failure = null
            } catch (e: Throwable) { failure = e; throw e }
        }
    }

    /**
     * Declare captured audio that never reached the backend because the bounded
     * processor queue discarded it. The host clock advances so the next
     * [accept] stays contiguous; the model timeline simply skips the gap.
     */
    suspend fun skip(samples: Long) {
        require(samples in 0..16_000_000) { "Cannot skip an invalid sample count" }
        if (samples == 0L) return
        operation {
            check(!finished) { "Speech input is already finished" }
            driver.skip(handle, samples)
            accepted += samples
        }
    }

    suspend fun close() {
        closing.set(true)
        withContext(NonCancellable + Dispatchers.IO) {
            mutex.withLock {
                val old = handle; handle = 0
                if (old != 0L) driver.destroy(old)
            }
        }
    }

    private suspend fun <T> operation(block: () -> T): T = mutex.withLock {
        check(!closing.get()) { "Speech session is closed" }
        failure?.let { throw it }
        try {
            val result = withContext(Dispatchers.IO) { block() }
            check(!closing.get()) { "Speech session is closed" }
            result
        } catch (e: Throwable) {
            // If cancellation discarded a native result, continuing would lose a final.
            // Require reset/close before reuse, rather than silently continuing that stream.
            failure = e
            throw e
        }
    }

    private fun parse(raw: String, nanos: Long): SpeechUpdate {
        val j = JSONObject(raw)
        val events = j.getJSONArray("events")
        require(events.length() <= 64) { "Unbounded speech results" }
        val transcripts = (0 until events.length()).map { i ->
            val e = events.getJSONObject(i)
            val rawText = e.getString("text")
            val speaker = if (profile == SpeechProfile.COHERE_NEMOTRON_SPEAKERS && rawText.isNotBlank()) {
                require(rawText.startsWith("[S") && rawText.length > 5 && rawText[2] in '1'..'8' &&
                    rawText.startsWith("] ", 3)) { "Missing Nemotron speaker label" }
                rawText[2].digitToInt()
            } else null
            SpeechTranscript(e.getLong("utteranceId"), e.getLong("revision"), if (speaker == null) rawText else rawText.drop(5),
                e.getString("language").ifBlank { null }?.let {
                    if (profile.backend == SpeechBackend.TINYASR) profile.runtimeSourceLanguage(it) else SpeechLanguage.normalize(it)
                }, e.getBoolean("final"), e.getLong("audioEndSamples"), speaker)
        }
        val backlog = if (j.has("backlogPendingSamples")) SpeechBacklog(
            pendingSamples = j.optLong("backlogPendingSamples"),
            droppedSamples = j.optLong("backlogDroppedSamples"),
            decodedSamples = j.optLong("backlogDecodedSamples"),
            inferenceNanos = j.optLong("backlogInferenceNanos"),
            decodeFailures = j.optLong("decodeFailures"),
            lastError = j.optString("lastDecodeError").ifBlank { null },
        ) else null
        return SpeechUpdate(transcripts, j.getLong("acceptedSamples"), nanos, backlog)
    }
}
