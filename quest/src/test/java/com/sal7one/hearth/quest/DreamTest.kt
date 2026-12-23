package com.sal7one.hearth.quest

import com.meta.spatial.core.Vector3
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DreamTest {
    private fun near(expected: Vector3, actual: Vector3) =
        assertTrue("$expected != $actual", (expected - actual).length() < .001f)

    @Test fun roomWinsWheneverItCouldBeNeeded() {
        val quiet = { page: Page -> roomNeeded(page, live = false, people = false, scanning = false, marked = false) }
        assertEquals(listOf(Page.Listen), Page.entries.filter(quiet))
        assertTrue(roomNeeded(Page.Game, live = false, people = false, scanning = false, marked = true))
        assertTrue(roomNeeded(Page.Room, live = false, people = true, scanning = false, marked = false))
        assertTrue(roomNeeded(Page.Room, live = false, people = false, scanning = true, marked = false))
        assertTrue(roomNeeded(Page.Tutor, live = true, people = false, scanning = false, marked = false))
    }

    @Test fun tideOpensSlowlyClosesFastAndGivesPassthroughAHeadStart() {
        val tide = DreamTide()
        repeat(100) { tide.step(true, DreamTide.OPEN / 99) }
        assertEquals(1f, tide.reveal)
        // The sky must stay shut until the camera feed behind it has had time to start.
        assertEquals(1f, tide.step(false, DreamTide.SETTLE / 2))
        assertEquals(1f, tide.step(false, DreamTide.SETTLE / 2))
        assertTrue(tide.step(false, .1f) < 1f)
        repeat(30) { tide.step(false, .1f) }
        assertEquals(0f, tide.reveal)
        assertEquals(0f, dreamFront(0f))
        assertTrue(dreamFront(1f) > 95f)
    }

    @Test fun lanternsStayInViewAndApart() {
        val spots = List(Sky.MAX, ::lanternSpot)
        for (spot in spots) {
            val far = hypot(spot.x, spot.y)
            assertTrue(abs(atan2(spot.x, spot.y)) < 1.2f)
            assertTrue(far > 3f && spot.z in 2f..8f)
        }
        for (a in spots.indices) for (b in 0 until a) {
            val gap = Vector3(spots[a].x - spots[b].x, spots[a].y - spots[b].y, spots[a].z - spots[b].z).length()
            assertTrue("$a and $b overlap at $gap m", gap > .3f)
        }
    }

    @Test fun frameFacesTheWearerForEveryHeadingAndEitherHandedness() {
        val eye = Vector3(1.4f, 1.6f, -.7f)
        for (step in 0 until 16) {
            val angle = step * Math.PI.toFloat() / 8
            val gaze = Vector3(kotlin.math.sin(angle), 0f, kotlin.math.cos(angle))
            for (ahead in listOf(Vector3(0f, 0f, 1f), Vector3(0f, 0f, -1f))) for (right in listOf(1f, -1f)) {
                val frame = DreamFrame(eye, gaze, ahead, Vector3(right, 0f, 0f))
                near(gaze, frame.ahead)
                near(Vector3(eye.x, 0f, eye.z), frame.world(Spot(0f, 0f, 0f)))
                near(frame.pose.t + frame.pose.q * (ahead * 3f + Vector3(right, 0f, 0f) * 2f), frame.world(Spot(2f, 3f, 0f)))
            }
        }
    }

    @Test fun skyKeepsEveryWordOnceAndSparksEachTime() {
        var sky = Sky()
        repeat(Sky.MAX + 5) { sky = sky.learn("w$it") }
        assertEquals(Sky.MAX, sky.lanterns.size)
        assertFalse("w0" in sky.lanterns)
        val again = sky.learn("w20")
        assertEquals(sky.lanterns, again.lanterns)
        assertEquals(sky.sparks + 1, again.sparks)
    }

    @Test fun pipListensBeforeHeTalksAndCheersLast() {
        assertEquals(PipMood.Listen, pipMood(PipMood.Listen, speaking = true, cheering = true))
        assertEquals(PipMood.Talk, pipMood(PipMood.Think, speaking = true, cheering = true))
        assertEquals(PipMood.Think, pipMood(PipMood.Think, speaking = false, cheering = true))
        assertEquals(PipMood.Happy, pipMood(PipMood.Idle, speaking = false, cheering = true))
    }

    /** The exporter, the shaders and the Kotlin meet in these files. A renamed node fails here, not in a headset. */
    @Test fun assetsCarryTheShadersMarkersAndClipsTheWorldAsksFor() {
        val folder = File("src/main/assets/dream")
        val shaders = File("src/shaders/dream").list().orEmpty().toSet()
        fun read(name: String) = File(folder, "$name.glb").readBytes().let { bytes ->
            val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546C67, head.getInt(0))
            val json = ByteArrayInputStream(bytes, 20, head.getInt(12)).readBytes().decodeToString()
            Json.parseToJsonElement(json).jsonObject
        }
        fun names(name: String, list: String) =
            read(name)[list]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content }
        for (name in listOf("effects", "far", "island", "whale", "pip", "lantern")) {
            for (material in read(name).getValue("materials").jsonArray) {
                val shader = material.jsonObject.getValue("extras").jsonObject.getValue("meta_spatial_sdk_shader").jsonPrimitive.content
                val file = shader.removePrefix("dream/")
                assertTrue("$name asks for $shader", "$file.vert" in shaders && "$file.frag" in shaders)
            }
        }
        // DreamWorld measures the frame from the first piece it loads.
        assertTrue(names("effects", "nodes").containsAll(listOf("ahead", "right")))
        assertTrue("nose" in names("whale", "nodes"))
        assertTrue("nose" in names("pip", "nodes"))
        assertTrue(names("pip", "animations").containsAll(PipMood.entries.map { it.name }))
        for (sound in listOf("music", "wind", "fire", "whale", "learned", "lantern", "bloom")) {
            assertTrue(File(folder, "$sound.ogg").length() > 1000)
        }
    }
}
