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
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.dp
import com.sal7one.hearth.core.live.LiveReplay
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
        val showLiveFace = mutableStateOf(false)
        var tracking = false
        var accessChecks = 0
        val room = object : RoomControls {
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
            override fun camera(active: Boolean, hasText: Boolean) { tracking = active && hasText }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val activity = ui.activity
        val replay = LiveReplay(scope) { activity.assets.open("session.jsonl").bufferedReader().use { it.readLines() } }
        val prefs = activity.getSharedPreferences("practice", 0)
        val desk = QuestDesk(scope, replay, room, Pronunciation(activity) {},
            initialSizes = PanelSizes.read(prefs), onSizesChanged = { it.save(prefs) })
        desk.store = WordCards(activity)
        try {
            ui.setContent {
                if (showSeat.value) Box(Modifier.size(560.dp, 170.dp)) { SeatSubtitle(desk, 0) }
                else if (showFace.value) Box(Modifier.size(560.dp, 170.dp)) { FaceSubtitle(desk) }
                else if (showWord.value) Box(Modifier.size(440.dp, 240.dp)) { WordPanel(desk) }
                else Box(Modifier.size(1024.dp, 592.dp).alpha(if (showLiveFace.value) 0f else 1f)) { HearthPanel(desk) }
                if (showLiveFace.value) Box(Modifier.size(560.dp, 170.dp)) { FaceSubtitle(desk) }
            }
            fun tap(label: String) = ui.onNodeWithText(label).assertIsDisplayed().performClick()
            capture("scan-empty")
            tap("Listen")
            ui.onNodeWithText("Start live").assertIsDisplayed()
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
            if (services == null) {
                ui.onNodeWithText("OpenRouter").assertDoesNotExist()
                ui.onNodeWithText("OpenAI").assertDoesNotExist()
            } else {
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
                tap("LibreTranslate")
                ui.onNodeWithText("HTTPS API root").assertIsDisplayed()
                tap("Done")
            }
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
            ui.runOnIdle { showLiveFace.value = false }
            tap("Stop live")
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
            tap(question.card.translation)
            ui.waitUntil(5_000) { desk.feedback != null && !desk.busy }
            assertEquals(1, desk.round!!.correct)
            capture("answer")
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
            } else {
                tap("Configure")
                capture("services")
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
