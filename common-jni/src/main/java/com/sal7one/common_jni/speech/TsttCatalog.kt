package com.sal7one.common_jni.speech

/** The Android app, ZIP verifier and Bench use the same upstream exports. */
class TsttModel internal constructor(
    val profile: SpeechProfile,
    val label: String,
    val filename: String,
    val bytes: Long,
    val sha256: String,
) {
    val id get() = profile.id
    val url get() = "https://github.com/spelabs-ai/tstt/releases/download/v0.5.0/$filename"
    val languages get() = profile.capabilities.sourceLanguages
}

object TsttCatalog {
    val models = listOf(
        TsttModel(SpeechProfile.TSTT_PARAKEET_110M, "Parakeet 110M Q8", "accurate.q8.tstt", 116518407,
            "2a817b96d9c9e134d413fbab0d6815bc95dd320a9bafb75f8d03434f04bfbc70"),
        TsttModel(SpeechProfile.TSTT_CONFORMER_SMALL, "Conformer Small Q8", "tiny.q8.tstt", 13939686,
            "780722eb868f312ee1725bcd627de8b97627b54db12c932839c42935a83ad3fb"),
        TsttModel(SpeechProfile.TSTT_COHERE_NANO_Q8, "Cohere Transcribe 2 Nano Q8", "cohere_nano.q8.tstt", 445565308,
            "f0a4de440b240bf4703122749826814f3f21194d1568dac0f14887fcc48762fe"),
    )

    fun find(id: String): TsttModel? = models.singleOrNull { it.id == id }
}
