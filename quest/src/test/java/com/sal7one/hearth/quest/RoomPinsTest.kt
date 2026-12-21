package com.sal7one.hearth.quest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID

class RoomPinsTest {
    private val room = UUID.randomUUID()
    private val wall = UUID.randomUUID()

    @Test fun singlePinUpgradesWithoutDroppingRoomOffsetsOrTheNewCard() {
        val old = ByteArrayOutputStream()
        DataOutputStream(old).use {
            it.writeInt(1)
            it.writeUTF("cup")
            it.writeUTF(room.toString())
            it.writeUTF(wall.toString())
            for (v in listOf(.2f, .6f, .04f, 1f, 0f, 0f, 0f)) it.writeFloat(v)
        }
        val original = RoomPins.read(ByteArrayInputStream(old.toByteArray())).getValue("cup")
        val nextId = "x".repeat(128)
        val saved = ByteArrayOutputStream()
        RoomPins.write(saved, listOf(original, original.copy(cardId = nextId)))
        val pins = RoomPins.read(ByteArrayInputStream(saved.toByteArray()))
        assertEquals(listOf("cup", nextId), pins.keys.toList())
        assertEquals(room, pins.getValue("cup").room)
        assertEquals(wall, pins.getValue(nextId).surface)
        assertEquals(.6f, pins.getValue("cup").offset.t.y, .001f)
        val corrupt = saved.toByteArray().copyOf(saved.size() - 1)
        assertTrue(runCatching { RoomPins.read(ByteArrayInputStream(corrupt)) }.isFailure)
    }
}
