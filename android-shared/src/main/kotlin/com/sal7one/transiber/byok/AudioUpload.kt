package com.sal7one.transiber.byok

import com.sal7one.hearth.core.providers.SpeechWire
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/** Stream the original WAV into OkHttp. No automatic replay of a captured utterance. */
internal fun wavUpload(wav: ByteArray, model: String, language: String?, prompt: String? = null): RequestBody {
    val parts = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("file", "utterance.wav", wav.toRequestBody("audio/wav".toMediaType()))
        .addFormDataPart("model", model)
    language?.takeIf { it.isNotBlank() && it != "auto" }?.let {
        parts.addFormDataPart(SpeechWire.languageField(model), it)
    }
    prompt?.takeIf { it.isNotBlank() }?.let { parts.addFormDataPart("prompt", it) }
    return parts.addFormDataPart("response_format", "json").build().singleUse()
}

internal fun RequestBody.singleUse(): RequestBody = object : RequestBody() {
    override fun contentType() = this@singleUse.contentType()
    override fun contentLength() = this@singleUse.contentLength()
    override fun writeTo(sink: BufferedSink) = this@singleUse.writeTo(sink)
    override fun isOneShot() = true
}
