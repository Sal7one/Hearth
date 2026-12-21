package com.sal7one.hearth.quest

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import com.sal7one.hearth.core.providers.CloudProvider
import com.sal7one.hearth.core.providers.SpeechWire
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

internal val onlineVoices: NetworkVoiceFactory? = CloudVoices()

private val CloudProvider.voiceFormat get() = when (this) {
    CloudProvider.OPENAI -> "mp3"
    CloudProvider.OPENROUTER -> "wav"
    CloudProvider.ELEVENLABS -> "mp3_44100_128"
}

/** Keep synthesis separate from recognition. No network request on selection, and no disk cache. */
internal class CloudVoices(
    private val fetch: suspend (Request, CloudProvider) -> ByteArray = ::fetchVoice,
    private val play: suspend (Context, ByteArray) -> Unit = ::playVoice,
) : NetworkVoiceFactory {
    override fun connect(provider: CloudProvider, model: String, voice: String, key: String): VoiceConnection {
        require(model in provider.ttsModels && provider.supportsRest(model))
        require(provider == CloudProvider.ELEVENLABS || voice in provider.voiceOptions(model).values)
        val format = provider.voiceFormat
        val url = provider.synthesisUrl(voice, format)
        val auth = provider.authorization(key)
        // Only this provider can reuse the key when changing a model or voice in the same session.
        val reselect = { nextModel: String, nextVoice: String -> connect(provider, nextModel, nextVoice, key) }
        return VoiceConnection(provider, model, voice, reselect) { context, text, language ->
            require(language in RoomWords.languages)
            val body = object : RequestBody() {
                private val bytes = SpeechWire.voiceJson(provider, model, voice, text, language, format).encodeToByteArray()
                override fun isOneShot() = true
                override fun contentType() = "application/json; charset=utf-8".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
            }
            val request = Request.Builder().url(url).header(provider.authHeader, auth)
                .header("Accept", if (format == "wav") "audio/wav" else "audio/mpeg").post(body).build()
            val bytes = fetch(request, provider)
            try {
                play(context, bytes)
            } finally {
                bytes.fill(0)
            }
        }
    }
}

internal fun readVoice(response: Response, provider: CloudProvider): ByteArray {
    val label = provider.label
    if (!response.isSuccessful) throw ServiceFailure("$label HTTP ${response.code}. Check the voice, key and quota.")
    val wav = provider.voiceFormat == "wav"
    val limit = (if (wav) 4 else 2) * 1024 * 1024
    val body = response.body
    val mime = body?.contentType()
    if (body == null || body.contentLength() > limit ||
        (mime?.type != "audio" && mime?.toString() != "application/octet-stream")) {
        throw ServiceFailure("Expected a short $label audio reply.")
    }
    val bytes = body.byteStream().readNBytes(limit + 1)
    val valid = if (wav) {
        bytes.size in 45..limit && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WAVE"
    } else {
        bytes.size in 3..limit && (bytes[0] == 0xff.toByte() && bytes[1].toInt() and 0xe0 == 0xe0 ||
            bytes.decodeToString(0, 3) == "ID3")
    }
    if (!valid) {
        bytes.fill(0)
        throw ServiceFailure("Invalid $label audio response.")
    }
    return bytes
}

private suspend fun fetchVoice(request: Request, provider: CloudProvider): ByteArray = suspendCancellableCoroutine { pending ->
    val call = http.newCall(request)
    pending.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            pending.resumeWithException(ServiceFailure("Could not reach ${provider.label}. Check your connection."))
        }

        override fun onResponse(call: Call, response: Response) {
            val bytes = try {
                response.use { readVoice(it, provider) }
            } catch (error: Exception) {
                pending.resumeWithException(error as? ServiceFailure ?: ServiceFailure("Could not read ${provider.label} audio."))
                return
            }
            pending.resume(bytes) { _, audio, _ -> audio.fill(0) }
        }
    })
}

private class MemorySpeech(private val audio: ByteArray) : MediaDataSource() {
    override fun getSize() = audio.size.toLong()
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position !in 0L until audio.size.toLong()) return -1
        val start = position.toInt()
        val count = minOf(size, audio.size - start)
        audio.copyInto(buffer, offset, start, start + count)
        return count
    }
    override fun close() = Unit
}

/** Called on main. Acquire transient focus only when audio is ready and release it even on Stop. */
private suspend fun playVoice(context: Context, audio: ByteArray) {
    val manager = context.getSystemService(AudioManager::class.java)
    val attributes = AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .setUsage(AudioAttributes.USAGE_MEDIA).build()
    val player = MediaPlayer()
    var focus: AudioFocusRequest? = null
    try {
        suspendCancellableCoroutine<Unit> { pending ->
            fun fail(reason: String) {
                if (pending.isActive) pending.resumeWithException(ServiceFailure(reason))
            }
            player.setAudioAttributes(attributes)
            player.setDataSource(MemorySpeech(audio))
            player.setOnErrorListener { _, _, _ -> fail("Could not decode the reading voice."); true }
            player.setOnCompletionListener { if (pending.isActive) pending.resume(Unit) }
            player.setOnPreparedListener {
                if (!pending.isActive) return@setOnPreparedListener
                try {
                    val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attributes).setOnAudioFocusChangeListener { state ->
                            if (state < 0) fail("Pronunciation interrupted.")
                        }.build()
                    if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        focus = request
                        player.start()
                    } else fail("Audio is busy. Try pronunciation again.")
                } catch (_: RuntimeException) {
                    fail("Could not start voice playback.")
                }
            }
            player.prepareAsync()
        }
    } finally {
        player.release()
        focus?.let { manager.abandonAudioFocusRequest(it) }
    }
}
