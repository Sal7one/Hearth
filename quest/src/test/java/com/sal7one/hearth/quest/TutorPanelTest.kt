package com.sal7one.hearth.quest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w1024dp-h660dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TutorPanelTest {
    @get:Rule val ui = AndroidComposeTestRule(QuestPanelTest.Host()) { it.activity.get() }

    private fun capture(name: String) {
        val folder = System.getenv("HEARTH_QUEST_PREVIEWS")?.let(::File) ?: return
        ui.runOnIdle {
            val view = ui.activity.findViewById<View>(android.R.id.content)
            val bitmap = Bitmap.createBitmap(964, 380, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            folder.mkdirs()
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun choicesStayOfflineAndOnlyExplicitChatSendReachesTheAdapter() {
        val language = mutableStateOf("es")
        val voice = Pronunciation(ui.activity) {}
        val sent = CopyOnWriteArrayList<TutorMessage>()
        val chat = TutorConversation { _, history ->
            sent.addAll(history)
            TutorReply("¡Bien!", "Great!")
        }
        try {
            ui.setContent {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.size(964.dp, 380.dp).background(Color(0xFF101827))) {
                        TutorPanel(language.value, voice, {}, chat)
                    }
                }
            }
            fun tap(text: String) = ui.onNodeWithText(text).assertIsDisplayed().performClick()
            ui.onNodeWithText("¡Hola! ¿Café o té?").assertIsDisplayed()
            capture("tutor-es")
            tap("Un té, por favor.")
            tap("Con menta.")
            tap("Para aquí.")
            tap("No, gracias.")
            ui.onNodeWithText("Order complete!").assertIsDisplayed()
            tap("Day trip")
            tap("Al museo.")
            ui.onNodeWithText("¿En autobús o en metro?").assertIsDisplayed()
            ui.runOnIdle { language.value = "zh" }
            ui.onNodeWithText("Nǐ hǎo! Kāfēi háishi chá?").assertIsDisplayed()
            capture("tutor-zh")
            ui.onNode(hasSetTextAction()).performTextReplacement("yi bei kafei xiexie")
            tap("Send")
            ui.onNodeWithText("With milk or black?").assertIsDisplayed()
            ui.runOnIdle { language.value = "ar" }
            ui.onNodeWithText("قهوة من فضلك.").assertIsDisplayed()
            capture("tutor-ar")
            ui.runOnIdle { language.value = "es" }
            tap("Free chat")
            ui.onNode(hasSetTextAction()).performTextReplacement("Hola")
            ui.runOnIdle { assertEquals(0, sent.size) }
            tap("Send")
            ui.waitUntil(3000) { sent.isNotEmpty() }
            ui.onNodeWithText("¡Bien!").assertIsDisplayed()
            assertEquals(listOf(TutorMessage(true, "Hola")), sent.toList())
        } finally { voice.close() }
    }
}
