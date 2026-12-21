package com.sal7one.hearth.quest

import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.random.Random

data class RoomQuestion(val card: WordCard, val choices: List<String>) {
    val room: String? get() = RoomWords.room(card)
}

@ConsistentCopyVisibility
data class DailyRound internal constructor(
    val language: String,
    val questions: List<RoomQuestion>,
    val answered: Int,
    val correct: Int,
    val streak: Int,
    val practice: Boolean,
    internal val day: Long,
    internal val number: Int,
) {
    val current: RoomQuestion? get() = questions.getOrNull(answered)
    val complete: Boolean get() = answered == questions.size
}

/** Only ids and scores persist. Never retain the text of a removed card in history. */
internal data class RoundPlan(
    val day: Long, val number: Int, val ids: List<String>, val answered: Int = 0, val correct: Int = 0,
) {
    init {
        require(ids.size == SIZE && ids.distinct().size == SIZE && answered in 0..SIZE && correct in 0..answered)
    }

    fun display(language: String, available: Map<String, WordCard>, streak: Int): DailyRound {
        val builtins = RoomWords.forLanguage(language)
        val questions = ids.mapIndexed { index, id ->
            val card = available.getValue(id)
            val random = Random(day xor number.toLong().shl(32) xor id.hashCode().toLong() xor index.toLong())
            // Wrong choices come from the same room when possible. Exclude alternative translations
            // of the prompt and never show a duplicated answer from the learner's own collection.
            val room = RoomWords.room(card)
            val peers = if (card.imported) available.values.filter { it.imported }.shuffled(random) else emptyList()
            val alternatives = (peers + builtins.shuffled(random))
                .filterNot { it.term.equals(card.term, true) || it.translation.equals(card.translation, true) }
                .sortedByDescending { RoomWords.room(it) == room }.distinctBy { it.translation.lowercase() }
                .take(2).map { it.translation }
            RoomQuestion(card, (alternatives + card.translation).shuffled(random))
        }
        return DailyRound(language, questions, answered, correct, streak, number != 0, day, number)
    }

    companion object {
        const val SIZE = 5

        fun create(
            day: Long, number: Int, language: String, available: Map<String, WordCard>,
            pinnedIds: Set<String>, missed: List<String>, previous: List<String>,
        ): RoundPlan {
            val random = Random(day xor number.toLong().shl(32) xor language.hashCode().toLong())
            val selected = mutableListOf<WordCard>()
            fun add(card: WordCard) {
                if (selected.size < SIZE && selected.none {
                        it.term.equals(card.term, true) || it.translation.equals(card.translation, true)
                    }) selected += card
            }
            pinnedIds.mapNotNull(available::get).shuffled(random).take(2).forEach(::add)
            missed.mapNotNull(available::get).take(2).forEach(::add)
            val saved = available.values.filterNot { it.id.startsWith("seed:") }.shuffled(random)
                .sortedWith(compareBy({ it.id in previous }, { it.reviewCount }))
            // A large imported deck must not crowd out the learner's handwritten labels.
            saved.firstOrNull { !it.imported }?.let(::add)
            saved.firstOrNull { it.imported }?.let(::add)
            if (selected.size < 2) saved.take(2).forEach(::add)
            val rooms = RoomWords.forLanguage(language).shuffled(random)
                .sortedBy { it.id in previous }.groupBy(RoomWords::room).values
            // Visit different rooms before using a second word from the same room.
            rooms.forEach { add(it.first()) }
            rooms.forEach { it.forEach(::add) }
            return RoundPlan(day, number, selected.map { it.id })
        }
    }
}

internal data class GameProgress(
    val lastCompleted: Long? = null,
    val streak: Int = 0,
    val missed: List<String> = emptyList(),
    val rounds: Map<String, RoundPlan> = emptyMap(),
) {
    fun streakToday(day: Long) = if (lastCompleted == day || lastCompleted == day - 1) streak else 0

    fun remember(id: String, known: Boolean): GameProgress {
        val remaining = missed - id
        return copy(missed = if (known) remaining else (listOf(id) + remaining).take(MAX_MISSED))
    }

    fun record(key: String, plan: RoundPlan): GameProgress {
        val next = copy(rounds = rounds + (key to plan))
        if (plan.number != 0 || plan.answered != RoundPlan.SIZE || lastCompleted == plan.day) return next
        return next.copy(lastCompleted = plan.day, streak = streakToday(plan.day) + 1)
    }

    fun write(output: DataOutputStream) {
        output.writeLong(lastCompleted ?: Long.MIN_VALUE)
        output.writeInt(streak)
        output.writeInt(missed.size)
        missed.forEach(output::writeUTF)
        output.writeInt(rounds.size)
        for ((key, plan) in rounds) {
            output.writeUTF(key)
            output.writeLong(plan.day)
            output.writeInt(plan.number)
            output.writeInt(plan.answered)
            output.writeInt(plan.correct)
            plan.ids.forEach(output::writeUTF)
        }
    }

    companion object {
        private const val MAX_MISSED = 32
        fun read(input: DataInputStream): GameProgress {
            val completed = input.readLong().takeUnless { it == Long.MIN_VALUE }
            val streak = input.readInt().also { require(it >= 0) }
            val missed = List(input.readInt().also { require(it in 0..MAX_MISSED) }) { input.readUTF() }
            val count = input.readInt().also { require(it in 0..RoomWords.languages.size * 2) }
            val rounds = buildMap {
                repeat(count) {
                    val key = input.readUTF()
                    val day = input.readLong()
                    val number = input.readInt()
                    val answered = input.readInt()
                    val correct = input.readInt()
                    put(key, RoundPlan(day, number, List(RoundPlan.SIZE) { input.readUTF() }, answered, correct))
                }
            }
            return GameProgress(completed, streak, missed, rounds)
        }
    }
}
