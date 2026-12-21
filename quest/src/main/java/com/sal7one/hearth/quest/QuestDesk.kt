package com.sal7one.hearth.quest

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sal7one.hearth.core.live.LiveReplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface RoomControls {
    fun recenter(distance: Float)
    fun lock(locked: Boolean)
    fun place(id: String)
    fun pin()
    fun detach()
}

internal enum class Page { Listen, Label, Review }
internal enum class Lines { Both, English, Arabic }

internal class QuestDesk(
    private val scope: CoroutineScope,
    val replay: LiveReplay,
    val room: RoomControls,
    val voice: Pronunciation,
) {
    var store by mutableStateOf<WordCards?>(null)
    var status by mutableStateOf("")
    var page by mutableStateOf(Page.Listen)
    var settings by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var distance by mutableStateOf(1.5f)
    var font by mutableStateOf(32)
    var contrast by mutableStateOf(false)
    var lines by mutableStateOf(Lines.Both)
    var placedId by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var editing by mutableStateOf<String?>(null)
    var term by mutableStateOf("")
    var translation by mutableStateOf("")
    var example by mutableStateOf("")
    var revealed by mutableStateOf(false)
    var confirmDelete by mutableStateOf(false)

    fun open(next: Page) {
        settings = false
        status = ""
        voice.stop()
        page = next
        revealed = false
        confirmDelete = false
        if (next == Page.Label && editing == null && term.isBlank() && translation.isBlank()) {
            replay.state.value.suggestion?.let { term = it.original; translation = it.translation }
        }
    }

    fun edit(card: WordCard?) {
        open(Page.Label)
        editing = card?.id
        term = card?.term.orEmpty()
        translation = card?.translation.orEmpty()
        example = card?.example.orEmpty()
    }

    private fun <T> write(change: WordCards.() -> T, after: (T) -> Unit) {
        val deck = store ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { deck.change() }
                after(result)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                status = if (error is IllegalArgumentException) error.message.orEmpty() else "Could not save this change."
            } finally { busy = false }
        }
    }

    fun save(place: Boolean) {
        val en = term
        val ar = translation
        val sample = example
        val id = editing
        write({ save(en, ar, sample, id) }) { card ->
            edit(null)
            open(Page.Review)
            revealed = true
            status = "Saved on this headset."
            if (place) place(card)
        }
    }

    fun place(card: WordCard) {
        if (placedId != null && placedId != card.id) room.detach()
        placedId = card.id
        room.place(card.id)
    }

    fun detach() {
        room.detach()
        placedId = null
    }

    fun grade(card: WordCard, known: Boolean) {
        voice.stop()
        write({ review(card.id, known) }) {
            revealed = false
            confirmDelete = false
            status = if (known) "Marked as known." else "Keep practising."
        }
    }

    fun remove(card: WordCard) {
        voice.stop()
        write({ remove(card.id) }) {
            if (placedId == card.id) detach()
            if (editing == card.id) { edit(null); open(Page.Review) }
            revealed = false
            confirmDelete = false
            status = "Card removed."
        }
    }
}
