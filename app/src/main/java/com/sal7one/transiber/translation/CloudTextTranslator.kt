package com.sal7one.transiber.translation

import com.sal7one.common_jni.speech.TranslationDirection
import com.sal7one.common_jni.translation.EmptyTranslationOutputException
import com.sal7one.common_jni.translation.NetworkCaptionTranslator
import com.sal7one.transiber.byok.ByokPolicy
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One cancellable owner per check/turn. No redirects, retries, logging or source-text fallback. */
internal class TranslationHttpTransport(
    private val enabled: Boolean = ByokPolicy.FEATURE_BYOK,
    private val client: OkHttpClient = sharedClient,
) : AutoCloseable {
    internal class HttpFailure(val status: Int) : IllegalStateException(httpFailure(status))
    private val calls = mutableSetOf<Call>()
    private var closed = false
    suspend fun execute(request: Request, secret: String = ""): String = suspendCancellableCoroutine { continuation ->
        if (!enabled) { continuation.resumeWithException(IllegalStateException("Cloud translation is unavailable in the offline build.")); return@suspendCancellableCoroutine }
        val call = client.newCall(request)
        synchronized(calls) {
            if (closed) { continuation.resumeWithException(IllegalStateException("Cloud translation connection is closed")); return@suspendCancellableCoroutine }
            calls += call
        }
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                synchronized(calls) { calls -= call }
                if (continuation.isActive) continuation.resumeWithException(IOException(redact(e.message ?: e.toString(), secret)))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        // Provider error bodies can echo the original conversation and credentials.
                        if (!it.isSuccessful) throw HttpFailure(it.code)
                        val body = it.body ?: error("HTTP ${it.code}: empty response body")
                        val source = body.source()
                        check(!source.request(2L * 1024 * 1024 + 1)) { "Cloud translation response exceeds 2 MiB" }
                        redact(source.readUtf8(), secret)
                    }
                    if (continuation.isActive) continuation.resume(value)
                } catch (e: HttpFailure) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException(redact(e.message ?: e.toString(), secret)))
                } finally { synchronized(calls) { calls -= call } }
            }
        })
    }
    override fun close() { synchronized(calls) { closed = true; calls.forEach { it.cancel() }; calls.clear() } }
    companion object {
        private fun httpFailure(code: Int) = when (code) {
            in 300..399 -> "HTTP $code redirect refused"
            401, 403 -> "HTTP $code authorization failed"
            404 -> "HTTP $code translation endpoint not found"
            413 -> "HTTP $code request too large"
            429 -> "HTTP $code rate limit or quota exceeded"
            else -> "HTTP $code translation request failed"
        }
        private val sharedClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build()
        private fun redact(value: String, secret: String): String = if (secret.isBlank()) value else value.replace(secret, "[redacted key]")
    }
}

internal class CloudTextTranslator(
    private val connection: CloudTranslationConnection,
    private val languages: CloudTranslationLanguages,
    private val transport: TranslationHttpTransport = TranslationHttpTransport(),
    /** Shared process-wide: a spent quota belongs to the provider, not to one connection. */
    private val cooldown: TranslationRateLimitCooldown = SharedTranslationRateLimitCooldown,
) : NetworkCaptionTranslator {
    init { check(ByokPolicy.FEATURE_BYOK) { "Cloud translation is unavailable in the offline build." } }
    override val id: String get() = connection.provider.label
    // Typed translation checks one pair. Captions and OCR need only sources for one target.
    override val directions: Set<TranslationDirection> = object : AbstractSet<TranslationDirection>() {
        override fun contains(element: TranslationDirection) = languages.hasPair(element.source, element.target)
        override val size: Int by lazy {
            languages.sourceLanguages.sumOf { source ->
                languages.targetLanguages.count { target -> languages.hasPair(source, target) }
            }
        }
        override fun iterator() = sequence {
            for (source in languages.sourceLanguages) for (target in languages.targetLanguages) {
                if (languages.hasPair(source, target)) yield(TranslationDirection(source, target))
            }
        }.iterator()
    }
    override fun captionDirections(target: String): Set<TranslationDirection> =
        languages.sourceLanguages.mapNotNullTo(mutableSetOf()) { source ->
            if (languages.hasPair(source, target)) TranslationDirection(source, target) else null
        }
    override suspend fun translate(text: String, direction: TranslationDirection): String {
        return translateTexts(listOf(text), direction).single().also {
            if (it.isBlank()) throw EmptyTranslationOutputException("${connection.provider.label} returned empty translation")
        }
    }

    /**
     * One request, one surfaced failure. When the provider answers in the rate-limit family
     * it enters a cooldown and the caller gets the fixed short message; further requests
     * fail immediately (no network) until the cooldown expires or a translation succeeds.
     */
    suspend fun translateTexts(texts: List<String>, direction: TranslationDirection): List<String> {
        val provider = connection.provider
        if (cooldown.remainingMs(provider) > 0) throw TranslationHttpTransport.HttpFailure(cooldown.lastCode(provider))
        val request = CloudTranslationProtocol.translateTextRequest(connection, texts, direction.source, direction.target, languages)
        val raw = try {
            transport.execute(request, connection.key)
        } catch (e: TranslationHttpTransport.HttpFailure) {
            if (e.status in RATE_LIMITED_STATUS) cooldown.rateLimited(provider, e.status)
            throw e
        }
        val translated = CloudTranslationProtocol.parseTranslationTexts(provider, raw, texts.size)
        cooldown.success(provider)
        return if (provider == TextTranslationProvider.GOOGLE) translated.map {
            androidx.core.text.HtmlCompat.fromHtml(it, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
        } else translated
    }
    override fun cancel() = transport.close()
    override fun close() = transport.close()
}
