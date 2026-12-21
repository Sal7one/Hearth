package com.sal7one.transiber.caption

import android.app.Application
import com.sal7one.common_jni.speech.SpeechAcceleration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SpeechAccelerationStoreTest {
    @Test fun engineChoicesPersistIndependentlyAndRejectUnsupportedBackend() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        SpeechAccelerationStore.save(context, CaptionEngineChoice.WHISPER, "cpu")
        SpeechAccelerationStore.save(context, CaptionEngineChoice.TRANSCRIBEPSY, "opencl")
        assertEquals("cpu", SpeechAccelerationStore.current(context, CaptionEngineChoice.WHISPER))
        assertEquals("opencl", SpeechAccelerationStore.current(context, CaptionEngineChoice.TRANSCRIBEPSY))
        try {
            SpeechAccelerationStore.save(context, CaptionEngineChoice.VOSK, "vulkan")
            fail("CPU-only engines must reject unsupported acceleration")
        } catch (_: IllegalArgumentException) { }
        assertEquals("cpu", SpeechAccelerationStore.current(context, CaptionEngineChoice.VOSK))
        SpeechAccelerationStore.save(context, CaptionEngineChoice.TRANSCRIBEPSY, "cpu")
    }

    @Test fun cohereV2SharesTheExpansionRoutesAndCanActuallyBeSaved() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        // The runtime ships a Vulkan plugin for this backend, so a CPU-only choice
        // list would make save() reject the route the UI offers.
        assertEquals(listOf("cpu", "vulkan"), SpeechAccelerationStore.choices(CaptionEngineChoice.COHERE_V2))
        SpeechAccelerationStore.save(context, CaptionEngineChoice.COHERE_V2, "vulkan")
        assertEquals("vulkan", SpeechAccelerationStore.current(context, CaptionEngineChoice.COHERE_V2))
        assertEquals(SpeechAcceleration.VULKAN, SpeechAccelerationStore.device(context, CaptionEngineChoice.COHERE_V2))
        SpeechAccelerationStore.save(context, CaptionEngineChoice.COHERE_V2, "cpu")
    }
}
