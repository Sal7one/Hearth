package com.sal7one.hearth.quest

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HearthQuestActivity : AppSystemActivity(), RoomControls {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mruk: MRUKFeature
    private var room: RoomPlacement? = null
    private var pinRequest: String? = null
    private val desk: QuestDesk by lazy {
        val replay = LiveReplay(scope) { assets.open("session.jsonl").bufferedReader(Charsets.UTF_8).use { it.readLines() } }
        QuestDesk(scope, replay, this, Pronunciation(this) { message -> runOnUiThread { desk.status = message } })
    }

    override fun registerFeatures(): List<SpatialFeature> {
        mruk = MRUKFeature(this, systemManager)
        return listOf(VRFeature(this, handMicrogestureLocomotion = false), ComposeFeature(), mruk)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        systemManager.findSystem<LocomotionSystem>().enableLocomotion(false)
        scene.enablePassthrough(true)
        scope.launch {
            val store = withContext(Dispatchers.IO) { runCatching { WordCards(applicationContext) }.getOrNull() }
            desk.store = store
            if (store == null) desk.status = "Could not open your word cards."
            restorePlacement()
        }
    }

    override fun onSceneReady() {
        super.onSceneReady()
        scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
        room?.close()
        room = RoomPlacement(this, mruk, R.id.caption_panel, R.id.word_panel) { message ->
            runOnUiThread { desk.status = message }
        }
        recenter(desk.distance)
        lock(desk.locked)
        restorePlacement()
    }

    private fun restorePlacement() {
        val placement = room ?: return
        val cards = desk.store?.cards?.value ?: return
        val id = placement.savedCardId ?: return
        if (cards.none { it.id == id }) {
            placement.removeLabel()
            return
        }
        desk.placedId = id
        if (checkSelfPermission(SCENE) == PackageManager.PERMISSION_GRANTED) placement.restoreLabel(id)
        else desk.status = "Room access is off. Use Review to place the word again."
    }

    override fun registerPanels(): List<PanelRegistration> = listOf(
        panel(R.id.caption_panel, 1.024f, .592f) { HearthPanel(desk) },
        panel(R.id.word_panel, .44f, .24f) { WordPanel(desk) },
    )

    private fun panel(id: Int, width: Float, height: Float, content: @Composable () -> Unit) =
        ComposeViewPanelRegistration(id,
            composeViewCreator = { _, context -> ComposeView(context).apply { setContent(content) } },
            settingsCreator = { UIPanelSettings(
                shape = QuadShapeOptions(width = width, height = height),
                display = DpPerMeterDisplayOptions(dpPerMeter = 1000f),
            ) },
        )

    override fun recenter(distance: Float) { room?.recenter(distance) }
    override fun lock(locked: Boolean) { room?.pinCaptions(locked) }
    override fun place(id: String) { room?.placeLabel(id) }
    override fun detach() { pinRequest = null; room?.removeLabel() }
    override fun pin() {
        if (checkSelfPermission(SCENE) == PackageManager.PERMISSION_GRANTED) room?.pinLabel()
        else if (pinRequest == null) {
            pinRequest = desk.placedId
            requestPermissions(arrayOf(SCENE), REQUEST_SCENE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_SCENE) {
            val requested = pinRequest
            pinRequest = null
            if (requested != null && requested == desk.placedId) room?.pinLabel()
        }
    }

    private fun suspendPlayback() {
        desk.replay.pause()
        desk.voice.stop()
    }

    override fun onHMDUnmounted() {
        suspendPlayback()
        super.onHMDUnmounted()
    }

    override fun onVRPause() {
        suspendPlayback()
        super.onVRPause()
    }

    override fun onPause() {
        suspendPlayback()
        super.onPause()
    }

    override fun onSpatialShutdown() {
        room?.close()
        room = null
        super.onSpatialShutdown()
    }

    override fun onDestroy() {
        scope.cancel()
        desk.voice.close()
        super.onDestroy()
    }

    private companion object {
        const val SCENE = "com.oculus.permission.USE_SCENE"
        const val REQUEST_SCENE = 304
    }
}
