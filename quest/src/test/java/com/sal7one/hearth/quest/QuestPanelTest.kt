package com.sal7one.hearth.quest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.core.live.LiveReplay
import com.sal7one.hearth.core.providers.CloudProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Host-only panel check. Real Compose controls, real trace, no XR runtime or audio service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w1024dp-h660dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuestPanelTest {
    class Host : TestRule {
        lateinit var activity: ActivityController<ComponentActivity>
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
                try { base.evaluate() } finally { activity.pause().stop().destroy() }
            }
        }
    }

    @get:Rule val ui = AndroidComposeTestRule(Host()) { it.activity.get() }

    private fun capture(name: String, width: Int = 1024, height: Int = 592) {
        val folder = System.getenv("HEARTH_QUEST_PREVIEWS")?.let(::File) ?: return
        ui.runOnIdle {
            val view = ui.activity.findViewById<View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            folder.mkdirs()
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun replayCorrectPlaceAndReview() {
        var placed: String? = null
        var pins = 0
        val showWord = mutableStateOf(false)
        val showFace = mutableStateOf(false)
        val showSeat = mutableStateOf(false)
        val showLantern = mutableStateOf(false)
        val showLiveFace = mutableStateOf(false)
        var tracking = false
        var accessChecks = 0
        var pickedSpeech: String? = null
        var aim: Offset? = null
        var restSamples = 0
        var holdSamples = 0
        val room = object : RoomControls {
            override fun headAim(): Offset? {
                if (aim == Offset(.5f, .5f)) restSamples++ else if (aim != null) holdSamples++
                return aim
            }
            override fun recenter(distance: Float) {}
            override fun lock(locked: Boolean) {}
            override fun place(id: String) { placed = id }
            override fun pin() { pins++ }
            override fun hide() { placed = null }
            override fun restore(id: String) { placed = id }
            override fun forget(id: String) { if (id == placed) placed = null }
            override fun prune(ids: Set<String>) { ids.forEach(::forget) }
            override fun requestCamera() {}
            override fun requestMic() {}
            override fun authorizeLive(follow: Boolean): Boolean { accessChecks++; return false }
            override fun seat(index: Int) = true
            override fun chooseDeck() {}
            override fun chooseSpeech(profileId: String) { pickedSpeech = profileId }
            override fun camera(active: Boolean, hasText: Boolean) { tracking = active && hasText }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val activity = ui.activity
        val replay = LiveReplay(scope) { activity.assets.open("session.jsonl").bufferedReader().use { it.readLines() } }
        val prefs = activity.getSharedPreferences("practice", 0)
        var headAimPreference = false
        val desk = QuestDesk(scope, replay, room, Pronunciation(activity) {},
            speechLibrary = SpeechLibrary(scope, activity.noBackupFilesDir),
            rememberHeadAim = { headAimPreference = it },
            initialSizes = PanelSizes.read(prefs), onSizesChanged = { it.save(prefs) })
        desk.store = WordCards(activity)
        try {
            ui.setContent {
                if (showLantern.value) Box(Modifier.size(440.dp, 240.dp)) { LanternLabel(desk) }
                else if (showSeat.value) Box(Modifier.size(560.dp, 170.dp)) { SeatSubtitle(desk, 0) }
                else if (showFace.value) Box(Modifier.size(560.dp, 170.dp)) { FaceSubtitle(desk) }
                else if (showWord.value) Box(Modifier.size(440.dp, 240.dp)) { WordPanel(desk) }
                else Box(Modifier.size(1024.dp, 592.dp).alpha(if (showLiveFace.value) 0f else 1f)) { HearthPanel(desk) }
                if (showLiveFace.value) Box(Modifier.size(560.dp, 170.dp)) { FaceSubtitle(desk) }
            }
            fun tap(label: String) = ui.onNodeWithText(label).assertIsDisplayed().performClick()
            capture("scan-empty")
            assertEquals(true, desk.dreamWish().open)
            ui.onNodeWithContentDescription("Return to my room").performClick()
            assertEquals(false, desk.dreamWish().open)
            ui.onNodeWithContentDescription("Enter the dream").performClick()
            ui.runOnIdle { desk.scanState = RoomScanState(busy = true) }
            assertEquals(false, desk.dreamWish().open)
            ui.runOnIdle { desk.scanState = RoomScanState(); desk.hot = true }
            assertEquals(false, desk.dreamWish().open)
            ui.runOnIdle { desk.hot = false }
            assertEquals(true, desk.dreamWish().open)
            tap("Listen")
            ui.onNodeWithText("Start live").assertIsDisplayed()
            tap("Presets")
            capture(if (services == null) "preset-offline" else "preset-headset")
            tap("Choose speech")
            tap("Parakeet 110M")
            capture(if (services == null) "models-offline" else "models-connected")
            ui.onNodeWithText("Use model").assertIsNotEnabled()
            if (services == null) ui.onNodeWithText("Download").assertDoesNotExist()
            else ui.onNodeWithText("Download").assertIsEnabled()
            tap("Import GGUF")
            assertEquals(HeadsetSpeech.Small.pack.id, pickedSpeech)
            tap("Unified 0.6B")
            tap("Cohere Nano")
            ui.onNodeWithText("Use model").assertIsNotEnabled()
            tap("Nemotron 3.5")
            ui.onNodeWithText("Nemotron 3.5 ASR 0.6B Q8").assertIsDisplayed()
            ui.onNodeWithText("742 MB", substring = true).assertIsDisplayed()
            if (services == null) ui.onNodeWithText("Download").assertDoesNotExist()
            else ui.onNodeWithText("Download").assertIsEnabled()
            tap("Import GGUF")
            assertEquals(HeadsetSpeech.Nemotron.pack.id, pickedSpeech)
            ui.onNodeWithText("Use model").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Close models").performClick()
            assertEquals(HeadsetSpeech.Vosk, desk.live.headset)
            assertEquals(0, accessChecks)
            if (services == null) {
                ui.onNodeWithText("Live stream").assertDoesNotExist()
                ui.onNodeWithText("Short clips").assertDoesNotExist()
                ui.onNodeWithText("OpenRouter").assertDoesNotExist()
            } else {
                tap("Live stream")
                capture("preset-stream")
                ui.onNodeWithText("Apply preset").assertIsNotEnabled()
                if (System.getProperty("hearth.live.models") == "true") {
                    ui.onNodeWithText("ElevenLabs API key").performTextInput("fixture-scribe")
                    tap("Live stream")
                    ui.onNodeWithText("Apply preset").assertIsEnabled()
                    tap("OpenRouter")
                    ui.onNodeWithText("Apply preset").assertIsNotEnabled()
                    ui.onNodeWithText("OpenRouter API key").performTextInput("sk-proj-wrong-host")
                    tap("Apply preset")
                    assertEquals(0, desk.speech.size)
                    tap("Short clips")
                    tap("OpenRouter")
                    ui.onNodeWithText("OpenRouter API key").performTextInput("fixture-router")
                    tap("Panel only")
                    tap("Русский")
                    tap("Apply preset")
                    assertEquals("ru", desk.language)
                    assertEquals(false, desk.live.follow)
                    assertEquals(false, desk.live.useService)
                    assertEquals(SpeechProvider.OpenRouter, desk.live.provider)
                    assertEquals("nvidia/nemotron-3.5-asr-streaming-multilingual-0.6b",
                        desk.speech[SpeechProvider.OpenRouter]?.model)
                    assertEquals(0, accessChecks)
                    tap("Presets")
                    ui.runOnIdle { desk.clearConnections() }
                    assertEquals(null, desk.overlay)
                    assertEquals(0, desk.speech.size)
                    assertEquals(null, desk.live.provider)
                    tap("Presets")
                    tap("Face follow")
                    tap("Español")
                } else {
                    ui.onNodeWithText("Install a Live build with the bundled models.").assertIsDisplayed()
                    ui.onNodeWithText("ElevenLabs API key").assertDoesNotExist()
                }
                tap("On headset")
            }
            if (System.getProperty("hearth.live.models") == "true") {
                tap("Apply preset")
                assertEquals("es", desk.language)
                assertEquals(true, desk.live.follow)
                assertEquals(false, desk.live.active)
                assertEquals(0, accessChecks)
            } else ui.onNodeWithContentDescription("Back").performClick()
            if (System.getProperty("hearth.live.models") == "true") {
                kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                    val directory = liveSpeechDirectory(activity)
                    assertEquals(directory, liveSpeechDirectory(activity))
                    val model = checkNotNull(com.sal7one.common_jni.translation.Ct2Catalog.find("ct2-small100-int8"))
                    model.verify(LiveModel.install(activity.noBackupFilesDir, model, {}) { part ->
                        activity.assets.open("${model.id}/$part")
                    })
                }
                ui.onNodeWithText("Start live").assertIsEnabled()
                tap("Start live")
                assertEquals(1, accessChecks)
                assertEquals(false, desk.live.active)
            }
            capture(if (services == null) "live-offline" else "live-start")
            if (System.getProperty("hearth.live.models") == "true") {
                tap("Head aim")
                ui.waitForIdle()
                assertEquals(true, headAimPreference)
                ui.mainClock.autoAdvance = false
                try {
                    aim = Offset(.5f, .5f)
                    ui.mainClock.advanceTimeBy(240)
                    check(restSamples > 0) { "No head tracking before the hold" }
                    val button = ui.onNodeWithText("Start live").fetchSemanticsNode().boundsInRoot.center
                    aim = Offset(button.x / 1024, button.y / 592)
                    ui.mainClock.advanceTimeBy(1100)
                    check(holdSamples > 6) { "Only $holdSamples samples in the first second" }
                    assertEquals(1, accessChecks)
                    capture(if (services == null) "live-aim-offline" else "live-aim")
                    ui.mainClock.advanceTimeBy(1350)
                    assertEquals(2, accessChecks)
                    ui.mainClock.advanceTimeBy(2400)
                    assertEquals(2, accessChecks)
                    assertEquals(false, desk.live.active)
                } finally {
                    aim = null
                    ui.mainClock.autoAdvance = true
                }
                tap("Head aim")
                assertEquals(false, headAimPreference)
            }
            if (services == null) {
                ui.onNodeWithText("OpenRouter").assertDoesNotExist()
                ui.onNodeWithText("OpenAI").assertDoesNotExist()
                ui.onNodeWithText("ElevenLabs").assertDoesNotExist()
            } else {
                tap("ElevenLabs")
                ui.onNodeWithText("Use ElevenLabs").assertIsNotEnabled()
                capture("live-scribe")
                tap("Scribe v2 Realtime")
                ui.onNodeWithText("scribe_v2_realtime").assertIsDisplayed()
                tap("Scribe v3 Live")
                ui.onNodeWithText("ElevenLabs API key").performTextInput("fixture-scribe")
                tap("Use ElevenLabs")
                ui.onNodeWithText("Audio to ElevenLabs", substring = true).assertIsDisplayed()
                capture("live-scribe-ready")
                assertEquals("scribe_v3_live", desk.speech[SpeechProvider.ElevenLabs]?.model)
                assertEquals(null, desk.voice.network)
                tap("ElevenLabs")
                tap("Disconnect")
                tap("OpenRouter")
                capture("live-router")
                ui.onNodeWithText("OpenRouter API key").performTextInput("fixture-router")
                tap("Use OpenRouter")
                assertEquals(SpeechProvider.OpenRouter, desk.live.provider)
                ui.onNodeWithText("Audio to OpenRouter", substring = true).assertIsDisplayed()
                tap("OpenAI")
                ui.onNodeWithText("Use OpenAI").assertIsNotEnabled()
                ui.onNodeWithText("OpenAI API key").performTextInput("fixture-openai")
                tap("Use OpenAI")
                assertEquals(SpeechProvider.OpenAI, desk.live.provider)
                tap("OpenRouter")
                tap("Disconnect")
                assertEquals(setOf(SpeechProvider.OpenAI), desk.speech.keys.toSet())
                tap("OpenAI")
                tap("Disconnect")
                assertEquals(null, desk.live.provider)
                assertEquals(0, desk.speech.size)
                tap("Text service")
                ui.onNodeWithText("HTTPS API root").assertIsDisplayed()
                ui.onNodeWithText("LibreTranslate API key").assertIsDisplayed()
                tap("Google")
                ui.onNodeWithText("Google API key").performTextInput("test-google")
                tap("Azure")
                ui.onNodeWithText("Enable").assertIsNotEnabled()
                capture("azure-translation")
                ui.onNodeWithText("Azure region (optional)").performTextInput("eastus")
                ui.onNodeWithText("Azure API key").performTextInput("test-azure")
                tap("Enable")
                assertEquals("Azure", desk.translator?.providerLabel)
                tap("DeepL")
                ui.onNodeWithText("Enable").assertIsNotEnabled()
                ui.onNodeWithText("DeepL API key").performTextInput("test-deepl")
                ui.onNodeWithText("HTTPS API root").performTextReplacement("https://example.invalid/v2")
                ui.onNodeWithText("Enable").assertIsNotEnabled()
                tap("Azure")
                tap("Disconnect")
                assertEquals(null, desk.translator)
                tap("Done")
            }
            if (services != null) tap("Head aim")
            val speech = TestUtterances()
            ui.runOnIdle {
                desk.live.start(speech, "es", LabelTranslator { input, target ->
                    check(target == "es")
                    when (input) {
                        "Where did you leave the keys?" -> "¿Dónde dejaste las llaves?"
                        "Do you want coffee or tea?" -> "¿Quieres café o té?"
                        else -> error("Unexpected translation request")
                    }
                }) { error("The test uses an injected translator") }
            }
            ui.waitUntil(5_000) { desk.live.microphone }
            ui.runOnIdle {
                desk.faceState = FaceState.FOLLOWING
                speech.emit("Where did you leave the keys?")
            }
            ui.waitUntil(5_000) { desk.live.reading.line?.translation == "¿Dónde dejaste las llaves?" }
            ui.onNodeWithText("¿Dónde dejaste las llaves?").assertIsDisplayed()
            capture("live")
            ui.runOnIdle {
                assertEquals(true, tracking)
                showLiveFace.value = true
            }
            ui.onAllNodesWithText("¿Dónde dejaste las llaves?").assertCountEquals(2)
            capture("live-face", 560, 170)
            ui.runOnIdle { speech.preview("Do you want") }
            ui.waitUntil(5_000) { desk.live.reading.partial == "Do you want" }
            ui.onAllNodesWithText("¿Dónde dejaste las llaves?").assertCountEquals(2)
            ui.runOnIdle { speech.emit("Do you want coffee or tea?") }
            ui.waitUntil(5_000) { desk.live.reading.line?.translation == "¿Quieres café o té?" }
            ui.onAllNodesWithText("¿Quieres café o té?").assertCountEquals(2)
            ui.runOnIdle {
                desk.faceState = FaceState.AMBIGUOUS
                desk.faceState = FaceState.FOLLOWING
            }
            ui.onAllNodesWithText("¿Quieres café o té?").assertCountEquals(1)
            ui.runOnIdle { showLiveFace.value = false }
            if (services == null) tap("Stop live") else {
                ui.waitForIdle()
                ui.mainClock.autoAdvance = false
                try {
                    val button = ui.onNodeWithText("Stop live").fetchSemanticsNode().boundsInRoot.center
                    aim = Offset(.5f, .5f)
                    ui.mainClock.advanceTimeBy(240)
                    aim = Offset(button.x / 1024, button.y / 592)
                    ui.mainClock.advanceTimeBy(1450)
                    assertEquals(true, desk.live.active)
                    ui.mainClock.advanceTimeBy(900)
                    assertEquals(false, desk.live.active)
                } finally {
                    aim = null
                    ui.mainClock.autoAdvance = true
                }
                tap("Head aim")
            }
            ui.runOnIdle {
                assertEquals(false, tracking)
                assertEquals(1, speech.stops)
                speech.emit("Where did you leave the keys?")
                assertEquals(null, desk.live.reading.line)
                desk.faceState = FaceState.OFF
            }
            tap("Room")
            ui.runOnIdle { desk.scanState = sampleScanForPreview() }
            capture("scan")
            ui.runOnIdle { desk.scanState = RoomScanState() }
            tap("People")
            ui.onAllNodesWithText("Place")[0].performClick()
            ui.onAllNodesWithText("Select")[0].performClick()
            capture("people")
            tap("Caption a phrase")
            ui.onNodeWithText("Short English phrase").performTextInput("cup")
            tap("Show")
            ui.onNodeWithText("la taza").assertIsDisplayed()
            capture("seated")
            ui.runOnIdle { showSeat.value = true }
            ui.onNodeWithText("Person 1").assertIsDisplayed()
            ui.onNodeWithText("la taza").assertIsDisplayed()
            capture("seat", 560, 170)
            ui.runOnIdle { desk.people.manual = null; desk.people.estimate = 0 }
            ui.onNodeWithText("Estimate").assertIsDisplayed()
            ui.runOnIdle { desk.people.estimate = null }
            ui.onNodeWithText("la taza").assertDoesNotExist()
            ui.runOnIdle { showSeat.value = false }
            tap("Room")
            tap("Clear")
            tap("Game")
            ui.waitForIdle()
            ui.waitUntil(5_000) { desk.round != null && !desk.busy }
            capture("game")
            tap("Mark in room")
            val question = desk.round!!.current!!
            ui.runOnIdle { showWord.value = true }
            ui.onNodeWithText(question.card.translation).assertDoesNotExist()
            capture("challenge", 440, 240)
            ui.runOnIdle { showWord.value = false }
            assertEquals(false, desk.dreamWish().open) // the marked item is in the real room
            tap(question.card.translation)
            ui.waitUntil(5_000) { desk.feedback != null && !desk.busy }
            assertEquals(1, desk.round!!.correct)
            capture("answer")
            assertEquals(Sky(listOf(question.card.id), 1), desk.sky)
            ui.runOnIdle { desk.openLantern(question.card.id); desk.voice.stop(); showLantern.value = true }
            ui.onNodeWithText(question.card.translation).assertIsDisplayed()
            capture("lantern", 440, 240)
            ui.runOnIdle { desk.closeLantern(); showLantern.value = false }
            tap("Next word")
            repeat(4) {
                tap(desk.round!!.current!!.card.translation)
                ui.waitUntil(5_000) { desk.feedback != null && !desk.busy }
                tap(if (it < 3) "Next word" else "See score")
            }
            ui.onNodeWithText("Perfect round!").assertIsDisplayed()
            capture("score")
            tap("Play again")
            ui.waitUntil(5_000) { desk.round?.practice == true && !desk.busy }
            tap("Spanish")
            capture("languages")
            tap("Chinese")
            ui.waitForIdle()
            assertEquals("zh", desk.language)
            assertEquals(emptyList<String>(), desk.sky.lanterns) // each language has its own sky
            ui.waitUntil(5_000) { desk.round?.language == "zh" && !desk.busy }
            capture("game-zh")
            tap("Label")
            capture("library")
            tap("Plugins")
            capture("plugins")
            tap("Done")
            tap("Tutor")
            capture("pip")
            tap("Listen")
            tap("My phrase")
            ui.onNodeWithText("Short English phrase").performTextInput("Where is my cup?")
            ui.runOnIdle { desk.followFace = true }
            tap("Show")
            ui.onNodeWithText("我的杯子在哪儿？").assertIsDisplayed()
            capture("phrase")
            ui.runOnIdle { assertEquals(true, tracking); showFace.value = true }
            ui.onNodeWithText("我的杯子在哪儿？").assertIsDisplayed()
            capture("face-subtitle", 560, 170)
            ui.runOnIdle { desk.suspendSession(); showFace.value = false }
            ui.runOnIdle {
                assertEquals(false, tracking)
                assertEquals(null, desk.caption)
                desk.followFace = false
            }
            tap("Back to demo")
            tap("Chinese")
            tap("Arabic")
            tap("Listen")
            capture("listen")
            tap("Play demo")
            ui.waitUntil(10_000) { replay.state.value.finished || replay.state.value.error != null }
            for (text in listOf("Where is the cup?", "أين الكوب؟", "On the shelf.", "على الرف.")) {
                ui.onNodeWithText(text).assertIsDisplayed()
            }
            capture("captions")
            ui.onNodeWithContentDescription("Settings").performClick()
            tap("Large")
            tap("High contrast")
            capture("settings")
            tap("Panel sizes")
            ui.onNodeWithContentDescription("Main panel 80%").performClick().assertIsSelected()
            ui.onNodeWithContentDescription("Room label 125%").performClick().assertIsSelected()
            ui.onNodeWithContentDescription("Face subtitle 80%").performClick().assertIsSelected()
            val chosen = PanelSizes(PanelSize.Small, PanelSize.Large, PanelSize.Small)
            assertEquals(chosen, PanelSizes.read(prefs))
            ui.onNodeWithText("55 × 30 cm").assertIsDisplayed()
            ui.mainClock.advanceTimeBy(250)
            capture("sizes")
            tap("Done")
            tap("Panel sizes")
            assertEquals(chosen, desk.sizes)
            tap("Reset sizes")
            assertEquals(PanelSizes(), PanelSizes.read(prefs))
            tap("Done")
            tap("Done")
            capture("large")
            ui.onNodeWithContentDescription("Settings").performClick()
            tap("High contrast")
            tap("Done")
            tap("Label “cup”")
            capture("label")
            ui.onNodeWithText("كوب").performTextReplacement("الكوب")
            tap("Save & place")
            ui.waitUntil(3_000) { !desk.busy }
            assertEquals(desk.store!!.cards.value.single().id, placed)
            ui.onNodeWithText("الكوب").assertIsDisplayed()
            capture("review")
            ui.runOnIdle { showWord.value = true }
            ui.onNodeWithText("الكوب").assertIsDisplayed()
            capture("word", 440, 240)
            tap("Pin")
            ui.runOnIdle { assertEquals(1, pins); showWord.value = false }
            tap("Practise again")
            ui.waitUntil(3_000) { !desk.busy }
            ui.onNodeWithText("الكوب").assertDoesNotExist()
            ui.runOnIdle { showWord.value = true }
            ui.onNodeWithText("الكوب").assertDoesNotExist()
            ui.runOnIdle { showWord.value = false }
            tap("Reveal answer")
            ui.onNodeWithText("الكوب").assertIsDisplayed()
            tap("Detach")
            ui.runOnIdle { assertEquals(null, placed) }
            tap("Plugins")
            ui.runOnIdle {
                desk.previewDeck {
                    """{"version":1,"language":"ru","notes":[{"id":"abc","term":"morning","translation":"утро"}]}"""
                        .byteInputStream()
                }
            }
            ui.waitUntil(5_000) { desk.snapshot != null && !desk.busy }
            capture("anki")
            tap("Use this deck")
            ui.waitUntil(5_000) { desk.page == Page.Review && desk.overlay == null && !desk.busy }
            ui.onNodeWithText("morning").assertIsDisplayed()
            tap("Reveal answer")
            ui.onNodeWithText("утро").assertIsDisplayed()
            capture("review-ru")
            assertEquals(2, desk.store!!.cards.value.size)
            tap("Plugins")
            tap("Clear")
            tap("Clear imports")
            ui.waitUntil(5_000) { desk.overlay == null && !desk.busy }
            assertEquals("ar", desk.store!!.cards.value.single().targetLanguage)
            tap("Plugins")
            if (services == null) {
                ui.onNodeWithText("Configure").assertDoesNotExist()
                ui.onNodeWithText("Reading voice").assertDoesNotExist()
            } else {
                tap("Reading voice")
                tap("OpenRouter")
                capture("router-voice")
                tap("OpenAI")
                capture("openai-voice")
                tap("tts-1")
                ui.onNodeWithText("coral").assertDoesNotExist()
                ui.onNodeWithText("OpenAI TTS key").performTextInput("sk-proj-fixture")
                tap("Enable voice")
                assertEquals(CloudProvider.OPENAI, desk.voice.network?.provider)
                assertEquals("alloy", desk.voice.network?.voice)
                tap("Reading voice")
                tap("OpenRouter")
                ui.onNodeWithContentDescription("Next voices").performClick()
                tap("Leda")
                ui.onNodeWithText("OpenRouter TTS key").performTextInput("sk-or-fixture")
                tap("ElevenLabs")
                tap("OpenRouter")
                ui.onNodeWithText("Enable voice").assertIsNotEnabled()
                ui.onNodeWithText("OpenRouter TTS key").performTextInput("sk-or-fixture")
                tap("Enable voice")
                assertEquals(CloudProvider.OPENROUTER, desk.voice.network?.provider)
                assertEquals("Kore", desk.voice.network?.voice)
                tap("Reading voice")
                ui.onNodeWithText("OpenRouter TTS key").assertDoesNotExist()
                ui.onNodeWithText("Save voice").assertIsNotEnabled()
                tap("Puck")
                capture("change-voice")
                tap("Save voice")
                assertEquals("Puck", desk.voice.network?.voice)
                tap("Reading voice")
                tap("Use local voice")
                tap("Reading voice")
                tap("Talia")
                tap("Eleven v4")
                capture("eleven-voice")
                ui.onNodeWithText("Enable voice").assertIsNotEnabled()
                ui.onNodeWithText("ElevenLabs TTS key").performTextInput("fixture-voice")
                tap("Enable voice")
                assertEquals("eleven_v4", desk.voice.network?.model)
                assertEquals(null, desk.live.provider)
                tap("Reading voice")
                tap("Use local voice")
                assertEquals(null, desk.voice.network)
                tap("Configure")
                capture("services")
                tap("OpenAI")
                ui.onNodeWithText("gpt-6-luna").assertIsDisplayed()
                ui.onNodeWithText("OpenAI API key").performTextInput("fixture-direct")
                ui.onNodeWithText("Enable").assertIsEnabled()
                tap("OpenRouter")
                ui.onNodeWithText("openai/gpt-6-luna").assertIsDisplayed()
                ui.onNodeWithText("Enable").assertIsNotEnabled()
                capture("tutor-preset")
                tap("Your PC / custom")
                ui.onNodeWithText("Full HTTPS URL ending in /chat/completions")
                    .performTextInput("https://example.invalid/v1/chat/completions")
                ui.onNodeWithText("Model ID").performTextInput("local")
                tap("Enable")
                tap("Done")
                tap("Tutor")
                tap("Free chat")
                capture("chat")
                tap("Plugins")
                tap("Configure")
                tap("Disconnect")
                assertEquals(null, desk.conversation)
            }
        } finally {
            scope.cancel()
            desk.voice.close()
        }
    }
}
