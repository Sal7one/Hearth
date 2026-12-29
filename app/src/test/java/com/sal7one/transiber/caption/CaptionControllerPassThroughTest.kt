package com.sal7one.transiber.caption

import android.app.Application
import com.sal7one.transiber.byok.CloudCaptionUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Pass-through must work even while the selected translator is unavailable or loading. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class CaptionControllerPassThroughTest {
    @Test fun cloudRevisionsAndLegacyFinalsSpeakOnceAndKeepTheirSourceLanguage(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = CaptionEngineController(RuntimeEnvironment.getApplication(), scope)
        val spoken = mutableListOf<Pair<String, String>>()
        val speaker = object : CaptionSpeaker {
            override fun speak(text: String, languageTag: String) = spoken.add(text to languageTag)
            override fun stop() = Unit
            override fun release() = Unit
        }
        fun call(method: String, vararg args: Any?) {
            controller.javaClass.declaredMethods.single { it.name == method && it.parameterCount == args.size }
                .apply { isAccessible = true }.invoke(controller, *args)
        }
        val config = CaptionOverlayConfig(mode = CaptionMode.TRANSLATE, display = CaptionDisplay.TRANSLATED,
            engine = CaptionEngineChoice.CLOUD, streamLanguage = "auto", target = TranslationTarget.of("es"),
            localTranslationEnabled = true, textTranslationProviderId = "cloud",
            speakCaptions = true, speakerChoice = CaptionSpeakerChoice.SYSTEM)
        try {
            ReflectionHelpers.setField(controller, "currentConfig", config)
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            ReflectionHelpers.setField(controller, "speaker", speaker)
            ReflectionHelpers.setField(controller, "speakerChoice", CaptionSpeakerChoice.SYSTEM)
            val update = CloudCaptionUpdate(1, 1, "Hola", "es-MX", translated = false, complete = false)
            call("updateCloudCaption", update)
            assertTrue(spoken.isEmpty())
            val final = update.copy(revision = 2, text = "Hola a todos", complete = true)
            repeat(2) { call("updateCloudCaption", final) }
            val source = controller.state.value.history.single()
            assertEquals("es", source.sourceLanguage)
            assertNull(source.translation)
            assertEquals("Hola a todos", CaptionPresentation.line(source, config).text)
            call("updateCloudCaption", final.copy(id = 2, text = "In English", language = "en"))
            assertTrue(CaptionPresentation.line(controller.state.value.history.last(), config).empty)
            assertEquals(listOf("Hola a todos" to "es"), spoken)

            // An integrated stream has independent source and translation IDs.
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.LIVE_TARGET)
            val integrated = config.copy(localTranslationEnabled = false, textTranslationProviderId = "")
            ReflectionHelpers.setField(controller, "currentConfig", integrated)
            call("updateCloudCaption", final.copy(id = 3, text = "Otra frase"))
            call("updateCloudCaption", final.copy(id = 4, text = "Otra frase", translated = true))
            assertEquals(listOf("Hola a todos" to "es", "Otra frase" to "es"), spoken)
            assertEquals(listOf("", "Otra frase"), controller.state.value.history.takeLast(2)
                .map { CaptionPresentation.line(it, integrated).text })

            val legacy = config.copy(engine = CaptionEngineChoice.WHISPER, streamLanguage = "es")
            ReflectionHelpers.setField(controller, "activeRoute", CaptionTranslationRoute.TEXT_TRANSLATOR)
            ReflectionHelpers.setField(controller, "currentConfig", legacy)
            ReflectionHelpers.setField(controller, "resolvedSpokenLanguage", "es")
            ReflectionHelpers.setField(controller, "lastPartial", "Uno")
            call("promotePartial")
            ReflectionHelpers.setField(controller, "lastPartial", "Dos")
            call("promoteAndTrackAtomic", "Tres", legacy)
            assertEquals(listOf("Uno" to "es", "Dos" to "es"), spoken.drop(2))
            val lines = controller.state.value.history.takeLast(2)
            assertEquals(listOf("Uno", "Dos"), lines.map { CaptionPresentation.line(it, legacy).text })
            assertTrue(lines.all { it.sourceLanguage == "es" && it.translation == null })
        } finally {
            controller.shutdown()
            controller.awaitReleased()
            scope.cancel()
        }
    }
}
