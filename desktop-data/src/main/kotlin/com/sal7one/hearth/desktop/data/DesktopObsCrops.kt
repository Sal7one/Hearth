package com.sal7one.hearth.desktop.data

import com.sal7one.hearth.core.vision.RelativeReadingArea
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** One preference keeps crops for different OBS inputs independent of the saved pipeline. */
class DesktopObsCrops private constructor(private val entries: List<Entry>) {
    private data class Entry(val port: Int, val input: String, val area: RelativeReadingArea)

    fun area(port: Int, input: String) = entries.firstOrNull { it.port == port && it.input == input }?.area

    fun withArea(port: Int, input: String, area: RelativeReadingArea?): DesktopObsCrops {
        require(port in 1..65535 && input.isNotBlank())
        val previous = entries.filterNot { it.port == port && it.input == input }
        if (area == null) return DesktopObsCrops(previous)
        val entry = Entry(port, input, area)
        require(serialize(listOf(entry)).length <= MAX_LENGTH) { "This OBS input name is too long to save its crop" }
        val updated = previous + entry
        require(serialize(updated).length <= MAX_LENGTH) { "Saved OBS crops are full. Choose Whole frame on an unused input to clear its crop." }
        return DesktopObsCrops(updated)
    }

    fun encode(): String = serialize(entries)

    companion object {
        const val KEY = "reading-obs-crops-v1"
        private const val MAX_LENGTH = 4096

        fun decode(raw: String?): DesktopObsCrops {
            if (raw.isNullOrBlank() || raw.length > MAX_LENGTH) return DesktopObsCrops(emptyList())
            val rows = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull().orEmpty()
            val valid = rows.mapNotNull { row ->
                val fields = row as? JsonObject ?: return@mapNotNull null
                val port = (fields["port"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..65535 } ?: return@mapNotNull null
                val name = (fields["input"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                fun edge(key: String) = (fields[key] as? JsonPrimitive)?.floatOrNull ?: Float.NaN
                val area = RelativeReadingArea.fromFractions(edge("left"), edge("top"), edge("right"), edge("bottom"))
                    ?: return@mapNotNull null
                Entry(port, name, area)
            }
            return DesktopObsCrops(valid.distinctBy { it.port to it.input })
        }

        private fun serialize(entries: List<Entry>) = JsonArray(entries.map { (port, input, area) ->
            buildJsonObject {
                put("port", port)
                put("input", input)
                put("left", area.left)
                put("top", area.top)
                put("right", area.right)
                put("bottom", area.bottom)
            }
        }).toString()
    }
}
