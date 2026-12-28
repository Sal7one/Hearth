package com.sal7one.hearth.quest

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sal7one.hearth.core.live.LiveReplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.time.LocalDate

internal interface RoomControls {
    fun recenter(distance: Float)
    fun lock(locked: Boolean)
    fun place(id: String)
    fun pin()
    fun hide()
    fun restore(id: String)
    fun forget(id: String)
    fun prune(ids: Set<String>)
    fun requestCamera()
    fun requestMic()
    fun authorizeLive(follow: Boolean): Boolean = false
    fun headAim(): androidx.compose.ui.geometry.Offset? = null
    fun liveLayout(enabled: Boolean) {}
    fun camera(active: Boolean, hasText: Boolean)
    fun chooseDeck()
    fun chooseSpeech(profileId: String) {}
    fun scan(capture: Boolean) {}
    fun seat(index: Int): Boolean = false
    fun clearSeats() {}
    fun showSeats(visible: Boolean) {}
    fun speechWindow(speaking: Boolean) {}
    /** Build the dream again after it failed to load. */
    fun reopenDream() {}
}

internal enum class Page { Room, Listen, Game, Tutor, Label, Review }
internal enum class Lines { Both, English, Target }
internal enum class Overlay { Settings, Sizes, Languages, Plugins, Services, Speech, Voice, LiveSetup }
internal val languageNames = mapOf("es" to "Spanish", "zh" to "Chinese", "ru" to "Russian", "ar" to "Arabic")
internal val languageScripts = mapOf("es" to "Español", "zh" to "中文", "ru" to "Русский", "ar" to "العربية")
internal data class Feedback(val card: WordCard, val right: Boolean)

