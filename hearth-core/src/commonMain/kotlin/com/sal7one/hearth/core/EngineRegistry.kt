package com.sal7one.hearth.core

/** Compose one session from trusted, compiled-in adapters. The owner closes the underlying resources. */
fun engineRegistry(allowCloud: Boolean = false, register: EngineRegistryBuilder.() -> Unit): PipelineEngines =
    EngineRegistryBuilder(allowCloud).apply(register).build()

fun interface SpeechRecognizer {
    suspend fun recognize(input: PipelineInput, selection: EngineSelection, sourceLanguage: String, emit: suspend (SpeechSegment) -> Unit)
}

fun interface TextTranslator {
    suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String): String
    suspend fun prepare(selection: EngineSelection, sourceLanguage: String, targetLanguage: String) = Unit
}

fun interface VoiceSynthesizer {
    suspend fun synthesize(text: String, selection: EngineSelection, language: String, voiceId: String): GeneratedAudio
}

/** Capabilities are a snapshot. Rebuild after installing a model or changing connection policy. */
class EngineRegistryBuilder internal constructor(private val allowCloud: Boolean) {
    private val descriptors = mutableMapOf<Pair<PipelineStage, String>, EngineDescriptor>()
    private val speech = mutableMapOf<String, SpeechRecognizer>()
    private val translations = mutableMapOf<String, TextTranslator>()
    private val voices = mutableMapOf<String, VoiceSynthesizer>()

    fun recognize(engine: EngineDescriptor, adapter: SpeechRecognizer) {
        add(engine, PipelineStage.STT)
        speech[engine.id] = adapter
    }

    fun translate(engine: EngineDescriptor, adapter: TextTranslator) {
        add(engine, PipelineStage.TRANSLATION)
        translations[engine.id] = adapter
    }

    fun synthesize(engine: EngineDescriptor, adapter: VoiceSynthesizer) {
        add(engine, PipelineStage.TTS)
        voices[engine.id] = adapter
    }

    /** Reuse all stages of a platform runtime without implementing a second dispatcher. */
    fun include(runtime: PipelineEngines) {
        for (engine in runtime.capabilities()) when (engine.stage) {
            PipelineStage.STT -> recognize(engine, runtime::recognize)
            PipelineStage.TTS -> synthesize(engine, runtime::synthesize)
            PipelineStage.TRANSLATION -> translate(engine, object : TextTranslator {
                override suspend fun prepare(selection: EngineSelection, sourceLanguage: String, targetLanguage: String) =
                    runtime.prepareCaptionTranslation(selection, sourceLanguage, targetLanguage)
                override suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String) =
                    runtime.translate(text, selection, sourceLanguage, targetLanguage)
            })
        }
    }

    private fun add(engine: EngineDescriptor, stage: PipelineStage) {
        require(engine.stage == stage && engine.id.isNotBlank()) { "Invalid $stage descriptor" }
        val key = stage to engine.id
        require(key !in descriptors) { "Duplicate $stage engine ${engine.id}" }
        descriptors[key] = if (!allowCloud && engine.kind == EngineKind.CLOUD)
            engine.copy(available = false, unavailableReason = "Enable network services to use ${engine.name}.")
        else engine
    }

    internal fun build(): PipelineEngines {
        val catalog = descriptors.toMap()
        val stt = speech.toMap()
        val mt = translations.toMap()
        val tts = voices.toMap()
        return object : PipelineEngines {
            override fun capabilities() = catalog.values.toList()

            private fun id(selection: EngineSelection, stage: PipelineStage): String {
                val engine = requireNotNull(catalog[stage to selection.engineId]) { "Unknown $stage engine" }
                require(engine.available) { engine.unavailableReason ?: "${engine.name} is unavailable" }
                return engine.id
            }

            override suspend fun recognize(input: PipelineInput, selection: EngineSelection, sourceLanguage: String, emit: suspend (SpeechSegment) -> Unit) =
                stt.getValue(id(selection, PipelineStage.STT)).recognize(input, selection, sourceLanguage, emit)

            override suspend fun prepareCaptionTranslation(selection: EngineSelection, sourceLanguage: String, targetLanguage: String) =
                mt.getValue(id(selection, PipelineStage.TRANSLATION)).prepare(selection, sourceLanguage, targetLanguage)

            override suspend fun translate(text: String, selection: EngineSelection, sourceLanguage: String, targetLanguage: String) =
                mt.getValue(id(selection, PipelineStage.TRANSLATION)).translate(text, selection, sourceLanguage, targetLanguage)

            override suspend fun synthesize(text: String, selection: EngineSelection, language: String, voiceId: String) =
                tts.getValue(id(selection, PipelineStage.TTS)).synthesize(text, selection, language, voiceId)
        }
    }
}
