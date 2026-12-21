package com.sal7one.hearth.quest

import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

internal data class Placement(val cardId: String, val room: UUID, val surface: UUID, val offset: Pose)

/** The local index is oldest-first. A single-pin v1 file upgrades on the next successful edit. */
internal object RoomPins {
    const val LIMIT = 8192

    fun read(source: InputStream): Map<String, Placement> = with(DataInputStream(source.buffered())) {
        val size = when (readInt()) {
            1 -> 1
            2 -> readInt()
            else -> error("Unknown room pin format")
        }
        require(size in 0..LIMIT)
        val pins = linkedMapOf<String, Placement>()
        repeat(size) {
            val id = readUTF()
            require(id.isNotBlank() && id.length <= 128 && id !in pins)
            val room = UUID.fromString(readUTF())
            val surface = UUID.fromString(readUTF())
            val offset = Vector3(readFloat(), readFloat(), readFloat())
            val rotation = Quaternion(readFloat(), readFloat(), readFloat(), readFloat())
            require(offset.length().isFinite() && rotation.norm() in 0.9f..1.1f)
            pins[id] = Placement(id, room, surface, Pose(offset, rotation))
        }
        require(read() == -1)
        pins
    }

    fun write(stream: OutputStream, placements: Collection<Placement>) {
        with(DataOutputStream(stream.buffered())) {
            writeInt(2)
            writeInt(placements.size)
            for (pin in placements) {
                writeUTF(pin.cardId)
                writeUTF(pin.room.toString())
                writeUTF(pin.surface.toString())
                with(pin.offset.t) { writeFloat(x); writeFloat(y); writeFloat(z) }
                with(pin.offset.q) { writeFloat(w); writeFloat(x); writeFloat(y); writeFloat(z) }
            }
            flush()
        }
    }
}
