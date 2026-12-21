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
import java.time.LocalDate
import java.util.UUID

/** A vocabulary entry can outlive its room placement. Only the learner's confirmed words belong here. */
data class WordCard(
    val id: String,
    val term: String,
    val translation: String,
    val example: String = "",
    val sourceLanguage: String = "en",
    val targetLanguage: String = "es",
    val reviewCount: Int = 0,
    val knownCount: Int = 0,
    val pinyin: String = "",
) {
    init {
        require(id.isNotBlank() && id.length <= 128)
        require(sourceLanguage == "en" && targetLanguage in RoomWords.languages)
        require(term.isNotBlank() && term.length <= WordCards.MAX_TERM) { "Enter a short English word or phrase." }
        require(translation.isNotBlank() && translation.length <= WordCards.MAX_TRANSLATION) { "Enter a short translation." }
        require(example.length <= WordCards.MAX_EXAMPLE) { "Shorten the example." }
        require(pinyin.length <= WordCards.MAX_PINYIN && (targetLanguage == "zh" || pinyin.isEmpty())) { "Check the pinyin." }
        require(knownCount in 0..reviewCount)
    }

    val imported: Boolean get() = id.startsWith("anki-")
    internal fun graded(known: Boolean) = copy(reviewCount = reviewCount + 1, knownCount = knownCount + if (known) 1 else 0)
}

/** One store shared by the Quest panels. Persist each explicit change before publishing it to the UI. */
class WordCards internal constructor(private val directory: File, private val today: () -> LocalDate = { LocalDate.now() }) {
    constructor(context: Context) : this(context.noBackupFilesDir)

    companion object {
        const val MAX_CARDS = 256
        const val MAX_IMPORTED = 1000 // per language
        const val MAX_TERM = 120
        const val MAX_TRANSLATION = 120
        const val MAX_EXAMPLE = 240
        const val MAX_PINYIN = 240
        private const val ARABIC_FORMAT = 0x48435731 // HCW1
        private const val FORMAT = 0x48435732 // HCW2
    }

    private val file = File(directory, "word-cards.bin")
    private var progress = GameProgress()
    private val state = MutableStateFlow(read())
    val cards: StateFlow<List<WordCard>> = state.asStateFlow()

    @Synchronized
    fun save(
        term: String, translation: String, example: String, id: String? = null,
        targetLanguage: String? = null, pinyin: String? = null,
    ): WordCard {
        val all = state.value
        val previous = id?.let { key ->
            requireNotNull(all.find { it.id == key }) { "This card has been removed." }
        }
        val language = targetLanguage ?: previous?.targetLanguage ?: "es"
        val reading = pinyin?.trim() ?: previous?.takeIf {
            it.translation == translation.trim() && language == "zh"
        }?.pinyin.orEmpty()
        val card = WordCard(id ?: UUID.randomUUID().toString(), term.trim(), translation.trim(), example.trim(),
            targetLanguage = language, pinyin = reading,
            reviewCount = previous?.reviewCount ?: 0, knownCount = previous?.knownCount ?: 0)
        persist(listOf(card) + all.filterNot { it.id == card.id })
        return card
    }

    /** Merge by stable id. A snapshot additionally removes vanished Anki entries in just one language. */
    @Synchronized fun upsert(cards: List<WordCard>): Int = merge(cards, null)

    @Synchronized fun replaceImported(language: String, cards: List<WordCard>): Int {
        require(language in RoomWords.languages && cards.all { it.imported && it.targetLanguage == language })
        require(cards.size <= MAX_IMPORTED) { "Choose a deck with at most $MAX_IMPORTED cards." }
        return merge(cards, language)
    }

    private fun merge(incoming: List<WordCard>, snapshot: String?): Int {
        val old = state.value.associateBy { it.id }
        val ids = incoming.map { it.id }.toSet()
        require(ids.size == incoming.size) { "The deck contains duplicate IDs." }
        val updates = incoming.map { card ->
            val previous = old[card.id] ?: return@map card
            require(previous.targetLanguage == card.targetLanguage) { "This ID belongs to another language." }
            card.copy(reviewCount = previous.reviewCount, knownCount = previous.knownCount)
        }
        persist(updates + state.value.filterNot { it.id in ids || (it.imported && it.targetLanguage == snapshot) })
        return incoming.size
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
        persist(all.filterNot { it.id == id } + card.graded(known), progress.remember(id, known))
    }

    /** A daily round resumes in place. A practice round is fresh and never increases the streak. */
    @Synchronized fun round(language: String, pinnedIds: Set<String> = emptySet()): DailyRound =
        openRound(language, pinnedIds, practice = false)

    @Synchronized fun practice(language: String, pinnedIds: Set<String> = emptySet()): DailyRound =
        openRound(language, pinnedIds, practice = true)

