package com.sal7one.hearth.desktop

import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.desktop.runtime.DesktopElevenLabs
import com.sal7one.hearth.desktop.ui.language.stageSetupIssue
import com.sal7one.hearth.desktop.ui.screens.voice.voicesState
import kotlin.test.*

class ElevenLabsSetupTest {
    @Test fun selectingElevenLabsSeparatesReferencesAndRequiresAnAccountVoice() {
        val engines = listOf(DesktopElevenLabs.speech, DesktopElevenLabs.voice)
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
