package com.sal7one.transiber.byok

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

/** Discovery is cancellable and never sends an account credential to the public OpenRouter catalog. */
internal object OpenRouterModelsClient {
    sealed interface Result {
        data class Models(val list: List<SpeechModelCatalog.Model>) : Result
        data class Error(val message: String) : Result
    }

    private const val MAX_BYTES = 4L * 1024 * 1024

    suspend fun fetch(endpoint: SpeechEndpoint, credential: () -> String): Result {
        if (!ByokPolicy.FEATURE_BYOK) return Result.Error("Cloud model catalogs are unavailable in FOSS")
        val query = if (endpoint.isOpenRouter) "?output_modalities=transcription" else ""
        val request = Request.Builder().url("${endpoint.root}/models$query")
        if (!endpoint.isOpenRouter) {
            val key = credential()
            if (key.isNotBlank()) request.header("Authorization", "Bearer $key")
        }
        return suspendCancellableCoroutine { continuation ->
            val call = speechHttp.newCall(request.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(Result.Error("Speech catalog request failed (${e.javaClass.simpleName})"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            val body = it.body
                            when {
                                !it.isSuccessful -> Result.Error("Speech catalog returned HTTP ${it.code}")
                                body == null -> Result.Error("Empty speech catalog response")
                                body.source().request(MAX_BYTES + 1) -> Result.Error("Speech catalog exceeds 4 MiB")
                                else -> Result.Models(SpeechModelCatalog.parse(body.string()))
                            }
                        }
                    } catch (e: IOException) {
                        Result.Error("Speech catalog read failed (${e.javaClass.simpleName})")
                    } catch (_: Exception) {
                        Result.Error("Invalid speech catalog response")
                    }
                    continuation.resume(result)
                }
            })
        }
    }
}
