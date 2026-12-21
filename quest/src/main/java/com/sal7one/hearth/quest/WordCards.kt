package com.sal7one.hearth.quest

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** A vocabulary entry can outlive its room placement. Only the learner's confirmed words belong here. */
data class WordCard(
    val id: String,
    val term: String,
    val translation: String,
    val example: String = "",
    val sourceLanguage: String = "en",
    val targetLanguage: String = "ar",
    val reviewCount: Int = 0,
    val knownCount: Int = 0,
) {
    init {
        require(id.isNotBlank() && id.length <= 64)
        require(sourceLanguage == "en" && targetLanguage == "ar")
        require(term.isNotBlank() && term.length <= WordCards.MAX_TERM) { "Enter a short English word or phrase." }
        require(translation.isNotBlank() && translation.length <= WordCards.MAX_TRANSLATION) { "Enter a short Arabic translation." }
        require(example.length <= WordCards.MAX_EXAMPLE) { "Shorten the example." }
        require(knownCount in 0..reviewCount)
    }
}

/** One store shared by the Quest panels. Persist each explicit change before publishing it to the UI. */
class WordCards internal constructor(private val directory: File) {
    constructor(context: Context) : this(context.noBackupFilesDir)

    companion object {
        const val MAX_CARDS = 256
        const val MAX_TERM = 120
        const val MAX_TRANSLATION = 120
        const val MAX_EXAMPLE = 240
        private const val FORMAT = 0x48435731 // HCW1
    }

    private val file = File(directory, "word-cards.bin")
    private val state = MutableStateFlow(read())
    val cards: StateFlow<List<WordCard>> = state.asStateFlow()

    @Synchronized
    fun save(term: String, translation: String, example: String, id: String? = null): WordCard {
        val all = state.value
        val card = if (id == null) {
            require(all.size < MAX_CARDS) { "Remove a card before adding another." }
            WordCard(UUID.randomUUID().toString(), term.trim(), translation.trim(), example.trim())
        } else {
            val previous = requireNotNull(all.find { it.id == id }) { "This card has been removed." }
            previous.copy(term = term.trim(), translation = translation.trim(), example = example.trim())
        }
        persist(listOf(card) + all.filterNot { it.id == card.id })
        return card
    }

    @Synchronized
    fun remove(id: String) {
        persist(state.value.filterNot { it.id == id })
    }

    /** Rotate each attempted card behind the other cards, even when the learner wants to try again. */
    @Synchronized
    fun review(id: String, known: Boolean) {
        val all = state.value
        val card = all.find { it.id == id } ?: return
        val reviewed = card.copy(
            reviewCount = card.reviewCount + 1,
            knownCount = card.knownCount + if (known) 1 else 0,
        )
        persist(all.filterNot { it.id == id } + reviewed)
    }

    private fun read(): List<WordCard> {
        if (!file.exists()) return emptyList()
        return DataInputStream(file.inputStream().buffered()).use { input ->
            require(input.readInt() == FORMAT) { "Unrecognized word card format." }
            val count = input.readInt()
            require(count in 0..MAX_CARDS)
            val cards = List(count) {
                WordCard(
                    id = input.readUTF(), term = input.readUTF(), translation = input.readUTF(),
                    example = input.readUTF(), sourceLanguage = input.readUTF(), targetLanguage = input.readUTF(),
                    reviewCount = input.readInt(), knownCount = input.readInt(),
                )
            }
            require(input.read() == -1 && cards.map { it.id }.toSet().size == count)
            cards
        }
    }

    private fun persist(next: List<WordCard>) {
        if (next == state.value) return
        // Keep the previous deck intact on a failed write. The temporary file is also outside backup.
        val pending = Files.createTempFile(directory.toPath(), "word-cards-", ".tmp")
        try {
            DataOutputStream(Files.newOutputStream(pending).buffered()).use { output ->
                output.writeInt(FORMAT)
                output.writeInt(next.size)
                for (card in next) {
                    output.writeUTF(card.id)
                    output.writeUTF(card.term)
                    output.writeUTF(card.translation)
                    output.writeUTF(card.example)
                    output.writeUTF(card.sourceLanguage)
                    output.writeUTF(card.targetLanguage)
                    output.writeInt(card.reviewCount)
                    output.writeInt(card.knownCount)
                }
            }
            Files.move(pending, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            state.value = next
        } finally {
            Files.deleteIfExists(pending)
        }
    }
}
