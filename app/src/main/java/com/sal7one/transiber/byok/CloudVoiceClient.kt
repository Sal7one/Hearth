package com.sal7one.transiber.byok

import com.sal7one.hearth.core.providers.CloudProvider
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** A cancellable, bounded unary request. Never follows redirects with a provider credential. */
internal class CloudVoiceClient(private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) {
    private val lock = Any()
    private var cancelled = false
    private var active: HttpURLConnection? = null
    fun cancel() = synchronized(lock) { cancelled = true; active?.disconnect() }
    fun speak(config: CloudVoiceConfig, key: String, text: String, languageTag: String? = null): CloudVoiceProtocol.Audio {
        val request = CloudVoiceProtocol.speech(config, text, languageTag)
        val (bytes, type) = execute(request, key, CloudVoiceProtocol.JSON_AUDIO_LIMIT)
        try { return CloudVoiceProtocol.audio(config, bytes, type) }
        catch (e: CancellationException) { throw e }
        catch (e: IllegalStateException) { throw IllegalStateException(e.message.orEmpty().replace(key, "<redacted>")) }
        catch (_: Exception) { throw IllegalStateException("Invalid voice response") }
    }
    fun catalog(request: CloudVoiceProtocol.Request, key: String): String = execute(request, key, CloudVoiceProtocol.CATALOG_LIMIT).first.toString(Charsets.UTF_8)
    private fun execute(request: CloudVoiceProtocol.Request, key: String, limit: Int): Pair<ByteArray, String?> {
        check(ByokPolicy.FEATURE_BYOK) { "Cloud services are unavailable in the offline build" }
        require(key.isNotBlank() && !key.any(Char::isISOControl)) { "Invalid or missing voice credential" }
        val provider = CloudProvider.entries.firstOrNull { request.url.startsWith(it.root + "/") }
        val auth = provider?.authorization(key) ?: if (request.header == "Authorization") "Bearer $key" else key
        val connection = synchronized(lock) {
            if (cancelled) throw CancellationException("Read aloud stopped")
            open(URL(request.url)).also { active = it }
        }
        try {
            connection.apply {
                instanceFollowRedirects = false; requestMethod = if (request.body == null) "GET" else "POST"
                connectTimeout = 15000; readTimeout = 60000
                setRequestProperty(request.header, auth)
                setRequestProperty("Content-Type", "application/json")
            }
            request.body?.let { body ->
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bound = if (status in 200..299) limit else 65536
            val raw = stream?.use { input ->
                val output = ByteArrayOutputStream(); val buffer = ByteArray(8192)
                while (true) {
                    synchronized(lock) { if (cancelled) throw CancellationException("Read aloud stopped") }
                    val n = input.read(buffer); if (n < 0) break
                    check(n <= bound - output.size()) { "TTS provider response exceeds size limit" }
                    output.write(buffer, 0, n)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            synchronized(lock) { if (cancelled) throw CancellationException("Read aloud stopped") }
            if (status !in 200..299) {
                val hint = when (status) {
                    429 -> "rate limited or quota exceeded"
                    401, 403 -> "check the key and permissions"
                    else -> "check the voice and model"
                }
                throw ByokHttpException("TTS provider returned HTTP $status, $hint")
            }
            return raw to connection.contentType
        } catch (e: Exception) {
            synchronized(lock) { if (cancelled) throw CancellationException("Read aloud stopped") }
            if (e.message.orEmpty().contains(key)) throw ByokHttpException(e.message.orEmpty().replace(key, "<redacted>"))
            throw e
        } finally {
            synchronized(lock) { if (active === connection) active = null }; connection.disconnect()
        }
    }
}