internal class QuestDesk(
    private val scope: CoroutineScope,
    val replay: LiveReplay,
    val room: RoomControls,
    val voice: Pronunciation,
    initialLanguage: String = "es",
    initialSizes: PanelSizes = PanelSizes(),
    private val onSizesChanged: (PanelSizes) -> Unit = {},
    private val rememberLanguage: (String) -> Unit = {},
    initialHeadAim: Boolean = false,
    private val rememberHeadAim: (Boolean) -> Unit = {},
    initialLines: Lines = Lines.Both,
    private val rememberLines: (Lines) -> Unit = {},
    initialFaceFollow: Boolean = true,
    private val rememberFaceFollow: (Boolean) -> Unit = {},
    initialDream: Boolean = true,
    private val rememberDream: (Boolean) -> Unit = {},
    initialMusic: Boolean = true,
    private val rememberMusic: (Boolean) -> Unit = {},
    private val readLanterns: (language: String) -> List<String> = { emptyList() },
    private val rememberLanterns: (language: String, ids: List<String>) -> Unit = { _, _ -> },
    val speechLibrary: SpeechLibrary? = null,
    initialSpeech: HeadsetSpeech = HeadsetSpeech.Vosk,
    private val rememberSpeech: (HeadsetSpeech) -> Unit = {},
) {
    var store by mutableStateOf<WordCards?>(null)
    var status by mutableStateOf("")
    var page by mutableStateOf(if (initialHeadAim) Page.Listen else Page.Room)
    var headAim by mutableStateOf(initialHeadAim)
        private set
    val people = People()
    var showPeople by mutableStateOf(false)
    var scanState by mutableStateOf(RoomScanState())
    var language by mutableStateOf(initialLanguage.takeIf { it in RoomWords.languages } ?: "es")
        private set
    val target get() = languageNames.getValue(language)
    var overlay by mutableStateOf<Overlay?>(null)
        private set
    var locked by mutableStateOf(false)
    var distance by mutableStateOf(1.5f)
    var sizes by mutableStateOf(initialSizes)
        private set
    var font by mutableStateOf(32)
    var contrast by mutableStateOf(false)
    private var displayLines by mutableStateOf(initialLines)
    var lines: Lines
        get() = displayLines
        set(value) {
            displayLines = value
            rememberLines(value)
        }
    var placedId by mutableStateOf<String?>(null)
    var pins by mutableStateOf(emptySet<String>())
    var busy by mutableStateOf(false)
    var editing by mutableStateOf<String?>(null)
    var term by mutableStateOf("")
    var translation by mutableStateOf("")
    var example by mutableStateOf("")
    var pinyin by mutableStateOf("")
    var showLibrary by mutableStateOf(true)
    var revealed by mutableStateOf(false)
    var confirmDelete by mutableStateOf(false)
    var round by mutableStateOf<DailyRound?>(null)
    var feedback by mutableStateOf<Feedback?>(null)
    var sessionEpoch by mutableStateOf(0)
    var followFace by mutableStateOf(false)
    val live = HandsFree(scope, room).apply { follow = initialFaceFollow; headset = initialSpeech }
    fun chooseHeadsetSpeech(choice: HeadsetSpeech) {
        live.headset = choice
        rememberSpeech(choice)
    }
    var configureSpeech by mutableStateOf(SpeechProvider.OpenAI)
    val speech = androidx.compose.runtime.mutableStateMapOf<SpeechProvider, SpeechConnection>()
    private var trackingState by mutableStateOf(FaceState.OFF)
    var faceState: FaceState
        get() = trackingState
        set(value) {
            if (value != trackingState) live.onFaceState(value)
            trackingState = value
        }
    var phraseMode by mutableStateOf(false)
    var caption by mutableStateOf<ShortCaption?>(null)
    var snapshot by mutableStateOf<AnkiSnapshot?>(null)
    var conversation by mutableStateOf<TutorConversation?>(null)
    var translator by mutableStateOf<LabelTranslator?>(null)
    private var translationJob: Job? = null
    var translating by mutableStateOf(false)
        private set

    var dream by mutableStateOf(initialDream)
        private set
    var music by mutableStateOf(initialMusic)
        private set
    var hot by mutableStateOf(false)
    var tutorMood by mutableStateOf(PipMood.Idle)
    var sky by mutableStateOf(Sky())
        private set
    var lantern by mutableStateOf<WordCard?>(null)
        private set
    private var cheerUntil = 0L

    fun switchDream() {
        dream = !dream
        rememberDream(dream)
        if (dream) room.reopenDream()
        status = when {
            !dream -> "Back in your room."
            hot -> "The dream opens once the headset cools."
            else -> "Drifting off… Live, scanning and marked items bring your room back."
        }
    }

    fun switchMusic() {
        music = !music
        rememberMusic(music)
    }

    /** Words already known light the sky before anything new is learned. */
    fun gatherSky() {
        val cards = store?.cards?.value.orEmpty().filter { it.targetLanguage == language }
        val kept = readLanterns(language).filter { id ->
            cards.any { it.id == id } || RoomWords.byId(id)?.targetLanguage == language
        }
        sky = sky.copy(lanterns = (cards.filter { it.knownCount > 0 }.map { it.id } + kept).distinct().takeLast(Sky.MAX))
    }

    private fun celebrate(card: WordCard) {
        if (card.targetLanguage != language) return
        sky = sky.learn(card.id)
        cheerUntil = SystemClock.elapsedRealtime() + 2_000
        rememberLanterns(language, sky.lanterns)
    }

    fun openLantern(id: String) {
        val card = store?.cards?.value?.find { it.id == id } ?: RoomWords.byId(id) ?: return
        lantern = card
        // A stray pointer ray must never start a paid voice. The label keeps its own button.
        if (voice.network == null && tutorMood != PipMood.Listen) voice.speak(card.translation, card.targetLanguage)
    }

    fun closeLantern() { lantern = null }

    fun dreamWish(): DreamWish {
        val real = roomNeeded(page, live.active, page == Page.Room && showPeople && overlay == null, scanState.busy, placedId != null)
        val speaking = voice.playing.value
        return DreamWish(
            open = dream && !hot && !real,
            pipVisits = page == Page.Tutor && !hot,
            mood = pipMood(tutorMood, speaking, SystemClock.elapsedRealtime() < cheerUntil),
            music = music,
            silent = live.active || people.listening || tutorMood == PipMood.Listen,
            hushed = speaking,
            lanterns = sky.lanterns,
            sparks = sky.sparks,
        )
    }

    val challenge get() = feedback?.card ?: round?.current?.card

    fun toggleHeadAim() {
        headAim = !headAim
        rememberHeadAim(headAim)
        status = if (headAim) "Listen opens first. Aim at Start or Stop for 2 seconds." else "Head aim off."
    }

    fun setLiveFollow(enabled: Boolean) {
        live.follow = enabled
        rememberFaceFollow(enabled)
    }

    fun resize(next: PanelSizes) {
        if (next == sizes) return
        sizes = next
        onSizesChanged(next)
    }

    fun suspendSession() {
        live.stop()
        room.speechWindow(false)
        people.resetSpeech()
        caption = null
        replay.pause()
        voice.stop()
        room.camera(false, false)
        translationJob?.cancel()
        sessionEpoch++
    }

    /** A new wearer must never inherit credentials, even from an unsubmitted form. */
    fun clearConnections() {
        suspendSession()
        speechLibrary?.cancel()
        speech.clear()
        voice.useNetwork(null)
        live.provider = null
        live.useService = false
        translator = null
        conversation = null
        if (overlay in setOf(Overlay.Speech, Overlay.Voice, Overlay.Services, Overlay.LiveSetup)) {
            overlay = null
        }
        status = ""
    }

    fun show(next: Overlay?) {
        suspendSession()
        overlay = next
        confirmDelete = false
        if (next != Overlay.Plugins) snapshot = null
        status = ""
    }

    fun open(next: Page) {
        if (busy) return
        show(null)
        if (next != page) {
            phraseMode = false
            if (page == Page.Listen) replay.stop()
            hide()
        }
        page = next
        revealed = false
        if (page == Page.Label) showLibrary = true
    }

    fun switchLanguage(code: String) {
        if (busy || code !in RoomWords.languages) return
        show(null)
        if (language == code) return
        replay.stop()
        hide()
        language = code
        rememberLanguage(code)
        lantern = null
        gatherSky()
        feedback = null
        round = null
        revealed = false
        fill(null)
        showLibrary = true
    }

    private fun fill(card: WordCard?) {
        editing = card?.takeUnless { it.imported || it.id.startsWith("seed:") }?.id
        term = card?.term.orEmpty()
        translation = card?.translation.orEmpty()
        example = card?.example.orEmpty()
        pinyin = card?.pinyin.orEmpty()
    }

    fun edit(card: WordCard?) {
        if (busy) return
        open(Page.Label)
        fill(card)
        showLibrary = false
    }

    private fun <T> write(change: WordCards.() -> T, after: (T) -> Unit) {
        val deck = store ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { deck.change() }
                busy = false
                after(result)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                status = if (error is IllegalArgumentException) error.message.orEmpty() else "Could not read or save this change."
            } finally { busy = false }
        }
    }

    fun loadRound(practice: Boolean = false) {
        val code = language
        val marks = pins
        write({ if (practice) practice(code, marks) else round(code, marks) }) {
            feedback = null
            round = it
            status = ""
        }
    }

    fun checkDay() {
        if (round?.day != LocalDate.now().toEpochDay()) invalidateGame()
    }

    private fun invalidateGame() {
        round = null
        feedback = null
    }

    fun answer(choice: String) {
        val game = round ?: return
        val card = game.current?.card ?: return
        if (feedback != null) return
        if (game.day != LocalDate.now().toEpochDay()) return loadRound()
        write({ answer(game, choice) }) {
            feedback = if (it.answered == game.answered + 1) Feedback(card, card.translation == choice) else null
            round = it
            if (feedback?.right == true) celebrate(card)
        }
    }

    fun save(place: Boolean) {
        val en = term
        val translated = translation
        val sample = example
        val reading = pinyin
        val id = editing
        val code = language
        write({ save(en, translated, sample, id, code, reading) }) { card ->
            invalidateGame()
            fill(null)
            open(Page.Review)
            revealed = true
            status = "Saved on this headset."
            if (place) place(card)
        }
    }

    fun place(card: WordCard) {
        placedId = card.id
        room.place(card.id)
    }

    private fun hide() {
        if (placedId != null) room.hide()
        placedId = null
    }

    fun focus(id: String?) {
        if (id == placedId) return
        hide()
        if (id != null && id in pins) {
            placedId = id
            room.restore(id)
        }
    }

    fun detach() {
        val id = placedId ?: return
        room.forget(id)
        placedId = null
    }

    fun grade(card: WordCard, known: Boolean) {
        voice.stop()
        write({ review(card.id, known) }) {
            if (known) celebrate(card)
            revealed = false
            confirmDelete = false
            status = if (known) "Marked as known." else "Keep practising."
        }
    }

    fun remove(card: WordCard) {
        if (card.imported) return
        voice.stop()
        write({ remove(card.id) }) {
            room.forget(card.id)
            if (placedId == card.id) placedId = null
            if (editing == card.id) fill(null)
            invalidateGame()
            gatherSky()
            revealed = false
            confirmDelete = false
            status = "Card removed."
        }
    }

    fun previewDeck(input: () -> InputStream?) {
        write({ requireNotNull(input()) { "Cannot open this file." }.use(AnkiSnapshot::read) }) {
            if (overlay == Overlay.Plugins) {
                snapshot = it
                status = "Check the language and number of notes before replacing."
            }
        }
    }

    fun applyDeck(deck: AnkiSnapshot) {
        write({ replaceImported(deck.language, deck.cards) }) { count ->
            val saved = store?.cards?.value.orEmpty().mapTo(hashSetOf()) { it.id }
            room.prune(pins.filterTo(hashSetOf()) { it !in saved && RoomWords.byId(it) == null })
            hide()
            invalidateGame()
            switchLanguage(deck.language)
            gatherSky()
            open(Page.Review)
            status = "Anki · $count ${if (count == 1) "note" else "notes"} in $target. Local cards kept."
        }
    }

    fun translate() {
        val service = translator ?: return
        val text = term.trim()
        if (text.isEmpty() || translating) return
        val code = language
        translating = true
        translationJob = scope.launch {
            try {
                val result = service.translate(text, code)
                if (term.trim() == text && language == code && page == Page.Label && overlay == null) {
                    require(result.isNotBlank() && result.length <= WordCards.MAX_TRANSLATION)
                    translation = result
                    pinyin = ""
                    status = "Check the translation before saving."
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                status = (e as? ServiceFailure)?.message ?: "Translation failed. Check the address and language."
            } finally { translating = false }
        }
    }
}
