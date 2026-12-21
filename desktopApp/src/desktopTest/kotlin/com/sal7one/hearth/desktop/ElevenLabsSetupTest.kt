package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.desktop.runtime.DesktopCloudRoutes
import com.sal7one.hearth.desktop.ui.language.stageSetupIssue
import com.sal7one.hearth.desktop.ui.screens.voice.voicesState
import kotlin.test.*

class ElevenLabsSetupTest {
    @Test fun routerStagesUseIndependentCredentialsAndSharedVoiceOptions() {
        val engines = DesktopCloudRoutes.engines.filter { it.id.startsWith("openrouter-") }
        val config = engines.fold(PipelineConfig()) { current, engine -> current.chooseEngine(engine) }
        assertEquals(PipelineStage.entries.toSet(), engines.map { it.stage }.toSet())
        assertEquals(3, engines.map { config.selection(it.stage)?.credentialId }.toSet().size)
        for (engine in engines) {
            assertTrue(engine.defaultEndpoint.startsWith("https://openrouter.ai/api/v1/"))
            assertNull(stageSetupIssue(config, engine.stage, engines, emptyMap()))
        }
        val state = voicesState(engines, config)
        assertTrue(state.ready)
        assertEquals("Kore", state.selectedStyle)
        assertContains(state.styles, "Zephyr")
        assertTrue(voicesState(engines, config.copy(voiceId = "Zephyr")).ready)
        assertFalse(voicesState(engines, config.copy(voiceId = "unknown")).ready)
        val invalid = config.copy(speech = config.speech?.copy(credentialId = "env:ELEVENLABS_API_KEY"))
        assertNotNull(stageSetupIssue(invalid, PipelineStage.STT, engines, emptyMap()))
    }

    @Test fun selectingElevenLabsSeparatesReferencesAndRequiresAnAccountVoice() {
        val engines = DesktopCloudRoutes.engines.filter { it.id.startsWith("elevenlabs-") }
        val chosen = PipelineConfig().chooseEngine(engines[0]).chooseEngine(engines[1])
        assertNotEquals(chosen.speech?.credentialId, chosen.voice?.credentialId)
        assertNull(stageSetupIssue(chosen, PipelineStage.STT, engines, emptyMap()))
        assertFalse(voicesState(engines, chosen).ready)
        assertContains(stageSetupIssue(chosen, PipelineStage.TTS, engines, emptyMap()).orEmpty(), "voice ID")
        val configured = chosen.copy(voiceId = "accountVoice")
        assertTrue(voicesState(engines, configured).ready)
        assertNull(stageSetupIssue(configured, PipelineStage.TTS, engines, emptyMap()))
    }
}
