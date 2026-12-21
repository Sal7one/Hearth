package com.sal7one.transiber.byok

/** Android phone distribution gate. Only the connected source set includes Scribe on Quest. */
class ElevenLabsStreamingClient(apiKey: String, language: String, model: String = ScribeStream.V3) :
    StreamingSttClient by ScribeStream(apiKey, language, model, networkAllowed = ByokPolicy.FEATURE_BYOK)