    private fun available(language: String) = (state.value.filter { it.targetLanguage == language } +
        RoomWords.forLanguage(language)).associateBy { it.id }

    private fun openRound(language: String, pinnedIds: Set<String>, practice: Boolean): DailyRound {
        val day = today().toEpochDay()
        val key = if (practice) "practice-$language" else language
        val pool = available(language)
        val old = progress.rounds[key]
        val changedBeforeStart = old != null && old.answered == 0 && (
            (old.ids.none { it in pinnedIds } && pinnedIds.any(pool::containsKey)) ||
                (old.ids.all { it.startsWith("seed:") } && pool.values.any { !it.id.startsWith("seed:") })
        )
        val plan = if (!practice && old?.day == day && !changedBeforeStart) repair(old, pool, language) else {
            val number = if (practice) (old?.number ?: 0) + 1 else 0
            val previous = old?.ids ?: progress.rounds[language]?.ids.orEmpty()
            RoundPlan.create(day, number, language, pool, pinnedIds, progress.missed, previous)
        }
        persist(state.value, progress.record(key, plan))
        return plan.display(language, pool, progress.streakToday(day))
    }

    /** Replace vanished imports with unused room words without restarting a partly answered round. */
    private fun repair(plan: RoundPlan, pool: Map<String, WordCard>, language: String): RoundPlan {
        if (plan.ids.all(pool::containsKey)) return plan
        val used = plan.ids.mapNotNull(pool::get).map { it.term.lowercase() }.toMutableSet()
        val ids = plan.ids.map { id ->
            if (pool.containsKey(id)) id else RoomWords.forLanguage(language).first { used.add(it.term.lowercase()) }.id
        }
        return plan.copy(ids = ids)
    }

    @Synchronized fun answer(round: DailyRound, choice: String): DailyRound {
        val day = today().toEpochDay()
        require(day == round.day) { "Open today's round to continue." }
        val key = if (round.practice) "practice-${round.language}" else round.language
        val pool = available(round.language)
        val plan = repair(progress.rounds.getValue(key), pool, round.language)
        val current = plan.display(round.language, pool, progress.streakToday(day))
        val question = current.current ?: return current
        // A double tap or a refreshed deck must never grade a different word.
        if (round.number != plan.number || round.answered != plan.answered || round.current != question) return current
        require(choice in question.choices) { "Pick one of the three answers." }
        val known = choice == question.card.translation
        val next = plan.copy(answered = plan.answered + 1, correct = plan.correct + if (known) 1 else 0)
        val graded = question.card.graded(known)
        val updated = state.value.map { if (it.id == graded.id) graded else it }
        persist(updated, progress.remember(question.card.id, known).record(key, next))
        val questions = current.questions.map {
            if (it.card.id == graded.id && !graded.id.startsWith("seed:")) it.copy(card = graded) else it
        }
        return current.copy(questions = questions, answered = next.answered, correct = next.correct, streak = progress.streakToday(day))
    }

    private fun validate(cards: List<WordCard>) {
        require(cards.count { !it.imported } <= MAX_CARDS) { "Remove a card before adding another." }
        require(cards.filter { it.imported }.groupingBy { it.targetLanguage }.eachCount().values.all { it <= MAX_IMPORTED }) {
            "Choose a deck with at most $MAX_IMPORTED cards."
        }
        require(cards.none { it.id.startsWith("seed:") } && cards.map { it.id }.toSet().size == cards.size)
    }

    private fun read(): List<WordCard> {
        if (!file.exists()) return emptyList()
        return DataInputStream(file.inputStream().buffered()).use { input ->
            val version = input.readInt()
            require(version == FORMAT || version == ARABIC_FORMAT) { "Unrecognized word card format." }
            val count = input.readInt()
            require(count in 0..MAX_CARDS + MAX_IMPORTED * RoomWords.languages.size)
            val cards = List(count) {
                WordCard(
                    id = input.readUTF(), term = input.readUTF(), translation = input.readUTF(),
                    example = input.readUTF(), sourceLanguage = input.readUTF(), targetLanguage = input.readUTF(),
                    reviewCount = input.readInt(), knownCount = input.readInt(),
                    pinyin = if (version == FORMAT) input.readUTF() else "",
                )
            }
            validate(cards)
            if (version == FORMAT) progress = GameProgress.read(input)
            require(input.read() == -1)
            cards
        }
    }

    private fun persist(next: List<WordCard>, game: GameProgress = progress) {
        if (next == state.value && game == progress) return
        validate(next)
        val ids = next.mapTo(mutableSetOf()) { it.id }
        val updated = game.copy(missed = game.missed.filter { it.startsWith("seed:") || it in ids })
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
                    output.writeUTF(card.pinyin)
                }
                updated.write(output)
            }
            Files.move(pending, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            progress = updated
            state.value = next
        } finally {
            Files.deleteIfExists(pending)
        }
    }
}
