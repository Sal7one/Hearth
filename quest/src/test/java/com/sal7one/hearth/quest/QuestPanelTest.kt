package com.sal7one.hearth.quest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
        val room = object : RoomControls {
            override fun recenter(distance: Float) {}
            override fun lock(locked: Boolean) {}
            override fun place(id: String) { placed = id }
            override fun pin() { pins++ }
            override fun detach() { placed = null }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val activity = ui.activity
        val replay = LiveReplay(scope) { activity.assets.open("session.jsonl").bufferedReader().use { it.readLines() } }
        val desk = QuestDesk(scope, replay, room, Pronunciation(activity) {})
        desk.store = WordCards(activity)
        try {
            ui.setContent {
                if (showWord.value) Box(Modifier.size(440.dp, 240.dp)) { WordPanel(desk) }
                else Box(Modifier.size(1024.dp, 592.dp)) { HearthPanel(desk) }
            }
            fun tap(label: String) = ui.onNodeWithText(label).assertIsDisplayed().performClick()
            capture("listen")
            tap("Play demo")
            ui.waitUntil(10_000) { replay.state.value.finished || replay.state.value.error != null }
            for (text in listOf("Where is the cup?", "أين الكوب؟", "On the shelf.", "على الرف.")) {
                ui.onNodeWithText(text).assertIsDisplayed()
            }
            capture("captions")
            ui.onNodeWithContentDescription("Caption settings").performClick()
            tap("Large")
            tap("High contrast")
            capture("settings")
            tap("Done")
            capture("large")
            ui.onNodeWithContentDescription("Caption settings").performClick()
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
        } finally {
            scope.cancel()
            desk.voice.close()
        }
    }
}
