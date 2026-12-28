package com.sal7one.hearth.quest

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

// Dedicated anonymous transport. No provider keys, cookies or shared request interceptors.
// Publisher CDNs redirect across hosts. Require HTTPS throughout and verify before installation.
private val modelHttp by lazy {
    OkHttpClient.Builder().followSslRedirects(false).readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.MINUTES).build()
}

internal val speechDownload: SpeechDownload? = SpeechDownload { model, receive ->
    coroutineScope {
        val request = Request.Builder().url(model.url).get().build()
        require(request.url.isHttps && request.url.username.isEmpty() && request.url.password.isEmpty())
        val call = modelHttp.newCall(request)
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                check(response.code == 200) { "Publisher returned HTTP ${response.code}. Try importing the file." }
                val body = checkNotNull(response.body) { "The publisher sent no model data." }
                check(body.contentLength() in setOf(-1L, model.bytes)) { "Unexpected file size from publisher." }
                receive(body.byteStream())
            }
        } finally {
            cancellation.cancel()
        }
    }
}
