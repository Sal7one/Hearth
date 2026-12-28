package com.sal7one.hearth.quest

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.PowerManager
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import com.meta.spatial.compose.ComposeFeature
import com.meta.spatial.compose.ComposeViewPanelRegistration
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.mruk.MRUKFeature
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.DpPerMeterDisplayOptions
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.vr.LocomotionSystem
import com.meta.spatial.vr.VRFeature
import com.sal7one.hearth.core.live.LiveReplay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HearthQuestActivity : AppSystemActivity(), RoomControls {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mruk: MRUKFeature
    private var room: RoomPlacement? = null
    private var scanner: RoomScanner? = null
    private var dream: DreamWorld? = null
    private var pendingScan: Boolean? = null
    private var resumed = false
    private var vrPaused = false
    private var unmounted = false
    private val present get() = resumed && !vrPaused && !unmounted
    private var pinRequest: String? = null
    private var speechRequest: HeadsetSpeech? = null
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val heatListener = PowerManager.OnThermalStatusChangedListener { level ->
        // Cool down properly before drawing a whole world again, or it would open and close at the edge.
        desk.hot = level >= PowerManager.THERMAL_STATUS_SEVERE || (desk.hot && level >= PowerManager.THERMAL_STATUS_MODERATE)
        if (level >= PowerManager.THERMAL_STATUS_SEVERE && desk.live.active) {
            desk.live.stop("Live stopped while the headset cools.")
        } else if (level >= PowerManager.THERMAL_STATUS_SEVERE && desk.followFace) {
            desk.followFace = false
            camera(false, false)
            desk.status = "Face follow stopped while the headset cools."
        }
    }
    private val desk: QuestDesk by lazy {
        val replay = LiveReplay(scope) { assets.open("session.jsonl").bufferedReader(Charsets.UTF_8).use { it.readLines() } }
        val prefs = getSharedPreferences("practice", MODE_PRIVATE)
        QuestDesk(scope, replay, this, Pronunciation(this) { message -> runOnUiThread { desk.status = message } },
            initialLanguage = prefs.getString("target", "es").orEmpty(),
            initialSizes = PanelSizes.read(prefs),
            onSizesChanged = { sizes ->
                room?.resize(sizes)
                sizes.save(prefs)
            },
            rememberLanguage = { code -> prefs.edit().putString("target", code).apply() },
            initialHeadAim = prefs.getBoolean("live.headAim", false),
            rememberHeadAim = { prefs.edit().putBoolean("live.headAim", it).apply() },
            initialLines = Lines.entries.find { it.name == prefs.getString("caption.lines", null) } ?: Lines.Both,
            rememberLines = { prefs.edit().putString("caption.lines", it.name).apply() },
            initialFaceFollow = prefs.getBoolean("live.follow", true),
            rememberFaceFollow = { prefs.edit().putBoolean("live.follow", it).apply() },
            speechLibrary = SpeechLibrary(scope, noBackupFilesDir),
            initialSpeech = HeadsetSpeech.entries.find { it.profile?.id == prefs.getString("live.headset", null) }
                ?: HeadsetSpeech.Vosk,
            rememberSpeech = { prefs.edit().putString("live.headset", it.profile?.id).apply() },
            initialDream = prefs.getBoolean("dream.open", true),
            rememberDream = { prefs.edit().putBoolean("dream.open", it).apply() },
            initialMusic = prefs.getBoolean("dream.music", true),
            rememberMusic = { prefs.edit().putBoolean("dream.music", it).apply() },
            readLanterns = { code -> prefs.getString("dream.lanterns.$code", "").orEmpty().lines().filter(String::isNotBlank) },
            rememberLanterns = { code, ids -> prefs.edit().putString("dream.lanterns.$code", ids.joinToString("\n")).apply() },
        )
    }

    override fun registerFeatures(): List<SpatialFeature> {
        mruk = MRUKFeature(this, systemManager)
        return listOf(VRFeature(this, handMicrogestureLocomotion = false), ComposeFeature(), mruk)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        systemManager.findSystem<LocomotionSystem>().enableLocomotion(false)
        scene.enablePassthrough(true)
        power.addThermalStatusListener(mainExecutor, heatListener)
        scope.launch { desk.speechLibrary?.refresh() }
        scope.launch {
            while (true) {
                if (resumed && desk.page == Page.Room && desk.overlay == null && !desk.showPeople) {
                    scanner?.let { it.update(); desk.scanState = it.state }
                }
                delay(200)
            }
        }
        scope.launch {
            val store = withContext(Dispatchers.IO) { runCatching { WordCards(applicationContext) }.getOrNull() }
            desk.store = store
            desk.gatherSky()
            if (store == null) desk.status = "Could not open your word cards."
            restorePlacement()
        }
    }

    override fun onSceneReady() {
        super.onSceneReady()
        desk.live.stop()
        scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
        room?.close()
        scanner?.close()
        scanner = RoomScanner(this, mruk)
        desk.scanState = RoomScanState()
        desk.people.reset()
        room = RoomPlacement(this, mruk, R.id.caption_panel, R.id.word_panel, R.id.face_panel, desk.sizes) { message ->
            runOnUiThread { desk.status = message }
        }
        room?.onFaceState = { state -> runOnUiThread { desk.faceState = state } }
        room?.onPinsChanged = { ids -> desk.pins = ids }
        room?.onEstimate = { index ->
            if (desk.people.listening && desk.people.manual == null && index in desk.people.placed) desk.people.estimate = index
        }
        openDream()
        recenter(desk.distance)
        lock(desk.locked)
        restorePlacement()
    }

    private fun openDream() {
        dream?.close()
        dream = DreamWorld(this, R.id.lantern_panel,
            wish = { desk.dreamWish().let { if (present) it else it.copy(music = false) } },
            onLantern = { id -> runOnUiThread { desk.openLantern(id) } },
            onLabelHidden = { runOnUiThread { desk.closeLantern() } },
        ) { message -> runOnUiThread { desk.status = message } }
    }
    override fun reopenDream() { if (dream?.broken == true) openDream() }

    private fun restorePlacement() {
        val placement = room ?: return
        val saved = desk.store?.cards?.value?.mapTo(hashSetOf()) { it.id } ?: return
        placement.forgetLabels(placement.savedCardIds.filterTo(hashSetOf()) { it !in saved && RoomWords.byId(it) == null })
        desk.pins = placement.savedCardIds
        val id = desk.placedId
        if (id in desk.pins && id != null) restore(id)
    }

    override fun registerPanels(): List<PanelRegistration> = listOf(
        panel(R.id.caption_panel, PanelKind.Desk) { HearthPanel(desk) },
        panel(R.id.face_panel, PanelKind.Face) { FaceSubtitle(desk) },
        panel(R.id.word_panel, PanelKind.Word) { WordPanel(desk) },
        panel(R.id.lantern_panel, PanelKind.Word) { LanternLabel(desk) },
        panel(R.id.seat_one, PanelKind.Face) { SeatSubtitle(desk, 0) },
        panel(R.id.seat_two, PanelKind.Face) { SeatSubtitle(desk, 1) },
        panel(R.id.seat_three, PanelKind.Face) { SeatSubtitle(desk, 2) },
    )

    private fun panel(id: Int, kind: PanelKind, content: @Composable () -> Unit) =
        ComposeViewPanelRegistration(id,
            composeViewCreator = { _, context -> ComposeView(context).apply { setContent(content) } },
            settingsCreator = { UIPanelSettings(
                shape = QuadShapeOptions(width = kind.width, height = kind.height),
                display = DpPerMeterDisplayOptions(dpPerMeter = 1000f),
            ) },
        )

    override fun scan(capture: Boolean) {
        if (checkSelfPermission(SCENE) == PackageManager.PERMISSION_GRANTED) {
            if (capture) { clearSeats(); desk.people.reset() }
            scanner?.scan(capture)
        } else if (pendingScan == null) {
            pendingScan = capture
            requestPermissions(arrayOf(SCENE), REQUEST_SCAN)
        }
    }
    override fun seat(index: Int) = room?.seat(index) == true
    override fun showSeats(visible: Boolean) { room?.showSeats(visible) }
    override fun clearSeats() { room?.clearSeats() }
    override fun speechWindow(speaking: Boolean) { room?.speechWindow(speaking) }
    override fun recenter(distance: Float) {
        room?.recenter(distance)
        dream?.recenter()
    }
    override fun lock(locked: Boolean) { room?.pinCaptions(locked) }
    override fun place(id: String) { room?.placeLabel(id) }
    override fun hide() { pinRequest = null; room?.hideLabel() }
    override fun forget(id: String) = prune(setOf(id))
    override fun prune(ids: Set<String>) {
        if (pinRequest in ids) pinRequest = null
        room?.forgetLabels(ids)
    }
    override fun restore(id: String) {
        if (checkSelfPermission(SCENE) == PackageManager.PERMISSION_GRANTED) room?.restoreLabel(id)
        else desk.status = "Room permission is off. Move and pin the word to enable it."
    }
    override fun requestCamera() {
        if (checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED) desk.followFace = true
        else requestPermissions(arrayOf(HEADSET_CAMERA), REQUEST_CAMERA)
    }

    override fun requestMic() {
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
    }

    override fun liveLayout(enabled: Boolean) { room?.liveLayout(enabled, desk.distance) }

    override fun headAim() = if (present) room?.headAim() else null

    override fun authorizeLive(follow: Boolean): Boolean {
        if (!present || room == null) {
            desk.status = "Wait for headset tracking, then start Live."
            return false
        }
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            desk.status = "Let the headset cool before starting Live."
            return false
        }
        val required = listOfNotNull(Manifest.permission.RECORD_AUDIO, HEADSET_CAMERA.takeIf { follow })
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return true
        requestPermissions(missing.toTypedArray(), REQUEST_LIVE)
        return false
    }

    override fun camera(active: Boolean, hasText: Boolean) {
        val requested = if (desk.live.active) desk.live.microphone && desk.live.follow
            else desk.followFace && (desk.replay.state.value.running || desk.caption != null || desk.people.listening)
        val allowed = active && requested &&
            desk.page == Page.Listen && desk.overlay == null &&
            checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED &&
            power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE
        room?.setFacePlacement(allowed)
        room?.showFaceSubtitle(allowed && hasText)
        if (active && !allowed) desk.faceState = FaceState.UNAVAILABLE
    }

    @Suppress("DEPRECATION")
    override fun chooseDeck() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        try {
            startActivityForResult(intent, REQUEST_FILE)
        } catch (_: ActivityNotFoundException) {
            desk.status = "No local document picker is installed on this headset."
        }
    }

    @Deprecated("Spatial activity uses the platform result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SPEECH) {
            val choice = speechRequest ?: return
            speechRequest = null
            if (resultCode != RESULT_OK) return
            val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
            desk.speechLibrary?.change(choice, SpeechDownload { _, receive ->
                checkNotNull(contentResolver.openInputStream(uri)) { "Cannot open the selected model." }.use(receive)
            })
            return
        }
        if (requestCode != REQUEST_FILE || resultCode != RESULT_OK) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        desk.previewDeck { contentResolver.openInputStream(uri) }
    }

    override fun chooseSpeech(profileId: String) {
        val choice = HeadsetSpeech.entries.find { it.profile?.id == profileId } ?: return
        if (speechRequest != null) return
        speechRequest = choice
        scope.launch {
            // Some Horizon OS installations have no document picker. Look only in our own
            // external files directory and only for the pinned name the wearer just selected.
            val file = withContext(Dispatchers.IO) {
                getExternalFilesDir(null)?.resolve(choice.pack.filename)?.takeIf {
                    java.nio.file.Files.isRegularFile(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
                }
            }
            if (speechRequest != choice) return@launch
            if (file == null) openSpeechPicker()
            else {
                speechRequest = null
                desk.speechLibrary?.change(choice, SpeechDownload { _, receive ->
                    java.nio.file.Files.newInputStream(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS).use(receive)
                })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openSpeechPicker() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            startActivityForResult(intent, REQUEST_SPEECH)
        } catch (_: ActivityNotFoundException) {
            speechRequest = null
            desk.status = "No picker. Copy the listed file to Android/data/$packageName/files/ over USB, then import again."
        }
    }

    override fun pin() {
        if (checkSelfPermission(SCENE) == PackageManager.PERMISSION_GRANTED) room?.pinLabel()
        else if (pinRequest == null) {
            pinRequest = desk.placedId
            requestPermissions(arrayOf(SCENE), REQUEST_SCENE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val allowed = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQUEST_LIVE && desk.page == Page.Listen) {
            val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val camera = checkSelfPermission(HEADSET_CAMERA) == PackageManager.PERMISSION_GRANTED
            if (!camera && HEADSET_CAMERA in permissions) desk.setLiveFollow(false)
            desk.status = when {
                !mic -> "Microphone permission is required for Live."
                !camera && HEADSET_CAMERA in permissions -> "Camera off. Start live to use panel captions."
                else -> "Access ready. Select Start live to begin."
            }
        }
        if (requestCode == REQUEST_SCAN) {
            val requested = pendingScan
            pendingScan = null
            if (allowed && requested != null && desk.page == Page.Room && !desk.showPeople && desk.overlay == null) scan(requested)
            else if (!allowed) desk.status = "Room access denied. People and practice still work."
        }
        if (requestCode == REQUEST_CAMERA) {
            desk.followFace = allowed
            desk.status = if (allowed) "Play the sample to try face follow." else "Camera off. Captions stay on the panel."
        }
        if (requestCode == REQUEST_MIC) {
            desk.status = if (allowed) "Tap the microphone again to speak." else "Microphone off. Type or choose a reply."
        }
        if (requestCode == REQUEST_SCENE) {
            val requested = pinRequest
            pinRequest = null
            if (requested != null && requested == desk.placedId) room?.pinLabel()
        }
    }

    private fun suspendPlayback() {
        desk.suspendSession()
        dream?.rest()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        desk.checkDay()
    }

    override fun onHMDUnmounted() {
        unmounted = true
        speechRequest = null
        desk.clearConnections()
        dream?.rest()
        clearSeats()
        desk.people.reset()
        super.onHMDUnmounted()
    }

    override fun onVRPause() {
        vrPaused = true
        suspendPlayback()
        super.onVRPause()
    }

    override fun onHMDMounted() {
        super.onHMDMounted()
        unmounted = false
    }

    override fun onVRReady() {
        super.onVRReady()
        vrPaused = false
    }

    override fun onPause() {
        resumed = false
        suspendPlayback()
        super.onPause()
    }

    override fun onSpatialShutdown() {
        desk.live.stop()
        dream?.close()
        dream = null
        scanner?.close()
        scanner = null
        desk.scanState = RoomScanState()
        desk.people.reset()
        room?.close()
        room = null
        super.onSpatialShutdown()
    }

    override fun onDestroy() {
        desk.live.stop()
        power.removeThermalStatusListener(heatListener)
        scope.cancel()
        desk.voice.close()
        super.onDestroy()
    }

    private companion object {
        const val SCENE = "com.oculus.permission.USE_SCENE"
        const val REQUEST_SCENE = 304
        const val REQUEST_CAMERA = 305
        const val REQUEST_MIC = 306
        const val REQUEST_FILE = 307
        const val REQUEST_SCAN = 308
        const val REQUEST_LIVE = 309
        const val REQUEST_SPEECH = 310
    }
}
