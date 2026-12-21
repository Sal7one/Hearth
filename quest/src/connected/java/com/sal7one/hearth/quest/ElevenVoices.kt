package com.sal7one.hearth.quest

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import com.sal7one.transiber.byok.ElevenLabsVoice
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

internal val onlineVoices: NetworkVoiceFactory? = ElevenVoices()

/** Keep synthesis separate from recognition. No network request on selection, and no disk cache. */
internal class ElevenVoices(
    private val fetch: suspend (Request) -> ByteArray = ::fetchVoice,
    private val play: suspend (Context, ByteArray) -> Unit = ::playVoice,
) : NetworkVoiceFactory {
    override val defaultModel = ElevenLabsVoice.DEFAULT_MODEL
    override val models = ElevenLabsVoice.models
    override val choices = ElevenLabsVoice.INFINITY_VOICES

    override fun connect(model: String, voice: String, key: String): VoiceConnection {
        require(model in models && voice.matches(Regex("[a-zA-Z0-9_-]{1,128}")))
        require(key.length in 1..1024 && key.all { it.code in 33..126 } && !key.startsWith("sk-"))
        return VoiceConnection(model, voice) { context, text, language ->
            require(language in RoomWords.languages)
            val spec = ElevenLabsVoice.speech(model, voice, text, language)
            val body = object : RequestBody() {
                private val bytes = spec.body.encodeToByteArray()
                override fun isOneShot() = true
                override fun contentType() = "application/json; charset=utf-8".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
            }
            val request = Request.Builder().url(spec.url).header(spec.header, key)
                .header("Accept", "audio/mpeg").post(body).build()
            val bytes = fetch(request)
            try {
                play(context, bytes)
            } finally {
                bytes.fill(0)
            }
        }
    }
}

private const val MAX_AUDIO = 2 * 1024 * 1024

internal fun readVoice(response: Response): ByteArray {
    if (!response.isSuccessful) throw ServiceFailure("ElevenLabs HTTP ${response.code}. Check the voice, key and quota.")
    val body = response.body
    if (body == null || body.contentLength() > MAX_AUDIO || body.contentType()?.type != "audio") {
        throw ServiceFailure("Expected a short ElevenLabs audio reply.")
    }
    val bytes = body.byteStream().readNBytes(MAX_AUDIO + 1)
    if (bytes.size !in 3..MAX_AUDIO || !(bytes[0] == 0xff.toByte() && bytes[1].toInt() and 0xe0 == 0xe0 ||
        bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte())) {
        throw ServiceFailure("Invalid ElevenLabs MP3 response.")
    }
    return bytes
}

private suspend fun fetchVoice(request: Request): ByteArray = suspendCancellableCoroutine { pending ->
    val call = http.newCall(request)
    pending.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            pending.resumeWithException(ServiceFailure("Could not reach ElevenLabs. Check your connection."))
        }

        override fun onResponse(call: Call, response: Response) {
            val bytes = try {
                response.use(::readVoice)
            } catch (error: Exception) {
                pending.resumeWithException(error as? ServiceFailure ?: ServiceFailure("Could not read ElevenLabs audio."))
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
            player.setOnErrorListener { _, _, _ -> fail("Could not decode ElevenLabs audio."); true }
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
                    fail("Could not start ElevenLabs playback.")
                }
            }
            player.prepareAsync()
        }
    } finally {
        player.release()
        focus?.let { manager.abandonAudioFocusRequest(it) }
    }
}
